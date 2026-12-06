package com.paoge.hearassist.selfcheck.summary

/**
 * 纪要「语义 → 图元」判定器（纯 Kotlin，零 Android 依赖）。
 *
 * 为什么单独拆出来：
 *  - 这是整套视觉模板里唯一真正需要反复打磨的部分，必须能在模拟机外面批量回归；
 *  - 300 套皮肤只是参数，真正的风险在这里：判错一次就是「牛头不对马嘴」。
 *
 * 判定原则（与微信 AI 录音笔 / 腾讯会议图文纪要同一思路）：
 *  先认这段内容「是什么关系」，再决定用哪个图元；认不出就返回 null，交回卡片，
 *  宁可没图，也不硬凑。
 *
 * 判定顺序（不可随意调换，换一次就可能把排产画成比价表）：
 *  构成占比 → 加权评分 → 时间序列 → 多主体对比 → 双方对阵 → 先后流程 → 并列量值 → 风险
 */
object FigureMatcher {

    /** kind 取值：donut / matrix / bar / cmp / vs / flow / kpi / note */
    data class Fig(val kind: String, val html: String)

    private val CN_DIGIT = mapOf(
        '零' to 0, '一' to 1, '二' to 2, '两' to 2, '三' to 3, '四' to 4,
        '五' to 5, '六' to 6, '七' to 7, '八' to 8, '九' to 9
    )

    /** 「百分之六十二」→「62%」，「五十八块」→「58块」，「一千台」→「1000台」 */
    fun normalizeNumbers(s: String): String {
        val withPct = Regex("""百分之([零一二两三四五六七八九十百]+)""").replace(s) { m ->
            val n = cnToArabic(m.groupValues[1])
            if (n < 0) m.value else "$n%"
        }
        val re = Regex("""([零一二两三四五六七八九十百千万]+)\s*(块|元|天|台|套|件|个|%|分|人|周|月|年|倍)""")
        return re.replace(withPct) { m ->
            val cn = m.groupValues[1]
            if (cn.length == 1 && cn != "十") return@replace m.value
            val n = cnToArabic(cn)
            if (n < 0) m.value else "$n${m.groupValues[2]}"
        }
    }

    fun cnToArabic(cn: String): Int {
        var total = 0
        var num = 0
        var seen = false
        for (ch in cn) {
            when {
                CN_DIGIT.containsKey(ch) -> { num = CN_DIGIT[ch]!!; seen = true }
                ch == '十' -> { total += (if (num == 0) 1 else num) * 10; num = 0; seen = true }
                ch == '百' -> { total += (if (num == 0) 1 else num) * 100; num = 0; seen = true }
                ch == '千' -> { total += (if (num == 0) 1 else num) * 1000; num = 0; seen = true }
                ch == '万' -> { total = (total + num) * 10000; num = 0; seen = true }
                else -> return -1
            }
        }
        return if (seen) total + num else -1
    }

    /** 主体 + 数值 + 单位 的抽取结果 */
    private data class Pair2(val who: String, val value: String)

    private val PAIR = Regex("""([\u4e00-\u9fa5A-Za-z]{2,6})[^\d]{0,10}?(\d+(?:\.\d+)?)\s*(块|元|天|台|套|件|个|%|分)""")

    private fun pairsOf(raw: List<String>): List<Pair2> =
        raw.asSequence()
            .map { line ->
                PAIR.findAll(line).map {
                    Pair2(
                        it.groupValues[1].trimEnd('那', '边', '的', '报', '是', '占'),
                        it.groupValues[2] + it.groupValues[3]
                    )
                }.toList()
            }
            .maxByOrNull { it.size }
            ?: emptyList()

    private fun numOf(s: String): Double =
        s.filter { it.isDigit() || it == '.' }.toDoubleOrNull() ?: 0.0

    private val COLOR = listOf("var(--accent)", "var(--accent2)", "var(--ink)", "var(--ink2)")

