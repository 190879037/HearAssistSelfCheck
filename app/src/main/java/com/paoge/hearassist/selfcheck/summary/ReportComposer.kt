package com.paoge.hearassist.selfcheck.summary

/**
 * 纪要正文组织器（纯 Kotlin，零 Android 依赖）。
 *
 * 职责：把结构化 blocks 组织成一份可读的正文 —— 分章、选图元、去重复、抽结论、收待办、归风险。
 * 与「长什么样」完全无关：皮由 base.html + styles.json 负责，这里只管「写什么、怎么排」。
 *
 * 拆出来的直接好处：一段文字进去，模拟机外面就能生成一份完整纪要，批量看效果。
 */
object ReportComposer {

    data class Composed(
        val meta: String,
        val title: String,
        val summary: String,
        val pills: String,
        val hero: String,
        val todo: String,
        val risk: String,
        val body: String
    )

    /**
     * 体裁：先认清「这是什么」，再决定「怎么排」。
     *
     * 这一段是「牛头不对马嘴」的总闸门 —— 把一段书摘套上「全文实录 / Part 1」的会议皮，
     * 比画错一个柱状图更伤读者。规则层不做理解，只做守门：
     * 拿不准就退到 GENERIC（内容摘要），绝不假装这是会议。
     */
    enum class DocType(val label: String, val chapter: String, val lead: String) {
        MEETING("会议纪要", "Part %d", ""),
        LECTURE("课程要点", "第 %d 讲", ""),
        INTERVIEW("访谈实录", "章 %d", ""),
        EXCERPT("读书笔记", "", ""),
        GENERIC("内容摘要", "", "")
    }

    private val MEET_CUES = Regex("我们|咱们|报价|单价|交期|订单|客户|供应商|排产|会议|同事|会上|定下|拍板|下周|本周|这边|那边")
    private val BOOK_CUES = Regex("这本书|作者|书中|读者|所谓|指的是|所谓|章节|散文|他说|老师傅|手艺|故事")
    private val LECTURE_CUES = Regex("定义|概念|原理|首先|其次|举个例子|大家|同学|这一讲|我们来看|也就是说")
    private val TALK_CUES = Regex("主持人|嘉宾|问：|答：|您|访谈|对话")

    fun detectType(lines: List<String>, title: String): DocType {
        val text = (listOf(title) + lines).joinToString(" ")
        if (text.isBlank()) return DocType.GENERIC
        val m = MEET_CUES.findAll(text).count()
        val b = BOOK_CUES.findAll(text).count()
        val l = LECTURE_CUES.findAll(text).count()
        val t = TALK_CUES.findAll(text).count()
        // 会议腔最重、且确实有业务实体，才认会议；书摘类 cue 多则一律不当会议
        val best = listOf(
            DocType.INTERVIEW to t * 2,
            DocType.EXCERPT to b * 2,
            DocType.LECTURE to l,
            DocType.MEETING to m
        ).maxByOrNull { it.second }!!
        // 分数过低一律降级，不硬套
        return if (best.second < 2) DocType.GENERIC else best.first
    }

