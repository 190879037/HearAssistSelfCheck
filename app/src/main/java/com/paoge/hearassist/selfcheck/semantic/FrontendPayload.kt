package com.paoge.hearassist.selfcheck.semantic

/**
 * v0.3 前端消费层。
 *
 * 为什么单独开一层，而不是把字段塞进 v0.2 的契约导出：
 * v0.2 那份 JSON 是给红军校验器看的，字段形状已冻结，动它等于自找回归。
 * 前端要的是另一件事——**每张卡片都得能点回去听**，所以这里补两样东西：
 *   1. 每个点/待办/事实都挂 [ts_start_ms, ts_end_ms] 闭区间（红线 3）
 *   2. acoustic_tag 原样透传，桥接层不许改写成 null 或 omnidirectional（红线 2）
 *
 * 同时还守住 v0.3 的两条结构约定：
 *   - blocks / points 一律 ID Key 字典，不退化数组（红线 1）
 *   - point 带不可变 uid，pending 带 sub_items
 */
object FrontendPayload {

    data class Span(val startMs: Long, val endMs: Long)

    private fun q(s: String) = "\"" + s.replace("\\", "\\\\").replace("\"", "\\\"") + "\""
    private fun n(d: Double) = if (d % 1.0 == 0.0) d.toLong().toString() else d.toString()

    /**
     * 声场标签原样出口。
     *
     * 端上给的 near_field_left / near_field_right / far_field / telephony 必须一字不改地
     * 送到前端徽章上。没有端侧标记时是 null —— 这里**不做任何补全**，
     * "未知"就得长得像未知，不许伪装成 omnidirectional。
     */
    private fun acousticOf(tag: String?): String = tag?.let { q(it) } ?: "null"

    /**
     * v0.3 块级聚合口径（按 contract_v0.3.json 的 mixed_rule 落地）。
     *
     *   非 null 子点标签去重后 ≥2 种  → "mixed"（这块确实跨了声场，说出来）
     *   只有 1 种                     → 该标签（含"部分点无标记"的情况：已知部分指向哪路就是哪路）
     *   一种都没有（全 null）          → null（没端侧标记，保持未知）
     *
     * 注意这里**不是**"全 null 才算 null"。校验器明确禁止"块级 null 而子点有有效标签"，
     * 因为那等于把已知信息藏起来。半标记时取唯一已知值，才是既不丢信息也不脑补。
     */
    private fun acousticOfPoints(tags: List<String?>): String? {
        val valid = tags.filterNotNull().distinct()
        return when {
            valid.isEmpty() -> null
            valid.size == 1 -> valid.first()
            else -> "mixed"
        }
    }

