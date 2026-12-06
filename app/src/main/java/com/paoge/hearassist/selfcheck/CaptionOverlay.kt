package com.paoge.hearassist.selfcheck

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Color
import android.graphics.PixelFormat
import android.view.Gravity
import android.view.WindowManager
import android.widget.TextView

/**
 * ==================== Phase 3 悬浮字幕窗（Look · 非侵入式大字幕） ====================
 *
 * - TYPE_APPLICATION_OVERLAY 独立系统窗（悬浮窗权限已在 Phase 1 引导授权）；
 * - 大字号（30sp）高对比白字黑底（半透明），屏幕底部居中，会议时距离手机 1m+ 可读；
 * - 内容 = 最近一条 final 字幕 + 当前 partial（橙色后缀），随 Repository 发布刷新；
 * - 生命周期由 UI 开关控制：show/hide 幂等，关闭清听时自动 hide。
 */
object CaptionOverlay {

    private var wm: WindowManager? = null
    private var textView: TextView? = null
    private var added = false

    @SuppressLint("InflateParams")
    fun show(ctx: Context) {
        if (added) return
        if (!PermissionHelper.isOverlayGranted(ctx)) {
            SelfCheckRepository.addLog("[字幕] 悬浮窗权限未授权，正在拉起系统授权页…")
            // 主动引导授权：从 App 上下文发起（带正确包名），避免用户手动翻设置找不到。
            val opened = PermissionHelper.openOverlaySettings(ctx)
            SelfCheckRepository.addLog(
                if (opened) "[字幕] 已拉起悬浮窗授权页，请点「允许」后返回再点一次悬浮字幕"
                else "[字幕] 无法拉起授权页，请手动：设置→应用→清听→权限→悬浮窗"
            )
            return
        }
        val manager = ctx.getSystemService(Context.WINDOW_SERVICE) as WindowManager
        val tv = TextView(ctx).apply {
            setTextColor(Color.WHITE)
            textSize = 30f
            setShadowLayer(4f, 0f, 0f, Color.BLACK)
            setBackgroundColor(0xB3000000.toInt())
            setPadding(32, 20, 32, 20)
            // 2026-12-03 22:40 泡哥定稿（参考 AI 录音笔）：旧句在上、新句向下追加、partial 沉底。
            // 固定 4 行高度杜绝行数增减造成的整块跳动；gravity BOTTOM = 内容沉底，
            // 满容量后最旧句从顶部卷出、新内容持续在底部追加（字幕机式向上卷）。
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            maxLines = 6
            text = "字幕就绪…"
        }
        val params = WindowManager.LayoutParams(
            WindowManager.LayoutParams.MATCH_PARENT,
            WindowManager.LayoutParams.WRAP_CONTENT,
            WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
            WindowManager.LayoutParams.FLAG_NOT_TOUCHABLE or
                WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or
                WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN,
            PixelFormat.TRANSLUCENT
        ).apply {
            gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
            // 高度锁死为 6 行（运行时按字体行高计算，跨设备可移植）：杜绝内容伸缩造成的位置抖动
            height = (tv.paint.fontSpacing * 6 + tv.paddingTop + tv.paddingBottom).toInt()
        }
        try {
            manager.addView(tv, params)
            wm = manager
            textView = tv
            added = true
            SelfCheckRepository.addLog("[字幕] 悬浮字幕窗已显示（不可触摸穿透，不影响操作手机）")
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[字幕] 悬浮窗添加失败：${e.javaClass.simpleName} ${e.message}")
        }
    }

    /**
     * 刷新内容（真·录音笔式排版，2026-12-03 泡哥定稿）：
     * 旧句在上、新句向下追加、partial（正在说的话）沉底持续增长——
     * 满容量后最旧句从顶部卷出，眼睛盯住底部读最新内容。
     * 传入顺序：finals = 旧→新（调用方 reversed()），partial 恒为最后一行。
     */
    fun update(finals: List<String>, partial: String) {
        textView?.let { tv ->
            val lines = ArrayList<String>(4)
            lines.addAll(finals)                       // 旧→新
            if (partial.isNotEmpty()) lines.add(partial + " …")   // partial 沉底
            tv.text = if (lines.isEmpty()) "字幕就绪…" else lines.joinToString("\n")
        }
    }

    fun hide() {
        if (!added) return
        try { textView?.let { wm?.removeView(it) } } catch (_: Exception) {}
        textView = null
        wm = null
        added = false
    }
}
