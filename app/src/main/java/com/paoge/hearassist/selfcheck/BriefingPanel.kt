package com.paoge.hearassist.selfcheck

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

/**
 * Phase 4 · 上半屏「实时结构化工作台」三种基础模板。
 *
 * 视觉基准：微信 AI 录音笔会后成稿态（泡哥提供的「托马斯商务洽谈实录」标杆截图）
 *  - 手账胶带便利贴：白卡微斜 + 鹅黄米粉胶带 #F4CCC3（实测标杆图），胶带跨在卡片上沿——
 *    一半压在卡片外、一半在卡内，本身带 -3.3° 斜角（早期错做成 α0.75 深粉且塞进卡片内部，已修正）
 *  - 青绿 #2E7D6B 2dp 线框图标阵列（自绘 Canvas，零图片资源，不引入图标库）
 *  - 章节徽章（浅珊瑚粉虚线环）+ 纵向时间轴（青绿圆点 + 虚线 + #EBF5F2 节点卡）
 *
 * 红线：所有内容来自 StructureEngine 的真实提取；hasContent=false 时只画占位，绝不编造。
 */

private val Ink = Color(0xFF1F2A28)
private val InkSub = Color(0xFF6B7B78)
private val Accent = Color(0xFF17B8A6)
private val DeepGreen = Color(0xFF2E7D6B)
private val NodeBg = Color(0xFFEBF5F2)
/** 胶带：标杆图实测 RGB(244,204,195)=#F4CCC3 淡暖米粉/鹅黄（不是早先误写的深珊瑚粉） */
private val Tape = Color(0xFFF4CCC3)
/** 徽章虚线环仍是珊瑚粉，与胶带同族但更深一档（标杆图 01 环明显偏粉红） */
private val Coral = Color(0xFFF4B8B4)
private val DashGray = Color(0xFFDDE4E2)
private val CardWhite = Color(0xFFFFFFFF)
private val LineGray = Color(0xFFE7EBEA)

@Composable
fun BriefingPanel(
    briefing: StructureEngine.Briefing,
    listening: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
    ) {
        if (!briefing.hasContent) {
            BriefingPlaceholder(listening)
            return@Column
        }

        // ——— ① 顶部核心头图区 ———
        Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
            if (briefing.categoryTag.isNotBlank()) {
                Box(
                    Modifier
                        .background(Color(0xFFE4F5F2), RoundedCornerShape(50))
                        .padding(horizontal = 9.dp, vertical = 3.dp)
                ) {
                    Text(briefing.categoryTag, fontSize = 11.sp, color = DeepGreen, letterSpacing = 0.5.sp)
                }
                Spacer(Modifier.height(8.dp))
            }
            Text(
                briefing.headline,
                fontSize = 22.sp,
                // 大字反而要细：不用 Bold，Medium 足够立住杂志感
                fontWeight = FontWeight.Medium,
                color = Ink,
                lineHeight = 29.sp,
                letterSpacing = 0.2.sp
            )
            if (briefing.summary.isNotBlank()) {
                Spacer(Modifier.height(6.dp))
                Text(
                    briefing.summary,
                    fontSize = 12.5.sp,
                    color = InkSub,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }

        Spacer(Modifier.height(10.dp))

        // ——— ② 核心议题 · 手账胶带便利贴 ———
        if (briefing.topics.isNotEmpty()) {
            TopicStickyNote(briefing.topicLabel.ifBlank { "本场关键词" }, briefing.topics)
            Spacer(Modifier.height(14.dp))
            IconRow(briefing.icons)
            // 标杆图：线框图标下方一条横向浅灰虚线，把"议题卡"和"章节卡"分隔开
            Spacer(Modifier.height(9.dp))
            Canvas(Modifier.fillMaxWidth().height(1.dp)) {
                drawLine(
                    color = DashGray,
                    start = Offset(0f, size.height / 2),
                    end = Offset(size.width, size.height / 2),
                    strokeWidth = 1.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f)
                )
            }
            Spacer(Modifier.height(16.dp))
        }

        // ——— ③ 章节卡 + 纵向时间轴 ———
        if (briefing.nodes.isNotEmpty() || briefing.keyPoints.isNotEmpty() ||
            briefing.partTitle.isNotBlank()
        ) {
            PartCard(
                label = briefing.partLabel.ifBlank { "PART 01" },
                title = briefing.partTitle,
                nodes = briefing.nodes,
                keyPoints = briefing.keyPoints
            )
            Spacer(Modifier.height(8.dp))
        }
    }
}

