package com.paoge.hearassist.selfcheck

import android.content.Context
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 【取证仪器】防啸叫 / 音频路由保护事件落盘。
 *
 * 立项动机（2026-12-04 13:42 外卖来电啸叫事故）：
 *  - logcat 缓冲区在 2.5 小时内就被冲掉，事发后 adb 只能查到 16:10 之后的记录；
 *  - 数据库只存会话与字幕，不记录任何音频状态；
 *  - 结果：无法回答三个决定性事实 —— mode 监听器到底触发了没有？路由何时偏离？闸门跳过时判定依据是什么？
 * 于是每次事故都只能推测，这不是工程，是算命。
 *
 * 原则：凡是"本该保护却没保护住"的路径，必须留下跨会话的时间线。
 * 落盘位置：filesDir/protect.log（run-as 可直接 cat，不依赖 logcat 存活时间）。
 */
object ProtectLog {

    private const val FILE_NAME = "protect.log"
    private const val MAX_BYTES = 200_000L   // 超 200KB 折半滚动，手机存储寸土寸金
    private const val KEEP_LINES = 400

    private val fmt = SimpleDateFormat("MM-dd HH:mm:ss.SSS", Locale.CHINA)

    @Volatile
    private var appCtx: Context? = null

    @Volatile
    private var bootLogged = false

    fun init(ctx: Context) {
        appCtx = ctx.applicationContext
        // Activity 配置变更会重复走 onCreate，进程启动只记一次，避免日志被重建事件刷屏
        if (!bootLogged) {
            bootLogged = true
            record("==== 进程启动，取证日志就绪 ====")
        }
    }

    /** 记录一条保护事件：既落盘（可跨会话回溯），也进 UI 日志（当前可见） */
    @Synchronized
    fun record(msg: String) {
        val ctx = appCtx
        val line = "${fmt.format(Date())} $msg\n"
        if (ctx != null) {
            try {
                val f = File(ctx.filesDir, FILE_NAME)
                if (f.exists() && f.length() > MAX_BYTES) {
                    val keep = f.readLines().takeLast(KEEP_LINES)
                    f.writeText(keep.joinToString("\n", postfix = "\n"))
                }
                f.appendText(line)
            } catch (_: Exception) {
                // 取证失败绝不影响音频链路
            }
        }
        SelfCheckRepository.addLog("[取证] $msg")
    }

    /** 只能落盘、不进 UI 的高频事件（避免刷屏挤掉用户关心的保护提示） */
    @Synchronized
    fun recordQuiet(msg: String) {
        val ctx = appCtx ?: return
        try {
            val f = File(ctx.filesDir, FILE_NAME)
            if (f.exists() && f.length() > MAX_BYTES) {
                val keep = f.readLines().takeLast(KEEP_LINES)
                f.writeText(keep.joinToString("\n", postfix = "\n"))
            }
            f.appendText("${fmt.format(Date())} $msg\n")
        } catch (_: Exception) {
        }
    }
}
