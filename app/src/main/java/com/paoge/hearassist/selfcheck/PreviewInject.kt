package com.paoge.hearassist.selfcheck

import android.content.Context
import android.util.Log
import java.io.File

/**
 * debug-only 视觉预览注入器。
 * 存在 filesDir/preview_mode.txt 时，把一段贴近「托马斯商务洽谈」标杆图的字幕灌进
 * Repository，便于真机核对纪要模板（胶带跨边/颜色/斜角）而不必真人说话。
 * 生产包不会调用（调用点已在 MainActivity，用标记文件控制，删文件即彻底关闭）。
 */
object PreviewInject {
    private const val FLAG = "preview_mode.txt"
    private val LINES = listOf(
        "这次要谈的是三个事，2027年锂电工具投模、价格支持、还有专业级定位对齐。",
        "去年我们就在临沂供应商那里投的模，汽油园林是我们自家强项。",
        "同模投模这块要一次性谈开，价格支持也要给到，专业级定位必须对齐。",
        "第一个问题是模具费用怎么算，第二个是交期能不能赶上明年一季度。"
    )

    fun isFlagged(ctx: Context): Boolean = File(ctx.filesDir, FLAG).exists()

    /** 优先读 filesDir/preview_lines.txt（每行一句，用于真实文档验纪要），否则用内置标杆语料 */
    private fun loadLines(ctx: Context): List<String> {
        val f = File(ctx.filesDir, "preview_lines.txt")
        if (f.isFile) {
            val ls = try { f.readLines().map { it.trim() }.filter { it.isNotEmpty() } } catch (_: Exception) { emptyList() }
            if (ls.isNotEmpty()) return ls
        }
        return LINES
    }

    fun inject(ctx: Context) {
        val flag = File(ctx.filesDir, FLAG)
        if (!flag.exists()) return
        try {
            val lines = loadLines(ctx)
            val base = System.currentTimeMillis() - lines.size * 60_000L
            // 新段在前，故倒序灌入
            lines.reversed().forEachIndexed { i, text ->
                SelfCheckRepository.addCaptionSegment(text, rawText = text)
            }
            Log.w("Qingting.Preview", "injected ${lines.size} lines for visual QA")
        } catch (e: Exception) {
            Log.w("Qingting.Preview", "inject failed: ${e.message}")
        }
    }
}
