package com.paoge.hearassist.selfcheck.summary

import android.content.Context
import org.json.JSONArray

/**
 * 纪要「视觉模板」渲染层。
 *
 * 分工（2026-12-05 泡哥定调：模板不是几百个手写文件，而是「骨架 × 配色 × 密度」的参数组合）：
 *  - 写什么、怎么排：ReportComposer（纯 Kotlin，模拟机外可批量回归）
 *  - 图画得对不对：FigureMatcher（纯 Kotlin，同上）
 *  - 长什么样：base.html（皮）+ styles.json（300 套参数），本类只负责变量替换
 *
 * 加一套新皮肤 = 往 styles.json 加一行参数，容量以 KB 计。
 */
object TemplateRenderer {

    data class StyleDef(
        val id: String,
        val name: String,
        val skel: String,
        val vars: Map<String, String>
    )

    @Volatile
    private var cache: List<StyleDef>? = null

    /** 300 套版式清单（读 assets/templates/styles.json） */
    fun styles(ctx: Context): List<StyleDef> {
        cache?.let { return it }
        val list = runCatching {
            val raw = ctx.assets.open("templates/styles.json")
                .bufferedReader().use { it.readText() }
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                val vars = HashMap<String, String>()
                for (k in o.keys()) {
                    when (k) {
                        "ink" -> vars["INK"] = o.getString(k)
                        "ink2" -> vars["INK2"] = o.getString(k)
                        "accent" -> vars["ACCENT"] = o.getString(k)
                        "accent2" -> vars["ACCENT2"] = o.getString(k)
                        "paper" -> vars["PAPER"] = o.getString(k)
                        "serif" -> vars["SERIF"] = o.getString(k)
                        "sans" -> vars["SANS"] = o.getString(k)
                        "mono" -> vars["MONO"] = o.getString(k)
                        "radius" -> vars["RADIUS"] = o.getString(k)
                        "pad" -> vars["PAD"] = o.getString(k)
                        "lead" -> vars["LEAD"] = o.getString(k)
                        "h1" -> vars["H1"] = o.getString(k)
                    }
                }
                StyleDef(
                    id = o.optString("id"),
                    name = o.optString("name"),
                    skel = o.optString("skel", "A"),
                    vars = vars
                )
            }
        }.getOrElse { emptyList() }
        cache = list
        return list
    }

    /**
     * 切换顺序：骨架优先。
     * 连点前 6 下依次看到 6 种起手气质（刊头/黑头/报章/素文/数据/章号），
     * 再往后每 6 下换一种配色，最后才轮到密度 —— 保证每次点都有肉眼可见的变化。
     */
    fun styleAt(ctx: Context, index: Int): StyleDef? {
        val s = styles(ctx)
        if (s.isEmpty()) return null
        val n = s.size
        val i = ((index % n) + n) % n
        val skel = i % 6
        val col = (i / 6) % 10
        val den = (i / 60) % 5
        val pos = (skel * 50 + col * 5 + den).coerceIn(0, n - 1)
        return s[pos]
    }

    fun render(
        ctx: Context,
        styleIndex: Int,
        sessionTitle: String,
        dateText: String,
        blocks: List<SummaryBlock>,
        /** 原始转写全文：结构句（"就像一架天平…"）常在分块时被改写成表格行，图元必须看原文 */
        rawTexts: List<String> = emptyList()
    ): String {
        val style = styleAt(ctx, styleIndex) ?: return ""
        val tpl = runCatching {
            ctx.assets.open("templates/base.html").bufferedReader().use { it.readText() }
        }.getOrNull() ?: return ""
        if (tpl.isBlank()) return ""
        return renderWith(tpl, style, sessionTitle, dateText, blocks, rawTexts)
    }

    /** 纯函数版本：给定模板文本与参数就能出整页，供离线预演与测试复用 */
    fun renderWith(
        tpl: String,
        style: StyleDef,
        sessionTitle: String,
        dateText: String,
        blocks: List<SummaryBlock>,
        rawTexts: List<String> = emptyList()
    ): String {
        val c = ReportComposer.compose(blocks, sessionTitle, rawTexts)
        var out = tpl
        for ((k, v) in style.vars) out = out.replace("{{" + k + "}}", v)
        out = out.replace("{{SKELCSS}}", skelCss(style.skel))

        return out
            .replace("{{META}}", ReportComposer.esc(c.meta))
            .replace("{{DATE}}", ReportComposer.esc(dateText))
            .replace("{{TITLE}}", ReportComposer.esc(c.title))
            .replace("{{SUMMARY}}", ReportComposer.esc(c.summary))
            .replace("{{PILLS}}", c.pills)
            .replace("{{HERO}}", c.hero)
            .replace("{{TODO}}", c.todo)
            .replace("{{RISK}}", c.risk)
            .replace("{{BODY}}", c.body)
            .replace("{{FOOT}}", style.name)
    }

    /** 6 种骨架的差异化：只改「起手气质」，不动内容结构 */
    private fun skelCss(skel: String): String = when (skel) {
        "B" ->
            "h1.big{background:var(--ink);color:var(--paper);padding:16px var(--pad);margin:10px 0 0}" +
                ".rule{display:none}.kick{padding-top:20px}.sect b{background:var(--accent);color:var(--paper);padding:2px 8px}" +
                ".card{border-left-width:4px}"
        "C" ->
            ".rule{height:6px;background:transparent;border-top:1px solid var(--ink);border-bottom:1px solid var(--ink)}" +
                ".card{border-radius:0;border-left:0;border-bottom:1px solid var(--ink2);background:transparent;padding-left:0}" +
                "h1.big{letter-spacing:-1px}"
        "D" ->
            ".card{border:0;border-left:2px solid var(--accent);border-radius:0;background:transparent;padding:4px 0 4px 14px}" +
                ".sect{border-top:0}.sect i{display:none}.lead{font-size:13px}" +
                "h1.big{line-height:1.28}"
        "E" ->
            ".sect b{background:var(--ink);color:var(--paper);padding:2px 8px;letter-spacing:2px}" +
                ".card{display:flex;gap:10px;align-items:flex-start}.card .no{font-size:15px;font-weight:700;min-width:26px}" +
                ".card>div:not(.no){flex:1}"
        "F" ->
            ".sect b{font-size:22px;line-height:1;letter-spacing:0;color:var(--accent)}" +
                ".sect i{display:none}" +
                "h2.pt{font-size:19px}.card{border-left:0;border-top:1px solid var(--ink2);border-radius:0;padding-top:10px}"
        else -> ""
    }
}