/** 空态占位：只说明"还在听"，不画假卡片 */
@Composable
private fun BriefingPlaceholder(listening: Boolean) {
    Box(
        Modifier
            .fillMaxWidth()
            .padding(top = 26.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (listening) "正在整理这场会谈的要点…" else "启动后，这里会实时长成图文纪要",
                fontSize = 13.sp,
                color = InkSub
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (listening) "听到「这次要谈 / 重点是」会自动提炼议题" else "标题摘要 · 核心议题便利贴 · 时间轴",
                fontSize = 11.sp,
                color = Color(0xFFA9B7B4)
            )
        }
    }
}

/**
 * 手账胶带便利贴（像素级对齐标杆图）：
 *  - 卡片 -1.2° 微斜；
 *  - 胶带跨在卡片上沿：一半露在卡片外、一半压进卡片内（标杆图实测胶带 y632~679、卡片上沿≈655）；
 *  - 胶带本身带 -3.3° 斜角（左低右高），不再反向抵消成水平；
 *  - 胶带色 #F4CCC3 淡鹅黄米粉，半透明但不压暗卡片。
 */
@Composable
private fun TopicStickyNote(label: String, topics: List<String>) {
    // top padding 给跨出卡片的胶带留位置，避免压到上方摘要
    Box(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 13.dp, bottom = 4.dp)) {
        // 关键：卡片 Box 自己不带 padding —— 若 padding 留在卡片上，align(TopCenter) 的
        // 锚点是「padding 后的内容区」，胶带 offset 再负也腾不出卡片外框，仍被关在框内。
        // padding 下移到内层 Column，胶带才有真正的卡片上沿可跨。
        Box(
            Modifier
                .fillMaxWidth()
                .graphicsLayer { rotationZ = -1.2f }
                .shadow(7.dp, RoundedCornerShape(14.dp), clip = false)
                .background(CardWhite, RoundedCornerShape(14.dp))
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) {
                Text(label, fontSize = 11.sp, color = Color(0xFFB0BEBB), letterSpacing = 1.sp)
                Spacer(Modifier.height(7.dp))
                Text(
                    topics.joinToString("  ·  "),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    color = Ink,
                    lineHeight = 23.sp
                )
            }
            // 跨卡片上沿：offset y=-9dp、高 18dp → 上 9dp 露在卡外、下 9dp 压在卡内
            TapeStrip(modifier = Modifier.align(Alignment.TopCenter).offset(y = (-9).dp))
        }
    }
}

/** 标杆图同款胶带：略斜、淡鹅黄半透明、两端微毛边。父层是卡片，故这里只补 -2.1° 使绝对角≈-3.3° */
@Composable
private fun TapeStrip(modifier: Modifier = Modifier) {
    Box(
        modifier
            .graphicsLayer { rotationZ = -2.1f }
            .size(width = 72.dp, height = 18.dp)
            .background(Tape.copy(alpha = 0.62f), RoundedCornerShape(2.dp))
    )
}

/** 青绿线框图标阵列 */
@Composable
private fun IconRow(icons: List<StructureEngine.BriefIcon>) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        icons.take(4).forEach { icon ->
            Canvas(Modifier.size(26.dp)) { drawBriefIcon(icon) }
        }
    }
}

