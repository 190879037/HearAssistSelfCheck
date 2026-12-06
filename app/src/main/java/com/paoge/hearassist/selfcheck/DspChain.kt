package com.paoge.hearassist.selfcheck

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sqrt
import kotlin.math.tanh

/**
 * ==================== Phase 2 办公场景单回调级联 DSP 链（定稿规格，严禁逐级独立缓冲） ====================
 *
 * 所有 DSP 环节级联在同一个音频处理回调内就地完成：采集线程每读到一帧（256 样本 @48kHz ≈ 5.3ms），
 * 调用 [process] 一次性级联完成，帧内逐样本传递，禁止在环节之间引入额外缓冲队列。
 *
 * 处理顺序（级联）：
 *   ① 二阶高通 HPF（150Hz，RBJ cookbook，Q=0.707）—— 切掉空调/风扇稳态低频轰鸣；
 *   ② 人声清晰度 Peaking EQ（2500Hz，Q=1.2，三档：自然 +3dB / 办公标准 +6dB / 强力提亮 +9dB）；
 *   ③ 噪声门（默认关闭；软拐点，attack ≥5ms、release ≥100ms，阈值可调）；
 *   ④ 自己说话抑制 Ducking（默认开启 -12dB，VAD 判定 + 短时能量斜率，350ms 平滑恢复）；
 *   ⑤ 软件主增益（0 ~ +24dB 滑块）+ 软限幅器（Soft Limiter，tanh 软拐点，防削波爆音）。
 *
 * 场景诚实边界（定稿红线，写死在注释）：
 * - 主场景为「办公区讨论与会议」：目标是提升近场人声清晰度、压低稳态低频底噪；
 * - 严禁宣传/暗示「多人混谈中只突出某一人」或「全频段消除所有杂音」；
 * - 严禁添加无效的相位对齐或人工延迟补偿；
 * - 通用中间件参数为气传导与骨传导通用的办公中间值（默认 办公标准 +6dB），
 *   不针对骨传导高频弱强行推高默认增益，确保后续接入 FreeClip 2 无需重跑 Phase 2。
 *
 * 参数线程模型：UI 线程经 [DspParams] 写 @Volatile 参数，音频 IO 线程逐帧读取——
 * 单向、无锁、可容忍一帧内的参数切换过渡（Biquad 系数在参数变更时重算，代价 O(1)）。
 */
object DspChain {

    // ==================== 可调参数（UI 经 DspParams 写入，@Volatile） ====================

    /** 人声清晰度三档（EQ 峰值增益 dB） */
    enum class EqPreset(val gainDb: Double, val label: String) {
        NATURAL(3.0, "自然 +3dB"),
        OFFICE(6.0, "办公标准 +6dB"),
        BRIGHT(9.0, "强力提亮 +9dB")
    }

    /** @Volatile 参数容器：UI 写 / 音频线程读，单向无锁 */
    object DspParams {
        @Volatile var eqPreset: EqPreset = EqPreset.OFFICE
        @Volatile var masterGainDb: Double = 0.0        // 0 ~ +24dB
        @Volatile var gateEnabled: Boolean = false      // 噪声门默认关闭
        @Volatile var gateThresholdDbfs: Double = -45.0 // 噪声门阈值（dBFS，可调）
        @Volatile var duckingEnabled: Boolean = true    // 自己说话抑制默认开启
        @Volatile var duckingDb: Double = -12.0         // 压低幅度 -6 ~ -24dB
        @Volatile var pauseLoopbackOnVoice: Boolean = false // 说话时暂停环回（独立开关，默认关闭）
    }

    // ==================== 内部滤波器状态 ====================

    /** RBJ cookbook Biquad（双二阶，二阶 = 12dB/oct），48kHz 固定系数 */
    private class Biquad {
        var b0 = 1.0; var b1 = 0.0; var b2 = 0.0
        var a1 = 0.0; var a2 = 0.0
        private var x1 = 0.0; var x2 = 0.0
        private var y1 = 0.0; var y2 = 0.0

