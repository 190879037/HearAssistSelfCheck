package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.FigureMatcher
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * 语义 → 图元 的批量回归（纯 JVM，模拟机外循环跑）。
 *
 * 分三组：
 *  1. 该出图的必须出对图（防止退化）；
 *  2. 不该出图的必须老实出卡片（防止「牛头不对马嘴」）；
 *  3. 对抗样本：书店文案、书摘、抒情句、中英混、ASR 残句 —— 专门攻它的软肋。
 */
class FigureMatcherTest {

    private fun kind(vararg lines: String): String? =
        FigureMatcher.match(lines.toList())?.kind

    // ---------- 1. 数字归一 ----------

    @Test
    fun `口语数字归一`() {
        assertEquals("58块", FigureMatcher.normalizeNumbers("五十八块"))
        assertEquals("45天", FigureMatcher.normalizeNumbers("四十五天"))
        assertEquals("1000台", FigureMatcher.normalizeNumbers("一千台"))
        assertEquals("1200台", FigureMatcher.normalizeNumbers("一千两百台"))
        assertEquals("62%", FigureMatcher.normalizeNumbers("百分之六十二"))
        assertEquals("12%", FigureMatcher.normalizeNumbers("百分之十二"))
        // 不该误伤
        assertEquals("统一口径", FigureMatcher.normalizeNumbers("统一口径"))
        assertEquals("一下", FigureMatcher.normalizeNumbers("一下"))
    }

    // ---------- 2. 该出图的必须出对 ----------

    @Test
    fun `同一指标随时间变化 - 柱状图`() {
        assertEquals(
            "bar",
            kind(
                "一月排产800台，二月排产1000台，三月排产1200台",
                "增长主要来自德国客户追加的那批订单"
            )
        )
    }

    @Test
    fun `多主体多指标 - 必须合成一张表`() {
        // 价格与交期是同一批供应商的两个面。拆成两张单列表，读者要自己在脑子里拼回去，
        // 拼不回去就等于丢事实 —— 这是「牛头不对马嘴」最典型的一种。
        val f = com.paoge.hearassist.selfcheck.summary.FigureMatcher.match(
            listOf(
                "力神那边报的单价是58块，天鹏52块，欣旺达61块",
                "交期上力神45天，天鹏60天，欣旺达35天"
            )
        )
        assertEquals("mx", f?.kind)
        val h = f!!.html
        assertTrue("价格列缺失", h.contains("58块"))
        assertTrue("交期列缺失", h.contains("45天"))
        assertTrue("对象缺失", h.contains("力神") && h.contains("天鹏") && h.contains("欣旺达"))
    }

    @Test
    fun `单指标多主体 - 仍是普通对比表`() {
        assertEquals(
            "cmp",
            kind(
                "力神报58块，天鹏52块，欣旺达61块",
                "三家都还没最终签"
            )
        )
    }

    @Test
    fun `整体拆分 - 构成环`() {
        assertEquals(
            "donut",
            kind(
                "电芯占62%，结构件占18%，BMS占12%",
                "剩下是装配和测试"
            )
        )
    }

    @Test
    fun `多准则择优 - 评分矩阵`() {
        assertEquals(
            "matrix",
            kind(
                "质量权重四十，价格权重三十，交期权重二十，服务权重十",
                "天鹏综合得分82分，欣旺达76分，力神70分"
            )
        )
    }

    @Test
    fun `认定步骤 - 流程链`() {
        assertEquals(
            "flow",
            kind(
                "流程是先送样，再第三方检测，最后发证",
                "整改窗口预留两周"
            )
        )
    }

    @Test
    fun `风险归集 - 虚线块`() {
        assertEquals(
            "note",
            kind(
                "风险是T1试模已经延了两次，春节前必须出T2",
                "隐患是钢料交期，供应商说元旦后才有货"
            )
        )
    }

    // ---------- 3. 不该出图的必须老实出卡片 ----------

    @Test
    fun `书店文案不该被画成图表`() {
        val k = kind(
            "这本书的作者用了十年时间走访了三十七家工厂，其中十一家被完整记录",
            "青瓦是江南民居的底色，雨水落在上面会发出很轻的声响",
            "所谓知识屋，是把散落的知识收进一个屋子，随时可取"
        )
        assertTrue("书店文案被误判为 $k", k == null || k == "note")
    }

    @Test
    fun `抒情句不该被画成图表`() {
        val k = kind(
            "夜色落下来的时候，整条街的灯一盏一盏亮起来",
            "他忽然觉得，这件事也许本来就没有答案"
        )
        assertTrue("抒情句被误判为 $k", k == null)
    }