    /**
     * 主入口：给一组同章节的句子，返回该章节应该用的图元；返回 null 表示「老实出卡片」。
     */
    fun match(items: List<String>): Fig? {
        val raw = items.map { normalizeNumbers(it.trim().trimEnd('。', '；', ';')) }.filter { it.length >= 6 }
        if (raw.isEmpty()) return null
        val all = raw.joinToString("｜")

        // ⓪ 空间隐喻（2026-12-06 泡哥）：说话人已经给出结构（哑铃/杠铃/天平/两端/钳制），
        // 这是最强的画图信号——必须把结构画出来、文字挂到图的节点上，而不是又排成一段话。
        metaphor(all)?.let { return it }

        if (raw.size < 2) return null

        // ① 构成占比：整体被拆成几块，用环形 + 图例
        if (Regex("(占比|构成|其中|占|比例)").containsMatchIn(all) &&
            Regex("""\d{1,3}(?:\.\d+)?%""").findAll(all).count() >= 2
        ) {
            val segs = Regex("""([\u4e00-\u9fa5A-Za-z]{2,6})占?(\d{1,3}(?:\.\d+)?)%""")
                .findAll(all).map { it.groupValues[1].trimEnd('占') to it.groupValues[2].toDouble() }
                .filter { it.second > 0 }.take(4).toList()
            if (segs.size >= 2) {
                var acc = 0.0
                val stops = StringBuilder()
                segs.forEachIndexed { i, s ->
                    val from = acc; acc += s.second
                    stops.append("${COLOR[i % COLOR.size]} $from% ${acc}%,")
                }
                stops.append("var(--accent2) $acc% 100%")
                val legend = segs.mapIndexed { i, s ->
                    "<span><i style=\"background:${COLOR[i % COLOR.size]}\"></i>${esc(s.first)} ${s.second.toInt()}%</span>"
                }.joinToString("")
                return Fig(
                    "donut",
                    "<div class=\"donut\" style=\"background:conic-gradient($stops)\"><span>${acc.toInt()}%</span></div>" +
                        "<div class=\"lg\">$legend</div>"
                )
            }
        }

        // ②.5 多主体 × 多指标：同一批对象、不同量纲 —— 必须合成一张表，绝不能拆成两张单列表
        // （"力神58块/天鹏52块" 与 "力神45天/天鹏60天" 是同一件事的两个面，拆开就丢了半边事实）
        run {
            val cs = raw.flatMap { cellsOf(it) }
            val byWho = cs.groupBy { it.who }.filter { it.value.size >= 2 }
            val multiUnit = byWho.values.count { v -> v.map { it.unit }.distinct().size >= 2 }
            if (multiUnit >= 2) {
                val cols = cs.map { it.unit }.distinct().take(3)
                val whos = byWho.keys.take(6)
                val grid = "grid-template-columns:1.15fr " + cols.joinToString(" ") { "1fr" }
                val sb = StringBuilder("<div class=\"mx\">")
                sb.append("<div class=\"r hr\" style=\"$grid\"><span>对象</span>")
                cols.forEach { sb.append("<span>${unitName(it)}</span>") }
                sb.append("</div>")
                whos.forEach { w ->
                    sb.append("<div class=\"r\" style=\"$grid\"><span>${esc(w)}</span>")
                    cols.forEach { u ->
                        val v = byWho[w]?.firstOrNull { it.unit == u }?.value ?: "—"
                        sb.append("<span>${esc(v)}</span>")
                    }
                    sb.append("</div>")
                }
                sb.append("</div>")
                return Fig("mx", sb.toString())
            }
        }
        val pairs = pairsOf(raw)

        // ② 加权评分：多准则择优，要有得分条与排序
        if (pairs.size >= 2 && Regex("(权重|评分|得分|打分|综合分|优先级)").containsMatchIn(all)) {
            val rows = StringBuilder("<div class=\"matrix\"><div class=\"row\"><span>项</span><span>分</span><span>得分条</span><span>序</span></div>")
            pairs.sortedByDescending { numOf(it.value) }.forEachIndexed { i, p ->
                val v = numOf(p.value)
                rows.append("<div class=\"row\"><span>${esc(p.who)}</span><span>${v.toInt()}</span>")
                rows.append("<span class=\"bar2\"><i style=\"width:${v.coerceIn(0.0, 100.0).toInt()}%\"></i><b>${esc(p.value)}</b></span>")
                rows.append("<span>${i + 1}</span></div>")
            }
            rows.append("</div>")
            return Fig("matrix", rows.toString())
        }

        // ③ 时间序列：主体是「月/季/周/号」这类刻度，才是同一指标随时间变化
        if (pairs.size >= 2) {
            val timeMarks = pairs.count { Regex("""(月|季|周|年|旬|号|日|Q\d)""").containsMatchIn(it.who) }
            if (timeMarks >= 2 && timeMarks >= pairs.size - 1) {
                val max = pairs.maxOfOrNull { numOf(it.value) } ?: 0.0
                if (max > 0) {
                    val bars = pairs.take(8).joinToString("") { p ->
                        val h = ((numOf(p.value) / max) * 74 + 10).toInt()
                        "<div style=\"height:${h}px\"><span>${esc(p.value)}</span></div>"
                    }
                    return Fig("bar", "<div class=\"bar\">$bars</div>")
                }
            }
        }

        // ④ 多主体对比：同一时点、不同对象、同一量纲
        if (pairs.size >= 2) {
            val rows = StringBuilder("<div class=\"cmp\"><div class=\"r\"><span>对比项</span><span>数值</span><span>序</span></div>")
            pairs.take(6).forEachIndexed { i, p ->
                rows.append("<div class=\"r\"><span>${esc(p.who)}</span><span>${esc(p.value)}</span><span>${two(i + 1)}</span></div>")
            }
            rows.append("</div>")
            return Fig("cmp", rows.toString())
        }

        // ⑤ 双方对阵 / 取舍
        if (Regex("(相比|对比|相较|VS|vs|一方|另一方|支持|反对|优于|不如|取舍|二选一)").containsMatchIn(all)) {
            val half = (raw.size + 1) / 2
            val l = raw.take(half)
            val r = raw.drop(half)
            if (r.isNotEmpty()) {
                fun col(x: List<String>, tag: String): String {
                    val head = x.first().substringBefore('，').substringBefore('：').substringBefore(':').take(10)
                    return "<div><b>$tag · ${esc(head)}</b>${x.joinToString("<br>") { esc(it) }}</div>"
                }
                return Fig("vs", "<div class=\"vs\">${col(l, "A")}${col(r, "B")}</div>")
            }
        }

        // ⑥ 先后流程：必须有显式步骤词或「先…再…最后」结构，光有「然后」不算
        if (Regex("""(首先|第一步|步骤|环节|流程|先.{0,12}再.{0,12}(最后|然后)|按顺序)""").containsMatchIn(all)) {
            val cells = raw.take(5).joinToString("<s>→</s>") { "<em>${esc(it.substringBefore('，').take(9))}</em>" }
            return Fig("flow", "<div class=\"flow\">$cells</div>")
        }

        // ⑦ 并列量值：三四个带单位数字，但不是同一指标，才做数字卡
        val nums = Regex("""(\d+(?:\.\d+)?)\s*(%|万|亿|千|台|套|件|个|人|天|倍|元|吨)""").findAll(all).toList()
        if (nums.size >= 3) {
            val cells = nums.take(3).joinToString("") { m ->
                val label = all.substring(0, all.indexOf(m.value).coerceAtLeast(0))
                    .split('｜', '，', '。').lastOrNull().orEmpty().takeLast(6)
                "<div><b>${esc(m.groupValues[1])}${esc(m.groupValues[2])}</b><em>${esc(label)}</em></div>"
            }
            return Fig("kpi", "<div class=\"kpi\">$cells</div>")
        }

        // ⑧ 风险 / 待确认：虚线段落，不做成图
        if (Regex("(风险|隐患|卡点|瓶颈|待确认|存疑|担心|麻烦)").containsMatchIn(all)) {
            return Fig("note", "<div class=\"note\">" + raw.take(4).joinToString("<br>") { "· " + esc(it) } + "</div>")
        }

        return null
    }