        fun setHighPass(f0: Double, q: Double, fs: Double) {
            val w0 = 2.0 * Math.PI * f0 / fs
            val cw = kotlin.math.cos(w0); val sw = kotlin.math.sin(w0)
            val alpha = sw / (2.0 * q)
            val a0 = 1.0 + alpha
            b0 = ((1.0 + cw) / 2.0) / a0; b1 = (-(1.0 + cw)) / a0; b2 = ((1.0 + cw) / 2.0) / a0
            a1 = (-2.0 * cw) / a0; a2 = (1.0 - alpha) / a0
        }

        fun setPeaking(f0: Double, q: Double, gainDb: Double, fs: Double) {
            val A = 10.0.pow(gainDb / 40.0)
            val w0 = 2.0 * Math.PI * f0 / fs
            val cw = kotlin.math.cos(w0); val sw = kotlin.math.sin(w0)
            val alpha = sw / (2.0 * q)
            val a0 = 1.0 + alpha / A
            b0 = (1.0 + alpha * A) / a0; b1 = (-2.0 * cw) / a0; b2 = (1.0 - alpha * A) / a0
            a1 = (-2.0 * cw) / a0; a2 = (1.0 - alpha / A) / a0
        }

        fun process(x: Double): Double {
            val y = b0 * x + b1 * x1 + b2 * x2 - a1 * y1 - a2 * y2
            x2 = x1; x1 = x; y2 = y1; y1 = y
            return y
        }

        fun reset() { x1 = 0.0; x2 = 0.0; y1 = 0.0; y2 = 0.0 }
    }

    private const val FS = 48000.0
    private val hpf = Biquad().apply { setHighPass(150.0, 0.707, FS) }
    private val peq = Biquad().apply { setPeaking(2500.0, 1.2, DspParams.eqPreset.gainDb, FS) }
    private var peqGainCache = DspParams.eqPreset.gainDb

    // ==================== 包络/门限状态 ====================

    private var gateGainDb = 0.0            // 噪声门平滑增益（dB）
    private var duckGainDb = 0.0            // Ducking 平滑增益（dB）
    private var noiseFloorRms = 50.0        // 自适应噪声底（线性 RMS，慢升快降 min-tracking）
    private var prevSmoothedRms = 0.0       // 上一帧平滑能量（斜率判定）
    private var ownVoiceHoldMs = 0.0        // 自己说话判定保持计时（350ms 恢复）
    private const val FRAME_MS = 256.0 * 1000.0 / FS   // ≈5.33ms

    // 噪声门 attack/release 时间常数 → 单帧 dB 步进（一阶平滑）
    private val gateAttackStepDb = FRAME_MS / 5.0 * 60.0    // attack 5ms：一帧内基本全开
    private val gateReleaseStepDb = FRAME_MS / 100.0 * 60.0 // release 100ms

    // Ducking：attack 快（~30ms 内压到位），release 350ms 平滑恢复
    private val duckAttackStepDb = FRAME_MS / 30.0 * 24.0
    private val duckReleaseStepDb = FRAME_MS / 350.0 * 24.0

    // ==================== 自己说话抑制（VAD + 短时能量斜率） ====================

    /**
     * 近场能量检测（诚实边界：非精确声源识别）：
     * - VAD 判定：帧能量高于自适应噪声底 +18dB（近场说话在 30–50cm 处能量显著高于远场人声）；
     * - 斜率判定：能量相对上一帧平滑值快速上升（近场开口的能量斜率远陡于稳态背景）；
     * - 保持：判定成立后保持 ≥350ms 平滑恢复，避免断续抖动。
     * 手机放 >80cm 远处不触发属距离物理限制，严禁为迁就远距离而调低触发阈值。
     */
    private fun detectOwnVoice(frameRms: Double): Boolean {
        // 自适应噪声底：min-tracking（快降慢升），只被非语音段抬高
        noiseFloorRms = if (frameRms < noiseFloorRms) {
            frameRms
        } else {
            min(noiseFloorRms * 1.02 + 0.5, frameRms)   // 慢升，近似只由静音段决定
        }
        val smoothed = 0.6 * prevSmoothedRms + 0.4 * frameRms
        val risingSlope = smoothed > prevSmoothedRms * 1.05 || frameRms > smoothed * 1.3
        prevSmoothedRms = smoothed
        val aboveFloor = 20.0 * log10(max(frameRms, 1.0) / max(noiseFloorRms, 1.0)) > 18.0
        val detected = aboveFloor && risingSlope
        ownVoiceHoldMs = if (detected) FRAME_MS * 4 else max(ownVoiceHoldMs - FRAME_MS, 0.0)
        return ownVoiceHoldMs > 0.0
    }

