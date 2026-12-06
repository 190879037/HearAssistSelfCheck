package com.paoge.hearassist.selfcheck

import kotlin.math.PI
import kotlin.math.sin

/**
 * ==================== Phase 3 旁路多相重采样器：48kHz → 16kHz（整数 3 倍抽取） ====================
 *
 * 定稿约束：
 * - **旁路**：只吃采集线程的原始 PCM（DSP 链之前），输出进 ASR 队列——与环回/DSP 链完全解耦，
 *   绝不阻塞音频线程（96-tap 点积每帧 ≈ 8 千次乘加，微秒级）；
 * - **多相/windowed-sinc FIR 抗混叠**（非最近邻、非线性插值）：截止 7.2kHz（新 Nyquist 8kHz 留过渡带），
 *   Hamming 窗，96 taps（每输出样本 = 96 次乘加）；
 * - 48k→16k 为精确整数 3 倍：每消耗 3 个输入样本产出 1 个输出样本，无累积时钟漂移；
 * - 输出 FloatArray（[-1,1]），直接供 sherpa-onnx acceptWaveform(16000, ...)。
 *
 * 会话边界：每轮自检 start 时新建实例（[reset]），杜绝上一轮历史样本泄入新一轮识别时间线。
 */
class Resampler48kTo16k {

    companion object {
        private const val TAPS = 96
        private const val DECIM = 3          // 48000 / 16000
        private const val CUTOFF_FS = 0.15   // 7.2kHz / 48kHz（归一化到采样率）
    }

    private val h = FloatArray(TAPS)

    /** 滚动输入缓冲（float，[-1,1]），保留未消耗的尾部 */
    private var pending = FloatArray(TAPS)
    private var pendingLen = 0

    init {
        // windowed-sinc 设计：h[n] = sinc(2·fc·(n−M)) · hamming，M=(TAPS−1)/2
        val m = (TAPS - 1) / 2.0
        var sum = 0.0
        for (n in 0 until TAPS) {
            val x = 2.0 * CUTOFF_FS * (n - m)
            val sinc = if (kotlin.math.abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
            // Hamming 窗
            val w = 0.54 - 0.46 * kotlin.math.cos(2.0 * PI * n / (TAPS - 1))
            h[n] = (sinc * w).toFloat()
            sum += h[n]
        }
        // 归一化直流增益（避免重采样后整体幅度偏差）
        for (n in 0 until TAPS) h[n] = (h[n] / sum).toFloat()
    }

    /**
     * 流式喂入 48kHz PCM（short），返回 16kHz float 输出（长度 ≈ len/3）。
     * 采集线程每帧（256 样本）调用一次，产出 ~85 个 16k 样本进入 ASR FIFO。
     */
    fun process(buf: ShortArray, len: Int): FloatArray {
        if (len <= 0) return FloatArray(0)

        // 追加新样本（有空间则原地，否则扩容）
        if (pendingLen + len > pending.size) {
            val grown = FloatArray(maxOf(pendingLen + len, pending.size * 2))
            System.arraycopy(pending, 0, grown, 0, pendingLen)
            pending = grown
        }
        for (i in 0 until len) pending[pendingLen + i] = buf[i] / 32768.0f
        pendingLen += len

        // 每消耗 DECIM 个输入产出 1 个输出（窗口始终对齐最新 TAPS 个样本）
        val outCount = (pendingLen - TAPS) / DECIM + 1
        if (outCount <= 0) return FloatArray(0)

        val out = FloatArray(outCount)
        var base = 0
        for (m in 0 until outCount) {
            var acc = 0.0f
            for (j in 0 until TAPS) acc += h[j] * pending[base + TAPS - 1 - j]
            out[m] = acc
            base += DECIM
        }
        // 保留尾部（下一帧继续参与窗口）
        val keep = pendingLen - base
        System.arraycopy(pending, base, pending, 0, keep)
        pendingLen = keep
        return out
    }

    /** 会话复位：清空历史样本（新会话严禁泄入旧样本） */
    fun reset() { pendingLen = 0 }
}