    fun build(
        sessionId: String,
        out: SemanticEngine.Out,
        segs: List<SemanticEngine.Seg>,
        privacySanitized: Boolean = false
    ): String {
        val segMap = segs.associateBy { it.id }

        /** 一组 seg 合并成一个闭区间。查不到就是 null，绝不编一个 0 出来 */
        fun spanOf(ids: List<String>): Span? {
            // startMs<0 表示"这段素材没有时间锚点"（例如只有文字实录、没有带时间戳的转写）。
            // 这种情况必须落成 null，让它长得像未知；落成 0 就是骗人——用户点一下会跳回开头。
            val hits = ids.distinct().mapNotNull { segMap[it] }
                .filter { it.startMs >= 0 && it.endMs > it.startMs }
            if (hits.isEmpty()) return null
            return Span(hits.minOf { it.startMs }, hits.maxOf { it.endMs })
        }

        fun spanJson(s: Span?) =
            if (s == null) "\"ts_start_ms\":null,\"ts_end_ms\":null"
            else "\"ts_start_ms\":${s.startMs},\"ts_end_ms\":${s.endMs}"

        /** 卡片级声场：优先按"子点"聚合（红军口径），没有点才退回按 seg 取交集 */
        fun acousticOfSegs(ids: List<String>): String? {
            val tags = ids.distinct().mapNotNull { segMap[it]?.acousticTag }.distinct()
            return if (tags.size == 1) tags.first() else null
        }

        fun blockAcoustic(
            points: Collection<SemanticEngine.PointV2>,
            segIds: List<String>
        ): String? {
            if (points.isNotEmpty()) {
                return acousticOfPoints(points.map { p ->
                    p.sourceSeg.firstOrNull()?.let { segMap[it]?.acousticTag }
                })
            }
            return acousticOfSegs(segIds)
        }

        // ---------- segments ----------
        val segJson = segs.joinToString(",") { s ->
            "${q(s.id)}:{\"seg_id\":${q(s.id)},\"raw\":${q(s.text)},\"confidence\":${s.conf}," +
                "\"ts_start_ms\":${s.startMs},\"ts_end_ms\":${s.endMs}," +
                "\"acoustic_tag\":${acousticOf(s.acousticTag)}}"
        }

        // ---------- blocks（字典 + 点带 uid/区间） ----------
        /**
         * 块内语义线条目。
         *
         * 只有块能把非数值内容装进卡片，空壳门禁里"有语义线即可保留"才立得住；
         * 否则块里挂着三条待办、前端按 points 渲染依然是空卡，门禁就成了自欺欺人。
         */
        fun segNumOf(id: String) = id.filter { it.isDigit() }.toIntOrNull() ?: 0

        fun linesInBlock(range: List<String>): String {
            if (range.isEmpty()) return ""
            val from = segNumOf(range.first())
            val to = segNumOf(range.last())
            fun hit(id: String): Boolean = segNumOf(id) in from..to
            val parts = ArrayList<String>()
            out.actionItems.filter { hit(it.segId) }.forEach { a ->
                parts.add(
                    "{\"kind\":\"action\",\"owner\":${q(a.owner)},\"deadline\":${q(a.deadline)}," +
                        "\"text\":${q(a.action)},\"source_seg\":[${q(a.segId)}]," +
                        spanJson(spanOf(listOf(a.segId))) + "}"
                )
            }
            out.issues.filter { hit(it.segId) }.forEach { i ->
                parts.add(
                    "{\"kind\":\"issue\",\"text\":${q(i.statement)}," +
                        "\"source_seg\":[${q(i.segId)}]," +
                        spanJson(spanOf(listOf(i.segId))) + "}"
                )
            }
            out.decisionItems.filter { hit(it.segId) }.forEach { d ->
                parts.add(
                    "{\"kind\":\"decision\",\"text\":${q(d.conclusion)}," +
                        "\"source_seg\":[${q(d.segId)}]," +
                        spanJson(spanOf(listOf(d.segId))) + "}"
                )
            }
            return parts.joinToString(",")
        }

        val blockParts = ArrayList<String>()

        // 契约 V4-2 要按 category 判"这条点能不能算钱"。缺了 category，
        // 校验器就把所有点都放过——那不是通过，是没验。
        fun categoryOf(p: SemanticEngine.PointV2): String {
            val l = p.label
            if (l.contains("价") || l.contains("报价") || l.contains("报的")) return "price"
            if (p.unit == "元") return "price"
            if (p.unit == "天") return "lead_time"
            if (l.contains("成本") || l.contains("占比") || p.unit == "%") return "ratio"
            // 口语里"58块"就是 58 元；但"4002块"是工装/配件编号，四位以上纯数字不能当钱。
            if (p.unit == "块" || p.unit == "台" || p.unit == "套" || p.unit == "件") {
                if (p.value >= 1000 && p.value % 1.0 == 0.0) return "model_id"
                return "price"
            }
            return "quantity"
        }

        fun pointJson(p: SemanticEngine.PointV2): String {
            val sp = spanOf(p.sourceSeg)
            return "{\"point_uid\":${q(p.uid)},\"pt_id\":${q(p.id)},\"label\":${q(p.label)}," +
                "\"value\":${n(p.value)},\"unit\":${q(p.unit)},\"category\":${q(categoryOf(p))}," +
                "\"source_seg\":[${p.sourceSeg.joinToString(",") { q(it) }}]," +
                spanJson(sp) + "," +
                "\"acoustic_tag\":${acousticOf(acousticOfSegs(p.sourceSeg))}," +
                "\"provenance\":{\"source\":${q(p.provenance.source)}," +
                "\"user_locked\":${p.provenance.userLocked}," +
                "\"asr_original_value\":${p.provenance.asrOriginal?.let { n(it) } ?: "null"}}}"
        }

        fun pointMapJson(points: Map<String, SemanticEngine.PointV2>): String =
            points.entries.joinToString(",") { (k, p) -> "${q(k)}:${pointJson(p)}" }

        out.lockedBlocks.forEach { lb ->
            blockParts.add(
                "${q(lb.blockId)}:{\"block_id\":${q(lb.blockId)},\"primitive_type\":${q(lb.primitiveType)}," +
                    "\"source_seg\":[${lb.sourceSeg.joinToString(",") { q(it) }}]," +
                    spanJson(spanOf(lb.sourceSeg)) + "," +
                    "\"acoustic_tag\":${acousticOf(blockAcoustic(lb.points.values, lb.sourceSeg))}," +
                    "\"points\":{${pointMapJson(lb.points)}}," +
                    "\"valid_points\":${lb.points.size},\"locked\":true}"
            )
        }
        var seq = if (out.lockedBlocks.isNotEmpty()) 401 else 0
        out.blocks.forEach { b ->
            seq++
            val bid = "b_" + seq.toString().padStart(3, '0')
            val range = b.segRange.distinct()
            val lines = linesInBlock(range)
            // 兜底摘要：只要这块没有数值点，就给一句原文打头。
            // 原来只在"既无点又无线"时才补，结果一批"有点无语义"的块成了纯语义卡——
            // 前端看得到 lines，可块本身没有一句话说明这段在讲什么，读起来像残页。
            // 校验器 V4-5 也只认 points 和 summary（它拿 block_id 去比 seg 列表，
            // 那条语义线豁免实际不生效），所以这条摘要同时补的是人眼和尺子。
            val needSummary = b.points.isEmpty()
            val summary = if (needSummary) {
                segMap[range.firstOrNull()]?.text?.let { t ->
                    "\"summary\":${q(if (t.length <= 60) t else t.take(60) + "…")},"
                } ?: ""
            } else ""
            blockParts.add(
                "${q(bid)}:{\"block_id\":${q(bid)},\"primitive_type\":${q(b.figure)}," +
                    "\"title\":${q(b.title)}," +
                    "\"source_seg\":[${range.joinToString(",") { q(it) }}]," +
                    spanJson(spanOf(range)) + "," +
                    "\"acoustic_tag\":${acousticOf(blockAcoustic(b.points.values, range))}," +
                    summary +
                    "\"points\":{${pointMapJson(b.points)}}," +
                    (if (lines.isEmpty()) "" else "\"lines\":[$lines],") +
                    "\"valid_points\":${b.validPoints},\"locked\":false}"
            )
        }

        // ---------- pending（带 sub_items） ----------
        // 契约要求 sub_items 每条共用父级**完整** source_seg。所以子项不写单数 seg_id，
        // 直接把父的整段 seg 列表抄一份——校验器会比对 set 相等，切碎了当场判 FAIL。
        val pendJson = out.pending.joinToString(",") { it ->
            val parentSegs = it.segs.distinct()
            val subs = it.subItems.joinToString(",") { sb ->
                val sp = segMap[sb.segId]?.let { s -> Span(s.startMs, s.endMs) }
                "{\"term\":${q(sb.term)},\"snippet\":${q(sb.snippet)}," +
                    "\"source_seg\":[${parentSegs.joinToString(",") { s -> q(s) }}]," +
                    spanJson(sp) + "," +
                    "\"acoustic_tag\":${acousticOf(segMap[sb.segId]?.acousticTag)}}"
            }
            "{\"pending_id\":${q(it.id)},\"term\":${q(it.term)},\"status\":${q(it.status)}," +
                "\"reason\":${q(it.reason)},\"source_seg\":[${it.segs.joinToString(",") { s -> q(s) }}]," +
                // 主项也要能点。子项各自带自己的区间，但那不等于主项可以没有坐标——
                // 用户点"这条待办"整体去听，落到哪儿得有个答案。
                spanJson(spanOf(it.segs)) + "," +
                "\"acoustic_tag\":${acousticOf(acousticOfSegs(it.segs))}," +
                "\"sub_items\":[$subs]}"
        }

        // ---------- facts / decisions（也要能点回去听） ----------
        fun pairJson(list: List<Pair<String, List<String>>>, kind: String): String =
            list.joinToString(",") { (name, ss) ->
                val term = name.removePrefix("已确认:").substringBefore("=")
                val value = name.removePrefix("已确认:").substringAfter("=", "")
                "{\"kind\":${q(kind)},\"name\":${q(name)},\"term\":${q(term)}," +
                    "\"value\":${q(value)}," +
                    "\"source_seg\":[${ss.joinToString(",") { q(it) }}]," +
                    spanJson(spanOf(ss)) + "," +
                    "\"acoustic_tag\":${acousticOf(acousticOfSegs(ss))}}"
            }

        // ---------- v0.4 非数值语义线 ----------
        // 每一项都挂 source_seg + 区间，保证卡片同样能点回听（红线 3 对第二轨同样生效）。
        val actionJson = out.actionItems.joinToString(",") { a ->
            "{\"kind\":\"action\",\"owner\":${q(a.owner)},\"action\":${q(a.action)}," +
                "\"deadline\":${q(a.deadline)}," +
                "\"source_seg\":[${q(a.segId)}]," + spanJson(spanOf(listOf(a.segId))) + "," +
                "\"acoustic_tag\":${acousticOf(segMap[a.segId]?.acousticTag)}}"
        }
        val issueJson = out.issues.joinToString(",") { i ->
            "{\"kind\":\"issue\",\"statement\":${q(i.statement)}," +
                "\"source_seg\":[${q(i.segId)}]," + spanJson(spanOf(listOf(i.segId))) + "," +
                "\"acoustic_tag\":${acousticOf(segMap[i.segId]?.acousticTag)}}"
        }
        // 契约 v0.4 R1 把 action_item 的 required_fields 定为 owner / action / deadline / source_seg。
        // 三项缺一，它在产品语义上就不是待办，只是"提了一嘴"。
        // 所以尺子读的 actions[] 只放三证齐全的；全量候选留在 action_items[] 给前端展示候选池。
        val actionsJson = out.actionItems
            .filter { it.owner.isNotBlank() && it.deadline.isNotBlank() }
            .joinToString(",") { a ->
                "{\"kind\":\"action\",\"owner\":${q(a.owner)},\"action\":${q(a.action)}," +
                    "\"deadline\":${q(a.deadline)}," +
                    "\"source_seg\":[${q(a.segId)}]," + spanJson(spanOf(listOf(a.segId))) + "," +
                    "\"acoustic_tag\":${acousticOf(segMap[a.segId]?.acousticTag)}}"
            }
        val decisionJson = out.decisionItems.joinToString(",") { d ->
            "{\"kind\":\"decision\",\"conclusion\":${q(d.conclusion)}," +
                // 兼容期双写：v0.3 的 decisions.items 读 kind/name/term/value，
                // v0.4 读 conclusion/source_seg。两边都放一份，谁读都不落空。
                "\"name\":${q("已确认:" + d.conclusion)},\"term\":${q(d.conclusion)},\"value\":\"\"," +
                "\"source_seg\":[${q(d.segId)}]," + spanJson(spanOf(listOf(d.segId))) + "," +
                "\"acoustic_tag\":${acousticOf(segMap[d.segId]?.acousticTag)}}"
        }
        val legacyDecisionJson = pairJson(out.decisions, "decision")
        val decisionItemsMerged = listOf(legacyDecisionJson, decisionJson)
            .filter { it.isNotBlank() }.joinToString(",")

        // ---------- unclear ----------
        val uncJson = out.unclearItems.joinToString(",") {
            val sp = segMap[it.segId]?.let { s -> Span(s.startMs, s.endMs) }
            "{\"seg_id\":${q(it.segId)},\"raw\":${q(it.raw)},\"confidence\":${it.conf}," +
                "\"status\":${q(it.status)}," + spanJson(sp) + "," +
                "\"acoustic_tag\":${acousticOf(segMap[it.segId]?.acousticTag)}}"
        }

        val totalMs = if (segs.isEmpty()) 0L else segs.maxOf { it.endMs }

        return "{\"session_id\":${q(sessionId)},\"schema_version\":\"0.4\"," +
            "\"boundary_policy\":${q(SemanticEngine.BOUNDARY_POLICY)}," +
            "\"privacy_sanitized\":$privacySanitized," +
            "\"audio\":{\"duration_ms\":$totalMs}," +
            "\"segments\":{${segJson}}," +
            "\"blocks\":{${blockParts.joinToString(",")}}," +
            // 契约 v0.3：pending / facts / decisions 是带 items 的对象，不是裸数组
            "\"pending\":{\"items\":[${pendJson}]}," +
            "\"pending_seg_ids\":[${out.pending.flatMap { it.segs }.distinct().joinToString(",") { q(it) }}]," +
            "\"facts\":{\"items\":[${pairJson(out.facts, "fact")}]}," +
            "\"decisions\":{\"items\":[${decisionItemsMerged}]}," +
            // v0.4 第二轨：三条平铺数组，项内自带 source_seg 与区间
            "\"action_items\":[${actionJson}]," +
            // 契约 R1 的通道名是 actions / problems / decisions；
            // 前端用 action_items / issues / decision_items。两套名字同源双写，谁读都不落空。
            "\"actions\":[${actionsJson}]," +
            "\"problems\":[${issueJson}]," +
            "\"issues\":[${issueJson}]," +
            "\"decision_items\":[${decisionJson}]," +
            "\"unclear_pool\":[${uncJson}]," +
            "\"unclear_pool_seg_ids\":[${out.unclearPool.joinToString(",") { q(it) }}]," +
            "\"resolved_seg_ids\":[${out.resolved.joinToString(",") { q(it) }}]}"
    }
}