    // ==================== 单回调级联处理入口 ====================

    /**
     * 就地处理一帧 PCM（256 样本）。采集线程在环回入队前调用，
     * RMS 等输入侧指标必须在调用本方法之前计算（DSP 只作用于环回输出路径）。
     * @return false 表示「说话时暂停环回」生效，本帧应整体静音
     */
    fun process(buf: ShortArray, len: Int): Boolean {
        if (len <= 0) return true

        // —— 输入帧能量（线性 RMS，供 VAD/噪声门共用）——
        var acc = 0.0
        for (i in 0 until len) { val v = buf[i].toDouble(); acc += v * v }
        val frameRms = sqrt(acc / len) + 1e-9

        val ownVoice = detectOwnVoice(frameRms)

        // —— 说话时暂停环回（独立开关，默认关）——
        if (DspParams.pauseLoopbackOnVoice && ownVoice) return false

        // —— EQ 系数懒更新（档位切换时重算一次）——
        if (peqGainCache != DspParams.eqPreset.gainDb) {
            peqGainCache = DspParams.eqPreset.gainDb
            peq.setPeaking(2500.0, 1.2, peqGainCache, FS)
        }

        // —— ④ Ducking 增益平滑（先定目标再平滑，作用于整帧）——
        val duckTarget = if (DspParams.duckingEnabled && ownVoice) DspParams.duckingDb else 0.0
        duckGainDb = moveToward(duckGainDb, duckTarget,
            if (duckTarget < duckGainDb) duckAttackStepDb else duckReleaseStepDb)

        // —— ③ 噪声门增益平滑（软拐点：低于阈值的dB差按软比例衰减）——
        val gateTarget = if (DspParams.gateEnabled) {
            val frameDb = 20.0 * log10(frameRms)
            val over = frameDb - DspParams.gateThresholdDbfs
            if (over < -6.0) -60.0                       // 深低于阈值 → 关
            else if (over < 0.0) (over + 6.0) / 6.0 * -30.0  // 软拐点过渡
            else 0.0                                     // 阈值以上 → 全开
        } else 0.0
        gateGainDb = moveToward(gateGainDb, gateTarget,
            if (gateTarget < gateGainDb) gateReleaseStepDb else gateAttackStepDb)

        // —— 主增益线性系数（含 duck + gate，一次算好）——
        val totalDb = DspParams.masterGainDb + duckGainDb + gateGainDb
        val lin = 10.0.pow(totalDb / 20.0)

        // —— ①②⑤ 逐样本级联：HPF → PEQ → 增益 → 软限幅 ——
        for (i in 0 until len) {
            var x = buf[i] / 32768.0
            x = hpf.process(x)
            x = peq.process(x)
            x *= lin
            // 软限幅器（tanh 软拐点）：|x|>0.5 开始软化，硬顶 ±1.0（→ Short 后 ±32767）
            x = if (abs(x) > 0.5) tanh(x) else x
            buf[i] = (x * 32767.0).toInt().coerceIn(-32767, 32767).toShort()
        }
        return true
    }

    private fun moveToward(cur: Double, target: Double, stepDb: Double): Double = when {
        cur < target -> min(cur + stepDb, target)
        cur > target -> max(cur - stepDb, target)
        else -> cur
    }

    /** 会话复位：滤波器/包络状态归零（新一轮自检调用） */
    fun reset() {
        hpf.reset(); peq.reset()
        gateGainDb = 0.0; duckGainDb = 0.0
        noiseFloorRms = 50.0; prevSmoothedRms = 0.0; ownVoiceHoldMs = 0.0
    }

    /** 指数衰减辅助（当前未用于参数，保留给后续 AGC 扩展） */
    @Suppress("unused")
    private fun decayExp(cur: Double, target: Double, tauMs: Double): Double =
        target + (cur - target) * exp(-FRAME_MS / tauMs)
}
