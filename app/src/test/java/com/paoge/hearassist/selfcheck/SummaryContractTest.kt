package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.*
import org.junit.Assert.*
import org.junit.Test

/**
 * 段 1 契约层单测：5 类 Block 可构造、type 正确、字段不可变、默认灰度开关为 true。
 * 纯 JVM，不依赖 Android / Compose。
 */
class SummaryContractTest {

    @Test
    fun `BlockType 预留全部 11 项`() {
        assertEquals(11, BlockType.entries.size)
        val all = listOf(
            BlockType.META, BlockType.TITLE, BlockType.STICKY_NOTE, BlockType.KEY_VALUE,
            BlockType.TIMELINE, BlockType.BULLET_LIST, BlockType.COMPARE_BAR,
            BlockType.PROCESS_FLOW, BlockType.DECISION, BlockType.ICON_ROW, BlockType.PART_HEADER
        )
        assertTrue(all.all { it in BlockType.entries })
    }

    @Test
    fun `五类实体各自返回正确 type 且携带 id`() {
        val blocks: List<SummaryBlock> = listOf(
            MetaBlock("meta", "制造 · 加工确认"),
            TitleBlock("title", "加工细节确认", "这是一段摘要"),
            StickyNoteBlock("sticky", listOf("厚度", "双线"), listOf("RULER", "GEAR")),
            TimelineBlock("timeline", 1, "来意", listOf(TimelineNode("去年", "", "在临沂投模"))),
            BulletListBlock("bullets", 1, "来意", listOf("价格支持", "定位对齐"))
        )
        assertEquals(
            listOf(BlockType.META, BlockType.TITLE, BlockType.STICKY_NOTE, BlockType.TIMELINE, BlockType.BULLET_LIST),
            blocks.map { it.type }
        )
        assertEquals(listOf("meta", "title", "sticky", "timeline", "bullets"), blocks.map { it.id })
    }

    @Test
    fun `TimelineNode 三字段按 S1 裁决映射`() {
        val n = TimelineNode(time = "去年", label = "", content = "在临沂供应商处投模")
        assertEquals("去年", n.time)
        assertEquals("", n.label)   // 空串，绝不截字编造
        assertEquals("在临沂供应商处投模", n.content)
    }

    @Test
    fun `SummaryUiState 默认灰度开启且 blocks 为空`() {
        val s = SummaryUiState()
        assertTrue(s.useBlockPipeline)
        assertTrue(s.blocks.isEmpty())
    }

    @Test
    fun `契约字段全部不可变 - data class copy 产生新实例`() {
        val a = MetaBlock("meta", "A")
        val b = a.copy(categoryTag = "B")
        assertNotSame(a, b)
        assertEquals("A", a.categoryTag)   // 原实例未被修改
        assertEquals("B", b.categoryTag)
    }
}
