package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.BulletListBlock
import com.paoge.hearassist.selfcheck.summary.MetaBlock
import com.paoge.hearassist.selfcheck.summary.StickyNoteBlock
import com.paoge.hearassist.selfcheck.summary.SummaryBlock
import com.paoge.hearassist.selfcheck.summary.TimelineBlock
import com.paoge.hearassist.selfcheck.summary.TimelineNode as BlockTimelineNode
import com.paoge.hearassist.selfcheck.summary.TitleBlock

/**
 * Phase 4 · 离线结构化规则引擎（严禁本地大模型，手机算力不支撑）
 *
 * 职责：把 final 字幕段 → 商务纪要三件套（头图摘要 / 核心议题 / 章节时间轴）。
 *
 * 设计原则（2026-12-04 真实语料校准后的版本）：
 *  1. 纯函数、无 IO、无网络，可任意线程调用；
 *  2. **领域词优先于统计**：口语 ASR 文本里"东西/自己/然后"频次最高，纯频次 n-gram 必然翻车，
 *     因此先用制造/模具/外贸词表锁定实体，词表不足才退回 n-gram 兜底；
 *  3. **标题必须诚实**：没有"X到访"这种结构就写"加工细节确认：厚度 · 双线"，
 *     绝不编造"借投模把锂电工具做起来"这类大模型式的漂亮话；
 *  4. 提取不到完整图谱时优雅降级（hasContent=false），绝不凭空捏造数据成图；
 *  5. 只读 displayText，不碰 rawText（不可变红线）。
 */
object StructureEngine {

    // ==================== 数据模型 ====================

    enum class BriefIcon { DRILL, BATTERY, MOLD, GEAR, RULER, PRICE, HANDSHAKE, TIME }

    data class TimelineNode(val timeLabel: String, val text: String, val source: String = "")

    data class Briefing(
        /** 分类小标签，如「制造 · 加工确认」 */
        val categoryTag: String = "",
        /** 大字标题 */
        val headline: String = "",
        /** 2 行内摘要导语 */
        val summary: String = "",
        /** 便利贴小标题：「这次要谈」或「本场关键词」 */
        val topicLabel: String = "",
        /** 核心议题（3 个以内） */
        val topics: List<String> = emptyList(),
        /** 按关键词匹配的线框图标阵列（3–4 个） */
        val icons: List<BriefIcon> = emptyList(),
        /** 章节标签，如「PART 01 · 来意」 */
        val partLabel: String = "",
        val partTitle: String = "",
        /** 纵向时间轴节点（仅在抓到真实时间点时有值） */
        val nodes: List<TimelineNode> = emptyList(),
        /** 无时间轴时的兜底：按信息密度挑出的关键句（保证 PART 卡不空） */
        val keyPoints: List<String> = emptyList(),
        /** 是否已具备可渲染内容（false → UI 走占位，不画假图） */
        val hasContent: Boolean = false
    )

    // ==================== 词表 ====================

    /** 意图词：命中即认为用户在"点题"，后续是真正的议题枚举 */
    private val INTENT_WORDS = listOf(
        "这次要谈", "这次主要", "重点是", "主要是", "来意是", "今天来", "想跟你谈",
        "想谈一下", "主要是想", "要谈的", "主要是来", "这次来"
    )

    /**
     * 时间/阶段词（只收真正的时间点，不收「先/然后/最后」这类连接词）。
     * 2026-12-04 真实语料校准：连接词作节点标签毫无信息量，抓出来的句子也多是口水话，
     * 宁可不出时间轴，改用「关键要点」列表兜底。
     */
    private val TIME_REGEX = Regex(
        "(两年前|三年前|一年多前|前年|去年|今年|明年|后年|上一批|下一批|" +
            "第一批|第二批|首批|首单|上半年|下半年|上个月|下个月|月底|年初|年底|20[0-9]{2}年)"
    )

    /** 带单位的数值（制造/外贸场景的硬信息，含金量高于任何形容词） */
    private val NUM_UNIT = Regex(
        "[一二三四五六七八九十百千万两0-9]+(?:厘米|毫米|公分|米|mm|cm|元|块|万|千|个|套|件|天|周|年|月|批|孔|刀)"
    )

