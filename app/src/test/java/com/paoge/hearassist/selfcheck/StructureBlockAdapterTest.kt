package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.StructureBlockAdapter
import org.junit.Assert.*
import org.junit.Test

/**
 * 段 2 语义等价单测（出口验收②的离线版）：
 * 同一份 displayText 走旧路径 build() 与新路径 buildBlocks()，核心文本必须逐字一致。
 * 这是「双态语义等价」的结构性回归 —— 二者共用 compute()，故等价由代码结构保证。
 */
class StructureBlockAdapterTest {

    private fun segs(texts: List<String>) = texts.mapIndexed { i, t ->
        SelfCheckRepository.CaptionSegment(id = i.toLong() + 1, text = t, atMs = i * 1000L)
    }

    private fun assertEquivalent(texts: List<String>) {
        val old = StructureEngine.build(segs(texts))
        val new = StructureBlockAdapter.buildBlocks(texts)
        val a = StructureBlockAdapter.normalizeForCompare(StructureBlockAdapter.coreTextOf(old))
        val b = StructureBlockAdapter.normalizeForCompare(StructureBlockAdapter.coreTextOf(new))
        assertEquals("核心文本应等价 (len ${a.length} vs ${b.length})", a, b)
    }

    @Test
    fun `意图词路径核心文本等价`() = assertEquivalent(listOf(
        "这次要谈的是三个事，2027年锂电工具投模、价格支持、还有专业级定位对齐。",
        "去年我们就在临沂供应商那里投的模，汽油园林是我们自家强项。",
        "同模投模这块要一次性谈开，价格支持也要给到，专业级定位必须对齐。"
    ))

    @Test
    fun `时间轴路径核心文本等价`() = assertEquivalent(listOf(
        "我们这个产品两年前就开始了，去年在临沂投的模。",
        "今年要把锂电工具做起来，价格支持这块也要谈。",
        "明年一季度首批出货，专业级定位必须对齐。"
    ))

    @Test
    fun `无时间点降级为要点路径核心文本等价`() = assertEquivalent(listOf(
        "厚度这一块要做到一毫米，间距也要控制好，这是加工细节的重点。",
        "锯齿刀的公差我们必须卡死，不然装配的时候会有问题。",
        "报价这块按30个孔的规格来算，成本要压到毛利能接受的范围。"
    ))

    @Test
    fun `语料不足时两路径都降级为空`() {
        val texts = listOf("短句")  // < 3 句且 < 24 字
        val old = StructureEngine.build(segs(texts))
        val new = StructureBlockAdapter.buildBlocks(texts)
        assertFalse(old.hasContent)
        assertTrue(new.isEmpty())
    }

    @Test
    fun `新路径块类型与顺序正确`() {
        val blocks = StructureBlockAdapter.buildBlocks(listOf(
            "这次要谈三个事，投模、价格支持、定位对齐。",
            "去年在临沂投的模，汽油园林是自家强项。",
            "今年要把锂电工具做起来，价格支持要给到。"
        ))
        assertEquals(
            listOf("META", "TITLE", "STICKY_NOTE", "TIMELINE"),
            blocks.map { it.type.name }
        )
        // 有真实时间点（去年/今年）→ 应出 TimelineBlock 而非 BulletListBlock
        assertTrue(blocks.last() is com.paoge.hearassist.selfcheck.summary.TimelineBlock)
    }
}
