package com.paoge.hearassist.selfcheck.semantic

/**
 * 语义切章引擎 v0.1（纯 Kotlin，零 Android 依赖）。
 *
 * 与 v0 的区别：**先打标签，再切章**。v0 是先按长度切段、再看像什么图，
 * 所以会切出「Part 1 只有两句、Part 2 只有一句」这种空壳章节。
 *
 * 三条铁律（红军本轮预警，逐条对应实现）：
 *  1. 术语白名单字符级精确匹配 —— "CE 认证"（多一个空格）不算命中，记 term_violation，但**原文一个字不改**。
 *  2. conf < 0.60 的片段一律进 unclear_pool，**不进数字归一、不进图元**；抽走低置信点后有效点 < 2 → 硬熔断 fallback_card。
 *  3. 切章只输出 seg_id 闭区间，boundary_policy 恒为 seg_aligned；**永不改写原文**。
 */
object SemanticEngine {

    const val SCHEMA_VERSION = "0.2"
    const val BOUNDARY_POLICY = "seg_aligned"
    const val CONF_FLOOR = 0.60

    // ---------------- 数据结构 ----------------

    data class Seg(
        val id: String,
        val text: String,
        val conf: Double,
        val startMs: Long = 0,
        val endMs: Long = 0,
        /** v0.2：端侧声学标签。纯文本导入/PC 模拟时恒为 null，引擎不得凭空推测 */
        val acousticTag: String? = null
    )

    /** v0.2 pending 项：语义明确但尚未拍板。可溯源、可进待办，但绝不掺数值进正式块 */
    data class PendingItem(
        val id: String,
        val term: String,
        val status: String,          // unconfirmed | resolved
        val reason: String,
        val segs: List<String>,
        val blockId: String? = null,
        /**
         * v0.3 子项拆分："MOQ 没定，账期也没定" 是一段两条待办，不是一条。
         * 拆的是**待办条目**，不是 seg —— seg_id 仍然原样共用，seg_aligned 不受影响。
         */
        val subItems: List<PendingSub> = emptyList()
    )

    /** v0.3 pending 子项：一段里的一句话，一个 term，一个可点的原音坐标 */
    data class PendingSub(
        val term: String,
        val snippet: String,
        val segId: String,
        val tsStartMs: Long = 0,
        val tsEndMs: Long = 0
    )

    /** v0.2 unclear_pool 结构化条目。与 pending 分属两池，不得互相搬运 */
    data class UnclearItem(
        val segId: String,
        val raw: String,
        val conf: Double,
        val status: String = "pending_review",
        val resolution: String? = null
    )

    /** v0.2 字段级溯源。source=user_edit 且 user_locked=true 的，任何自动流程不得覆盖 */
    data class Provenance(
        val source: String,          // asr_extract | user_edit | engine_infer
        val userLocked: Boolean,
        val asrOriginal: Double?
    )

    data class PointV2(
        val id: String,
        val label: String,
        val value: Double,
        val unit: String,
        val provenance: Provenance,
        /** 这个点从哪来。增量合并后必须能回答"pt_04 是哪句话给的" */
        val sourceSeg: List<String> = emptyList(),
        /**
         * v0.3 不可变键。创建时定格成 `<blockId>#<pt序号>`，此后不随 label、不随值、不随位置变。
         *
         * v0.2 的锁定靠 label 对齐（"三月"），用户把 label 改成"三月份"就失联了。
         * uid 是给机器认的，label 是给人看的，两件事不能混。
         */
        val uid: String = ""
    )

    /** 增量重跑带进来的既有块（用户已改并锁定的），引擎只能沿用不能回写 */
    data class LockedBlock(
        val blockId: String,
        val primitiveType: String,
        val sourceSeg: List<String>,
        val points: Map<String, PointV2>
    )

    data class PriorState(
        val lockedBlocks: List<LockedBlock> = emptyList(),
        /** 上轮还挂着、本轮已被确认的悬案。确认即出池，落 facts */
        val resolvedPending: List<PendingItem> = emptyList()
    )

    /** 图元枚举：与蓝军冻结的 5 枚举严格一致，不做别名 */
    object Fig {
        const val BAR = "bar_chart"
        const val CMP = "compare_table"
        const val RING = "ring_chart"
        const val MATRIX = "score_matrix"
        const val FALLBACK = "fallback_card"
        /** 仲裁优先级，数字越小越优先。蓝军冻结口径，不得调序 */
        val ORDER = listOf(BAR, CMP, RING, MATRIX, FALLBACK)
    }

    data class Block(
        val id: String,
        val title: String,
        val segRange: List<String>,   // 闭区间 [from, to]，只是 id，不含任何改写文本
        val tags: List<String>,       // 多标签候选，按分数降序
        val figure: String,
        val validPoints: Int,         // 过完置信度闸门后的有效数据点
        val droppedPoints: Int,       // 因低置信被抽走的点数
        /** v0.2.1：块自带的点数据（ID Key）。逐点合并要靠它，不能只有个数 */
        val points: Map<String, PointV2> = emptyMap()
    )