    /** 制造 / 模具 / 五金 / 外贸领域词（长度优先匹配，避免「刀」吃掉「锯齿刀」） */
    private val DOMAIN_WORDS = listOf(
        "厚度", "双线", "间距", "宽度", "长度", "直径", "深度", "斜度", "角度",
        "锯齿刀", "专线刀", "圆刀", "刀模", "刀口", "刀距", "刀宽",
        "直角", "斜角", "圆角", "倒角", "折弯", "冲压", "开料", "下料", "剪板",
        "焊接", "打磨", "抛光", "喷涂", "电镀", "氧化", "淬火", "热处理", "回火",
        "公差", "精度", "光洁度", "变形", "裂纹", "毛刺", "孔位", "打孔", "钻孔", "攻牙",
        "螺纹", "卡尺", "千分尺", "塞尺", "图纸", "样板", "数模", "三维图", "二维图",
        "样品", "打样", "试模", "试产", "量产", "小批", "中批", "大货", "首批",
        "模具", "模架", "型腔", "型芯", "顶针", "浇口", "流道", "冷却", "水路", "模具费", "开模", "投模",
        "钢材", "铝材", "不锈钢", "亚克力", "塑料", "尼龙", "硅胶", "板材", "料厚", "材质",
        "五金", "配件", "组装", "装配", "包装", "出货", "发货", "物流", "库存", "产能", "产线",
        "交期", "排产", "加急", "拖期", "延期",
        "报价", "单价", "成本", "毛利", "折扣", "账期", "付款", "定金", "尾款", "发票", "含税", "不含税",
        "合同", "订单", "采购", "供应商", "客户", "验厂", "认证", "质检", "抽检", "合格", "返工", "报废",
        "工艺", "加工", "机加工", "车床", "铣床", "磨床", "钻床", "激光", "折弯机", "流水线",
        "锂电", "电钻", "角磨", "扳手", "电池", "电机", "齿轮", "轴承", "外壳", "塑件", "冲压件", "铸件", "锻件",
        "专业级", "工业级", "民用级", "定位", "渠道", "品牌", "代工", "贴牌"
    ).sortedByDescending { it.length }

    /** 口语虚词：n-gram 兜底时必须剔除，否则"东西/自己/然后"会霸榜 */
    private val STOP_CHARS = "的了是我你他她它们这那就也都很太啊嗯呃嘛吧呢个不有在会要能对说走来到去上下里外和跟与把被给让使得地着过还又再才只哎额哦呀啦哈么什怎样些点样如果因为所以然后比如意思明白知道时候东西问题自己感觉可能应该真的确实比较稍微有点一直已经好像反正其实当然本来首先另外同时目前现在大家我们你们他们".toSet()

    // ==================== 主入口 ====================

    /**
     * 共享提取核心（Phase 5-A）：旧路径 build() 与新路径 buildBlocks() 都走这里。
     * 这是「双态语义等价」的结构性保证 —— 两条路径消费同一份 displayText、
     * 调用同一套提取函数，区别只在「输出数据形状」与「渲染组件入口」。
     * 本棒不修改任何提取规则，只是把原有 build() 的计算过程原样抽到这里。
     */
    private data class Computed(
        val scene: Scene,
        val topics: List<String>,
        val topicLabel: String,
        val nodes: List<TimelineNode>,
        val keys: List<String>,
        val icons: List<BriefIcon>,
        val headline: String,
        val summary: String,
        val partTitle: String,
        val ready: Boolean
    )

    private fun toSentences(texts: List<String>): List<String> =
        texts.map { it.trim() }
            .filter { it.length >= 2 }
            .flatMap { splitSentences(it) }
            .filter { it.length >= 2 }

    private fun compute(texts: List<String>, sessionTitle: String, theirCompany: String): Computed? {
        val sentences = toSentences(texts)
        if (sentences.size < 3) return null
        val fullText = sentences.joinToString("")
        if (fullText.length < 24) return null

        val intent = extractIntentTopics(sentences)
        val topics = intent ?: domainTop(fullText, 3).ifEmpty { ngramTop(fullText, 3) }
        val topicLabel = if (intent != null) "这次要谈" else "本场关键词"
        val nodes = extractTimeline(sentences)
        val keys = extractKeyPoints(sentences, nodes)
        val scene = detectScene(fullText)
        val headline = buildHeadline(scene, topics, sessionTitle, theirCompany, sentences)
        val summary = buildSummary(sentences)
        val icons = matchIcons(fullText, topics)
        val partTitle = firstPartTitle(sentences)

        // 兜底红线：只要有 3 句以上真实内容，就必须给出可看的头图 + 关键词，
        // 宁可标签朴素，也不留白屏（留白等于告诉用户"这东西没用"）。
        val ready = topics.isNotEmpty() || nodes.isNotEmpty() || keys.isNotEmpty()
        return Computed(scene, topics, topicLabel, nodes, keys, icons, headline, summary, partTitle, ready)
    }