/** 自绘极简线框（2dp 青绿描边，全部用几何路径，不依赖图标字体） */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawBriefIcon(
    icon: StructureEngine.BriefIcon
) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = w * 0.075f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    val c = DeepGreen

    fun p(build: Path.() -> Unit): Path = Path().apply(build)

    when (icon) {
        StructureEngine.BriefIcon.DRILL -> {
            // 机身 + 手柄 + 钻头
            drawPath(
                p {
                    moveTo(w * 0.10f, h * 0.42f); lineTo(w * 0.66f, h * 0.42f)
                    lineTo(w * 0.66f, h * 0.26f); lineTo(w * 0.10f, h * 0.26f); close()
                }, c, style = stroke
            )
            drawPath(
                p {
                    moveTo(w * 0.24f, h * 0.42f); lineTo(w * 0.32f, h * 0.78f)
                    lineTo(w * 0.46f, h * 0.78f); lineTo(w * 0.44f, h * 0.42f)
                }, c, style = stroke
            )
            drawLine(c, Offset(w * 0.72f, h * 0.34f), Offset(w * 0.92f, h * 0.34f), strokeWidth = w * 0.055f)
        }
        StructureEngine.BriefIcon.BATTERY -> {
            drawRoundRect(
                c, Offset(w * 0.14f, h * 0.30f), androidx.compose.ui.geometry.Size(w * 0.60f, h * 0.42f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.06f), style = stroke
            )
            drawLine(c, Offset(w * 0.78f, h * 0.42f), Offset(w * 0.86f, h * 0.42f), strokeWidth = w * 0.06f)
            drawLine(c, Offset(w * 0.78f, h * 0.60f), Offset(w * 0.86f, h * 0.60f), strokeWidth = w * 0.06f)
            drawLine(c, Offset(w * 0.30f, h * 0.51f), Offset(w * 0.56f, h * 0.51f), strokeWidth = w * 0.05f)
        }
        StructureEngine.BriefIcon.MOLD -> {
            drawRoundRect(
                c, Offset(w * 0.10f, h * 0.16f), androidx.compose.ui.geometry.Size(w * 0.80f, h * 0.28f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.04f), style = stroke
            )
            drawRoundRect(
                c, Offset(w * 0.22f, h * 0.56f), androidx.compose.ui.geometry.Size(w * 0.56f, h * 0.28f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.04f), style = stroke
            )
            drawLine(c, Offset(w * 0.50f, h * 0.44f), Offset(w * 0.50f, h * 0.56f), strokeWidth = w * 0.05f)
        }
        StructureEngine.BriefIcon.GEAR -> {
            drawCircle(c, radius = w * 0.26f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
            drawCircle(c, radius = w * 0.09f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
            for (i in 0 until 6) {
                val a = Math.PI / 3 * i
                val r1 = w * 0.30f
                val r2 = w * 0.40f
                drawLine(
                    c,
                    Offset((w * 0.5f + r1 * Math.cos(a)).toFloat(), (h * 0.5f + r1 * Math.sin(a)).toFloat()),
                    Offset((w * 0.5f + r2 * Math.cos(a)).toFloat(), (h * 0.5f + r2 * Math.sin(a)).toFloat()),
                    strokeWidth = w * 0.05f
                )
            }
        }
        StructureEngine.BriefIcon.RULER -> {
            drawRoundRect(
                c, Offset(w * 0.08f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.26f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.04f), style = stroke
            )
            for (i in 0..3) {
                val x = w * (0.22f + i * 0.17f)
                drawLine(c, Offset(x, h * 0.36f), Offset(x, h * 0.50f), strokeWidth = w * 0.04f)
            }
        }
        StructureEngine.BriefIcon.PRICE -> {
            drawPath(
                p {
                    moveTo(w * 0.16f, h * 0.20f); lineTo(w * 0.54f, h * 0.20f)
                    lineTo(w * 0.84f, h * 0.50f); lineTo(w * 0.50f, h * 0.84f)
                    lineTo(w * 0.16f, h * 0.50f); close()
                }, c, style = stroke
            )
            drawCircle(c, radius = w * 0.045f, center = Offset(w * 0.34f, h * 0.38f), style = stroke)
        }
        StructureEngine.BriefIcon.HANDSHAKE -> {
            drawLine(c, Offset(w * 0.10f, h * 0.44f), Offset(w * 0.40f, h * 0.62f), strokeWidth = w * 0.06f)
            drawLine(c, Offset(w * 0.90f, h * 0.44f), Offset(w * 0.58f, h * 0.62f), strokeWidth = w * 0.06f)
            drawLine(c, Offset(w * 0.38f, h * 0.60f), Offset(w * 0.52f, h * 0.68f), strokeWidth = w * 0.05f)
            drawLine(c, Offset(w * 0.52f, h * 0.56f), Offset(w * 0.64f, h * 0.64f), strokeWidth = w * 0.05f)
        }
        StructureEngine.BriefIcon.TIME -> {
            drawCircle(c, radius = w * 0.34f, center = Offset(w * 0.5f, h * 0.52f), style = stroke)
            drawLine(c, Offset(w * 0.5f, h * 0.52f), Offset(w * 0.5f, h * 0.30f), strokeWidth = w * 0.055f)
            drawLine(c, Offset(w * 0.5f, h * 0.52f), Offset(w * 0.66f, h * 0.60f), strokeWidth = w * 0.055f)
        }
    }
}

/** 章节卡：虚线环徽章 01 + 纵向时间轴 */
@Composable
private fun PartCard(
    label: String,
    title: String,
    nodes: List<StructureEngine.TimelineNode>,
    keyPoints: List<String>
) {
    Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Box(
            Modifier
                .fillMaxWidth()
                .shadow(3.dp, RoundedCornerShape(16.dp), clip = false)
                .background(CardWhite, RoundedCornerShape(16.dp))
        ) {
            // PART 卡顶部的同款胶带，跨在卡片上沿（标杆图 PART 01 卡片顶部可见）
            TapeStrip(modifier = Modifier.align(Alignment.TopCenter).offset(y = (-13).dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge()
                    Spacer(Modifier.width(11.dp))
                    Column {
                        Text(label, fontSize = 10.sp, color = Accent, letterSpacing = 1.1.sp)
                        if (title.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                title, fontSize = 13.5.sp, color = Ink, lineHeight = 19.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (nodes.isNotEmpty()) {
                    Spacer(Modifier.height(14.dp))
                    nodes.forEachIndexed { i, node ->
                        TimelineRow(node.timeLabel, node.text, isLast = i == nodes.lastIndex)
                    }
                } else if (keyPoints.isNotEmpty()) {
                    // 没有真实时间点 → 不硬造时间轴，改「关键要点」列表（同款视觉，诚实且不空窗）
                    Spacer(Modifier.height(13.dp))
                    keyPoints.forEachIndexed { i, text ->
                        TimelineRow("", text, isLast = i == keyPoints.lastIndex)
                    }
                }
            }
        }
    }
}

/** 浅珊瑚粉虚线环圆形徽章 */
@Composable
private fun Badge() {
    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                color = Coral,
                radius = size.minDimension / 2 - 1.dp.toPx(),
                style = Stroke(
                    width = 1.4.dp.toPx(),
                    pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.2f, 3.4f), 0f)
                )
            )
        }
        Text("01", fontSize = 13.sp, color = DeepGreen, fontWeight = FontWeight.Medium)
    }
}