    fun compose(
        blocks: List<SummaryBlock>,
        sessionTitle: String,
        /** 原始转写全文（可选）。给了就以它为准做隐喻检测——结构句比摘要更完整 */
        rawTexts: List<String> = emptyList()
    ): Composed {
        val rawMeta = blocks.filterIsInstance<MetaBlock>().firstOrNull()?.categoryTag.orEmpty()
        val titleB = blocks.filterIsInstance<TitleBlock>().firstOrNull()
        val title = titleB?.title?.takeIf { it.isNotBlank() }
            ?: sessionTitle.ifBlank { "会议纪要" }
        val summary = titleB?.summary.orEmpty()

        val sticky = blocks.filterIsInstance<StickyNoteBlock>().firstOrNull()
        val pillsHtml = if (sticky == null || sticky.topics.isEmpty()) "" else
            "<div class=\"pills\">" +
                sticky.topics.joinToString("") { "<span class=\"pill\">${esc(it)}</span>" } +
                "</div>"

        // 全部原始句子先收集出来：既用于体裁判定，也用于末尾蒸馏结论/待办/风险
        val allLines = buildList {
            blocks.forEach { b ->
                when (b) {
                    is TimelineBlock -> b.nodes.forEach { add(it.content.ifBlank { it.label }) }
                    is BulletListBlock -> addAll(b.items)
                    else -> Unit
                }
            }
        }.map { norm(it) }.filter { it.length >= 4 }

        val docType = detectType(allLines, title)
        val meta = if (docType == DocType.MEETING) {
            rawMeta.ifBlank { "清听 · 会议纪要" }
        } else {
            "清听 · " + docType.label
        }

        val body = StringBuilder()
        val seen = HashSet<String>()
        fun fresh(s: String): Boolean = seen.add(s.take(24))

        var partIdx = 0
        var cardIdx = 0

        // 跨节合并：同一批主体、不同量纲的两节，必须先并成一份内容再选图元。
        // 不合并的后果就是"价格一张表、交期另一张表"，读者拼不回来 —— 这就是牛头不对马嘴。
        val seq = ArrayList<SummaryBlock>()
        var mi = 0
        while (mi < blocks.size) {
            val a = blocks[mi]
            val nxt = blocks.getOrNull(mi + 1)
            if (a is BulletListBlock && nxt is BulletListBlock) {
                val jo = a.items + nxt.items
                if (FigureMatcher.match(jo)?.kind == "mx") {
                    seq.add(BulletListBlock(a.id, a.partIndex, a.partTitle.ifBlank { nxt.partTitle }, jo))
                    mi += 2
                    continue
                }
            }
            seq.add(a)
            mi++
        }

        // ⓪ 全场隐喻优先：说话人一旦给出结构（杠铃/哑铃/天平/链条），图元置顶，
        // 文字挂到节点上；不能因为结构句落在摘要段、被分块切断就漏画。
        val wholeSrc = (listOf(summary) + rawTexts.ifEmpty { allLines }).joinToString("｜")
        val wholeFig = FigureMatcher.matchMetaphor(wholeSrc)
        // 日志走 runCatching：JVM 单测里 android.util.Log 未 mock，裸调会炸掉离线预演用例
        runCatching { android.util.Log.d("HearAssist.SUM", "metaphor=${wholeFig?.kind} srcLen=${wholeSrc.length} raw=${rawTexts.size}") }
        if (wholeFig != null) {
            // 图元自身是 width:100% 的 flex/SVG 块，必须跟正文一样左右内缩，否则环图会顶到屏幕边
            body.append("<div style=\"padding:0 14px\">").append(wholeFig.html).append("</div>")
            allLines.filter {
                Regex("(哑铃|杠铃|一左一右|两端|两头|两边|钳制|制衡|互为支撑|互相支撑)").containsMatchIn(it)
            }.forEach { fresh(it) }
        }

        for (b in seq) {
            when (b) {
                is TimelineBlock -> {
                    val pt = b.partTitle.ifBlank { "" }
                    // 时间轴语义：节点有先后，必须串成一条线，不能摊成并列卡片
                    val nodes = b.nodes.filter { (it.content.ifBlank { it.label }).isNotBlank() }
                    val inner = StringBuilder()
                    if (nodes.size >= 2) {
                        inner.append("<div class=\"tl\">")
                        nodes.forEach { n ->
                            val head = n.time.takeIf { it.isNotBlank() && it != "—" && it != "-" }
                            val line = norm(n.content.ifBlank { n.label })
                            if (!fresh(line)) return@forEach
                            inner.append("<div>")
                            if (head != null) inner.append("<b>${esc(head)}</b>")
                            inner.append(esc(line))
                            inner.append("</div>")
                        }
                        inner.append("</div>")
                    } else {
                        var ci = 0
                        nodes.forEach { n ->
                            val head = n.time.takeIf { it.isNotBlank() && it != "—" && it != "-" }
                            val line = norm(n.content.ifBlank { n.label })
                            if (!fresh(line)) return@forEach
                            ci++
                            inner.append("<div class=\"card\"><div class=\"no\">No.${two(ci)}</div>")
                            if (head != null) inner.append("<h3>${esc(head)}</h3>")
                            inner.append("<p>${esc(line)}</p></div>")
                        }
                    }
                    if (inner.isNotEmpty()) {
                        partIdx++
                        if (docType.chapter.isNotBlank())
                            body.append("<div class=\"sect\"><b>" + docType.chapter.format(partIdx) + "</b><i></i></div>")
                        if (pt.isNotBlank() && !summary.contains(pt.take(12))) body.append("<h2 class=\"pt\">${esc(pt)}</h2>")
                        body.append(inner)
                    }
                }

                is BulletListBlock -> {
                    val pt = b.partTitle.ifBlank { "要点" }
                    // 组件匹配：先看这一节整体像什么，再决定用图元还是卡片（微信同款思路）
                    val fig = FigureMatcher.match(b.items)
                    // 全场已经置顶画过同一种结构图（如漏斗/阶梯），卡片区不再二次画一遍
                    val dupOfWhole = fig != null && wholeFig != null && fig.kind == wholeFig.kind
                    val inner = StringBuilder()
                    if (fig != null && !dupOfWhole) {
                        inner.append("<div style=\"padding:0 14px\">").append(fig.html).append("</div>")
                        // 已画进图元的句子记入去重表，避免在别的章节再露一次
                        b.items.forEach { fresh(norm(it)) }
                    } else {
                        b.items.forEach { it0 ->
                            val t = norm(it0)
                            if (t.isBlank() || t == pt || !fresh(t)) return@forEach
                            if (t.length >= 8 && pt.isNotBlank() && t.startsWith(pt.take(10))) return@forEach
                            cardIdx++
                            inner.append("<div class=\"card\">")
                            inner.append("<div class=\"no\">No.${two(cardIdx)}</div>")
                            inner.append("<h3>${esc(shorten(t, 26))}</h3>")
                            val rest = t.removePrefix(shorten(t, 26)).trim('，', '。', '、', ' ')
                            if (rest.isNotBlank() && rest != t) inner.append("<p>${esc(rest)}</p>")
                            inner.append("</div>")
                        }
                    }
                    // 空章节不占位（内容若已被摘要或前文讲过，这一节直接不出现）
                    if (inner.isNotEmpty()) {
                        partIdx++
                        if (docType.chapter.isNotBlank())
                            body.append("<div class=\"sect\"><b>" + docType.chapter.format(partIdx) + "</b><i></i></div>")
                        if (pt.isNotBlank() && !summary.contains(pt.take(12))) body.append("<h2 class=\"pt\">${esc(pt)}</h2>")
                        body.append(inner)
                    }
                }

                else -> Unit
            }
        }

        if (body.isEmpty()) {
            body.append("<div class=\"empty\">本场内容较少，暂未生成分节正文。<br>可点右上纸张图标修订或改写。</div>")
        }

        // 二次蒸馏：从全部转写句里挑「结论 / 待办 / 风险」——飞书妙记、腾讯图文纪要的共同做法

        val hero = FigureMatcher.pickHero(allLines)
        val heroHtml = if (hero == null) "" else
            "<div class=\"hero\"><div class=\"lb\">CORE / 核心结论</div><p>${esc(hero)}</p></div>"

        val todoHtml = run {
            val items = allLines.mapNotNull { FigureMatcher.parseAction(it) }.distinctBy { it.first }.take(4)
            if (items.isEmpty()) return@run ""
            "<div class=\"todo\"><div class=\"h\">ACTION / 待办</div>" + items.joinToString("") { (task, who, due) ->
                "<div class=\"it\"><b>${esc(task)}</b>" +
                    (if (who.isNotBlank()) "<em>${esc(who)}</em>" else "") +
                    (if (due.isNotBlank()) "<span>${esc(due)}</span>" else "") +
                    "</div>"
            } + "</div>"
        }

        val riskLines = allLines.filter {
            Regex("(风险|隐患|卡点|瓶颈|待确认|存疑|担心|麻烦)").containsMatchIn(it) && !seen.contains(it.take(16))
        }.take(3)
        val riskHtml = if (riskLines.isEmpty()) "" else
            "<div class=\"risk\"><div class=\"h\">RISK / 风险与待确认</div><p>" +
                riskLines.joinToString("<br>") { "· " + esc(it) } + "</p></div>"

        return Composed(
            meta = meta.ifBlank { "清听 · 会议纪要" },
            title = title,
            summary = summary,
            pills = pillsHtml,
            hero = heroHtml,
            todo = todoHtml,
            risk = riskHtml,
            body = body.toString()
        )
    }

    private fun norm(s: String): String = FigureMatcher.normalizeNumbers(s.trim().trimEnd('。'))

    private fun shorten(s: String, n: Int): String = if (s.length <= n) s else s.substring(0, n)

    private fun two(i: Int): String = if (i < 10) "0$i" else i.toString()

    fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
}



