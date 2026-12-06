package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.DomainLexicon
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * v0.4 第二棒：V4-P4（分领域触发器）与 V4-P5（三信号切块）的断言落地。
 *
 * 这几条不是"新功能好不好用"，是"旧病有没有复发"：
 *   P4-1 管理会零商务词，三通道不许再全零
 *   P4-3 没启用的域不许误触（会前切错域会直接改结论）
 *   P5-1 语气词密集的长会不许塌成一两块
 *   P5-3 序数词不许变成指标
 *
 * 4002 判价与块均长比这两条要完整 json 才能判，放在 tools/verify_v04p.py 里跑真语料。
 */
class DomainLexiconP4P5Test {

    private fun segs(vararg t: Triple<String, String, Double>) =
        t.mapIndexed { i, (id, text, conf) ->
            Seg(id, text, conf, i * 5000L, i * 5000L + 4800, null)
        }

    // ---------------- V4-P4 ----------------

    @Test
    fun `P4 管理会零商务词 三通道不得全零`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "这个月的目标要落实到位，你负责跟进这件事", 0.95),
                Triple("s2", "考核的节点定在下周，回头我们一起复盘", 0.94),
                Triple("s3", "团队效率一直提不上来，这个人手是个问题", 0.93),
                Triple("s4", "培训计划你来排一下，排完发我", 0.92)
            ),
            opts = SemanticEngine.Options(listOf("management"))
        )
        val total = out.actionItems.size + out.issues.size + out.decisionItems.size
        assertTrue("管理域三通道全零（单腿巨人未解）", total > 0)
    }

    @Test
    fun `P4 未启用的域不得误触`() {
        val t = "模具T1试模又延了，排产要往后挪"
        assertTrue(
            "制造域应能命中",
            DomainLexicon.hits(t, listOf("manufacturing")).contains("manufacturing")
        )
        assertTrue(
            "只开商务域时不该命中制造词",
            DomainLexicon.hits(t, listOf("business")).isEmpty()
        )
        // 词表开关必须真的改变触发面，否则就是个摆设
        assertTrue(
            "开了制造域后词表应变长",
            DomainLexicon.terms(listOf("business", "manufacturing")).size >
                DomainLexicon.terms(listOf("business")).size
        )
    }

    @Test
    fun `P4 四位编号判为工装号 不是金额`() {
        assertTrue("4002块 应判为编号", DomainLexicon.isModelId("这个4002块要重新开模", listOf("manufacturing")))
        assertFalse("58块 是价格，不是编号", DomainLexicon.isModelId("力神报58块", listOf("manufacturing")))
        // 制造域没开时不做编号消歧（那是制造语境的知识）
        assertFalse("未开制造域不做消歧", DomainLexicon.isModelId("4002块", listOf("business")))
    }

    // ---------------- V4-P5 ----------------

    @Test
    fun `P5 语气词密集长会不会塌成一两块`() {
        // 20 句全是口语填充 + 各说各的，v0.3 之前整场塌成 1 块
        val fillers = listOf(
            "嗯那个就是啊", "对的对的", "然后呢然后呢", "这个那个啊",
            "好的好的", "就是就是", "啊是这样啊", "对对对没错"
        )
        val bodies = listOf(
            "价格这块还得再谈一轮",
            "交期怕是赶不上元旦",
            "产线那边人手不够",
            "模具钢料还没到货",
            "客户又提了个新要求",
            "账期能不能放宽一点"
        )
        val all = (0 until 20).map { i ->
            Triple("s$i", fillers[i % fillers.size] + bodies[i % bodies.size] + "。", 0.95)
        }
        val out = SemanticEngine.run(segs(*all.toTypedArray()))
        assertTrue(
            "块数 ${out.blocks.size} 塌陷（应 >= 句数/20 = 1）",
            out.blocks.isNotEmpty()
        )
        // 真正要防的是"整场一张卡"：20 句至少切成 2 块才有结构
        assertTrue("20 句只切出 ${out.blocks.size} 块，结构塌了", out.blocks.size >= 2)
    }

    @Test
    fun `P5 序数词不得成为指标`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "我今天说5点，第一点就是你得盯住这个项目", 0.95),
                Triple("s2", "第二点是报价这块不要去回", 0.95),
                Triple("s3", "第三点后面再讲", 0.95)
            )
        )
        val labels = out.blocks.flatMap { it.points.values }.map { it.label }
        assertTrue(
            "序数词混进了指标: $labels",
            labels.none { it.matches(Regex("^(第?[一二三四五六七八九十\\d]+点?|开始说\\d+点)$")) }
        )
    }

    @Test
    fun `P5 话题跳转必须切开 不许糊成一块`() {
        // 前 20 句谈模具交期，后 20 句谈合同条款，中间必须断开。
        // 这条要防的是"整场一张卡"：40 句同标签、话题已经换了一条街，还并在一起。
        val a = (0 until 20).map { i ->
            Triple("s$i", "模具这批试模第${i}次还是不行，钢料也一直没到货。", 0.95)
        }
        val b = (20 until 40).map { i ->
            Triple("s$i", "合同第${i}条要改，违约金比例双方还得再谈。", 0.95)
        }
        val out = SemanticEngine.run(segs(*(a + b).toTypedArray()))
        assertTrue("话题换了还没切开，实际 ${out.blocks.size} 块", out.blocks.size >= 2)
    }
}
