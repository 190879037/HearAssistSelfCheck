package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 真实语料驱动的两个回归点（2026-12-06）。
 *
 * 这两个坑都是《关于唐剑成长.docx》那份 318 句真会议实录撞出来的，
 * 合成 golden corpus 因为每段只有 1-3 句、且第一句就带强标签，**永远测不出来**。
 * 所以单独拎出来钉死，免得以后重构把它改回去。
 */
class RealCorpusRegressionTest {

    /**
     * 坑一：开头一句是语气词（small），整场塌成一个块。
     *
     * 老代码写的是 `if (curKey != "small") curKey = key`：
     * curKey 一旦变成 small 就再也更新不了，后面每句都命中 `curKey == "small"` 被并进来。
     * 真实语料现场表现：318 句 → 1 个块、85 个点，一张卡片 44 个点。
     */
    @Test
    fun `开头是语气词也要能正常分块`() {
        val segs = listOf(
            Seg("s_001", "嗯，那我先说这几点。", 0.9, 0, 2_000, null),
            Seg("s_002", "力神那边报价五十八块。", 0.9, 2_000, 5_000, null),
            Seg("s_003", "天鹏报五十二块。", 0.9, 5_000, 8_000, null),
            Seg("s_004", "交期大概四十五天。", 0.9, 8_000, 12_000, null)
        )
        val out = SemanticEngine.run(segs)
        assertTrue(
            "开头 small 不得锁死 curKey，至少应分出 2 个块，实际=${out.blocks.size}",
            out.blocks.size >= 2
        )
        // 每个块的 segRange 必须落在真实 seg 上，不能空
        out.blocks.forEach { b ->
            assertTrue("块 ${b.id} 的 segRange 为空", b.segRange.isNotEmpty())
        }
    }

    /**
     * 坑二：口语序数被当成业务指标。
     *
     * 真实语料 85 个点里 69 个的值是一位数，名字叫"比如说""那第"。
     * 全是"第一点""开始说5点"这种序数。
     */
    @Test
    fun `口语序数不许当图元`() {
        val ordinal = listOf(
            "开始说5点。",
            "第一点就是项目跟进没有做到位。",
            "第2点就是说没有记录好。"
        )
        ordinal.forEach { t ->
            val pts = SemanticEngine.pointsOf(t)
            assertEquals("「$t」里的数字是序数，不该出点", 0, pts.size)
        }
    }

    /** 真数字该出还得照出——过滤不能把正事也一起过滤掉 */
    @Test
    fun `真实业务数字仍然出点`() {
        val pts = SemanticEngine.pointsOf("力神那边报价五十八块。")
        assertTrue("力神报五十八块必须出点", pts.isNotEmpty())
        assertEquals("力神", pts.first().who)
        assertEquals(58.0, pts.first().value, 0.001)
    }
}