    /** 从一句话里认出可执行待办：既要有动作，也要有人或期限；都没有就不算 */
    fun parseAction(s: String): Triple<String, String, String>? {
        if (!Regex("""(负责|跟进|落实|推进|安排|完成|提交|发出|定稿|回复|对接|确认给|压价|报价|发过去|回一下)""").containsMatchIn(s)) return null
        val who = Regex("""((采购|研发|品质|工程|业务|财务|生产|外贸|模具|计划)[一二三]?部?|我这边|我们这边|我来|你这边|他那边|([\u4e00-\u9fa5]{1,2}(工|经理|总)))""")
            .find(s)?.value.orEmpty()
        val due = Regex("""(下周[一二三四五六日]?|本周[一二三四五六日]?|周[一二三四五六日]|明天|后天|两天内|三天内|一周内|这两[天周]|月底前?|月初|季度末|\d{1,2}月\d{1,2}[日号]?|\d{1,2}[号日]前?|元旦前|春节前)""")
            .find(s)?.value.orEmpty()
        if (who.isBlank() && due.isBlank()) return null
        return Triple(s.take(30), who, due)
    }

    /** 核心结论：整场里最像「拍板」的那一句 */
    // ==================== ⓪ 空间隐喻图元（2026-12-06） ====================
    // 思路：说话人给的是「结构」不是「并列条目」。结构一旦说出来，图元就必须跟着变，
    // 文字按节点挂回去——而不是把结构拍平成三行字。
    // 首个落地：杠铃/哑铃（两端钳制、中间执行）。后续可按同一模板扩天平/漏斗/阶梯/循环。

