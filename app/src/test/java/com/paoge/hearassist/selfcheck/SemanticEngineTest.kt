package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine.Seg
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * SemanticEngine v0.1 回归（蓝军四项硬指标 + 红军三条踩坑预警）。
 * 全部纯 JVM，可直接在 PC 沙盒批量跑。
 */
class SemanticEngineTest {

    private fun segs(vararg t: Triple<String, String, Double>) =
        t.mapIndexed { i, (id, text, conf) -> Seg(id, text, conf, i * 5000L, i * 5000L + 4800) }

    // ---- 红线 1：术语字符级精确匹配 ----

    @Test
    fun `CE带空格不算命中 记违约 但原文不改`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "CE 认证那边还没下来，可能要延两周", 0.92),
                Triple("s2", "CE认证的材料我们已经交了", 0.90)
            )
        )
        assertEquals(1, out.termViolations.size)
        assertEquals("CE认证", out.termViolations[0].expected)
        assertEquals("CE 认证", out.termViolations[0].found)
        assertTrue("正常写法应进白名单", out.protectedTerms.contains("CE认证"))
    }

    @Test
    fun `术语与品牌名全部原样锁进白名单`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块，天鹏52块，欣旺达61块，BOM还没核", 0.95)
            )
        )
        listOf("力神", "天鹏", "欣旺达", "BOM").forEach {
            assertTrue("$it 应被保护", out.protectedTerms.contains(it))
        }
    }

    // ---- 红线 2：低置信隔离 + 单点熔断 ----

    @Test
    fun `低置信片段整段进 unclear_pool 不参与图元`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块，天鹏52块", 0.95),
                Triple("s2", "天鹏那边好像说是五十二还是五十三", 0.55), // < 0.60
                Triple("s3", "欣旺达61块", 0.93)
            )
        )
        assertTrue("s2 应被隔离", out.unclearPool.contains("s2"))
        out.blocks.forEach { b ->
            assertTrue("低置信段不得出现在任何 block 的 seg_range", !b.segRange.contains("s2"))
        }
    }

    @Test
    fun `抽走低置信后只剩一个点 必须硬熔断 fallback_card`() {
        // 两句报价，其中一句整段低置信 → 有效点不足 2 → 不许画图
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块", 0.95),
                Triple("s2", "天鹏报52块", 0.41)
            )
        )
        val q = out.blocks.firstOrNull { it.tags.contains("quote") }
        assertTrue("应有报价块", q != null)
        assertEquals(SemanticEngine.Fig.FALLBACK, q!!.figure)
        assertTrue("有效点应不足 2: ${q.validPoints}", q.validPoints < 2)
    }

    @Test
    fun `两个有效点齐了 才允许出对比表`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块，天鹏52块", 0.95)
            )
        )
        assertEquals(out.toJson(), SemanticEngine.Fig.CMP, out.blocks[0].figure)
    }

    // ---- 红线 3：只出 seg 区间 ----

    @Test
    fun `切章只出 seg_id 闭区间 不携带改写文本`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块", 0.95),
                Triple("s2", "天鹏52块", 0.95),
                Triple("s3", "模具T1试模又延了", 0.94),
                Triple("s4", "春节前必须出T2", 0.93)
            )
        )
        assertEquals("seg_aligned", out.boundaryPolicy)
        out.blocks.forEach { b ->
            assertEquals(2, b.segRange.size)
            assertTrue("区间端点必须是原 seg id", b.segRange.all { it.startsWith("s") })
        }
    }

    @Test
    fun `语义切章 报价与卡点不混在一块`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块", 0.95),
                Triple("s2", "天鹏52块", 0.95),
                Triple("s3", "模具T1试模又延了", 0.94),
                Triple("s4", "钢料元旦后才到", 0.93)
            )
        )
        assertTrue("至少切出两块: ${out.blocks.size}", out.blocks.size >= 2)
        val first = out.blocks[0]
        val second = out.blocks[1]
        assertTrue(first.tags.contains("quote"))
        assertTrue(second.tags.contains("lead"))
    }

    // ---- 仲裁优先级（蓝军冻结口径） ----

    @Test
    fun `时间刻度优先于对比表`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "一月排产800台，二月排产1000台，三月1200台", 0.95)
            )
        )
        assertEquals(out.toJson(), SemanticEngine.Fig.BAR, out.blocks[0].figure)
    }

    @Test
    fun `构成占比在无时间刻度时出环形图`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "电芯占62%，结构件占18%，BMS占12%", 0.95)
            )
        )
        assertEquals(SemanticEngine.Fig.RING, out.blocks[0].figure)
    }

    @Test
    fun `评分出矩阵`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "天鹏综合评分82分，欣旺达76分，力神70分", 0.95)
            )
        )
        assertEquals(SemanticEngine.Fig.MATRIX, out.blocks[0].figure)
    }

    @Test
    fun `仲裁值永远落在五个枚举内`() {
        val out = SemanticEngine.run(
            segs(
                Triple("s1", "力神报58块，天鹏52块", 0.95),
                Triple("s2", "一月800台二月1000台", 0.95),
                Triple("s3", "电芯62%结构件18%", 0.95),
                Triple("s4", "评分82分76分", 0.95),
                Triple("s5", "嗯", 0.95)
            )
        )
        val legal = setOf(
            SemanticEngine.Fig.BAR, SemanticEngine.Fig.CMP,
            SemanticEngine.Fig.RING, SemanticEngine.Fig.MATRIX,
            SemanticEngine.Fig.FALLBACK
        )
        out.blocks.forEach { assertTrue("非法枚举: ${it.figure}", legal.contains(it.figure)) }
    }

    // ---- 口语数字归一 ----

    @Test
    fun `口语数字归一 且不动原文`() {
        assertEquals("58块", SemanticEngine.normalizeNumbers("五十八块"))
        assertEquals("45天", SemanticEngine.normalizeNumbers("四十五天"))
        assertEquals("35%", SemanticEngine.normalizeNumbers("百分之三十五"))
        assertEquals("1200台", SemanticEngine.normalizeNumbers("一千两百台"))
        // 不误伤：统一口径 里没有数字单位
        assertEquals("统一口径", SemanticEngine.normalizeNumbers("统一口径"))
    }

    // ---- 确定性 ----

    @Test
    fun `连跑十轮输出完全一致`() {
        val src = segs(
            Triple("s1", "力神报58块，天鹏52块，欣旺达61块", 0.95),
            Triple("s2", "交期力神45天，天鹏60天", 0.94),
            Triple("s3", "模具T1试模延了两次", 0.93),
            Triple("s4", "钢料元旦后才到", 0.92)
        )
        val first = SemanticEngine.run(src).toJson()
        repeat(9) { assertEquals("第 ${it + 2} 轮不一致", first, SemanticEngine.run(src).toJson()) }
    }

    @Test
    fun `JSON 结构完整 无未转义残留`() {
        val out = SemanticEngine.run(segs(Triple("s1", "力神报58块，天鹏52块", 0.95)))
        val j = out.toJson()
        assertTrue(j.startsWith("{\"schema_version\":\"0.2\""))
        assertTrue(j.contains("\"boundary_policy\":\"seg_aligned\""))
        assertEquals(j.count { it == '{' }, j.count { it == '}' })
        assertEquals(j.count { it == '[' }, j.count { it == ']' })
    }

    /** v0.2 V2-B 出池：确认过的悬案必须离开活跃 pending，并落进 facts，不许双处展示 */
    @Test
    fun `pending 确认后出池并落入 facts`() {
        val s = segs(Triple("s_501", "MOQ 还在跟欣旺达谈，没定。", 0.9))
        val first = SemanticEngine.run(s)
        assertEquals("首轮应进 pending", 1, first.pending.size)
        assertEquals("MOQ", first.pending[0].term)

        val prior = SemanticEngine.PriorState(
            resolvedPending = listOf(
                SemanticEngine.PendingItem("pd_001", "MOQ", "resolved", "user_confirmed", listOf("s_501"))
            )
        )
        val second = SemanticEngine.run(s, prior)
        assertTrue("确认后不得留在活跃 pending 池", second.pending.isEmpty())
        assertTrue("确认后须报告出池 seg", second.resolved.contains("s_501"))
        assertTrue("确认后须落进 facts", second.facts.any { it.second.contains("s_501") })
    }

    /** 仲裁抖动：同一输入跑 10 轮，图元签名必须完全一致，否则就是假绿 */
    @Test
    fun `同一输入10轮图元稳定`() {
        val s = segs(
            Triple("s_001", "力神那边报五十八块", 0.95),
            Triple("s_002", "天鹏报五十二块", 0.94)
        )
        val sigs = (1..10).map { i ->
            SemanticEngine.run(s).blocks.joinToString(",") { b -> b.id + ":" + b.figure } + "#" + i.let { i }
        }.map { it.substringBefore("#") }.toSet()
        assertEquals("10 轮图元签名必须唯一，抖动=$sigs", 1, sigs.size)
    }
}


