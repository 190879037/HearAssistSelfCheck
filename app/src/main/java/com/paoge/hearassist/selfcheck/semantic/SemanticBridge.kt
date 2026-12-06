package com.paoge.hearassist.selfcheck.semantic

import com.paoge.hearassist.selfcheck.StructureEngine

/**
 * v0.3 主链路桥：SemanticEngine 的图元 + StructureEngine 的文字骨架，合成一份 BriefingDoc。
 *
 * 设计上只有一个规矩：**图元那一半是引用，不是拷贝**。
 *
 * 桥接层最常见的坏味道是"取自己认识的字段，重新拼一个新对象"——
 * 新加的 sub_items 没人取，就悄悄没了；声场标签没人取，就变成 null。
 * 所以这里 direct 持有 `out` 这个对象本身，前端序列化时也是从它身上现读。
 * 想加字段，改 SemanticEngine 一处就够，桥接层偷不了懒也丢不了东西。
 */
object SemanticBridge {

    data class BriefingDoc(
        val sessionId: String,
        /** 文字骨架：来自 StructureEngine */
        val headline: String,
        val summary: String,
        val topicLabel: String,
        val topics: List<String>,
        val partTitle: String,
        val structureReady: Boolean,
        /** 图元与待办：SemanticEngine 的原始产物，引用持有，零拷贝 */
        val semantic: SemanticEngine.Out,
        val segs: List<SemanticEngine.Seg>,
        /** 门控结论。能走到这儿就一定是 true，带上是为了前端 JSON 里如实标注 */
        val privacySanitized: Boolean = true
    ) {
        /** 前端 JSON 出口 */
        fun toFrontendJson(): String =
            FrontendPayload.build(sessionId, semantic, segs, privacySanitized)
    }

    /**
     * 一次录音跑完全链路。
     *
     * @param segs 离线 ASR 归一化后的段（已带 acousticTag 的更佳）
     * @param prior 上一轮的用户锁定状态，没有就传 PriorState()
     * @param privacySanitized **必须显式为 true**。不给或给 false 一律在入口抛异常，
     *        不产出任何块、任何 JSON。安全策略不能靠调用方自觉，得靠抛。
     */
    fun build(
        sessionId: String,
        segs: List<SemanticEngine.Seg>,
        prior: SemanticEngine.PriorState = SemanticEngine.PriorState(),
        sessionTitle: String = "",
        theirCompany: String = "",
        privacySanitized: Boolean? = null
    ): BriefingDoc {
        // ⓪ 门控前置：先验脱敏，再谈推理。顺序不能反。
        PrivacyGate.require(privacySanitized)

        // ① 图元：交给 SemanticEngine。字典结构、uid、sub_items 都在这一步产生
        val out = SemanticEngine.run(segs, prior)

        // ② 文字骨架：交给 StructureEngine。只喂原文，不喂图元结果——
        //    让结构引擎去理解图元，等于把两套规则搅在一起，最后谁都说不清是谁判的。
        val texts = segs.sortedBy { it.startMs }.map { it.text }
        val head = StructureEngine.headOf(texts, sessionTitle, theirCompany)

        return BriefingDoc(
            sessionId = sessionId,
            headline = head.headline,
            summary = head.summary,
            topicLabel = head.topicLabel,
            topics = head.topics,
            partTitle = head.partTitle,
            structureReady = head.ready,
            semantic = out,
            segs = segs,
            privacySanitized = true
        )
    }
}
