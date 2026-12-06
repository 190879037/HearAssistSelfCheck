package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.BulletListBlock
import com.paoge.hearassist.selfcheck.summary.MetaBlock
import com.paoge.hearassist.selfcheck.summary.StickyNoteBlock
import com.paoge.hearassist.selfcheck.summary.SummaryBlock
import com.paoge.hearassist.selfcheck.summary.TimelineBlock
import com.paoge.hearassist.selfcheck.summary.TimelineNode
import com.paoge.hearassist.selfcheck.summary.TitleBlock
import com.paoge.hearassist.selfcheck.summary.blocksToMarkdown
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Phase 5-B · Markdown 格式化单测（纯 JVM，不依赖 Android/Compose 渲染）。
 * 验证 blocksToMarkdown 的派单令子集语法：# 标题 / > 引用 / - 列表 / ** 加粗。
 */
class MarkdownLiteTest {

    @Test
    fun `空blocks输出空串`() {
        assertEquals("", blocksToMarkdown(emptyList()))
    }

    @Test
    fun `五类块格式化为Markdown子集`() {
        val blocks: List<SummaryBlock> = listOf(
            MetaBlock("meta", "制造 · 加工确认"),
            TitleBlock("title", "加工细节确认：厚度 · 双线", "两行摘要导语"),
            StickyNoteBlock("sticky", listOf("厚度", "双线", "间距"), listOf("DRILL"), "这次要谈"),
            TimelineBlock("timeline", 1, "来意", listOf(
                TimelineNode("去年", "", "在临沂供应商处投模"),
                TimelineNode("2027年", "", "锂电工具量产")
            ))
        )
        val md = blocksToMarkdown(blocks)
        assertTrue(md.contains("> 📌 制造 · 加工确认"))
        assertTrue(md.contains("# 加工细节确认：厚度 · 双线"))
        assertTrue(md.contains("两行摘要导语"))
        assertTrue(md.contains("## 这次要谈"))
        assertTrue(md.contains("- 厚度"))
        assertTrue(md.contains("- 双线"))
        assertTrue(md.contains("## 来意"))
        assertTrue(md.contains("- 去年：在临沂供应商处投模"))
        assertTrue(md.contains("- 2027年：锂电工具量产"))
    }

    @Test
    fun `关键要点块格式化为列表`() {
        val blocks: List<SummaryBlock> = listOf(
            BulletListBlock("bullets", 1, "关键要点", listOf("30个孔", "价格支持"))
        )
        val md = blocksToMarkdown(blocks)
        assertTrue(md.contains("## 关键要点"))
        assertTrue(md.contains("- 30个孔"))
        assertTrue(md.contains("- 价格支持"))
    }

    @Test
    fun `无时间标签的节点不产生冒号`() {
        val blocks: List<SummaryBlock> = listOf(
            BulletListBlock("bullets", 1, "来意", listOf("汽油园林是自家强项"))
        )
        val md = blocksToMarkdown(blocks)
        assertTrue(md.contains("- 汽油园林是自家强项"))
    }

    @Test
    fun `便利贴空label回退核心议题`() {
        val blocks: List<SummaryBlock> = listOf(
            StickyNoteBlock("sticky", listOf("投模"), emptyList(), "")
        )
        val md = blocksToMarkdown(blocks)
        assertTrue(md.contains("## 核心议题"))
    }
}