    private fun firstOf(s: String, patterns: List<String>): String? {
        for (p in patterns) {
            val m = Regex(p).find(s)?.groupValues?.getOrNull(1)?.trim()
            if (!m.isNullOrBlank()) return m
        }
        return null
    }

    /** 全场级隐喻检测：整场只要有结构句，就返回结构图元（不被分块切断） */
    fun matchMetaphor(all: String): Fig? = metaphor(all)

    private fun metaphor(all: String): Fig? {
        // ① 杠铃 / 哑铃：两个配重端 + 一根横杆 + 杆心执行者
        if (Regex("(哑铃|杠铃|一左一右|两端|两头|两边|钳制|制衡|夹在中间|互为支撑|互相支撑)").containsMatchIn(all)) {
            val left = firstOf(all, listOf(
                """左(?:边|端|侧|手)?(?:是|为|代表|指的是)\s*([^，。；、\s]{2,10})""",
                """([^，。；、\s]{2,8})\s*(?:在|放|站)在?左"""
            ))
            val right = firstOf(all, listOf(
                """右(?:边|端|侧|手)?(?:是|为|代表|指的是)\s*([^，。；、\s]{2,10})""",
                """([^，。；、\s]{2,8})\s*(?:在|放|站)在?右"""
            ))
            val mid = firstOf(all, listOf(
                """中(?:间|心|枢|轴)(?:是|为|代表|指的是)\s*([^，。；、\s]{2,10})""",
                """夹在中间(?:的|的是)?\s*([^，。；、\s]{2,10})"""
            ))
            if (left != null || right != null) {
                val (ln, ld) = splitRole(left ?: "一端")
                val (rn, rd) = splitRole(right ?: "另一端")
                val mn = esc((mid ?: "执行").let { if (it.length <= 5) it else it.take(5) })
                val html = StringBuilder()
                html.append("<div class=\"dbl\" style=\"display:flex;align-items:flex-start;gap:8px;margin:16px 0 8px;overflow:hidden\">")
                html.append("<div style=\"flex:0 0 82px;text-align:center\">")
                html.append("<div style=\"width:76px;height:76px;margin:0 auto;border-radius:50%;background:var(--accent);color:#fff;display:flex;flex-direction:column;align-items:center;justify-content:center;box-shadow:0 3px 10px rgba(0,0,0,.14);overflow:hidden\">")
                html.append("<b style=\"font-size:15px;line-height:1.1;max-width:66px;overflow:hidden;white-space:nowrap\">${esc(ln)}</b>")
                html.append("<span style=\"font-size:9px;opacity:.8;margin-top:3px\">配重端</span>")
                html.append("</div>")
                if (ld.isNotBlank()) html.append("<div style=\"font-size:10px;color:var(--ink2);margin-top:5px;line-height:1.35;word-break:break-all\">${esc(ld)}</div>")
                html.append("</div>")
                html.append("<div style=\"flex:1;position:relative;height:76px;display:flex;align-items:center;min-width:0\">")
                html.append("<div style=\"position:absolute;left:0;right:0;top:50%;height:12px;transform:translateY(-50%);background:linear-gradient(90deg,var(--accent),var(--ink) 50%,var(--accent2));border-radius:6px\"></div>")
                html.append("<div style=\"position:absolute;left:50%;top:50%;transform:translate(-50%,-50%);background:var(--paper);border:2px solid var(--ink);padding:5px 9px;border-radius:10px;white-space:nowrap;font-weight:700;font-size:13px;max-width:100%;overflow:hidden\">$mn</div>")
                html.append("</div>")
                html.append("<div style=\"flex:0 0 82px;text-align:center\">")
                html.append("<div style=\"width:76px;height:76px;margin:0 auto;border-radius:50%;background:var(--ink);color:var(--paper);display:flex;flex-direction:column;align-items:center;justify-content:center;box-shadow:0 3px 10px rgba(0,0,0,.14);overflow:hidden\">")
                html.append("<b style=\"font-size:15px;line-height:1.1;max-width:66px;overflow:hidden;white-space:nowrap\">${esc(rn)}</b>")
                html.append("<span style=\"font-size:9px;opacity:.7;margin-top:3px\">配重端</span>")
                html.append("</div>")
                if (rd.isNotBlank()) html.append("<div style=\"font-size:10px;color:var(--ink2);margin-top:5px;line-height:1.35;word-break:break-all\">${esc(rd)}</div>")
                html.append("</div>")
                html.append("</div>")
                html.append("<div style=\"display:flex;justify-content:space-between;font-size:11px;color:var(--ink2);padding:0 4px;letter-spacing:.5px\">")
                html.append("<span>&#8672; 钳制</span><span>支撑 &#8674;</span></div>")
                return Fig("dumbbell", html.toString())
            }
        }

        // ② 天平：两相权衡。左右必须各自落到实体，否则就是空壳意象 —— 退回纯文本卡片。
        if (Regex("(天平|权衡|此消彼长|一手托|两头都想要)").containsMatchIn(all)) {
            val l = firstOf(all, listOf(
                """(?:一边|一端|左侧?|左手边|左面)(?:是|为|代表|指的是|放的是)\s*([^，。；、\s]{2,12})""",
                """([^，。；、\s]{2,10})\s*这[一]?边"""
            ))
            val r = firstOf(all, listOf(
                """(?:另一边|另一端|右侧?|右手边|右面)(?:是|为|代表|指的是|放的是)\s*([^，。；、\s]{2,12})""",
                """([^，。；、\s]{2,10})\s*那[一]?边"""
            ))
            if (l != null && r != null) return balanceFig(l, r)
        }

        // ③ 漏斗：筛选收敛。必须真的说出「多进一出」的阶段，只说"漏斗"不出图。
        if (Regex("(漏斗|层层筛|逐层筛|层层过滤|收敛到|最后只剩|筛下来)").containsMatchIn(all)) {
            // 第一级优先取「总量」（两百多家 / 三十条线索），比抓"先…"更贴近漏斗语义；
            // 抓不到总量才退回"先…"从句。中间与收口固定取"然后/最后"。
            val total = firstOf(all, listOf("""([一二三四五六七八九十百千两几多\d]{1,8}\s*(?:家|个|条|人))"""))
            val mid = firstOf(all, listOf("""(?:然后|接着|第二步|再看)\s*([^，。；｜]{2,14})"""))
            val last = firstOf(all, listOf("""(?:最后|最终|第三步)\s*([^，。；｜]{2,14})"""))
            val head = if (total != null) "$total 进来"
            else firstOf(all, listOf("""(?:先|第一步|首先)\s*([^，。；｜]{2,14})"""))
            val steps = listOfNotNull(head, mid, last)
                .map { it.trim('，', '。', ' ') }.distinct()
            if (steps.size >= 2) return funnelFig(steps)
        }

        // ④ 阶梯：分批递进。要么说出批/阶段序号，要么给出「先…再…」的推进序列。
        if (Regex("(阶梯|台阶|分级|分批|分步走|一步一步|分阶段)").containsMatchIn(all)) {
            val marks = Regex("""(第[一二三四五1-5](?:批|阶段|步)|先[^，。；｜]{2,10}再[^，。；｜]{2,10})""")
                .findAll(all).map { it.value.trim() }.distinct().take(3).toList()
            if (marks.size >= 2) return ladderFig(marks)
        }

        return null
    }