/** 单条时间轴：左圆点 + 竖虚线 + 右节点卡 */
@Composable
private fun TimelineRow(timeLabel: String, text: String, isLast: Boolean) {
    Row(Modifier.fillMaxWidth()) {
        Column(
            Modifier.width(20.dp).heightIn(min = 58.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Spacer(Modifier.height(if (timeLabel.isBlank()) 4.dp else 7.dp))
            Box(Modifier.size(7.dp).background(Accent, RoundedCornerShape(50)))
            if (!isLast) {
                Canvas(Modifier.weight(1f).padding(vertical = 2.dp)) {
                    drawLine(
                        color = Color(0xFFB9DED6),
                        start = Offset(size.width / 2, 0f),
                        end = Offset(size.width / 2, size.height),
                        strokeWidth = 1.3.dp.toPx(),
                        pathEffect = PathEffect.dashPathEffect(floatArrayOf(3f, 3f), 0f)
                    )
                }
            }
        }
        Spacer(Modifier.width(9.dp))
        Column(Modifier.weight(1f).padding(bottom = if (isLast) 0.dp else 9.dp)) {
            if (timeLabel.isNotBlank()) {
                Text(timeLabel, fontSize = 10.5.sp, color = DeepGreen, letterSpacing = 0.4.sp)
                Spacer(Modifier.height(3.dp))
            }
            Box(
                Modifier
                    .fillMaxWidth()
                    .background(NodeBg, RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(text, fontSize = 12.5.sp, color = Ink, lineHeight = 18.sp)
            }
        }
    }
}

