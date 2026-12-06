package com.paoge.hearassist.selfcheck

import android.content.Context
import com.paoge.hearassist.selfcheck.data.db.AppDatabase
import com.paoge.hearassist.selfcheck.data.db.HotwordRuleEntity
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

/**
 * HotwordStore —— 热词规则的单一读写出口（内存缓存 + Room 持久化）。
 *
 * 为什么要有缓存而不是每次查库：字幕 final 出段发生在 ASR 解码线程上，
 * 每句都要同步取规则。查库是 IO + 挂起，解码线程等不起（会丢帧）。
 * 因此内存里常驻一份 @Volatile List，写库后立刻整体刷新缓存。
 *
 * 线程约定：
 * - current() 可在任意线程调用（无锁读 volatile 引用，O(1)）；
 * - add/remove/refresh 只能在协程里调用（走 Dispatchers.IO）。
 *
 * 数据铁律：本类只改 displayText 的生成方式，绝不回写 rawText。
 */
object HotwordStore {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var cache: List<CaptionTextNormalizer.Rule> = emptyList()

    @Volatile
    private var bootstrapped = false

    /** 解码线程读这里：无锁、无挂起、失败即返回上一版（绝不因为取规则而卡住出字） */
    fun current(): List<CaptionTextNormalizer.Rule> = cache

    /** 进程启动时调一次：装载已有规则；若表为空则灌入行业预设底库 */
    fun init(context: Context) {
        if (bootstrapped) return
        bootstrapped = true
        val app = context.applicationContext
        scope.launch {
            try {
                val db = AppDatabase.get(app)
                val dao = db.hotwordRuleDao()
                // 首次启动（表为空）灌预设，之后永不再灌，避免覆盖用户自己的纠正
                if (dao.count() == 0) {
                    val now = System.currentTimeMillis()
                    IndustryLexicon.presets.forEach { (wrong, right) ->
                        dao.insert(
                            HotwordRuleEntity(
                                wrongText = wrong,
                                correctText = right,
                                scope = "GLOBAL",
                                source = "INDUSTRY_PRESET",
                                updatedAt = now
                            )
                        )
                    }
                    SelfCheckRepository.addLog("[热词] 行业预设已灌入 ${IndustryLexicon.presets.size} 条")
                }
                reload(dao)
            } catch (e: Exception) {
                SelfCheckRepository.addLog("[热词] 装载失败：${e.message}")
            }
        }
    }

    /**
     * 写入一条用户纠正并立刻刷新缓存。
     *
     * @param scope GLOBAL = 全局生效；SESSION = 仅本场（当前实现按全场生效，会话级过滤留待后续）
     * @return 写入后的规则条数
     */
    suspend fun add(
        db: AppDatabase,
        wrong: String,
        right: String,
        source: String,
        scope: String = "GLOBAL",
        caseMode: String = "AS_IS"
    ): Boolean {
        val w = wrong.trim()
        val r = right.trim()
        if (w.isEmpty() || r.isEmpty() || w == r) return false
        val dao = db.hotwordRuleDao()
        // 同一条错词只保留最后一次纠正结果，避免规则表里互相打架
        dao.findByWrongAndScope(w, scope)?.let { dao.delete(it.id) }
        dao.insert(
            HotwordRuleEntity(
                wrongText = w,
                correctText = r,
                caseMode = caseMode,
                scope = scope,
                source = source,
                updatedAt = System.currentTimeMillis()
            )
        )
        reload(dao)
        return true
    }

    /** 删除一条规则（用户撤销纠正） */
    suspend fun remove(db: AppDatabase, id: Long) {
        val dao = db.hotwordRuleDao()
        dao.delete(id)
        reload(dao)
    }

    suspend fun reload(db: AppDatabase) = reload(db.hotwordRuleDao())

    private suspend fun reload(dao: com.paoge.hearassist.selfcheck.data.db.HotwordRuleDao) {
        cache = dao.allOnce().map {
            CaptionTextNormalizer.Rule(
                wrong = it.wrongText,
                right = it.correctText,
                caseMode = it.caseMode
            )
        }
        SelfCheckRepository.addLog("[热词] 生效规则 ${cache.size} 条")
    }

    /** 仅供调试：把当前规则拼成一行，便于 run-as 查看 */
    fun debugSummary(): String =
        if (cache.isEmpty()) "（空）" else cache.joinToString("，") { "${it.wrong}→${it.right}" }
}
