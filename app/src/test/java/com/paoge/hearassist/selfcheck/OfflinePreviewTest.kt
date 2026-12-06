package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.TemplateRenderer
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

/**
 * 离线预演：一段文字 → 一份完整纪要 HTML（不启动模拟器，批量循环）。
 *
 * 用途有两个：
 *  1. 用「非会议文本」（书店文案、知识屋介绍、行业杂谈）压一压整理能力，看它会不会硬造结构；
 *  2. 同一份内容换多套皮肤，肉眼对比皮与骨是否匹配。
 */
class OfflinePreviewTest {

    private val outDir = File("build/preview")

    private data class Case(val name: String, val lines: List<String>)

    private val cases = listOf(
        Case(
            "书摘·江南青瓦",
            listOf(
                "青瓦是江南民居的底色，雨水落在上面会发出很轻的声响，像有人在屋顶上走",
                "这种瓦片要经过踩泥、制坯、阴干、入窑四道工序，前后大约四十天",
                "老师傅说，瓦的好坏一半看泥，一半看火候",
                "现在还在做这门手艺的，一个镇子不超过七户人家",
                "这本书的作者在这里住了两年，记录了其中三户的完整一年"
            )
        ),
        Case(
            "书摘·知识屋",
            listOf(
                "所谓知识屋，是把散落的知识收进一个屋子，随时可取",
                "他给这个屋子定了三条规矩：只放用得上的、只放能验证的、只放愿意重读的",
                "书架按问题排，不按学科排",
                "这本书本身就是一间知识屋，一共收了二十七个问题"
            )
        ),
        Case(
            "卖书文案·工厂纪实",
            listOf(
                "这本书的作者用了十年时间，走访了三十七家工厂",
                "其中十一家被完整记录，最长的一家跟了九个月",
                "你会看到模具怎么开、订单怎么谈、工人怎么排班",
                "适合刚入行的产品经理、做供应链的老手，以及只是对工厂好奇的读者"
            )
        ),
        Case(
            "行业杂谈·锂电切换",
            listOf(
                "现在整个电动工具行业都在从镍氢往锂电切",
                "无刷电机的渗透率这两年提升得很快，尤其是在专业级市场",
                "国内厂商在产品定义上越来越敢往高端走，不只是拼价格了",
                "渠道方面，线上占比在上升，但线下经销商还是主力"
            )
        ),
        Case(
            "真会议·采购比价",
            listOf(
                "今天主要把三家电池包厂的报价过一遍",
                "力神那边报的单价是五十八块，天鹏五十二块，欣旺达六十一块",
                "交期上力神四十五天，天鹏六十天，欣旺达三十五天",
                "天鹏便宜但是交期最慢，欣旺达贵但是最快，力神居中",
                "我们的判断是优先压天鹏的价，欣旺达做备选"
            )
        ),
        Case(
            "真会议·模具卡点",
            listOf(
                "模具这边有几个卡点要提一下",
                "风险是T1试模已经延了两次，春节前必须出T2",
                "隐患是钢料交期，供应商说元旦后才有货",
                "待确认的是模具费谁承担一半，客户还没松口"
            )
        )
    )

    /** 从 styles.json 里抽前 N 套参数（不依赖 org.json，避免 Android stub） */
    private fun styleVars(json: String, take: Int): List<Map<String, String>> =
        Regex("""\{[^{}]*\}""").findAll(json).take(take).map { m ->
            val o = m.value
            fun f(k: String) = Regex(""""$k":"((?:[^"\\]|\\.)*)"""").find(o)?.groupValues?.get(1) ?: ""
            mapOf(
                "id" to f("id"), "name" to f("name"), "skel" to f("skel"),
                "INK" to f("ink"), "INK2" to f("ink2"), "ACCENT" to f("accent"),
                "ACCENT2" to f("accent2"), "PAPER" to f("paper"), "SERIF" to f("serif"),
                "SANS" to f("sans"), "MONO" to f("mono"), "RADIUS" to f("radius"),
                "PAD" to f("pad"), "LEAD" to f("lead"), "H1" to f("h1")
            )
        }.toList()

    @Test
    fun `一段文字生成一份完整纪要`() {
        val root = File(System.getProperty("user.dir"))
        val tpl = File(root, "src/main/assets/templates/base.html").readText()
        val json = File(root, "src/main/assets/templates/styles.json").readText()
        val styles = styleVars(json, 6)
        assertTrue("styles 解析失败", styles.size == 6)

        outDir.mkdirs()
        val index = StringBuilder()
        index.append("<meta charset=utf-8><body style='font:14px/1.8 -apple-system,sans-serif;padding:24px'>")
        index.append("<h2>离线预演索引</h2><ol>")

        cases.forEachIndexed { ci, case ->
            val blocks = com.paoge.hearassist.selfcheck.StructureEngine
                .buildBlocks(case.lines, case.name, "")
            // 全空说明规则引擎认不出结构 —— 记下来，这是整理能力的真实水位
            val blockDesc = if (blocks.isEmpty()) "无结构（降级）"
            else blocks.joinToString(" / ") { it::class.simpleName ?: "?" }

            styles.forEachIndexed { si, v ->
                val def = TemplateRenderer.StyleDef(
                    id = v["id"].orEmpty(),
                    name = v["name"].orEmpty(),
                    skel = v["skel"]?.ifBlank { "A" } ?: "A",
                    vars = v.filterKeys { it.length <= 7 && it == it.uppercase() }
                )
                val html = TemplateRenderer.renderWith(
                    tpl, def, case.name, "2026年12月05日", blocks
                )
                assertTrue("残留占位符: ${case.name}/${def.id}", !html.contains("{{INK}}") && !html.contains("{{BODY}}"))
                val f = File(outDir, "case${ci + 1}_style${si + 1}_${def.id}.html")
                f.writeText(html)
            }

            index.append("<li><b>${case.name}</b> — ${blocks.size} 块：$blockDesc")
            index.append("<br><span style='color:#888'>")
            index.append(styles.mapIndexed { si, v ->
                "<a href='case${ci + 1}_style${si + 1}_${v["id"]}.html'>皮肤${si + 1}</a>"
            }.joinToString(" · "))
            index.append("</span></li>")
        }
        index.append("</ol></body>")
        File(outDir, "index.html").writeText(index.toString())

        println("[OFFLINE] cases=${cases.size} styles=${styles.size} html=${cases.size * styles.size} dir=${outDir.absolutePath}")
    }
}

