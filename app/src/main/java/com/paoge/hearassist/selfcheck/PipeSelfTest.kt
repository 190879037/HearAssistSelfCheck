package com.paoge.hearassist.selfcheck

import android.content.Context
import android.content.pm.ApplicationInfo
import com.paoge.hearassist.selfcheck.data.db.AppDatabase
import com.paoge.hearassist.selfcheck.summary.StructureBlockAdapter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import java.io.File

/**
 * PipeSelfTest —— 拿手机上真实跑过的字幕语料，回归四层文本管道。
 *
 * 为什么需要它：单元测试只能覆盖我构造的句子，真实 ASR 输出的错法千奇百怪
 * （「一个零」其实是「一毫米」，「巨齿刀」其实是「锯齿刀」）。每次改管道规则，
 * 只有把历史语料重跑一遍，才能确认没有把对的改错。
 *
 * 只在 debuggable 包自动跑，产物写在 filesDir/pipe_selftest.txt，
 * 用 `adb shell run-as <pkg> cat files/pipe_selftest.txt` 直接取，不上传、不外发。
 */
object PipeSelfTest {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private const val OUT = "pipe_selftest.txt"

    fun runIfDebuggable(context: Context) {
        val debuggable = (context.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE) != 0
        if (!debuggable) return
        val app = context.applicationContext
        scope.launch {
            try {
                // 等热词装载完成，否则规则是空的，测出来的结论没意义
                kotlinx.coroutines.delay(1200)
                val db = AppDatabase.get(app)
                val rows = db.transcriptSegmentDao().allOnce()
                if (rows.isEmpty()) return@launch
                val rules = HotwordStore.current()

                val changed = mutableListOf<String>()
                var same = 0
                for (r in rows) {
                    val raw = r.rawText.ifBlank { r.displayText }
                    if (raw.isBlank()) continue
                    val fresh = CaptionTextNormalizer.normalizeFinal(raw, rules)
                    if (fresh == r.displayText) same++ else changed += "  RAW: $raw\n  OLD: ${r.displayText}\n  NEW: $fresh\n"
                }

                val sb = StringBuilder()
                sb.appendLine("==== 四层文本管道自测 ====")
                sb.appendLine("时间：${java.text.SimpleDateFormat("MM-dd HH:mm:ss", java.util.Locale.CHINA).format(java.util.Date())}")
                sb.appendLine("规则：${rules.size} 条｜语料：${rows.size} 条｜未变：$same｜改变：${changed.size}")
                sb.appendLine("热词表：${HotwordStore.debugSummary()}")
                sb.appendLine()
                changed.take(400).forEach { sb.appendLine(it) }

                // ===== Phase 5-A 出口验收②：456 条真实语料 · 双态语义等价回归 =====
                // 按 session 分组：旧路径 StructureEngine.build(segments) vs
                // 新路径 StructureBlockAdapter.buildBlocks(displayTexts)，比对核心文本。
                sb.appendLine()
                sb.appendLine("==== Phase 5-A 双态语义等价回归 ====")
                val bySession = rows.groupBy { it.sessionId }
                var sessionsChecked = 0
                var sessionsEqual = 0
                val mismatch = mutableListOf<String>()
                for ((sid, segs) in bySession) {
                    if (segs.size < 3) continue
                    val nonBlank = segs.filter { it.displayText.isNotBlank() }
                    if (nonBlank.size < 3) continue
                    sessionsChecked++
                    val caps = nonBlank.mapIndexed { i, r ->
                        SelfCheckRepository.CaptionSegment(
                            id = r.id, text = r.displayText, rawText = r.rawText,
                            atMs = r.startTimeMs.takeIf { it > 0 } ?: i.toLong()
                        )
                    }
                    val texts = caps.sortedBy { it.atMs }.map { it.text }
                    val oldBrief = StructureEngine.build(caps)
                    val newBlocks = StructureBlockAdapter.buildBlocks(texts)
                    val a = StructureBlockAdapter.normalizeForCompare(StructureBlockAdapter.coreTextOf(oldBrief))
                    val b = StructureBlockAdapter.normalizeForCompare(StructureBlockAdapter.coreTextOf(newBlocks))
                    if (a == b) sessionsEqual++
                    else mismatch += "  sid=$sid 旧(${a.length})≠新(${b.length}): 旧=${a.take(90)} / 新=${b.take(90)}"
                }
                sb.appendLine("会话总数：${bySession.size}｜有效会话(≥3句)：$sessionsChecked｜核心文本等价：$sessionsEqual｜不等：${mismatch.size}")
                mismatch.take(30).forEach { sb.appendLine(it) }
                if (sessionsChecked > 0 && sessionsEqual == sessionsChecked) {
                    sb.appendLine("结论：✅ 双态语义等价 100% 通过")
                } else {
                    sb.appendLine("结论：❌ 存在不等价会话，需核对映射")
                }

                File(app.filesDir, OUT).writeText(sb.toString())

                // 结论写进取证日志，装机后不必每次都拉文件
                SelfCheckRepository.addLog("[管道自测] ${rows.size} 条语料，改变 ${changed.size} 条，明细见 $OUT")
                SelfCheckRepository.addLog("[5-A双态回归] 有效会话 $sessionsChecked，等价 $sessionsEqual，不等 ${mismatch.size}")
            } catch (e: Exception) {
                SelfCheckRepository.addLog("[管道自测] 失败：${e.message}")
            }
        }
    }
}
