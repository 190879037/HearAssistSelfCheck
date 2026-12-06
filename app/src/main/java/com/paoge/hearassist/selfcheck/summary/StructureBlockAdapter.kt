package com.paoge.hearassist.selfcheck.summary

import com.paoge.hearassist.selfcheck.StructureEngine

/**
 * Phase 5-A · 适配层（内容契约 ↔ 规则引擎）。
 *
 * 职责边界（严格按派单令 §一）：
 *  - 只做「入口转发 + 语义等价校验」，**不复制任何提取规则**——
 *    真正的提取在 StructureEngine 的共享 compute() 里，新旧两路径共用；
 *  - 消费的是已归一化的 displayText 列表，绝不碰 rawText；
 *  - 提取不到有效结构时由 StructureEngine 返回 emptyList()，UI 平滑降级。
 */
object StructureBlockAdapter {

    /**
     * 对外门面：已归一化的 displayText 列表 → List<SummaryBlock>。
     * 语义与旧 StructureEngine.build(segments) 完全等价（共用同一 compute）。
     */
    fun buildBlocks(
        displayTexts: List<String>,
        sessionTitle: String = "",
        theirCompany: String = ""
    ): List<SummaryBlock> = StructureEngine.buildBlocks(displayTexts, sessionTitle, theirCompany)

    /**
     * 语义等价校验（出口验收②用）：把旧 Briefing 与新 blocks 各自拍平成「核心文本」，
     * 去首尾空白 + 统一全半角标点后比对。允许排版空白差异，核心文本内容必须一致。
     *
     * 注意：topicLabel（"这次要谈"/"本场关键词"）是渲染提示，不是契约字段（StickyNoteBlock 无该字段），
     * 故不纳入核心文本比对；partLabel（"PART 01 · 来意"）同理，由 partIndex 数字承载语义。
     */
    fun coreTextOf(briefing: StructureEngine.Briefing): String = buildList {
        add(briefing.categoryTag)
        add(briefing.headline)
        add(briefing.summary)
        addAll(briefing.topics)
        add(briefing.partTitle)
        // 与 UI 渲染口径严格一致：BriefingPanel 的 PART 卡在 nodes 非空时只画时间轴、
        // 忽略 keyPoints；keyPoints 是 nodes 为空时的降级兜底。旧数据模型两者会同时填充，
        // 但未渲染的 keyPoints 不属于「核心文本」，比对时必须排除，否则会误判为不等价。
        if (briefing.nodes.isNotEmpty()) {
            briefing.nodes.forEach { add(it.timeLabel); add(it.text) }
        } else {
            addAll(briefing.keyPoints)
        }
    }.filter { it.isNotBlank() }.joinToString("|")

    /** 新路径核心文本：与 coreTextOf(Briefing) 字段顺序一一对应。 */
    fun coreTextOf(blocks: List<SummaryBlock>): String = buildList {
        blocks.forEach { block ->
            when (block) {
                is MetaBlock -> add(block.categoryTag)
                is TitleBlock -> { add(block.title); add(block.summary) }
                is StickyNoteBlock -> addAll(block.topics)
                is TimelineBlock -> {
                    add(block.partTitle)
                    block.nodes.forEach { add(it.time); add(it.content) }
                }
                is BulletListBlock -> { add(block.partTitle); addAll(block.items) }
            }
        }
    }.filter { it.isNotBlank() }.joinToString("|")

    /** 去首尾空白 + 全半角标点归一（验收②的比较口径）。 */
    fun normalizeForCompare(s: String): String = s
        .trim()
        .replace('，', ',').replace('。', '.').replace('！', '!').replace('？', '?')
        .replace('：', ':').replace('；', ';').replace('、', ',')
        .replace(Regex("\\s+"), "")
}
