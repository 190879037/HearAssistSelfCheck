package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.acoustic.AcousticTag
import com.paoge.hearassist.selfcheck.acoustic.StereoAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 双声道声场判定（蓝军）。
 *
 * 全部用合成信号在 PC 上跑，不依赖真机、不依赖模拟器：
 * 真机采回来的双声道 PCM，走的就是同一个 judge()。这里是「物理事实 → 标签」这道关的门禁。
 */
class StereoAnalyzerTest {

    private val sr = 16000
    private val n = 640 // 40ms

    private fun sine(amp: Double, freq: Double = 440.0, phase: Double = 0.0): FloatArray =
        FloatArray(n) { i -> (amp * sin(2 * PI * freq * i / sr + phase)).toFloat() }

    private fun tag(l: FloatArray, r: FloatArray): AcousticTag =
        StereoAnalyzer.judge(l, r, sr).tag

    @Test
    fun `左强右弱 判为左侧近场`() {
        val v = StereoAnalyzer.judge(sine(0.30), sine(0.05), sr)
        assertEquals(AcousticTag.NEAR_LEFT, v.tag)
        assertTrue("律度应偏高: ${v.confidence}", v.confidence > 0.5)
    }

    @Test
    fun `右强左弱 判为右侧近场`() {
        assertEquals(AcousticTag.NEAR_RIGHT, tag(sine(0.05), sine(0.30)))
    }

    @Test
    fun `两麦等距 必须老实打全向 不许猜方位`() {
        // 竖着拿手机、人坐正前方时就是这个形态：ILD≈0
        val v = StereoAnalyzer.judge(sine(0.20), sine(0.20), sr)
        assertEquals(AcousticTag.OMNI, v.tag)
        assertTrue("这种时候置信度就不该高", v.confidence < 0.5)
    }

    @Test
    fun `电平过低 判为远场而不是硬给方位`() {
        assertEquals(AcousticTag.FAR, tag(sine(0.002), sine(0.0008)))
    }

    @Test
    fun `几乎无声 判为未判定`() {
        assertEquals(AcousticTag.UNKNOWN, tag(FloatArray(n), FloatArray(n)))
    }

    @Test
    fun `双麦信号不相关 判为全向`() {
        val rnd = Random(7)
        val l = FloatArray(n) { (rnd.nextDouble() - 0.5).toFloat() * 0.4f }
        val r = FloatArray(n) { (rnd.nextDouble() - 0.5).toFloat() * 0.4f }
        val f = StereoAnalyzer.analyze(l, r, sr)
        assertTrue("不相关时相干度应该很低: ${f.coherence}", f.coherence < 0.35)
        assertEquals(AcousticTag.OMNI, StereoAnalyzer.judge(f).tag)
    }

    @Test
    fun `强混响拖尾 判为全向`() {
        // 尾部能量明显盖过头部 —— 典型的空房间回声
        val l = FloatArray(n) { i -> (0.05 * sin(2 * PI * 440 * i / sr) * if (i < n / 2) 1.0 else 2.2).toFloat() }
        val r = FloatArray(n) { i -> (0.05 * sin(2 * PI * 440 * i / sr) * if (i < n / 2) 1.0 else 2.2).toFloat() }
        val f = StereoAnalyzer.analyze(l, r, sr)
        assertTrue("尾/头比应偏高: ${f.tailRatio}", f.tailRatio > 1.15)
        assertEquals(AcousticTag.OMNI, StereoAnalyzer.judge(f).tag)
    }

    @Test
    fun `左声道先到 ITD为正`() {
        val src = sine(0.3)
        val lag = 3 // 3 采样 ≈ 0.19ms，在物理上限内
        val l = src
        // 左声道先到 = 右声道滞后 lag 个采样（r[i] = src[i-lag]）
        val r = FloatArray(n) { i -> if (i - lag >= 0) src[i - lag] else 0f }
        val f = StereoAnalyzer.analyze(l, r, sr)
        assertTrue("ITD 方向应指示左先到: ${f.itdMs}", f.itdMs > 0)
    }

    @Test
    fun `两千次循环结果稳定`() {
        var last: AcousticTag? = null
        repeat(2000) {
            val t = tag(sine(0.30), sine(0.05))
            if (last != null) assertEquals(last, t)
            last = t
        }
        assertEquals(AcousticTag.NEAR_LEFT, last)
    }

    @Test
    fun `标签编码与契约一致`() {
        assertEquals(AcousticTag.NEAR_LEFT, AcousticTag.of("near_left"))
        assertEquals(AcousticTag.OMNI, AcousticTag.of("omnidirectional"))
        assertEquals(AcousticTag.TELEPHONY, AcousticTag.of("telephony"))
        assertEquals(AcousticTag.UNKNOWN, AcousticTag.of("胡说八道"))
    }
}