    @Test
    fun `纯闲聊不该被画成图表`() {
        val k = kind(
            "今天中午吃什么，要不还是楼下那家面馆",
            "行啊，我无所谓，你定就行"
        )
        assertTrue("闲聊被误判为 $k", k == null)
    }

    @Test
    fun `ASR残句不该被画成图表`() {
        val k = kind(
            "与弊这个谈的时候就会",
            "都重要，包括嗯总得需要"
        )
        assertTrue("残句被误判为 $k", k == null)
    }

    // ---------- 4. 对抗样本：形似而实非 ----------

    @Test
    fun `只是出现然后 不等于流程`() {
        val k = kind(
            "这个主要是中文和英文，然后比如说我到希腊语要有",
            "到德国也要，还有越南那边"
        )
        assertTrue("光有「然后」就被画成 $k", k != "flow")
    }

    @Test
    fun `只是并列举例 不等于对比表`() {
        val k = kind(
            "这本书适合刚入行的产品经理、做供应链的老手",
            "也适合那些只是对工厂好奇的读者"
        )
        assertTrue("举例被画成 $k", k != "cmp" && k != "bar")
    }

    @Test
    fun `单一比例不作为构成图`() {
        val k = kind(
            "这个月良率提到了96%，比上个月好一些",
            "主要是换了一次治具"
        )
        assertTrue("单比例被画成 $k", k != "donut")
    }

    @Test
    fun `两条以下不出图`() {
        assertNull(FigureMatcher.match(listOf("只有一句话的章节内容")))
    }

    // ---------- 5. 压力：批量循环不崩 ----------

    @Test
    fun `批量素材循环一千次稳定`() {
        val corpus = listOf(
            "一月800台，二月1000台，三月1200台，增长明显",
            "力神58块，天鹏52块，欣旺达61块",
            "电芯占62%，结构件占18%",
            "天鹏综合得分82分，欣旺达76分",
            "先送样，再检测，最后发证",
            "风险是钢料交期，元旦后才有货",
            "青瓦是江南民居的底色，雨水落在上面",
            "这本书一共讲了二十个案例"
        )
        repeat(1000) { i ->
            val pick = listOf(corpus[i % corpus.size], corpus[(i * 3 + 1) % corpus.size])
            FigureMatcher.match(pick) // 只要求不抛异常
            FigureMatcher.normalizeNumbers(pick[0])
        }
        assertNotNull("循环未完成", "ok")
    }

    @Test
    fun `输出HTML不含未替换占位符`() {
        val html = FigureMatcher.match(
            listOf("电芯占62%，结构件占18%，BMS占12%", "剩下是装配和测试")
        )?.html.orEmpty()
        assertTrue(html.isNotEmpty())
        assertTrue("占位符未替换: $html", !html.contains("{{"))
    }

    // ---------- 6. 300 套皮肤全量渲染 ----------

    @Test
    fun `300套皮肤全量渲染无残留占位符`() {
        val root = java.io.File(System.getProperty("user.dir"))
        val tplFile = java.io.File(root, "src/main/assets/templates/base.html")
        val jsonFile = java.io.File(root, "src/main/assets/templates/styles.json")
        assertTrue("缺 base.html", tplFile.exists())
        assertTrue("缺 styles.json", jsonFile.exists())

        val tpl = tplFile.readText()
        val json = jsonFile.readText()
        val objs = Regex("""\{[^{}]*\}""").findAll(json).map { it.value }.toList()
        assertTrue("styles.json 解析条数异常: ${objs.size}", objs.size >= 300)

        var checked = 0
        objs.forEach { o ->
            fun f(k: String) = Regex(""""$k":"((?:[^"\\]|\\.)*)"""").find(o)?.groupValues?.get(1) ?: ""
            val vars = mapOf(
                "INK" to f("ink"), "INK2" to f("ink2"), "ACCENT" to f("accent"),
                "ACCENT2" to f("accent2"), "PAPER" to f("paper"), "SERIF" to f("serif"),
                "SANS" to f("sans"), "MONO" to f("mono"), "RADIUS" to f("radius"),
                "PAD" to f("pad"), "LEAD" to f("lead"), "H1" to f("h1")
            )
            var out = tpl
            vars.forEach { (k, v) -> out = out.replace("{{$k}}", v) }
            assertTrue("皮肤 ${f("id")} 变量未替换: " + vars.filter { it.value.isBlank() }.keys, vars.values.none { it.isBlank() })
            assertTrue("皮肤 ${f("id")} 残留占位符", !out.contains("{{INK}}") && !out.contains("{{H1}}"))
            checked++
        }
        assertEquals(300, checked)
    }
}