    /**
     * v0.3 主链路：只取结构引擎的"头部文本"这一半，供 SemanticEngine 的图元那一半合并。
     *
     * 为什么只取头部：StructureEngine 的强项是标题/导语/关键词/时间轴这些**文字骨架**，
     * 图元判断已经交给 SemanticEngine。两边各管一段，谁也不改写对方的东西。
     * 内容不够（不足 3 句 / 不足 24 字）时返回空头，UI 走占位——
     * 这跟原来 build() 的口径一致：没料就不画。
     */
    data class HeadText(
        val headline: String = "",
        val summary: String = "",
        val topicLabel: String = "",
        val topics: List<String> = emptyList(),
        val partTitle: String = "",
        val ready: Boolean = false
    )

    fun headOf(
        displayTexts: List<String>,
        sessionTitle: String = "",
        theirCompany: String = ""
    ): HeadText {
        val c = compute(displayTexts, sessionTitle, theirCompany) ?: return HeadText()
        if (!c.ready) return HeadText()
        return HeadText(c.headline, c.summary, c.topicLabel, c.topics, c.partTitle, true)
    }

    /** 旧路径入口（useBlockPipeline=false）：完整保留，逻辑与改造前逐字等价。 */
    fun build(
        segments: List<SelfCheckRepository.CaptionSegment>,
        sessionTitle: String = "",
        theirCompany: String = ""
    ): Briefing {
        if (segments.isEmpty()) return Briefing()
        val texts = segments.sortedBy { it.atMs }.map { it.text }
        val c = compute(texts, sessionTitle, theirCompany) ?: return Briefing()
        return Briefing(
            categoryTag = if (c.ready) c.scene.tag else "",
            headline = if (c.ready) c.headline else "",
            summary = if (c.ready) c.summary else "",
            topicLabel = if (c.ready) c.topicLabel else "",
            topics = if (c.ready) c.topics else emptyList(),
            icons = if (c.ready) c.icons else emptyList(),
            partLabel = if (c.ready) "PART 01 · 来意" else "",
            partTitle = if (c.ready) c.partTitle else "",
            nodes = if (c.ready) c.nodes else emptyList(),
            keyPoints = if (c.ready) c.keys else emptyList(),
            hasContent = c.ready
        )
    }

    /**
     * 新路径入口（useBlockPipeline=true）：消费已归一化的 displayText 列表，
     * 产出标准化 SummaryBlock 列表。提取不到有效结构返回 emptyList()（UI 平滑降级，不造假）。
     *
     * S1 映射：time ← timeLabel，content ← text 原样，label ← 空串（绝不截字编造）。
     * S2 映射：iconKeys ← BriefIcon.name（渲染层复用 drawBriefIcon）。
     * 有真实时间点 → TimelineBlock；无时间点但有要点 → BulletListBlock（与旧版降级策略一致）。
     */
    fun buildBlocks(
        displayTexts: List<String>,
        sessionTitle: String = "",
        theirCompany: String = ""
    ): List<SummaryBlock> {
        val c = compute(displayTexts, sessionTitle, theirCompany) ?: return emptyList()
        if (!c.ready) return emptyList()
        val out = mutableListOf<SummaryBlock>()
        out += MetaBlock(id = "meta", categoryTag = c.scene.tag)
        out += TitleBlock(id = "title", title = c.headline, summary = c.summary)
        out += StickyNoteBlock(
            id = "sticky",
            topics = c.topics,
            iconKeys = c.icons.map { it.name },
            label = c.topicLabel   // 与旧路径共用 compute 的 topicLabel，保证双态便利贴小标题逐字一致
        )
        // 5C-08：解除「单 PART」硬编码（原来 partIndex 写死 1，无论内容多少都只有一个 PART）。
        // 两条路径都渲染、编号连续：先出时间轴 PART，再出要点 PART。
        // 关键修复：以前 nodes 非空时 keys 被整段丢弃，没抓到时间词的话就永远进不了纪要。
        // 每 3 条一组切块；第一块沿用首句标题，后续块标题取自时间标签或首条内容摘要，全部来自原文。
        var partIdx = 0
        if (c.nodes.isNotEmpty()) {
            c.nodes.chunked(3).forEach { group ->
                partIdx++
                out += TimelineBlock(
                    id = if (partIdx == 1) "timeline" else "timeline$partIdx",
                    partIndex = partIdx,
                    partTitle = if (partIdx == 1) c.partTitle
                    else partTitleOf(group.first().timeLabel, group.first().text),
                    nodes = group.map { BlockTimelineNode(it.timeLabel, "", it.text) }
                )
            }
        }
        // 2026-12-05：要点块只在「没抓到任何时间点」时兜底。
        // 5C-08 的本意是"没抓到时间词的话就永远进不了纪要"，指的是 nodes 为空的情况；
        // 而旧路径 BriefingPanel 在 nodes 非空时只画时间轴、忽略 keyPoints。
        // 新路径原来无条件叠加要点块，导致同一场纪要里时间轴讲过的内容再讲一遍
        // （StructureBlockAdapterTest 两条红灯即此），现与旧口径对齐。
        if (c.nodes.isEmpty() && c.keys.isNotEmpty()) {
            c.keys.chunked(3).forEach { group ->
                partIdx++
                out += BulletListBlock(
                    id = if (partIdx == 1) "bullets" else "bullets$partIdx",
                    partIndex = partIdx,
                    partTitle = if (partIdx == 1) c.partTitle else partTitleOf("", group.first()),
                    items = group
                )
            }
        }
        return out
    }

