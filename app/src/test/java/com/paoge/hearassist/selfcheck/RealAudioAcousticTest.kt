package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.acoustic.AcousticTag
import com.paoge.hearassist.selfcheck.acoustic.StereoAnalyzer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import kotlin.math.abs

/**
 * 用一加 15 的真实录音验"单声道不脑补左右"。
 *
 * 2026-12-06 实测：P:\1+15\ 下三段 wav 全是 **单声道 16kHz**
 * （ch=1 rate=16000 16bit，时长 3458s / 3600s / 1262s）。
 *
 * 这意味着两件事，都得说清楚：
 *   1. near_field_left / near_field_right 在物理上无从谈起——没有第二个声道，就没有 ILD/ITD
 *   2. 引擎必须老实判 OMNI，绝不能因为"听起来像面对面"就标左近场
 *
 * 这组用例就是拿真数据盯第 2 条。
 */
class RealAudioAcousticTest {

    private val dir = File("P:/1+15")

    /**
     * 手写 RIFF 解析。
     *
     * 为什么不用 javax.sound.sampled：Android 单测的 classpath 里 android.jar 优先级更高，
     * 那套 API 是被 stub 掉的，编译能过、调用必炸。WAV 头就那几十个字节，自己解更省事。
     */
    private fun readMono(file: File, seconds: Double): Pair<FloatArray, Int> {
        val bytes = java.io.RandomAccessFile(file, "r")
        try {
            val head = ByteArray(12)
            bytes.readFully(head)
            require(String(head, 0, 4) == "RIFF" && String(head, 8, 4) == "WAVE") { "不是 WAV" }

            var pos = 12L
            var channels = 0
            var rate = 0
            var bits = 0
            var dataOff = -1L
            var dataLen = 0L
            val len = bytes.length()

            while (pos + 8 <= len) {
                bytes.seek(pos)
                val hdr = ByteArray(8)
                bytes.readFully(hdr)
                val id = String(hdr, 0, 4)
                val sz = (hdr[4].toInt() and 0xFF) or
                    ((hdr[5].toInt() and 0xFF) shl 8) or
                    ((hdr[6].toInt() and 0xFF) shl 16) or
                    ((hdr[7].toInt() and 0xFF) shl 24)
                when (id) {
                    "fmt " -> {
                        val f = ByteArray(16)
                        bytes.readFully(f)
                        channels = (f[2].toInt() and 0xFF) or ((f[3].toInt() and 0xFF) shl 8)
                        rate = (f[4].toInt() and 0xFF) or ((f[5].toInt() and 0xFF) shl 8) or
                            ((f[6].toInt() and 0xFF) shl 16) or ((f[7].toInt() and 0xFF) shl 24)
                        bits = (f[14].toInt() and 0xFF) or ((f[15].toInt() and 0xFF) shl 8)
                    }
                    "data" -> {
                        dataOff = pos + 8
                        dataLen = sz.toLong()
                    }
                }
                if (dataOff >= 0 && channels > 0) break
                pos += 8 + sz + (sz % 2L)
            }

            require(channels == 1) { "声道数应为 1（单声道素材），实际 $channels" }
            require(bits == 16) { "仅支持 16bit PCM，实际 $bits" }
            require(dataOff >= 0) { "找不到 data 块" }

            val frames = minOf((rate * seconds).toInt().toLong(), dataLen / 2).toInt()
            val buf = ByteArray(frames * 2)
            bytes.seek(dataOff)
            bytes.readFully(buf)

            val out = FloatArray(frames)
            for (i in 0 until frames) {
                val lo = buf[i * 2].toInt() and 0xFF
                val hi = buf[i * 2 + 1].toInt()
                out[i] = (((hi shl 8) or lo).toShort()) / 32768.0f
            }
            return out to rate
        } finally {
            bytes.close()
        }
    }

    @Test
    fun `单声道素材被判全向而不是左右近场`() {
        val files = dir.listFiles { f -> f.extension == "wav" }?.sortedBy { it.name } ?: emptyList()
        if (files.isEmpty()) {
            println("[跳过] P:/1+15 里没有 wav")
            return
        }

        files.forEach { f ->
            val (mono, rate) = readMono(f, 5.0)
            // 单声道素材：左右相同，这是硬件事实，不是我造的
            val l = mono
            val r = mono

            val feat = StereoAnalyzer.analyze(l, r, rate)
            val verdict = StereoAnalyzer.judge(feat)

            println(
                "[真实音频] ${f.name.take(12)}… rate=$rate rms=${"%.1f".format(feat.rmsDb)}dB " +
                    "ild=${"%.2f".format(feat.ildDb)}dB coh=${"%.2f".format(feat.coherence)} " +
                    "→ ${verdict.tag} conf=${"%.2f".format(verdict.confidence)} (${verdict.reason})"
            )

            assertEquals("单声道 ILD 必须是 0", 0.0, feat.ildDb, 0.001)
            assertNotEquals("单声道不许判左近场", AcousticTag.NEAR_LEFT, verdict.tag)
            assertNotEquals("单声道不许判右近场", AcousticTag.NEAR_RIGHT, verdict.tag)
            assertTrue(
                "单声道只能落在 UNKNOWN / OMNI / FAR，实际=${verdict.tag}",
                verdict.tag == AcousticTag.OMNI ||
                    verdict.tag == AcousticTag.UNKNOWN ||
                    verdict.tag == AcousticTag.FAR
            )
        }
    }

    @Test
    fun `双声道构造信号能被正确判出左右`() {
        // 反向对照：如果真给了左右差异明显的信号，引擎必须判得出来。
        // 否则"单声道判 OMNI"可能只是因为引擎什么都判不出来，而不是它懂分寸。
        val rate = 16000
        val n = rate * 3
        val l = FloatArray(n)
        val r = FloatArray(n)
        for (i in 0 until n) {
            val t = i.toDouble() / rate
            val s = (0.5 * kotlin.math.sin(2 * Math.PI * 220.0 * t)).toFloat()
            l[i] = s
            r[i] = s * 0.25f   // 右声道衰减 12dB
        }
        val v = StereoAnalyzer.judge(l, r, rate)
        val feat = StereoAnalyzer.analyze(l, r, rate)
        println("[对照] 左强右弱 → ${v.tag} ild=${"%.1f".format(feat.ildDb)}dB (${v.reason})")
        assertEquals("左声道明显更强，必须判 NEAR_LEFT", AcousticTag.NEAR_LEFT, v.tag)
        assertTrue("ILD 应显著为正", feat.ildDb > 3.0)
        assertTrue("绝对值自洽", abs(feat.ildDb) > 3.0)
    }
}

