package com.paoge.hearassist.selfcheck.semantic

/**
 * V4-P3 纪要导出三件套：`{双语 transcript, action_items, decisions}`，Markdown + JSON 双格式。
 *
 * **定位：候选补丁（candidate），本轮只落数据层与序列化，不接导出 UI、不进验收线。**
 * 蓝军的要求是"做 lines[] 渲染时预留导出结构，避免二次返工"——所以这里的形状
 * 直接对齐 lines[] 用的那份语义线：同一份数据，卡上怎么显示，导出就怎么落盘，
 * 不存在"界面看到三条、导出只有两条"。
 *
 * 为什么单独成型而不复用 FrontendPayload：那个是**前端渲染契约**（带 span、声场、
 * provenance 等 UI 才需要的字段），导出件是**给人读的纪要**，要的是干净、可直接粘进邮件/
 * 项目管理系统。两者共用 [SemanticIndex] 的归属判断，但产物各管各的。
 */
object SemanticsExport {

    data class TranscriptLine(
        val segId: String,
        val tsStartMs: Long,
        val tsEndMs: Long,
        val text: String,
        val acousticTag: String?
    )

    data class ActionItem(
        val owner: String,
        val action: String,
        val deadline: String,
        val segId: String,
        val tsStartMs: Long,
        /**
         * 三证是否齐全（owner + deadline）。
         * 契约 V4-1 只认齐全的才算 action_item，但导出件保留候选并显式标注，
         * 让人自己判断"这句是承诺还是随口一提"——比引擎替他筛掉更诚实。
         */
        val complete: Boolean
    )

    data class DecisionItem(
        val conclusion: String,
        val segId: String,
        val tsStartMs: Long
    )

    data class ExportBundle(
        val sessionId: String,
        val transcript: List<TranscriptLine>,
        val actionItems: List<ActionItem>,
        val decisions: List<DecisionItem>
    ) {
        fun toJson(): String = buildString {
            append("{")
            append("\"schema\":\"export/0.4-P3\",")
            append("\"session_id\":\"").append(esc(sessionId)).append("\",")
            append("\"transcript\":[")
            append(transcript.joinToString(",") { t ->
                "{\"seg_id\":\"${esc(t.segId)}\",\"ts_start_ms\":${t.tsStartMs}," +
                    "\"ts_end_ms\":${t.tsEndMs},\"text\":\"${esc(t.text)}\"," +
                    "\"acoustic_tag\":${t.acousticTag?.let { "\"${esc(it)}\"" } ?: "null"}}"
            })
            append("],")
            append("\"action_items\":[")
            append(actionItems.joinToString(",") { a ->
                "{\"owner\":\"${esc(a.owner)}\",\"action\":\"${esc(a.action)}\"," +
                    "\"deadline\":\"${esc(a.deadline)}\",\"complete\":${a.complete}," +
                    "\"seg_id\":\"${esc(a.segId)}\",\"ts_start_ms\":${a.tsStartMs}}"
            })
            append("],")
            append("\"decisions\":[")
            append(decisions.joinToString(",") { d ->
                "{\"conclusion\":\"${esc(d.conclusion)}\",\"seg_id\":\"${esc(d.segId)}\"," +
                    "\"ts_start_ms\":${d.tsStartMs}}"
            })
            append("]}")
        }

        fun toMarkdown(): String = buildString {
            append("# 清听纪要 · ").append(sessionId).append("\n\n")
            append("## 一、待办（").append(actionItems.size).append(" 条）\n\n")
            if (actionItems.isEmpty()) {
                append("_本场没有抽到待办。_\n")
            } else {
                actionItems.forEachIndexed { i, a ->
                    append(i + 1).append(". ")
                    if (a.owner.isNotBlank()) append("**").append(a.owner).append("** ")
                    append(a.action)
                    if (a.deadline.isNotBlank()) append(" —— 期限：").append(a.deadline)
                    if (!a.complete) append("（缺责任人/期限，待确认）")
                    append("  `[").append(stamp(a.tsStartMs)).append("]`\n")
                }
            }
            append("\n## 二、决议（").append(decisions.size).append(" 条）\n\n")
            if (decisions.isEmpty()) {
                append("_本场没有明确拍板。_\n")
            } else {
                decisions.forEach { d ->
                    append("- ").append(d.conclusion)
                        .append("  `[").append(stamp(d.tsStartMs)).append("]`\n")
                }
            }
            append("\n## 三、原文（").append(transcript.size).append(" 句）\n\n")
            transcript.forEach { t ->
                append("`[").append(stamp(t.tsStartMs)).append("]` ").append(t.text).append("\n\n")
            }
        }
    }

    /** 从链路产物直接构建导出件。不做二次抽取，只做取舍与整形。 */
    fun build(doc: SemanticBridge.BriefingDoc): ExportBundle {
        val out = doc.semantic
        val tsOf: (String) -> Long = { id -> doc.segs.firstOrNull { it.id == id }?.startMs ?: -1L }

        val transcript = doc.segs.sortedBy { it.startMs }.map { s ->
            TranscriptLine(s.id, s.startMs, s.endMs, s.text, s.acousticTag)
        }
        val actions = out.actionItems.map { a ->
            ActionItem(
                owner = a.owner,
                action = a.action,
                deadline = a.deadline,
                segId = a.segId,
                tsStartMs = tsOf(a.segId),
                complete = a.owner.isNotBlank() && a.deadline.isNotBlank()
            )
        }
        val decisions = out.decisionItems.map { d ->
            DecisionItem(d.conclusion, d.segId, tsOf(d.segId))
        }
        return ExportBundle(doc.sessionId, transcript, actions, decisions)
    }

    /** `[--:--]` 表示没有时间轴，绝不写 00:00 假装有坐标 */
    internal fun stamp(ms: Long): String {
        if (ms < 0) return "--:--"
        val s = ms / 1000
        return "%02d:%02d".format(s / 60, s % 60)
    }

    private fun esc(s: String): String = s
        .replace("\\", "\\\\").replace("\"", "\\\"")
        .replace("\n", "\\n").replace("\r", "")
}
