package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticBridge
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticIndex
import com.paoge.hearassist.selfcheck.semantic.SemanticLine
import com.paoge.hearassist.selfcheck.semantic.SemanticsExport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.4 第三棒：lines 入卡 + V4-P3 导出结构。
 *
 * 守三件事：
 *  ① 语义线归属只按 segRange 闭区间算，界面与导出必须同源（否则卡上三条、导出两条）
 *  ② 导出件三件套齐全，且 "待办" 的 complete 标注不许把缺期限的说成齐的
 *  ③ 没有时间轴就是 --:--，任何地方都不许冒 00:00
 */
class SemanticLinesUiTest {

    private fun out(
        actions: List<SemanticLine.Action> = emptyList(),
        issues: List<SemanticLine.Issue> = emptyList(),
        decisions: List<SemanticLine.Decision> = emptyList()
    ) = SemanticEngine.Out(
        schemaVersion = "0.2",
        boundaryPolicy = "seg_aligned",
        blocks = emptyList(),
        unclearPool = emptyList(),
        protectedTerms = emptyList(),
        termViolations = emptyList(),
        overlapSegs = emptyList(),
        actionItems = actions,
        issues = issues,
        decisionItems = decisions
    )

    private fun seg(id: String, text: String, start: Long = 0) =
        SemanticEngine.Seg(id = id, text = text, conf = 0.9, startMs = start, endMs = start + 2000)

    @Test
    fun `语义线按块区间归属_越界不串卡`() {
        val o = out(
            actions = listOf(SemanticLine.Action("唐剑", "把这周的日志整理完", "本周", "s_0003")),
            issues = listOf(SemanticLine.Issue("模具那边交期延了", "s_0007")),
            decisions = listOf(SemanticLine.Decision("就按这个方案定下来", "s_0009"))
        )
        val first = SemanticIndex.linesIn(o, listOf("s_0001", "s_0005"))
        assertEquals(1, first.size)
        assertTrue(first[0] is SemanticIndex.SemLine.Act)

        val second = SemanticIndex.linesIn(o, listOf("s_0006", "s_0010"))
        assertEquals(2, second.size)
        assertTrue(second[0] is SemanticIndex.SemLine.Iss)
        assertTrue(second[1] is SemanticIndex.SemLine.Dec)

        // 空区间不得返回全量——宁可空，不可错归属
        assertTrue(SemanticIndex.linesIn(o, emptyList()).isEmpty())
    }

    @Test
    fun `界面与导出层归属同源_条数不得漂移`() {
        val range = listOf("s_0001", "s_0005")
        val o = SemanticEngine.Out(
            schemaVersion = "0.2",
            boundaryPolicy = "seg_aligned",
            // payload 只对真实存在的块算 lines，桩里必须有一块覆盖该区间，
            // 否则比较的是"空集合 vs 空集合"，绿得毫无意义
            blocks = listOf(
                SemanticEngine.Block(
                    id = "b_001", title = "", segRange = range, tags = listOf("action"),
                    figure = "fallback_card", validPoints = 0, droppedPoints = 0
                )
            ),
            unclearPool = emptyList(),
            protectedTerms = emptyList(),
            termViolations = emptyList(),
            overlapSegs = emptyList(),
            actionItems = listOf(
                SemanticLine.Action("小曹", "把样件发给客户", "明天", "s_0002"),
                SemanticLine.Action("", "核对一下报价单", "", "s_0004")
            ),
            issues = listOf(SemanticLine.Issue("产线跟不上节拍", "s_0003")),
            decisionItems = listOf(SemanticLine.Decision("以后都按这个单价走", "s_0008"))
        )
        val segs = (1..10).map { seg("s_%04d".format(it), "句子$it", it * 1000L) }

        val ui = SemanticIndex.linesIn(o, range)
        val json = com.paoge.hearassist.selfcheck.semantic.FrontendPayload
            .build("t", o, segs, true)
        assertEquals("区间内应有 2 待办 + 1 问题", 3, ui.size)
        // 顶层还有 action_items/decisions 也带 kind，数 kind 会串味；
        // 这里直接验"这三条线确实进了卡片的 lines 段"
        assertTrue(json.contains("\"lines\":["))
        assertTrue(json.contains("把样件发给客户"))
        assertTrue(json.contains("核对一下报价单"))
        assertTrue(json.contains("产线跟不上节拍"))
    }

