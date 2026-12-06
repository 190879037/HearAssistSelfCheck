package com.paoge.hearassist.selfcheck.data.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.Query
import androidx.room.Transaction
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

/**
 * ==================== 第二章 Room 持久层 · DAO ====================
 *
 * 读写全部走 Flow/ suspend（room-ktx），严禁主线程查库。
 */

@Dao
interface SessionDao {
    @Insert
    suspend fun insert(session: SessionEntity): Long

    @Update
    suspend fun update(session: SessionEntity)

    @Query("UPDATE sessions SET durationMs = :durationMs WHERE id = :id")
    suspend fun updateDuration(id: Long, durationMs: Long)

    @Query("SELECT * FROM sessions ORDER BY createdAt DESC")
    fun observeAll(): Flow<List<SessionEntity>>

    /** 一次性快照：仅供历史会话补算列表元数据（不是列表滚动路径） */
    @Query("SELECT * FROM sessions WHERE primaryDomain = 'default' ORDER BY createdAt DESC LIMIT 200")
    suspend fun staleFacetsOnce(): List<SessionEntity>

    @Query("SELECT * FROM sessions WHERE id = :id")
    suspend fun getById(id: Long): SessionEntity?

    @Query("SELECT * FROM sessions WHERE id = :id")
    fun observeById(id: Long): Flow<SessionEntity?>

    @Query("DELETE FROM sessions WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("UPDATE sessions SET title = :title WHERE id = :id")
    suspend fun rename(id: Long, title: String)

    /** 纪要人工修订覆盖层（JSON）。空串 = 无修订，全部由规则引擎生成 */
    @Query("UPDATE sessions SET summaryOverride = :json WHERE id = :id")
    suspend fun updateSummaryOverride(id: Long, json: String)

    /**
     * 列表差异化元数据（v3）：会话侧一次性算好落盘，列表页只读。
     * 严禁在列表滚动时回表遍历全文聚合 —— 那会直接掉帧。
     */
    @Query("UPDATE sessions SET primaryDomain = :domain, previewLine = :preview, styleIdx = :styleIdx WHERE id = :id")
    suspend fun updateFacets(id: Long, domain: String, preview: String, styleIdx: Int)

    @Query("DELETE FROM transcript_segments WHERE sessionId = :id")
    suspend fun deleteSegmentsOf(id: Long)

    /**
     * 删会话必须连字幕一起删。
     * 表上没建外键级联（v1 就没建），只删 sessions 会留下孤儿字幕，
     * 下次同名会话重建时会串到历史数据上 —— 所以用事务包住两步。
     */
    @Transaction
    suspend fun deleteCascade(id: Long) {
        deleteSegmentsOf(id)
        delete(id)
    }
}

@Dao
interface TranscriptSegmentDao {
    @Insert
    suspend fun insert(segment: TranscriptSegmentEntity): Long

    @Insert
    suspend fun insertAll(segments: List<TranscriptSegmentEntity>)

    /** 点击纠错：只改 displayText，rawText 永不回写（不可变红线） */
    @Query("UPDATE transcript_segments SET displayText = :displayText, isCorrected = 1 WHERE id = :id")
    suspend fun correctDisplayText(id: Long, displayText: String)

    @Query("SELECT * FROM transcript_segments WHERE sessionId = :sessionId ORDER BY startTimeMs ASC")
    fun observeBySession(sessionId: Long): Flow<List<TranscriptSegmentEntity>>

    /** 一键复制逐字稿：拼接整场 displayText */
    @Query("SELECT displayText FROM transcript_segments WHERE sessionId = :sessionId ORDER BY startTimeMs ASC")
    suspend fun displayTextsOfSession(sessionId: Long): List<String>

    /** 摘要/结构/图元只吃有效段：起音噪声（filtered=1）不进纪要，但逐字稿仍全量保留可查 */
    @Query("SELECT displayText FROM transcript_segments WHERE sessionId = :sessionId AND filtered = 0 ORDER BY startTimeMs ASC")
    suspend fun aliveDisplayTextsOfSession(sessionId: Long): List<String>

    /** 逐字稿：有效段在前、噪声段排尾部，带 filtered 供 UI 灰字标注 */
    @Query(
        "SELECT displayText AS displayText, filtered AS filtered FROM transcript_segments " +
            "WHERE sessionId = :sessionId ORDER BY filtered ASC, startTimeMs ASC"
    )
    suspend fun transcriptLinesOfSession(sessionId: Long): List<TranscriptLine>

    data class TranscriptLine(val displayText: String, val filtered: Boolean)

    /** v0.3 主链路：图元引擎要的是带时间戳的整段，不是纯文本 */
    @Query("SELECT * FROM transcript_segments WHERE sessionId = :sessionId ORDER BY startTimeMs ASC")
    suspend fun entitiesOfSession(sessionId: Long): List<TranscriptSegmentEntity>

    @Query("DELETE FROM transcript_segments WHERE sessionId = :sessionId")
    suspend fun deleteBySession(sessionId: Long)

    /** 全量快照：仅供管道自测（生成器改规则后拿真实语料回归），不用于 UI */
    @Query("SELECT * FROM transcript_segments ORDER BY id ASC")
    suspend fun allOnce(): List<TranscriptSegmentEntity>
}

@Dao
interface HotwordRuleDao {
    @Insert
    suspend fun insert(rule: HotwordRuleEntity): Long

    @Query("SELECT * FROM hotword_rules WHERE scope = 'GLOBAL'")
    fun observeActive(): Flow<List<HotwordRuleEntity>>

    @Query("UPDATE hotword_rules SET hitCount = hitCount + 1 WHERE id = :id")
    suspend fun recordHit(id: Long)

    @Query("SELECT * FROM hotword_rules ORDER BY updatedAt DESC")
    fun observeAll(): Flow<List<HotwordRuleEntity>>

    /**
     * 一次性快照（非 Flow）：HotwordStore 在解码线程上要同步取规则，
     * 用 Flow 会引入协程流调度与背压，这里只需当前生效全集。
     * 排序保证长词在前 —— 归一时「投模」必须先于「模」命中。
     */
    @Query("SELECT * FROM hotword_rules WHERE scope = 'GLOBAL' ORDER BY LENGTH(wrongText) DESC, updatedAt DESC")
    suspend fun allOnce(): List<HotwordRuleEntity>

    @Query("SELECT * FROM hotword_rules WHERE wrongText = :wrong AND scope = :scope LIMIT 1")
    suspend fun findByWrongAndScope(wrong: String, scope: String): HotwordRuleEntity?

    @Query("SELECT COUNT(*) FROM hotword_rules")
    suspend fun count(): Int

    @Query("DELETE FROM hotword_rules WHERE id = :id")
    suspend fun delete(id: Long)

    @Query("DELETE FROM hotword_rules")
    suspend fun clearAll()
}