    // ==================== 天平 / 漏斗 / 阶梯（与杠铃同一套线性规范） ====================

    /** 天平：左盘高、右盘低 —— 倾斜本身就是"此消彼长"的语义，不需要额外解释 */
    private fun balanceFig(left: String, right: String): Fig {
        // 托盘是横条不是圆盘，容得下整句 —— 不硬拆，拆了反而读不通（"降价保 / 住订单量"）
        val ln = left.take(12)
        val rn = right.take(12)
        val ld = ""
        val rd = ""
        val html = StringBuilder()
        html.append("<div class=\"bal\" style=\"display:flex;align-items:flex-start;gap:8px;margin:16px 0 8px\">")
        html.append("<div style=\"flex:1;text-align:center;min-width:0\">")
        html.append("<div style=\"height:7px;background:var(--accent);border-radius:4px;margin-top:26px\"></div>")
        html.append("<div style=\"font-size:12.5px;font-weight:700;margin-top:7px;line-height:1.35;word-break:break-all\">${esc(ln)}</div>")
        if (ld.isNotBlank()) html.append("<div style=\"font-size:10px;color:var(--ink2);margin-top:2px;line-height:1.3\">${esc(ld)}</div>")
        html.append("</div>")
        html.append("<div style=\"flex:0 0 72px;text-align:center\">")
        html.append("<div style=\"height:7px;background:var(--ink);border-radius:4px;transform:rotate(-6deg)\"></div>")
        html.append("<div style=\"width:7px;height:52px;background:var(--ink);margin:0 auto\"></div>")
        html.append("<div style=\"width:56px;height:9px;background:var(--ink);border-radius:3px;margin:0 auto\"></div>")
        html.append("</div>")
        html.append("<div style=\"flex:1;text-align:center;min-width:0\">")
        html.append("<div style=\"height:7px;background:var(--accent2);border-radius:4px;margin-top:14px\"></div>")
        html.append("<div style=\"font-size:12.5px;font-weight:700;margin-top:7px;line-height:1.35;word-break:break-all\">${esc(rn)}</div>")
        if (rd.isNotBlank()) html.append("<div style=\"font-size:10px;color:var(--ink2);margin-top:2px;line-height:1.3\">${esc(rd)}</div>")
        html.append("</div>")
        html.append("</div>")
        html.append("<div style=\"display:flex;justify-content:space-between;font-size:11px;color:var(--ink2);padding:0 4px\">")
        html.append("<span>&#8672; 权衡</span><span>取舍 &#8674;</span></div>")
        return Fig("balance", html.toString())
    }

