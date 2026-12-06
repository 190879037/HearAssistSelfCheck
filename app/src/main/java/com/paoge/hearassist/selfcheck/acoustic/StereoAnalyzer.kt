package com.paoge.hearassist.selfcheck.acoustic

import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.sqrt

/**
 * 双声道声场判定器（纯 Kotlin，零 Android 依赖，可在 PC 沙盒批量回归）。
 *
 * 输入：同一时刻的左、右声道 PCM 帧（真机由 AudioRecord(CHANNEL_IN_STEREO) 给出，
 *       PC 沙盒由合成信号或预置向量给出 —— 两条路喂的是同一个函数，行为一致）。
 * 输出：物理特征 + 一个声场标签。标签只描述测到的事实，不做任何推断美化。
 *
 * 三个物理量：
 *  - ILD（声级差）：左右 RMS 的 dB 差。人在左侧，左麦更响。
 *  - ITD（时间差）：互相关峰值的偏移量（ms）。人在左侧，左声道先到。
 *  - 相干度：互相关峰值归一化值。太低说明混响重/多源重叠，方位不可信。
 */
object StereoAnalyzer {

    data class Feat(
        val rmsDb: Double,        // 双声道合并后的总电平
        val ildDb: Double,        // >0 偏左，<0 偏右
        val itdMs: Double,        // >0 左先到
        val coherence: Double,    // 0..1，越低越不可信
        val tailRatio: Double     // 尾/头能量比，粗略混响指标
    )

    data class Verdict(val tag: AcousticTag, val confidence: Double, val reason: String)

    /** 阈值集中在这里，方便按真机实测再调 */
    object Th {
        const val ILD_DECISIVE = 3.0      // dB，低于此视为等距
        const val COHERENCE_MIN = 0.35    // 低于此视为方位不可信
        const val FAR_RMS_DB = -45.0      // 低于此视为远场
        const val REVERB_HIGH = 1.15      // 尾/头能量比 ≥1.15 才叫拖尾（平稳语段本就接近 1.0，不能误判）
        const val MAX_LAG_MS = 0.9        // 手机两麦间距约 15cm → 最大时差 ~0.44ms，留余量
    }

    fun analyze(l: FloatArray, r: FloatArray, sampleRate: Int): Feat {
        val n = minOf(l.size, r.size)
        if (n == 0) return Feat(-120.0, 0.0, 0.0, 0.0, 0.0)

        var sl = 0.0; var sr = 0.0
        for (i in 0 until n) { sl += l[i] * l[i]; sr += r[i] * r[i] }
        val rmsL = sqrt(sl / n); val rmsR = sqrt(sr / n)
        val rms = sqrt((sl + sr) / (2.0 * n))
        val rmsDb = if (rms <= 1e-9) -120.0 else 20.0 * log10(rms)
        val ild = if (rmsL <= 1e-9 || rmsR <= 1e-9) 0.0
        else 20.0 * log10(rmsL / rmsR)
        val ildDb = ild.coerceIn(-24.0, 24.0)

        // 互相关：只在 ±MAX_LAG 内找峰（超出手机物理间距的偏移一定是噪声）
        val maxLag = max(1, (Th.MAX_LAG_MS * sampleRate / 1000.0).toInt())
        var bestLag = 0
        var best = -1.0
        var normL = 0.0; var normR = 0.0
        for (i in 0 until n) { normL += l[i] * l[i]; normR += r[i] * r[i] }
        val denom = sqrt(normL * normR)
        if (denom > 1e-9) {
            for (lag in -maxLag..maxLag) {
                var acc = 0.0
                for (i in 0 until n) {
                    val j = i + lag
                    if (j in 0 until n) acc += l[i] * r[j]
                }
                if (acc > best) { best = acc; bestLag = lag }
            }
        }
        val coherence = if (denom > 1e-9) (best / denom).coerceIn(0.0, 1.0) else 0.0
        val itdMs = bestLag.toDouble() / sampleRate * 1000.0

        // 混响粗估：帧内后 40% 能量 / 前 40% 能量。语音起音陡、混响拖尾，比值会升高
        val head = energy(l, r, 0, (n * 0.4).toInt())
        val tail = energy(l, r, (n * 0.6).toInt(), n)
        val tailRatio = if (head <= 1e-12) 0.0 else (tail / head).coerceIn(0.0, 4.0)

        return Feat(rmsDb, ildDb, itdMs, coherence, tailRatio)
    }

    private fun energy(l: FloatArray, r: FloatArray, from: Int, to: Int): Double {
        var s = 0.0
        for (i in from until to) s += l[i] * l[i] + r[i] * r[i]
        return s
    }

    /**
     * 判定顺序即「可信度阶梯」：先排除测不准，再谈方位。
     * ① 没声音 → UNKNOWN
     * ② 电平很低 → FAR（远场，方位无意义）
     * ③ 相干度低 或 混响重 → OMNI（测不准，老实全向）
     * ④ 能量差不足 3dB → OMNI（等距，不猜）
     * ⑤ 才有资格说左右
     */
    fun judge(f: Feat): Verdict {
        if (f.rmsDb <= -70.0) return Verdict(AcousticTag.UNKNOWN, 0.0, "无有效信号")
        if (f.rmsDb < Th.FAR_RMS_DB) {
            return Verdict(AcousticTag.FAR, 0.5, "电平 ${f.rmsDb.toInt()}dB 低于近场阈")
        }
        if (f.coherence < Th.COHERENCE_MIN) {
            return Verdict(AcousticTag.OMNI, 0.2, "相干度 ${fmt(f.coherence)} 过低，方位不可信")
        }
        if (f.tailRatio > Th.REVERB_HIGH) {
            return Verdict(AcousticTag.OMNI, 0.25, "混响比 ${fmt(f.tailRatio)} 偏高，方位不可信")
        }
        if (abs(f.ildDb) < Th.ILD_DECISIVE) {
            return Verdict(AcousticTag.OMNI, 0.3, "左右能量差仅 ${fmt(f.ildDb)}dB，视为等距")
        }
        // 置信度：能量差越明确、相干度越高越可信
        val conf = ((abs(f.ildDb) - Th.ILD_DECISIVE) / 9.0 + f.coherence * 0.5).coerceIn(0.3, 0.98)
        return if (f.ildDb > 0) {
            Verdict(AcousticTag.NEAR_LEFT, conf, "左 ${fmt(f.ildDb)}dB 更强，ITD ${fmt(f.itdMs)}ms")
        } else {
            Verdict(AcousticTag.NEAR_RIGHT, conf, "右 ${fmt(-f.ildDb)}dB 更强，ITD ${fmt(f.itdMs)}ms")
        }
    }

    fun judge(l: FloatArray, r: FloatArray, sampleRate: Int): Verdict = judge(analyze(l, r, sampleRate))

    private fun fmt(d: Double) = String.format("%.1f", d)
}