    @Test
    fun `导出三件套_transcript全量_待办标注complete`() {
        val segs = listOf(
            seg("s_0001", "这次主要看一下模具进度", 0),
            seg("s_0002", "小曹你把样件发给客户明天", 12000),
            seg("s_0003", "台账要整理完", 24000)
        )
        val o = out(
            actions = listOf(
                SemanticLine.Action("小曹", "把样件发给客户", "明天", "s_0002"),
                SemanticLine.Action("", "台账要整理完", "", "s_0003")
            ),
            decisions = listOf(SemanticLine.Decision("就按这个价走", "s_0001"))
        )
        val doc = SemanticBridge.BriefingDoc(
            sessionId = "sess_p3", headline = "", summary = "", topicLabel = "",
            topics = emptyList(), partTitle = "", structureReady = true,
            semantic = o, segs = segs
        )
        val bundle = SemanticsExport.build(doc)

        assertEquals(3, bundle.transcript.size)
        assertEquals(2, bundle.actionItems.size)
        assertEquals(1, bundle.decisions.size)
        assertTrue("有责任人+期限才算齐", bundle.actionItems[0].complete)
        assertFalse("缺期限的不得标 complete", bundle.actionItems[1].complete)
        assertEquals(12000L, bundle.actionItems[0].tsStartMs)

        val md = bundle.toMarkdown()
        assertTrue(md.contains("## 一、待办（2 条）"))
        assertTrue(md.contains("## 二、决议（1 条）"))
        assertTrue(md.contains("## 三、原文（3 句）"))
        assertTrue(md.contains("缺责任人/期限，待确认"))
        assertTrue(md.contains("`[00:12]`"))   // 12000ms

        val js = bundle.toJson()
        assertTrue(js.contains("\"schema\":\"export/0.4-P3\""))
        assertTrue(js.contains("\"session_id\":\"sess_p3\""))
        assertTrue(js.contains("\"complete\":true"))
        assertTrue(js.contains("\"complete\":false"))
        // 引号转义守住，避免导出件把 JSON 撑坏
        assertFalse(js.contains(",\",\""))
    }

    @Test
    fun `否定式不得被判成决议`() {
        // 真机卡上出现过「决定：这个不定下来」，语义正好反了
        val neg = seg("s_0001", "这个不定下来，先放着")
        assertTrue("不+定下来 不该出决议", SemanticLine.decisions(neg).isEmpty())

        val neg2 = seg("s_0002", "价格还没定下来")
        assertTrue("没+定下来 不该出决议", SemanticLine.decisions(neg2).isEmpty())

        // 肯定式必须还认，不能为了去掉误报把真的也砍了
        val pos = seg("s_0003", "那就这么定了，按这个走")
        assertTrue("就这么定了 应出决议", SemanticLine.decisions(pos).isNotEmpty())

        val pos2 = seg("s_0004", "单价就定在五十八块")
        assertTrue("定在 应出决议", SemanticLine.decisions(pos2).isNotEmpty())
    }

    @Test
    fun `无时间轴一律标注未知_不许冒零分零秒`() {
        assertEquals("--:--", SemanticsExport.stamp(-1))
        assertEquals("00:00", SemanticsExport.stamp(0))
        assertEquals("01:05", SemanticsExport.stamp(65_000))

        // 导出件里 -1 的 seg 必须是 --:--，不能出现 "00:00 句子"
        val s = seg("s_0001", "没有时间轴的句子", -1)
        val doc = SemanticBridge.BriefingDoc(
            sessionId = "x", headline = "", summary = "", topicLabel = "",
            topics = emptyList(), partTitle = "", structureReady = true,
            semantic = out(), segs = listOf(s)
        )
        val md = SemanticsExport.build(doc).toMarkdown()
        assertTrue(md.contains("`[--:--]` 没有时间轴的句子"))
        assertFalse(md.contains("`[00:00]` 没有时间轴的句子"))
    }
}