    /**
     * 5C-08：后续 PART 的短标题。
     * 有时间标签直接用（「去年」「首批」这类本身就是章节线索）；
     * 没有就把该组首条内容压成 12 字短标题，宁短勿编。
     */
    private fun partTitleOf(timeLabel: String, text: String): String {
        if (timeLabel.isNotBlank()) return timeLabel
        val t = text.trim().trim('，', ',', '。', '；', ';', '：', ':')
        return if (t.length <= 12) t else t.take(12) + "…"
    }

    // ==================== 分句 ====================

    private fun splitSentences(text: String): List<String> =
        text.split(Regex("[。！？；\\n]"))
            .map { it.trim().trim(',', '，', '、', ' ') }
            .filter { it.isNotBlank() }

    // ==================== 议题 ====================

    /** 意图词路径：命中后取该句（必要时并入下一句），按顿号逗号切成 2–3 个议题 */
    private fun extractIntentTopics(sentences: List<String>): List<String>? {
        for ((i, s) in sentences.withIndex()) {
            val hit = INTENT_WORDS.firstOrNull { s.contains(it) } ?: continue
            val after = s.substringAfter(hit).trim().trim('：', ':', '，', ',')
            val parts = splitTopicCandidates(after)
            if (parts.size >= 2) return parts.take(3)
            if (i + 1 < sentences.size) {
                val merged = splitTopicCandidates(after + "，" + sentences[i + 1])
                if (merged.size >= 2) return merged.take(3)
            }
        }
        return null
    }

    private fun splitTopicCandidates(text: String): List<String> =
        text.split(Regex("[、，,和及与/]"))
            .map {
                it.trim()
                    .trim('。', '！', '？', '：', ':')
                    .replace(Regex("^(要谈|谈|就是|主要是|还有|以及|这次)"), "")
                    .trim()
            }
            .filter { it.length in 2..14 && it.none { ch -> ch in STOP_CHARS } }