    data class Out(
        val schemaVersion: String,
        val boundaryPolicy: String,
        val blocks: List<Block>,
        val unclearPool: List<String>,
        val protectedTerms: List<String>,
        val termViolations: List<TermViolation>,
        val overlapSegs: List<String>,
        // ---- v0.2 新增段 ----
        val pending: List<PendingItem> = emptyList(),
        val unclearItems: List<UnclearItem> = emptyList(),
        val resolved: List<String> = emptyList(),
        val facts: List<Pair<String, List<String>>> = emptyList(),
        val decisions: List<Pair<String, List<String>>> = emptyList(),
        /** 因用户锁定而原样沿用的块（含 provenance），导出时优先于引擎重算结果 */
        val lockedBlocks: List<LockedBlock> = emptyList(),
        // ---- v0.4 双轨：非数值语义线 ----
        // 真实会议 0/0/0 的根因是只有图元一条轨。这三组是第二条轨的产出。
        val actionItems: List<SemanticLine.Action> = emptyList(),
        val issues: List<SemanticLine.Issue> = emptyList(),
        val decisionItems: List<SemanticLine.Decision> = emptyList()
    ) {
        fun toJson(): String {
            fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
            val sb = StringBuilder()
            sb.append("{\"schema_version\":").append(q(schemaVersion))
            sb.append(",\"boundary_policy\":").append(q(boundaryPolicy))
            sb.append(",\"blocks\":[")
            blocks.forEachIndexed { i, b ->
                if (i > 0) sb.append(',')
                sb.append("{\"id\":").append(q(b.id))
                sb.append(",\"title\":").append(q(b.title))
                sb.append(",\"seg_range\":[").append(b.segRange.joinToString(",") { q(it) }).append(']')
                sb.append(",\"tags\":[").append(b.tags.joinToString(",") { q(it) }).append(']')
                sb.append(",\"figure\":").append(q(b.figure))
                sb.append(",\"valid_points\":").append(b.validPoints)
                sb.append(",\"dropped_points\":").append(b.droppedPoints)
                sb.append('}')
            }
            sb.append("],\"unclear_pool\":[").append(unclearPool.joinToString(",") { q(it) }).append(']')
            sb.append(",\"protected_terms\":[").append(protectedTerms.joinToString(",") { q(it) }).append(']')
            sb.append(",\"term_violations\":[")
            termViolations.forEachIndexed { i, v ->
                if (i > 0) sb.append(',')
                sb.append("{\"seg\":").append(q(v.segId))
                sb.append(",\"expected\":").append(q(v.expected))
                sb.append(",\"found\":").append(q(v.found)).append('}')
            }
            sb.append("],\"overlap_segs\":[").append(overlapSegs.joinToString(",") { q(it) }).append("]}")
            return sb.toString()
        }
    }

    data class TermViolation(val segId: String, val expected: String, val found: String)

    // ---------------- 术语白名单 ----------------

    /** 字符级精确匹配。带空格的变体**不算命中**，但原文不许动 */
    val WHITELIST = listOf(
        "CE认证", "OEM", "ODM", "BOM", "MOQ", "SKU", "BMS",
        "力神", "天鹏", "欣旺达", "型号", "UL认证"
    )

    /** 空格破坏变体：用于检出，不用于替换 */
    private val SPACED = listOf("CE 认证", "CE认证 ", "OEM ", " ODM", "B OM", "MO Q")

    // ---------------- 打标签 ----------------

    private val TAG_RULES = listOf(
        "quote" to Regex("(单价|报价|报的|多少钱|价格|块|元)"),
        // 2026-12-05：原来只认中文词，sess_08 的 "The lead time 是四十五天" 抓不到，
        // 整段被打成 misc、章节标签退化成无意义值。补英文术语（外贸场景高频）。
        "lead" to Regex("(交期|天到|排产|到货|出货|产线|模具|试模|[Ll]ead\\s*[Tt]ime|L/T|leadtime)"),
        "cost" to Regex("(成本|构成|占比|拆解|%)"),
        "score" to Regex("(评分|打分|得分|权重|综合分|优先级)"),
        "risk" to Regex("(风险|隐患|卡点|待确认|存疑|担心|麻烦)"),
        "action" to Regex("(负责人|下周|本周|之前|负责|跟进|要出|得改)"),
        "small" to Regex("^(嗯|啊|那个|就是|然后呢|对|好的|OK)")
    )

