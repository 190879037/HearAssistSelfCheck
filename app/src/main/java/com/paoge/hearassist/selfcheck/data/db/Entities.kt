package com.paoge.hearassist.selfcheck.data.db

import androidx.room.Entity
import androidx.room.PrimaryKey

/**
 * ==================== 第二章 Room 持久层 · 实体定义 ====================
 *
 * Room version = 1 一步到位建表（开工令硬约束：首次建表冻结 schema，
 * 后续演进只加表/字段走新版本 Migration，严禁在 v1 留缺口导致返工）。
 *
 * rawText / displayText 严格分离（不可变原则）：
 * - rawText      = ASR 模型原始输出，一行不改，永不回写；
 * - displayText  = CaptionTextNormalizer 归一后的展示文本。
 */

/** 会话表：一次会谈 = 一条记录（录音文件 + 元数据） */
@Entity(tableName = "sessions")
data class SessionEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val title: String,              // 会谈标题（默认「未命名会谈」）
    val myCompany: String = "",     // 我方公司
    val theirCompany: String = "",  // 对方公司
    val createdAt: Long,            // 创建时间戳 ms
    val durationMs: Long = 0,       // 会谈时长 ms
    val audioFilePath: String = "", // 录音文件路径（可选）
    /**
     * 用户对纪要的人工修订（JSON 覆盖层，v2 新增）。
     * 规则引擎每次重算都从字幕重新生成，若无此字段，用户改过的字会被下一次重算冲掉。
     * 原则：人工修订优先且永久保留 —— 机器只填没有人工修订的字段。
     */
    val summaryOverride: String = "",
    /**
     * v3 新增（v0.4.1 列表差异化）：会话落盘时一次性算好的领域标签。
     * 取值 business / management / manufacturing / legal / default。
     * 列表页只读这个字段渲染色带，绝不在滚动时遍历全文聚合。
     */
    val primaryDomain: String = "default",
    /** v3 新增：一行核心摘要预览（≤38 字），同样落盘，列表直接读 */
    val previewLine: String = "",
    /** v3 新增：该场默认皮肤索引（与详情页 autoStyleIdx 同源），列表角标只读不算 */
    val styleIdx: Int = 0
)

/**
 * 转写片段表：一条定格句 = 一条记录（来自 CaptionEngine final 出段）
 * startTimeMs/endTimeMs 相对会话起点的偏移，便于回放定位。
 */
@Entity(tableName = "transcript_segments")
data class TranscriptSegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: Long,            // 归属会话（外键索引，见 DAO）
    val rawText: String,            // ASR 原始输出（不可变）
    val displayText: String,        // 归一展示文本（标点/大小写/缩读后）
    val startTimeMs: Long = 0,
    val endTimeMs: Long = 0,
    val isCorrected: Boolean = false, // 用户点击纠错后置 true
    /**
     * v3 新增：起音噪声标记（只折叠不删除）。
     * true 时 UI 默认收起，rawText 与时间锚点原样保留，可手动展开 —— 证据链不断。
     */
    val filtered: Boolean = false
)

/** 热词规则表（Phase 4 预留，v1 先建全字段空表，杜绝后续 Migration） */
@Entity(tableName = "hotword_rules")
data class HotwordRuleEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val wrongPinyin: String = "",   // 错误拼音（声学近音匹配用）
    val wrongText: String,          // 错词原文
    val correctText: String,        // 正确替换文本
    val formatType: String = "TEXT",// TEXT / NUMBER / DATE 预留
    val caseMode: String = "AS_IS", // AS_IS / LOWER / UPPER / CAPITALIZE
    val scope: String = "GLOBAL",   // SESSION=本场生效 / GLOBAL=全局生效
    val source: String = "SPOKEN_REPAIR", // SPOKEN_REPAIR 口语纠错 / CLICK_EDIT 点击纠错 / INDUSTRY_PRESET 行业预设
    val hitCount: Int = 0,          // 命中次数（效果统计）
    val updatedAt: Long             // 更新时间戳 ms
)