    /** 漏斗：越往下越窄，出口挂最终结论 —— 宽度递减即"收敛"的语义 */
    private fun funnelFig(steps: List<String>): Fig {
        val html = StringBuilder()
        html.append("<div class=\"fnl\" style=\"margin:16px 0 8px;display:flex;flex-direction:column;align-items:center;gap:5px\">")
        val widths = listOf(100, 82, 66, 50)
        steps.take(3).forEachIndexed { i, s ->
            val op = if (i == 0) "1" else "0.78"
            html.append("<div style=\"width:${widths[i]}%;background:var(--accent);opacity:$op;color:#fff;")
            html.append("text-align:center;padding:9px 8px;border-radius:5px;font-size:12px;line-height:1.35;overflow:hidden\">")
            html.append("${esc(s.trim().take(22))}</div>")
        }
        html.append("<div style=\"width:${widths[minOf(steps.size, 3)]}%;background:var(--ink);color:var(--paper);")
        html.append("text-align:center;padding:9px 8px;border-radius:5px;font-size:12px;font-weight:700\">收敛结果</div>")
        html.append("</div>")
        return Fig("funnel", html.toString())
    }

    /** 阶梯：三级抬升，右侧最高 —— 高度递增即"递进"的语义 */
    private fun ladderFig(marks: List<String>): Fig {
        val html = StringBuilder()
        html.append("<div class=\"ldr\" style=\"margin:16px 0 8px\">")
        html.append("<div style=\"display:flex;align-items:flex-end;gap:4px\">")
        val heights = listOf(36, 56, 76)
        marks.take(3).forEachIndexed { i, m ->
            val bg = if (i == 2) "var(--ink)" else "var(--accent)"
            val op = if (i == 0) "0.62" else if (i == 1) "0.82" else "1"
            val fg = if (i == 2) "var(--paper)" else "#fff"
            html.append("<div style=\"flex:1;min-width:0;height:${heights[i]}px;background:$bg;opacity:$op;color:$fg;")
            html.append("border-radius:5px;display:flex;align-items:center;justify-content:center;")
            html.append("font-size:11.5px;line-height:1.3;padding:4px;text-align:center;overflow:hidden\">")
            html.append("${esc(m.take(14))}</div>")
        }
        html.append("</div>")
        html.append("<div style=\"display:flex;justify-content:space-between;font-size:11px;color:var(--ink2);margin-top:5px;padding:0 2px\">")
        html.append("<span>起步</span><span>推进 &#8594;</span></div>")
        html.append("</div>")
        return Fig("ladder", html.toString())
    }