    /** 领域词频次 Top（词表优先，宁精不滥） */
    private fun domainTop(fullText: String, k: Int): List<String> {
        val scored = DOMAIN_WORDS.map { it to countOccur(fullText, it) }
            .filter { it.second > 0 }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second * 10 + it.first.length }.thenByDescending { it.first.length })
        val out = mutableListOf<String>()
        for ((w, _) in scored) {
            if (out.any { it.contains(w) }) continue   // 「刀」不覆盖「锯齿刀」，长词优先已排序
            out += w
            if (out.size >= k) break
        }
        return out
    }

    /** n-gram 兜底：只在领域词不足时使用，强停用字过滤 + 至少出现 2 次 */
    private fun ngramTop(fullText: String, k: Int): List<String> {
        val cnt = HashMap<String, Int>()
        for (n in 2..4) {
            var i = 0
            while (i + n <= fullText.length) {
                val w = fullText.substring(i, i + n)
                if (w.none { it in STOP_CHARS } && w.all { it in '\u4e00'..'\u9fa5' }) {
                    cnt[w] = (cnt[w] ?: 0) + 1
                }
                i++
            }
        }
        val sorted = cnt.entries
            .filter { it.value >= 2 }
            .sortedWith(compareByDescending<Map.Entry<String, Int>> { it.value }.thenByDescending { it.key.length })
        val out = mutableListOf<String>()
        for (e in sorted) {
            if (out.any { it.contains(e.key) || e.key.contains(it) }) continue
            out += e.key
            if (out.size >= k) break
        }
        return out
    }

    private fun countOccur(s: String, sub: String): Int {
        var c = 0
        var i = s.indexOf(sub)
        while (i >= 0) { c++; i = s.indexOf(sub, i + sub.length) }
        return c
    }

    // ==================== 时间轴 ====================

    private fun extractTimeline(sentences: List<String>): List<TimelineNode> {
        val out = mutableListOf<TimelineNode>()
        for (s in sentences) {
            val m = TIME_REGEX.find(s) ?: continue
            val label = m.value
            // 「先 / 然后 / 最后」这类词太泛，必须限定在短句里才当节点，否则满屏都是"先"
            if (label in setOf("先", "然后", "最后", "之前", "后来", "接下来") && s.length > 30) continue
            if (out.any { it.timeLabel == label }) continue
            val body = s.replace(label, "").trim().trim('，', ',', '。', '：', ':')
            if (body.length < 4) continue
            // 5C-08：原来截断 42 字、满 4 条就停，会议一长后半段全丢。放宽到 80 字 / 12 条。
            out += TimelineNode(label, body.take(80), s)
            if (out.size >= 12) break
        }
        return out
    }

    /**
     * 关键要点（无时间轴时的兜底）。
     * 打分：带单位数值 +4（硬信息）｜领域词命中 +1/个（上限 3）｜长度在 8–40 之间 +1。
     * 只做排序不做改写 —— 原句照搬，避免规则引擎"编话"。
     */
    private fun extractKeyPoints(sentences: List<String>, nodes: List<TimelineNode>): List<String> {
        // 5C-08：以前拿「节点正文」和「原始整句」做字符串比对，两者永远不相等
        // （节点正文剥掉了时间词），导致同一句话在 PART 01 和 PART 02 各出现一次。
        // 现在节点自带 source 原句，直接按原句精确排除，不再依赖任何模糊匹配。
        // 2026-12-05：精确比对仍有漏网——splitSentences 会把一句拆成几段，
        // 节点存的是完整原句，keys 候选只是它的一个子串，`!in used` 判不出来，
        // 于是"同模投模这块要一次性谈开"在时间轴和要点里各出现一次。
        // 加一条包含关系：候选若是某节点原句的一部分，视为已被时间轴消费。
        val usedList = nodes.map { it.source }.filter { it.isNotBlank() }
        val used = usedList.toSet()
        val scored = sentences
            .asSequence()
            .filter { s -> s.length in 6..52 && s !in used }
            .filter { s -> usedList.none { it.contains(s) } }
            .map { s ->
                var score = 0
                if (NUM_UNIT.containsMatchIn(s)) score += 4
                val domainHits = DOMAIN_WORDS.count { s.contains(it) }.coerceAtMost(3)
                score += domainHits
                if (s.length in 8..40) score += 1
                s to score
            }
            .filter { it.second > 0 }
            .sortedByDescending { it.second }
            .map { it.first }
            .distinct()
            .toList()

        // 同一要点被多次提及会挤占版面：以首字 6 字的相似度粗去重
        val out = mutableListOf<String>()
        for (s in scored) {
            val head = s.take(6)
            if (out.any { it.take(6) == head }) continue
            out += s
            // 5C-08：原来最多 3 条，内容一多就只剩三条。放宽到 9 条，够切三个 PART。
            if (out.size >= 9) break
        }
        return out
    }

    // ==================== 场景与头图 ====================

    private data class Scene(val tag: String, val title: String, val icon: BriefIcon)

    private fun detectScene(t: String): Scene {
        val rules = listOf(
            Triple("制造 · 加工确认", "加工细节确认", listOf("厚度", "间距", "公差", "图纸", "尺寸", "刀", "孔", "工艺", "加工")),
            Triple("商务 · 价格洽谈", "价格条款沟通", listOf("报价", "单价", "成本", "折扣", "毛利", "含税", "账期", "付款")),
            Triple("供应链 · 交期", "交期与供应", listOf("交期", "排产", "库存", "发货", "出货", "物流", "产能")),
            Triple("制造 · 打样试产", "打样与试产", listOf("打样", "样品", "试模", "试产", "首批")),
            Triple("制造 · 模具", "模具方案洽谈", listOf("投模", "开模", "模具", "模架", "型腔")),
            Triple("质量 · 验厂认证", "认证与质检", listOf("认证", "验厂", "质检", "抽检", "合格", "返工")),
            Triple("商务 · 订单采购", "订单与采购", listOf("订单", "采购", "下单", "数量", "合同")),
            Triple("合作 · 客户沟通", "合作沟通", listOf("合作", "客户", "供应商", "长期", "渠道", "品牌"))
        )
        val best = rules
            .map { r -> r to r.third.count { t.contains(it) } }
            .maxByOrNull { it.second }
        return if (best != null && best.second > 0) {
            val icon = when (best.first.first.substringBefore(" · ")) {
                "制造" -> BriefIcon.MOLD
                "商务" -> BriefIcon.PRICE
                "供应链" -> BriefIcon.TIME
                "质量" -> BriefIcon.RULER
                else -> BriefIcon.HANDSHAKE
            }
            Scene(best.first.first, best.first.second, icon)
        } else {
            Scene("会谈实录", "本次沟通要点", BriefIcon.HANDSHAKE)
        }
    }

    /**
     * 标题三档（全部诚实，不编故事）：
     *  ① 用户填了标题 → 直接用；
     *  ② 命中「X 到访 / X 来」→「X到访：议题1 · 议题2」；
     *  ③ 否则 →「场景名：议题1 · 议题2」。
     */
    private fun buildHeadline(
        scene: Scene,
        topics: List<String>,
        sessionTitle: String,
        theirCompany: String,
        sentences: List<String>
    ): String {
        val named = sessionTitle.takeIf { it.isNotBlank() && it != "未命名会谈" }
        if (named != null) return named.take(26)

        val visitRegex = Regex("([\\u4e00-\\u9fa5A-Za-z]{2,4})(?:到访|来访|来我们|过来|来工厂|来公司)")
        val who = visitRegex.find(sentences.joinToString(""))?.groupValues?.getOrNull(1)
            ?: theirCompany.takeIf { it.isNotBlank() }

        val tail = topics.take(2).joinToString(" · ")
        return when {
            who != null && tail.isNotBlank() -> "${who}到访：$tail"
            who != null -> "${who}到访"
            tail.isNotBlank() -> "${scene.title}：$tail"
            else -> scene.title
        }
    }

    private fun buildSummary(sentences: List<String>): String {
        val head = sentences.take(3).joinToString("，")
        return if (head.length <= 62) head else head.take(61) + "…"
    }

    private fun firstPartTitle(sentences: List<String>): String {
        val s = sentences.firstOrNull() ?: return ""
        return if (s.length <= 28) s else s.take(27) + "…"
    }

    // ==================== 图标匹配 ====================

    private fun matchIcons(fullText: String, topics: List<String>): List<BriefIcon> {
        val probe = fullText + topics.joinToString("")
        val rules = listOf(
            BriefIcon.DRILL to listOf("锂电钻", "电钻", "电动工具", "锂电"),
            BriefIcon.BATTERY to listOf("电池", "电池包", "续航", "电机"),
            BriefIcon.MOLD to listOf("投模", "开模", "模具", "型腔", "刀模"),
            BriefIcon.GEAR to listOf("齿轮", "轴", "机加工", "CNC", "车床"),
            BriefIcon.RULER to listOf("打孔", "孔", "尺寸", "卡尺", "厚度", "间距", "公差", "精度"),
            BriefIcon.PRICE to listOf("价格", "报价", "单价", "成本", "毛利"),
            BriefIcon.HANDSHAKE to listOf("合作", "客户", "供应商", "长期", "订单"),
            BriefIcon.TIME to listOf("交期", "周期", "排产", "交期", "出货")
        )
        val out = rules.filter { (_, keys) -> keys.any { probe.contains(it) } }
            .map { it.first }
            .distinct()
        val fallback = listOf(BriefIcon.GEAR, BriefIcon.HANDSHAKE, BriefIcon.TIME)
        return (out + fallback).distinct().take(4)
    }
}
