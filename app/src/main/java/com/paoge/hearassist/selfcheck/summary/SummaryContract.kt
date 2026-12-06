package com.paoge.hearassist.selfcheck.summary

import androidx.compose.runtime.Immutable

/**
 * Phase 5-A · 内容与版式三层解耦的「内容契约层」。
 *
 * 铁律（红军派单令 §一）：
 *  1. 纯数据 —— 严禁混入任何 Color / Dp / Angle / Modifier 样式字段；
 *  2. 不可变 —— 全部 val，@Immutable 便于 Compose 智能跳过重组；
 *  3. 零依赖 —— 仅用 Kotlin stdlib + 已在依赖中的 compose runtime，不新增 Gradle 依赖；
 *  4. 不落库 —— SummaryBlock 不是 Room 实体，Room 保持 version = 2 零改动。
 *
 * 放在 summary 子包的原因：主包已有 StructureEngine.TimelineNode(timeLabel, text)，
 * 本契约的 TimelineNode(time, label, content) 与之同名字段不同，独立子包避免污染。
 */

/** 11 种块类型全预留，5-A 只实现其中 5 类，其余留给 5-B/5-C，不提前写代码。 */
enum class BlockType {
    META,           // 分类小标签（5-A 已实现）
    TITLE,          // 大字标题 + 摘要导语（5-A 已实现）
    STICKY_NOTE,    // 核心议题便利贴（5-A 已实现）
    KEY_VALUE,      // 预留：键值对
    TIMELINE,       // 纵向时间轴（5-A 已实现）
    BULLET_LIST,    // 关键要点列表（5-A 已实现，替代无时间点时的时间轴）
    COMPARE_BAR,    // 预留：双色比例对比条（下半程）
    PROCESS_FLOW,   // 预留：流程
    DECISION,       // 预留：决策项
    ICON_ROW,       // 预留：独立图标行
    PART_HEADER     // 预留：章节头
}

/** 所有纪要块的不可变基接口。id 在同一份 blocks 列表内唯一且稳定。 */
@Immutable
sealed interface SummaryBlock {
    val id: String
    val type: BlockType
}

/** ① 分类小标签，如「制造 · 加工确认」。 */
@Immutable
data class MetaBlock(
    override val id: String,
    val categoryTag: String
) : SummaryBlock {
    override val type: BlockType get() = BlockType.META
}

/** ② 头图：大字标题 + 2 行内摘要导语。 */
@Immutable
data class TitleBlock(
    override val id: String,
    val title: String,
    val summary: String
) : SummaryBlock {
    override val type: BlockType get() = BlockType.TITLE
}

/** ③ 核心议题便利贴：议题词 + 线框图标键名（BriefIcon.name，见 S2）。 */
@Immutable
data class StickyNoteBlock(
    override val id: String,
    val topics: List<String>,
    val iconKeys: List<String>,
    /**
     * 便利贴小标题（"这次要谈" / "本场关键词"）。
     * 5-A 出口验收①「双态人眼无差异」要求：旧路径渲染 topicLabel，新路径必须同源，
     * 故在派单令原三字段基础上补这一可选字段（带默认值，向后兼容，不删改任何已批准字段）。
     * 由 buildBlocks 从共享 compute 的 topicLabel 原样填入，非编造。
     */
    val label: String = ""
) : SummaryBlock {
    override val type: BlockType get() = BlockType.STICKY_NOTE
}

/**
 * 时间轴节点（S1 映射裁决）：
 *  time    ← 旧 StructureEngine.TimelineNode.timeLabel
 *  label   ← 空串（绝不截字编造）
 *  content ← 旧 StructureEngine.TimelineNode.text 原样
 */
@Immutable
data class TimelineNode(
    val time: String,
    val label: String,
    val content: String
)

/** ④ 章节时间轴：partIndex 供徽章序号，partTitle 为章节标题，nodes 为节点。 */
@Immutable
data class TimelineBlock(
    override val id: String,
    val partIndex: Int,
    val partTitle: String,
    val nodes: List<TimelineNode>
) : SummaryBlock {
    override val type: BlockType get() = BlockType.TIMELINE
}

/** ⑤ 关键要点列表（无真实时间点时的诚实降级，不硬造时间轴）。 */
@Immutable
data class BulletListBlock(
    override val id: String,
    val partIndex: Int,
    val partTitle: String,
    val items: List<String>
) : SummaryBlock {
    override val type: BlockType get() = BlockType.BULLET_LIST
}

/**
 * 单向数据流的不可变视图状态。
 * - blocks：规则引擎产出的标准化块列表，提取不到时为 emptyList()（UI 平滑降级，不造假）。
 * - useBlockPipeline：灰度开关，true=走新 Block 路径，false=走旧 BriefingPanel 路径；默认 true。
 *   该开关并入 SelfCheckRepository 的 SelfCheckUiState，经 MutableStateFlow 原子发射；
 *   开发者层（连点标题 5 次）提供切换入口，不污染用户层。
 */
@Immutable
data class SummaryUiState(
    val blocks: List<SummaryBlock> = emptyList(),
    val useBlockPipeline: Boolean = true
)