    private fun tagsOf(text: String): List<String> {
        val hits = TAG_RULES.mapNotNull { (k, re) -> if (re.containsMatchIn(text)) k to re.findAll(text).count() else null }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second }.thenBy { TAG_RULES.indexOfFirst { r -> r.first == it.first } })
        return if (hits.isEmpty()) listOf("misc") else hits.map { it.first }
    }

    // ---------------- 数字点提取（不改原文，只在派生层归一） ----------------

    internal data class Point(val who: String, val unit: String, val value: Double)

    private val CN_NUM = mapOf(
        "一" to 1, "两" to 2, "二" to 2, "三" to 3, "四" to 4, "五" to 5,
        "六" to 6, "七" to 7, "八" to 8, "九" to 9, "十" to 10
    )

    /** 口语数字归一：五十八→58、四十五→45、一千两百→1200、百分之三十五→35 */
    fun normalizeNumbers(s: String): String {
        var t = s
        t = Regex("百分之([一二三四五六七八九十百零两]+)").replace(t) { m ->
            (cnToInt(m.groupValues[1])?.toString() ?: m.groupValues[1]) + "%"
        }
        t = Regex("([一二三四五六七八九十百千万零两]+)(?=(块|元|天|台|套|件|个|分|月|周|人|家))").replace(t) { m ->
            cnToInt(m.groupValues[1])?.toString() ?: m.groupValues[1]
        }
        // 口语省略单位：「报五十八」「打分八十五」「产能两千」——数字后没有单位，但前面挂着量纲词
        t = Regex("(报|报价|是|为|涨到|到|约|大概|打分|得分|产能|排产|做到)\\s*([一二三四五六七八九十百千万零两]+)").replace(t) { m ->
            m.groupValues[1] + (cnToInt(m.groupValues[2])?.toString() ?: m.groupValues[2])
        }
        // 时间刻度后直接跟数量：「4月两千二」「5月两千五」——量纲词只出现在第一句，后续承前省略
        t = Regex("(\\d+月)\\s*([一二三四五六七八九十百千万零两]+)").replace(t) { m ->
            m.groupValues[1] + (cnToInt(m.groupValues[2])?.toString() ?: m.groupValues[2])
        }
        return t
    }

    private fun cnToInt(cn: String): Int? {
        if (cn.isEmpty()) return null
        var total = 0; var section = 0; var num = 0; var lastUnit = 0
        for (c in cn) {
            when {
                c == '零' -> Unit
                CN_NUM.containsKey(c.toString()) && c != '十' -> num = CN_NUM[c.toString()] ?: 0
                c == '十' -> { section += if (num == 0) 10 else num * 10; num = 0; lastUnit = 10 }
                c == '百' -> { section += if (num == 0) 100 else num * 100; num = 0; lastUnit = 100 }
                c == '千' -> { section += if (num == 0) 1000 else num * 1000; num = 0; lastUnit = 1000 }
                c == '万' -> { total += (section + num) * 10000; section = 0; num = 0; lastUnit = 10000 }
                else -> return null
            }
        }
        // 口语省略低位单位：「两千二」=2200、「二百五」=250，末尾数字要升一档
        val tail = if (num > 0 && lastUnit >= 100) num * (lastUnit / 10) else num
        return total + section + tail
    }

    private val NUMU = Regex("""(\d+(?:\.\d+)?)\s*(%|块|元|天|台|套|件|个|分)""")
    private val HEAD2 = Regex("""^([\u4e00-\u9fa5A-Za-z]{2,6})""")
    private val TIME_WHO = Regex("""(\d+)(月|季|周|年)""")
    /** 量纲词与虚词：从实体里剥掉，剩下的才是「谁」 */
    private val NOISE = Regex("""(交期|单价|价格|报价|成本|占比|评分|打分|得分|综合|排产|产能|产量|整机|认证费|费用|大概|差不多|还是|要涨到|涨到|那边|这边|报的|报|的|是|为|在|上|比如说|就是|然后|那个|这个|其实|所以|但是|因为|如果|对不对|是不是|知道吧|明白|嗯|啊)""")

    /** 裸数字：没有单位，但前面挂着一个量纲词 */
    private val TIMEBARE = Regex("""(\d+(?:月|季|周|年))\s*(产能|排产)?\s*(\d+(?:\.\d+)?)""")

    private val BARE = Regex("""(报|报价|是|为|涨到|到|约|大概|打分|得分|产能|排产|做到)\s*(\d+(?:\.\d+)?)""")

    private fun unitFromCue(cue: String): String = when (cue) {
        "打分", "得分" -> "分"
        "产能", "排产" -> "台"
        else -> "块"
    }

    /**
     * 这个数字够不够格当图元。
     *
     * 2026-12-06 用真实会议实录（318 句）跑出来的教训：85 个点里 69 个的值是一位数，
     * 名字叫"比如说""那第""给他整体成"。全是口语里的**序数**——"第一点""开始说5点"。
     * 合成语料里只有"一千台""五十八块"这种干净数字，所以这个坑一直没暴露。
     *
     * 判据（宁可少提，不可乱提）：
     *   ① 数字前面紧跟"第" → 序数，不是指标
     *   ② 单字数值 + 兜底量词"个" → 口语虚指，不是指标（"3个小时之后"这种另有 BARE 路径）
     *   ③ 其余照旧
     */
    private fun isOrdinalOrVague(before: String, v: Double, unit: String): Boolean {
        if (before.takeLast(2).contains("第")) return true
        if (before.takeLast(3).contains("开始说")) return true
        val isSingleDigit = v > 0 && v < 10 && v % 1.0 == 0.0
        if (isSingleDigit && unit == "个") return true
        return false
    }

    internal fun pointsOf(text: String): List<Point> {
        val n = normalizeNumbers(text)
        val out = ArrayList<Point>()
        n.split('，', ',', '；', '。').forEach { seg ->
            NUMU.findAll(seg).forEach { m ->
                val before = seg.substring(0, m.range.first)
                // 优先取子句开头的实体（"力神那边报的单价是" → 力神）
                var who = HEAD2.find(before)?.groupValues?.get(1) ?: ""
                who = who.replace(NOISE, "").trim()
                // 实体取不到时，看是不是「3月 / 二季度」这类时间刻度
                if (who.length < 2) {
                    who = TIME_WHO.findAll(before).lastOrNull()
                        ?.let { it.groupValues[1] + it.groupValues[2] } ?: ""
                }
                // 仍为空：说明整句只有量纲词（「交期四十五天」），那就拿量纲词当对象，别把点丢了
                if (who.length < 2) {
                    who = Regex("(交期|单价|价格|报价|成本|评分|得分|产能|排产|认证费|费用)")
                        .find(before)?.value ?: ""
                }
                if (who.length < 2) return@forEach
                // 「这次主要想谈两件事」的 2 件不是业务数据，是元话语。挂上图元就是牛头不对马嘴
                if (META_WORDS.containsMatchIn(who)) return@forEach
                val v = m.groupValues[1].toDoubleOrNull() ?: return@forEach
                if (isOrdinalOrVague(before, v, m.groupValues[2])) return@forEach
                out.add(Point(who, m.groupValues[2], v))
            }
            // 没有单位的口语数字：按前面的量纲词补单位
            BARE.findAll(seg).forEach { m ->
                val cue = m.groupValues[1]
                val before = seg.substring(0, m.range.first) + cue
                var who = HEAD2.find(before)?.groupValues?.get(1) ?: ""
                who = who.replace(NOISE, "").trim()
                if (who.length < 2) {
                    who = TIME_WHO.findAll(before).lastOrNull()?.let { it.groupValues[1] + it.groupValues[2] } ?: ""
                }
                if (who.length < 2) return@forEach
                val v = m.groupValues[2].toDoubleOrNull() ?: return@forEach
                val u = unitFromCue(cue)
                if (isOrdinalOrVague(before, v, u)) return@forEach
                if (out.none { it.who == who && it.value == v }) {
                    out.add(Point(who, u, v))
                }
            }
            // 时间刻度后直接跟数量：「4月2200」——量纲词在前一句说过，这里承前省略
            TIMEBARE.findAll(seg).forEach { m ->
                val who = m.groupValues[1]
                val v = m.groupValues[3].toDoubleOrNull() ?: return@forEach
                val unit = if (m.groupValues[2].isNotBlank()) unitFromCue(m.groupValues[2]) else "台"
                if (out.none { it.who == who && it.value == v }) out.add(Point(who, unit, v))
            }
        }
        return out
    }

    /** 强语义标签：同时命中两个以上，说明一句话里发生了语义跳变 */
    private val STRONG = setOf("quote", "lead", "cost", "score", "risk")

    /**
     * 标签 → 章节语义。一句话跨语义时，同一 seg 要落进多个章，各章都声明 overlap。
     * 合并规则：有 cost 就不再单列 price（成本语境下报价属于成本的一部分）；
     * 有 score 也不并进 price —— 打分和报价是两件事，混一起读者会算错。
     */
    internal fun chapterTagsOf(tags: List<String>): List<String> {
        val set = tags.toSet()
        val out = LinkedHashSet<String>()
        if ("cost" in set) out.add("cost_breakdown")
        else if ("quote" in set) out.add("price_compare")
        if ("lead" in set) out.add("schedule")
        if ("score" in set) out.add("supplier_score")
        if ("risk" in set) out.add("risk")
        return out.toList()
    }

    /** 该 seg 是否发生了跨语义跳变（需要 overlap 声明） */
    internal fun isOverlap(tags: List<String>): Boolean = tags.count { it in STRONG } >= 2

    /** 条件句引导词：这类句子没有自己的数据，只是给后一句当前提 */
    private val PREMISE_CUE = Regex("(如果|要是|若|万一|假如|假设)")

    /**
     * 前提句双挂。
     *
     * 「The lead time 是四十五天，但是 OEM 那边说可能延到五十天」/「如果延期，力神报价还是五十八…」
     * 第一句本身有数据，但第二句是条件句、指着第一句的假设走。这种时候前一句同时属于两章：
     * 它是前一章的正文，也是后一章的前提。契约要求这种归属必须显式写进两章的 overlap_segs，
     * 不能靠读者自己脑补，也不能把前一句整段并进后一章（那会把交期天数和报价元数塞进同一张表）。
     *
     * @return blockId → 该块需要声明的 overlap seg（去重、保序）
     */
    internal fun premiseOverlaps(blocks: List<Block>, textOf: (String) -> String): Map<String, List<String>> {
        val result = HashMap<String, List<String>>()
        blocks.forEachIndexed { i, b ->
            val acc = LinkedHashSet<String>()
            val self = textOf(b.segRange.first())
            // 本章是条件句 → 前一章末段是它的前提，挂进本章
            if (i > 0 && PREMISE_CUE.containsMatchIn(self)) {
                blocks[i - 1].segRange.lastOrNull()?.let { acc.add(it) }
            }
            // 下一章是条件句 → 本章末段是它的前提，挂进本章
            val next = blocks.getOrNull(i + 1)
            if (next != null && PREMISE_CUE.containsMatchIn(textOf(next.segRange.first()))) {
                b.segRange.lastOrNull()?.let { acc.add(it) }
            }
            if (acc.isNotEmpty()) result[b.id] = acc.toList()
        }
        return result
    }

    // ---------------- 主流程 ----------------

    /** 待定语：出现即说明这条不是结论，是悬案 */
    private val PENDING_CUE = Regex("(没定|未定|还没定|待确认|待核|还在谈|再谈|未拍板|尚未)")

    /** 确认语：悬案落地。这一条不但不能进 pending，还要落 facts 并把旧的悬案顶掉 */
    private val CONFIRM_CUE = Regex("(定了|已定|定下来|确认了|拍板了|谈定了|说定了)")

    // v0.4-P4：原来这里是唯一的十词商务表（MOQ/交期/单价/价格/报价/排产/产能/账期/模具/认证），
    // 管理会里一个都命不中，于是三通道全零。词表已迁到 DomainLexicon 分四域，
    // 这里不再留常量——留下的每一份都是会被人改错的一份。

    /** 揣测语：把数值的可信度打上问号的那类词 */
    private val HEDGE = Regex("(可能|也许|大概|大约|好像|似乎|估计|待确认|待核对|不确定)")

    /**
     * 段内的数据点是不是全被待定语包着。
     *
     * 两种句子长得很像，处理必须相反：
     *   "四月我们按一千八百台备料，MOQ 还没定"  → 1800 是确定的，MOQ 是另一件事 → 双路由
     *   "交期可能延到五十天，待确认"            → 50 就是那个悬案本身      → 只进 pending
     * 判据是分句的作用域：数值和待定词落在同一分句里，数值就没有独立身份。
     */
    private fun allPointsInHedgedClause(text: String, terms: List<String>): Boolean {
        val clauses = normalizeNumbers(text).split('，', ',', '；', '。').filter { it.isNotBlank() }
        val withPoints = clauses.filter { pointsOf(it).isNotEmpty() }
        if (withPoints.isEmpty()) return false
        return withPoints.all { c -> HEDGE.containsMatchIn(c) && terms.any { c.contains(it) } }
    }

    private fun fmtNum(v: Double): String =
        if (v % 1.0 == 0.0) v.toLong().toString() else v.toString()

    /**
     * v0.3 pending 子项拆分。
     *
     * 拆的是**待办条目**，不是 seg。「MOQ 没定，账期也没定」是一句话里两条待办，
     * 用户勾掉一条不代表另一条也办了。但 seg_id 仍然原样共用一份，
     * 所以端上点回去听，听到的还是同一段录音——seg_aligned 一根毫毛没动。
     */
    private fun splitSubItems(s: Seg, terms: List<String>): List<PendingSub> {
        val clauses = normalizeNumbers(s.text)
            .split('，', ',', '；', '。', '、')
            .filter { it.isNotBlank() }
        val out = LinkedHashMap<String, PendingSub>()
        clauses.forEach { c ->
            terms.filter { c.contains(it) }.forEach { t ->
                if (!out.containsKey(t)) {
                    out[t] = PendingSub(t, c.trim(), s.id, s.startMs, s.endMs)
                }
            }
        }
        if (out.isEmpty()) {
            // 一个词都没命中（"还没定"孤句）也得留一条，不能把悬案丢了
            val t = terms.firstOrNull { s.text.contains(it) } ?: "未指明"
            out[t] = PendingSub(t, s.text.trim(), s.id, s.startMs, s.endMs)
        }
        return out.values.toList()
    }

    /** 元话语：说"要谈几件事"的句子，本身不含任何业务数值 */
    private val META_WORDS = Regex("(这次|主要|想谈|要谈|想聊|聊聊|事情|件事|议题)")

    /** 裸数字：不依赖量词。"MOQ 定了，两千起" 里的两千也得抓得住 */
    private val RAW_NUM = Regex("(\\d+(?:\\.\\d+)?)")
    /** 还没被 normalizeNumbers 转掉的连续中文数字（"两千起"里的"两千"） */
    private val CN_RUN = Regex("([零一二三四五六七八九十百千万两]{2,6})")

    private fun bareNumberIn(text: String): Double? {
        val n = normalizeNumbers(text)
        RAW_NUM.find(n)?.let { return it.groupValues[1].toDoubleOrNull() }
        CN_RUN.find(n)?.let { m -> return cnToInt(m.groupValues[1])?.toDouble() }
        return null
    }

    /** 单位：先看原文数字后面跟的字，再按术语兜底（MOQ 论台、交期论天） */
    private fun unitFor(term: String, text: String): String {
        val n = normalizeNumbers(text)
        val m = RAW_NUM.find(n)
        if (m != null) {
            val after = n.substring(m.range.last + 1).trimStart()
            when {
                after.startsWith("天") -> return "天"
                after.startsWith("台") -> return "台"
                after.startsWith("块") || after.startsWith("元") -> return "块"
                after.startsWith("%") -> return "%"
            }
        }
        return when (term) {
            "MOQ", "产能", "排产" -> "台"
            "交期", "账期" -> "天"
            "单价", "价格", "报价" -> "块"
            else -> ""
        }
    }

    // ---------------- v0.4-P5 三信号 turn-detection ----------------

    /**
     * 契约 block_finalize_policy：AND(pause_ms>=800, syntax_closure>=0.75) OR topic_shift>0.6
     * 都指向"这句话说完了，可以收口成块"。
     *
     * 我们的实录是纯文本，没有 pause 信号，按契约"纯文本自动降级双信号"处理：
     * 用 syntax_closure 代替 pause，与 topic_shift 取或。
     *
     * 这里不额外调阈值——契约给的 0.75 / 0.6 就是标尺，改了就成了自己给自己出题。
     */
    private const val CLOSURE_FLOOR = 0.75
    private const val TOPIC_SHIFT_CUT = 0.6

    /** 块的上下限：少于 3 句撑不起一个主题，超过 12 句一定在混说几件事 */
    private const val MIN_BLOCK_SEGS = 3
    private const val MAX_BLOCK_SEGS = 12

    /** 中文没有分词，用二元字组当近似词袋 */
    private fun bigrams(t: String): Set<String> {
        val s = t.filter { !it.isWhitespace() }
        if (s.isEmpty()) return emptySet()
        if (s.length < 2) return setOf(s)
        val out = HashSet<String>(s.length)
        for (i in 0 until s.length - 1) out.add(s.substring(i, i + 2))
        return out
    }

    /** 1 - Jaccard：0 表示同一话题，1 表示毫不相干 */
    private fun topicShift(a: String, b: String): Double {
        if (a.isBlank() || b.isBlank()) return 0.0
        val ga = bigrams(a)
        val gb = bigrams(b)
        if (ga.isEmpty() || gb.isEmpty()) return 0.0
        val inter = ga.count { it in gb }
        val uni = ga.size + gb.size - inter
        if (uni <= 0) return 0.0
        return 1.0 - inter.toDouble() / uni
    }

    /** 句法闭合度：句末标点 1.0，逗号 0.35，什么都没 0.1 */
    private fun syntaxClosure(t: String): Double {
        val s = t.trim()
        if (s.isEmpty()) return 0.0
        return when (s.last()) {
            '。', '.', '?', '？', '!', '！' -> 1.0
            '，', ',', '、', ';', '；' -> 0.35
            else -> 0.1
        }
    }

    /** 停用词：抽实体时一律剔掉，一个冠词/连词当"对象"画图就是牛头不对马嘴 */
    val STOP_ENTITIES = setOf(
        "The", "the", "但是", "那个", "嗯", "额", "啊", "就是", "然后", "所以",
        "如果", "要是", "还有", "另外", "这个", "那个"
    )

    /**
     * v0.4-P4：会前/会中可切的领域开关。
     *
     * 只影响"哪些词算业务术语"（pending 触发、子项拆分、确认落值的词根），
     * 不影响数值图元的抽取规则——改那个会动到 v0.2 以来冻结的图元优先级。
     */
    data class Options(
        val activeDomains: List<String> = DomainLexicon.DEFAULT_ACTIVE
    )

    fun run(segs: List<Seg>, prior: PriorState = PriorState(), opts: Options = Options()): Out {
        // P4：本次运行启用的域词表。空表时 DomainLexicon 会退回商务域，
        // 不会出现"零词表静默跑完、待办全丢"这种最隐蔽的失效。
        val pTerms = DomainLexicon.terms(opts.activeDomains)
        // ① 置信度前置隔离：低置信绝不进任何下游
        val unclearSegs = segs.filter { it.conf < CONF_FLOOR }
        val unclear = unclearSegs.map { it.id }
        val high = segs.filter { it.conf >= CONF_FLOOR }

        // ② v0.2 双池分离：语义明确但尚未拍板的，进 pending
        // ②-1 先说清「确认」这一支：上一轮挂着、这一轮用户说"定了"的，直接落 facts 出池。
        //     两阶段闭环靠这条，不靠外部塞状态——"定了"三个字本身就够判。
        val (confirmedSegs, restSegs) = high.partition { CONFIRM_CUE.containsMatchIn(it.text) }
        val confirmedFacts = confirmedSegs.map { s ->
            val term = pTerms.firstOrNull { s.text.contains(it) } ?: "未指明"
            // 确认必须带值。"MOQ 定了，两千起" 只记 name=MOQ 就是把结论丢了——
            // 用户回头看到"已确认 MOQ"，还得自己翻录音找两千。
            val p = pointsOf(s.text).firstOrNull()
            val detail = if (p != null) {
                "=" + fmtNum(p.value) + p.unit
            } else {
                val v = bareNumberIn(s.text)
                if (v == null) "" else "=" + fmtNum(v) + unitFor(term, s.text)
            }
            ("已确认:" + term + detail) to listOf(s.id)
        }

        // ②-2 待定分流：纯待定且无数据点的段，只进 pending（不硬塞进块里装确定）；
        //     既有数据点又有待定项的段（"四月1800，MOQ没定"）**双路由**——数值进块、余项进 pending，
        //     段本身绝不切开（seg_aligned 一根毫毛都不动）。
        val pended = restSegs.filter { PENDING_CUE.containsMatchIn(it.text) }
        val clean = high.filter { s ->
            val isPending = PENDING_CUE.containsMatchIn(s.text)
            // 纯悬案且一个数据点都没有 → 只进 pending，不硬塞进块里装确定
            if (isPending && pointsOf(s.text).isEmpty()) return@filter false
            // 有数据点，但这些点全部被待定语包着（"交期可能延到五十天，待确认"）→
            // 数值本身就是那个悬案，画进图元等于把猜测画成事实，同样只进 pending
            if (isPending && allPointsInHedgedClause(s.text, pTerms)) return@filter false
            true
        }
        val pendingItems = pended.mapIndexed { i, s ->
            val subs = splitSubItems(s, pTerms)
            PendingItem(
                id = "pd_" + (i + 1).toString().padStart(3, '0'),
                term = subs.firstOrNull()?.term ?: (pTerms.firstOrNull { s.text.contains(it) } ?: "未指明"),
                status = "unconfirmed",
                reason = "not_stated_in_asr",
                segs = listOf(s.id),
                subItems = subs
            )
        }
        val unclearItems = unclearSegs.map {
            UnclearItem(it.id, it.text, it.conf, "pending_review")
        }

        // ③ 出池：上一轮挂着、这一轮已确认的悬案，立即离开活跃 pending，落进 facts。
        //    留在池里就会和 facts 双处展示，用户看到两个"MOQ 待定"只会更困惑。
        val resolvedIds = (
            prior.resolvedPending.flatMap { it.segs } + confirmedSegs.map { it.id }
            ).distinct()
        val stillPending = pendingItems.filter { it.segs.none { s -> s in resolvedIds } }
        val factItems: List<Pair<String, List<String>>> =
            prior.resolvedPending.filter { it.segs.any { s -> s in resolvedIds } }
                .map { "已确认:" + it.term to it.segs } + confirmedFacts

        // ② 术语检出（只记不改）
        val found = LinkedHashSet<String>()
        val violations = ArrayList<TermViolation>()
        clean.forEach { s ->
            WHITELIST.forEach { w -> if (s.text.contains(w)) found.add(w) }
            SPACED.forEach { v ->
                val base = v.replace(" ", "")
                if (s.text.contains(v) && !s.text.contains(base)) {
                    violations.add(TermViolation(s.id, base, v))
                }
            }
        }

        // ③ 打标签 + 切章（v0.4-P5：tag 边界 / 话题跳转 / 块长上下限，三信号联合）
        //    老逻辑只看 tag：同 tag 就一路并下去。真实语料里"同一个人连着说八件事"
        //    全是 misc/small，tag 不变，块就无限膨胀——这正是块均长 3.4 倍抖动的来源。
        val tagged = clean.map { it to tagsOf(it.text) }
        val groups = ArrayList<MutableList<Pair<Seg, List<String>>>>()
        var cur = ArrayList<Pair<Seg, List<String>>>()
        var curKey = ""
        var curTopic = ""      // 最近两句拼起来的"当前话题"，只留 2 句，长了会被冲淡
        tagged.forEach { (s, tags) ->
            val key = tags.first()
            val tagCompatible = key == "small" || curKey == "small" || key == curKey
            val closure = syntaxClosure(s.text)
            val shift = if (cur.isEmpty()) 0.0 else topicShift(curTopic, s.text)
            val enough = cur.size >= MIN_BLOCK_SEGS
            val overflow = cur.size >= MAX_BLOCK_SEGS
            // 切块三理由：超长强制收口 / tag 换道 / 攒够句子且话题跳了（且这句已说完）
            val cut = overflow || !tagCompatible ||
                (enough && shift > TOPIC_SHIFT_CUT && closure >= CLOSURE_FLOOR)
            if (cur.isEmpty() || !cut) {
                cur.add(s to tags)
                // 只有强标签能给块"定型"。原先写的是 `if (curKey != "small")`，
                // 结果只要开头一句没有强标签，curKey 就永远卡在 small，
                // 后面所有句子都因为 curKey=="small" 被并进来 —— 整场会议塌成一块。
                // 真实语料（318 句）当场撞出这个坑：1 个块、85 个点。
                if (key != "small") curKey = key
                curTopic = cur.takeLast(2).joinToString(" ") { it.first.text }
            } else {
                groups.add(cur)
                cur = arrayListOf(s to tags)
                curKey = key
                curTopic = s.text
            }
        }
        if (cur.isNotEmpty()) groups.add(cur)

        // ④ 单句内部跳变：一条 seg 同时挂两个强标签，声明 overlap，不拆句
        val overlap = tagged.filter { isOverlap(it.second) }.map { it.first.id }

        // ⑤ 逐块仲裁图元（按蓝军冻结优先级，低置信点已在上游抽走）
        val blocks = groups.mapIndexed { i, g ->
            val allText = g.joinToString("｜") { it.first.text }
            val allTags = g.flatMap { it.second }.distinct()
            // v0.3：点带上"它是哪一句给的"。以前整块所有点都挂整块的 seg 列表，
            // 后果是前端每个点都只能跳到块首、声场也只能取交集（全变 null）。
            // 溯源粒度必须下沉到句，红线 3 才立得住。
            val ptsWithSeg = g.flatMap { (seg, _) -> pointsOf(seg.text).map { p -> p to seg.id } }
            val pts = ptsWithSeg.map { it.first }
            val dropped = 0 // 低置信段已整段隔离，此处不再有点级丢弃
            val fig = arbitrate(allTags, pts)
            val pm = LinkedHashMap<String, PointV2>()
            val bid = "b_" + (i + 1).toString().padStart(3, '0')
            ptsWithSeg.forEachIndexed { j, (p, sid) ->
                val pid = "pt_" + (j + 1).toString().padStart(2, '0')
                pm[pid] = PointV2(
                    pid, p.who, p.value, p.unit,
                    Provenance("asr_extract", false, p.value),
                    listOf(sid),
                    // uid 在这里定格。后面无论用户改 label、引擎重排、还是合并，
                    // 这个字符串都不再改——它是锁定关系的锚。
                    uid = bid + "#" + pid
                )
            }
            Block(
                id = bid,
                title = titleOf(allTags, g.first().first.text),
                segRange = listOf(g.first().first.id, g.last().first.id),
                tags = allTags,
                figure = fig,
                validPoints = pts.size,
                droppedPoints = dropped,
                points = pm
            )
        }

        // ⑥ v0.2.1 字段级逐点合并。
        //    整块跳过是假绿：用户锁了三月(pt_03)，不代表四月(pt_04)就不该进图。
        //    规则：同位置的点，锁了的一律不动；没锁的用新算的覆盖；新出现的点续编号并入。
        //    v0.3：对齐依据从 label 换成 uid。用户把"三月"改成"三月份"，uid 没变，仍然认得出。
        val mergedLocked = prior.lockedBlocks.mapIndexed { i, lb ->
            val fresh = blocks.getOrNull(i) ?: return@mapIndexed lb
            val pts = LinkedHashMap(lb.points)
            fresh.points.values.forEach { np ->
                val same = pts.entries.firstOrNull { it.value.uid.isNotEmpty() && it.value.uid == np.uid }
                    ?: pts.entries.firstOrNull { it.value.uid.isEmpty() && it.value.label == np.label }
                if (same != null) {
                    if (same.value.provenance.userLocked) return@forEach  // 用户改过的，一个字都不碰
                    pts[same.key] = np.copy(id = same.key, uid = same.value.uid.ifEmpty { np.uid })
                    return@forEach
                }
                var k = pts.size + 1
                var nid = "pt_" + k.toString().padStart(2, '0')
                while (pts.containsKey(nid)) {
                    k++
                    nid = "pt_" + k.toString().padStart(2, '0')
                }
                pts[nid] = np.copy(id = nid, uid = lb.blockId + "#" + nid)
            }
            lb.copy(points = pts)
        }

        // v0.4 第二条轨：非数值语义线。
        // 只在高置信段上抽（低置信已经进了 unclear，不许再被当作决议/待办）。
        val line = SemanticLine.extract(high)
        val lineSegIds = (line.actions.map { it.segId } +
            line.issues.map { it.segId } +
            line.decisions.map { it.segId }).toSet()

        // v0.4 空壳门禁：有内容的卡片才配独立出现。
        // 只对引擎新算的块生效——lockedBlocks 是用户亲手确认过的，不参与自动合并。
        //
        // 合并会把块数压少（54 -> 12 这种），但 id 和 point_uid 还留着合并前的编号。
        // 前端是按 uid 寻址的：uid 写着 b_027#pt_01，块却叫 b_012，点回去听就失联。
        // 所以合并之后必须按最终顺序重编号，让 uid 的块前缀永远等于它所在的 block_id。
        val finalBlocks = dropEmptyShells(blocks, lineSegIds).mapIndexed { i, b ->
            val nid = "b_" + (i + 1).toString().padStart(3, '0')
            b.copy(
                id = nid,
                points = b.points.mapValues { (k, p) -> p.copy(uid = nid + "#" + k) }
            )
        }
        val finalLocked = mergedLocked

        return Out(
            schemaVersion = SCHEMA_VERSION,
            boundaryPolicy = BOUNDARY_POLICY,
            // 有锁定块时，新算的块已逐点并入，不再单列（重复展示等于给用户看两张表）
            blocks = if (finalLocked.isEmpty()) finalBlocks else emptyList(),
            unclearPool = unclear,
            protectedTerms = found.toList(),
            termViolations = violations,
            overlapSegs = overlap,
            pending = stillPending,
            unclearItems = unclearItems,
            resolved = resolvedIds,
            facts = factItems,
            // 用户锁定的块原样带出：自动流程可以重算别的，但绝不动它
            lockedBlocks = finalLocked,
            actionItems = line.actions,
            issues = line.issues,
            decisionItems = line.decisions
        )
    }

    /**
     * 仲裁：**先由语义标签定候选集，再在候选集内按冻结优先级排**。
     * 这一点最初我理解错了 —— 若按"全局谁先满足谁赢"，"电芯62%/结构件18%"会被
     * compare_table 抢走，而它明明是构成占比。优先级是候选集内的排序，不是短路开关。
     *
     * 硬熔断：有效点 < 2 一律 fallback_card，不管前面多像。
     */
    /**
     * v0.4 空壳卡门禁。
     *
     * 真实语料里 74 个块有 38 个（51%）一个数据点都没有，前端会渲染成
     * 标题写着"其他要点"、点开什么都没有的空卡。用户不会觉得"这段没信息"，
     * 只会觉得产品坏了。
     *
     * 规则：一个块如果既没有数值点、其区间内也没有挂在 action/issue/decision 上的句子，
     * 它就没有资格独立占一张卡 —— 并进相邻块，只保留它覆盖的 seg 区间，
     * 让那段原文依然能在相邻卡片的"原文回看"里被找到，信息一点没丢。
     */
    private fun segNum(id: String): Int =
        id.filter { it.isDigit() }.toIntOrNull() ?: 0

    private fun dropEmptyShells(
        blocks: List<Block>,
        lineSegIds: Set<String>
    ): List<Block> {
        if (blocks.isEmpty()) return blocks
        val lineNums = lineSegIds.map { segNum(it) }.toSortedSet()

        fun meaningful(b: Block): Boolean {
            if (b.points.isNotEmpty()) return true
            // 只有"这一块里确实抽出了东西"才算有内容。
            // 早前这里给强标签（quote/lead/risk）留过免死通道，结果是
            // 一批只有标签、点开什么都没有的块被保留下来，空壳率压不下去。
            // 交期/卡点这类句子现在由 issue 线接住，不再需要这条通道。
            val from = segNum(b.segRange.firstOrNull() ?: return false)
            val to = segNum(b.segRange.lastOrNull() ?: return false)
            return lineNums.any { it in from..to }
        }

        val out = ArrayList<Block>()
        var head: Block? = null          // 开头连续的空块，攒着并入后面第一个有内容的块
        var absorbed = 0

        blocks.forEach { b ->
            if (meaningful(b)) {
                val h = head
                if (h != null) {
                    out.add(
                        b.copy(
                            segRange = listOf(h.segRange.first(), b.segRange.last()),
                            tags = (h.tags + b.tags).distinct()
                        )
                    )
                    head = null
                } else {
                    out.add(b)
                }
            } else {
                // 空块：先尝试并进前一块；前面没有就攒着给后一块
                if (out.isNotEmpty()) {
                    val prev = out.removeAt(out.size - 1)
                    out.add(
                        prev.copy(
                            segRange = listOf(prev.segRange.first(), b.segRange.last()),
                            tags = (prev.tags + b.tags).distinct()
                        )
                    )
                    absorbed++
                } else {
                    head = if (head == null) b else head!!.copy(segRange = listOf(head!!.segRange.first(), b.segRange.last()))
                    absorbed++
                }
            }
        }
        // 整场都没有内容时，至少留一张卡，不能把会议变成空白
        if (out.isEmpty()) head?.let { out.add(it) }
        if (absorbed > 0) println("[空壳门禁] 吸收空块 $absorbed 个，${blocks.size} -> ${out.size}")
        return out
    }

    private fun arbitrate(tags: List<String>, pts: List<Point>): String {
        if (pts.size < 2) return Fig.FALLBACK
        val whoDistinct = pts.map { it.who }.distinct().size
        val unitDistinct = pts.map { it.unit }.distinct().size
        val times = pts.count { it.who.matches(Regex(".*(月|季|周|年|旬|号|日).*")) }
        val pct = pts.count { it.unit == "%" }
        val score = pts.count { it.unit == "分" }

        // ① 时间序列最高优先：只要主体是时间刻度，无论标签是什么都归它
        if (times >= 2) return Fig.BAR
        // ② 语义标签定候选集
        if (tags.contains("cost") && pct >= 2) return Fig.RING
        if (tags.contains("score") && score >= 2) return Fig.MATRIX
        // ③ 无明确语义时，按冻结优先级兜底
        if (whoDistinct >= 2 && unitDistinct == 1) return Fig.CMP
        if (pct >= 2) return Fig.RING
        if (score >= 2) return Fig.MATRIX
        if (whoDistinct >= 2) return Fig.CMP
        return Fig.FALLBACK
    }

    private fun titleOf(tags: List<String>, firstText: String): String {
        val map = mapOf(
            "quote" to "价格与报价", "lead" to "交期与排产", "cost" to "成本构成",
            "score" to "评分与取舍", "risk" to "风险与卡点", "action" to "待办事项",
            "small" to "上下文", "misc" to "其他要点"
        )
        return map[tags.firstOrNull() ?: "misc"] ?: firstText.take(12)
    }
}