    /** 把「红军专门挑毛病」拆成 (红军, 专门挑毛病)：圆盘只放角色名，职责降到圆下方 */
    private fun splitRole(s: String): Pair<String, String> {
        val cut = Regex("(专门|负责|主要|就是|，|、|的|在)").find(s)
        if (cut != null && cut.range.first in 2..5) return s.take(cut.range.first) to s.drop(cut.range.first)
        return if (s.length <= 5) s to "" else s.take(3) to s.drop(3)
    }

    fun pickHero(lines: List<String>): String? =
        lines.firstOrNull {
            Regex("(定了|定下来|就按|就定|基本定|先按|拍板|定的是|最终|结论|统一口径|决定)").containsMatchIn(it)
        }

    private fun two(i: Int): String = if (i < 10) "0$i" else i.toString()

    private fun esc(s: String): String = s
        .replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")
    // ---- 跨指标：把一句里的「主体 + 数值 + 单位」抠出来，单位决定这是哪个指标 ----
    private data class Cell(val who: String, val unit: String, val value: String)

    private val CELL = Regex("""([\u4e00-\u9fa5A-Za-z]{2,4})[^\d，。]{0,8}?(\d+(?:\.\d+)?)\s*(块|元|天|台|套|件|个|%|分|月|周)""")

    /** 句首的量纲词：先剥掉，剩下的开头才是「对象」 */
    private val LEAD = Regex("""^(交期上?|单价是?|价格上?|报价上?|总价上?|数量上?|用量上?|用量是?|账期上?|周期上?|评分上?|得分上?|占比上?)""")

    private fun cellsOf(line: String): List<Cell> =
        line.split('，', ',', '；', ';', '。')
            .flatMap { seg ->
                val s = seg.trim().replace(LEAD, "")
                CELL.findAll(s).map { m -> m to s }
            }
            .mapNotNull { (m, s) ->
                val start = m.range.first
                val head = s.substring(0, start).replace(Regex("""(那边|这边|那里|这里|报的|报|的|是|为|在|上)"""), "")
                val who = if (head.length in 2..6) head
                else m.groupValues[1].trimEnd('那', '边', '的', '报', '是', '占', '价', '单', '上', '为', '有', '在')
                if (who.length < 2) null else Cell(who, m.groupValues[3], m.groupValues[2] + m.groupValues[3])
            }.toList()

    private fun unitName(u: String): String = when (u) {
        "块", "元" -> "价格"
        "天" -> "周期"
        "台", "套", "件", "个" -> "数量"
        "%" -> "占比"
        "分" -> "评分"
        else -> "数值"
    }
}


