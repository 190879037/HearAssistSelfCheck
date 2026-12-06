package com.paoge.hearassist.selfcheck

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.size
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * ==================== 「清听」共享设计令牌 ====================
 *
 * 为什么单独抽一个文件：首页列表与录音主屏必须是同一套色，否则两页交界处
 * 会出现「白色不一样白、灰不一样灰」的廉价感。此前这些值写在 FlagshipScreen
 * 里是 private，HomeScreen 只能各自复制一份，复制即漂移，故提为 internal。
 */
internal val QingBg = Color(0xFFF4F6F5)          // 浅暖灰主背景
internal val QingCard = Color(0xFFFFFFFF)        // 白色卡片
internal val QingInk = Color(0xFF1F2A28)         // 主文字
internal val QingInkSub = Color(0xFF6B7B78)      // 次级文字
internal val QingAccent = Color(0xFF17B8A6)      // 青绿（状态光点/主色）
internal val QingAccentBg = Color(0xFFE4F5F2)    // 青绿淡底
internal val QingRed = Color(0xFFE5484D)         // 主控红 / 删除
internal val QingLine = Color(0xFFE7EBEA)        // 细分割线
internal val QingBlue = Color(0xFF4C8FE0)        // 蓝牙微标

internal val QingLight = lightColorScheme(
    primary = QingAccent,
    onPrimary = Color.White,
    background = QingBg,
    onBackground = QingInk,
    surface = QingCard,
    onSurface = QingInk,
    surfaceVariant = QingAccentBg,
    onSurfaceVariant = QingInkSub,
    outline = QingLine
)

/** 无涟漪点击（ColorOS 净感：去掉 Material 默认涟漪层） */
internal fun androidx.compose.ui.Modifier.clickableClean(
    enabled: Boolean = true,
    onClick: () -> Unit
): androidx.compose.ui.Modifier =
    this.clickable(enabled = enabled, onClick = onClick)

/**
 * 纸张图标（5C-06）：会话页「打开转写原文」的入口标识，对齐微信 AI 录音笔的纸张动作。
 * 自绘 Canvas 零依赖——不为一个图标引入 icons-extended，避免包体无谓增长。
 */
@androidx.compose.runtime.Composable
internal fun PaperIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()
        drawRoundRect(
            color = color,
            size = Size(w * 0.76f, h),
            cornerRadius = CornerRadius(2.dp.toPx()),
            style = Stroke(width = stroke)
        )
        for (i in 0..2) {
            val y = h * (0.3f + i * 0.2f)
            drawLine(
                color = color,
                start = Offset(w * 0.16f, y),
                end = Offset(w * 0.6f, y),
                strokeWidth = stroke,
                cap = StrokeCap.Round
            )
        }
    }
}

/**
 * 铅笔图标（5C-07）：「转写原文」顶栏的编辑开关，点它整篇从锁定切到可编辑。
 * 仍然自绘 Canvas，零依赖。
 */
@androidx.compose.runtime.Composable
internal fun PencilIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.6.dp.toPx()
        // 笔身：一个斜置的四边轮廓
        val body = Path().apply {
            moveTo(w * 0.72f, h * 0.10f)
            lineTo(w * 0.90f, h * 0.28f)
            lineTo(w * 0.36f, h * 0.82f)
            lineTo(w * 0.18f, h * 0.64f)
            close()
        }
        drawPath(body, color, style = Stroke(width = stroke))
        // 笔尖与笔身的分界线
        drawLine(
            color = color,
            start = Offset(w * 0.26f, h * 0.72f),
            end = Offset(w * 0.44f, h * 0.54f),
            strokeWidth = stroke,
            cap = StrokeCap.Round
        )
    }
}

/**
 * 复制图标（5C-07）：两个错位的圆角矩形，前面那只用 sheet 底色填充遮住后者的线，
 * 保持「复制/剪贴板」的通用语义。
 */
@androidx.compose.runtime.Composable
internal fun CopyIcon(color: Color, size: Dp) {
    Canvas(Modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        val stroke = 1.5.dp.toPx()
        val r = CornerRadius(2.dp.toPx())
        // 后面那张
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.30f, h * 0.10f),
            size = Size(w * 0.58f, h * 0.58f),
            cornerRadius = r,
            style = Stroke(width = stroke)
        )
        // 前面那张：先填 sheet 底色盖住重叠线，再描边
        drawRoundRect(
            color = Color.White,
            topLeft = Offset(w * 0.12f, h * 0.32f),
            size = Size(w * 0.58f, h * 0.58f),
            cornerRadius = r
        )
        drawRoundRect(
            color = color,
            topLeft = Offset(w * 0.12f, h * 0.32f),
            size = Size(w * 0.58f, h * 0.58f),
            cornerRadius = r,
            style = Stroke(width = stroke)
        )
    }
}
