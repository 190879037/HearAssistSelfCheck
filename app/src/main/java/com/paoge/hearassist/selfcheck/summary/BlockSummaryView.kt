package com.paoge.hearassist.selfcheck.summary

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
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paoge.hearassist.selfcheck.StructureEngine

/**
 * Phase 5-A · 新 Block 渲染路径（useBlockPipeline=true）。
 *
 * 视觉铁律（红军熔断 1 裁决）：本文件的每个视觉参数都逐项复用 BriefingPanel.kt 现值——
 * 胶带 #F4CCC3（不是 #F4B8B4，后者仅徽章环）、卡片 -1.2°、胶带绝对 -3.3°、
 * 8 个 Canvas 自绘线框图标、图标下虚线、珊瑚粉虚线徽章环、#EBF5F2 节点卡。
 * 双态对比若发现差异，只改「数据映射」，严禁改这里的渲染参数去凑像素。
 *
 * drawBriefIcon 是 BriefingPanel.kt 的私有函数，此处逐字复制一份（视觉等价且不动旧文件），
 * 待 5-B 清理旧路径后自然收敛为唯一实现。
 */

// —— 与 BriefingPanel.kt:37-48 逐项一致 ——
private val Ink = Color(0xFF1F2A28)
private val InkSub = Color(0xFF6B7B78)
private val Accent = Color(0xFF17B8A6)
private val DeepGreen = Color(0xFF2E7D6B)
private val NodeBg = Color(0xFFEBF5F2)
private val Tape = Color(0xFFF4CCC3)      // 实测标杆图淡暖米粉/鹅黄
private val Coral = Color(0xFFF4B8B4)     // 徽章虚线环（S1 中 #F4B8B4 的唯一正确用途）
private val DashGray = Color(0xFFDDE4E2)
private val CardWhite = Color(0xFFFFFFFF)

@Composable
fun BlockSummaryView(
    blocks: List<SummaryBlock>,
    listening: Boolean,
    modifier: Modifier = Modifier
) {
    Column(
        modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 14.dp)
    ) {
        if (blocks.isEmpty()) {
            Placeholder(listening)
            return@Column
        }

        // 按 type 渲染；未知/预留块类型跳过（5-B/5-C 才会产出，5-A 不提前实现）
        blocks.forEach { block ->
            when (block) {
                is MetaBlock -> Unit                 // META 与 TITLE 合并入头图区，避免重复标签
                is TitleBlock -> Headline(meta = blocks.filterIsInstance<MetaBlock>().firstOrNull(), title = block)
                is StickyNoteBlock -> {
                    Spacer(Modifier.height(10.dp))
                    StickyNote(block)
                    Spacer(Modifier.height(14.dp))
                    IconRow(block.iconKeys)
                    Spacer(Modifier.height(9.dp))
                    DashLine()
                    Spacer(Modifier.height(16.dp))
                }
                is TimelineBlock -> {
                    Spacer(Modifier.height(12.dp - 12.dp)) // PART 卡自带 top padding，此处抵消外层
                    PartCard(
                        partIndex = block.partIndex,
                        partTitle = block.partTitle,
                        times = block.nodes.map { it.time },
                        contents = block.nodes.map { it.content }
                    )
                    Spacer(Modifier.height(8.dp))
                }
                is BulletListBlock -> {
                    PartCard(
                        partIndex = block.partIndex,
                        partTitle = block.partTitle,
                        times = List(block.items.size) { "" },  // 空时间 → 与旧 keyPoints 降级同款
                        contents = block.items
                    )
                    Spacer(Modifier.height(8.dp))
                }
                else -> Unit   // KEY_VALUE / COMPARE_BAR 等预留类型：5-A 不实现
            }
        }
    }
}

/** 空态占位：与 BriefingPanel.BriefingPlaceholder 逐字一致 */
@Composable
private fun Placeholder(listening: Boolean) {
    Box(
        Modifier.fillMaxWidth().padding(top = 26.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                if (listening) "正在整理这场会谈的要点…" else "启动后，这里会实时长成图文纪要",
                fontSize = 13.sp, color = InkSub
            )
            Spacer(Modifier.height(6.dp))
            Text(
                if (listening) "听到「这次要谈 / 重点是」会自动提炼议题" else "标题摘要 · 核心议题便利贴 · 时间轴",
                fontSize = 11.sp, color = Color(0xFFA9B7B4)
            )
        }
    }
}

/** 头图区：META 标签 + TITLE 大字 + 摘要，等同 BriefingPanel:68-99 */
@Composable
private fun Headline(meta: MetaBlock?, title: TitleBlock) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 6.dp)) {
        if (meta != null && meta.categoryTag.isNotBlank()) {
            Box(
                Modifier.background(Color(0xFFE4F5F2), RoundedCornerShape(50))
                    .padding(horizontal = 9.dp, vertical = 3.dp)
            ) {
                Text(meta.categoryTag, fontSize = 11.sp, color = DeepGreen, letterSpacing = 0.5.sp)
            }
            Spacer(Modifier.height(8.dp))
        }
        Text(
            title.title,
            fontSize = 22.sp,
            fontWeight = FontWeight.Medium,
            color = Ink,
            lineHeight = 29.sp,
            letterSpacing = 0.2.sp
        )
        if (title.summary.isNotBlank()) {
            Spacer(Modifier.height(6.dp))
            Text(
                title.summary,
                fontSize = 12.5.sp, color = InkSub, lineHeight = 19.sp,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
        }
    }
}

/** 手账胶带便利贴：与 BriefingPanel.TopicStickyNote 逐参数一致（卡 -1.2°、胶带跨上沿各 9dp） */
@Composable
private fun StickyNote(block: StickyNoteBlock) {
    Box(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, top = 13.dp, bottom = 4.dp)) {
        Box(
            Modifier.fillMaxWidth()
                .graphicsLayer { rotationZ = -1.2f }
                .shadow(7.dp, RoundedCornerShape(14.dp), clip = false)
                .background(CardWhite, RoundedCornerShape(14.dp))
        ) {
            Column(Modifier.padding(horizontal = 16.dp, vertical = 18.dp)) {
                Text(
                    block.label.ifBlank { "本场关键词" },
                    fontSize = 11.sp, color = Color(0xFFB0BEBB), letterSpacing = 1.sp
                )
                Spacer(Modifier.height(7.dp))
                Text(
                    block.topics.joinToString("  ·  "),
                    fontSize = 15.sp, fontWeight = FontWeight.Medium, color = Ink, lineHeight = 23.sp
                )
            }
            TapeStrip(modifier = Modifier.align(Alignment.TopCenter).offset(y = (-9).dp))
        }
    }
}

/** 胶带：绝对斜角 ≈ -3.3°（父层 -1.2° + 自身 -2.1°），#F4CCC3 α0.62，72×18dp */
@Composable
private fun TapeStrip(modifier: Modifier = Modifier) {
    Box(
        modifier.graphicsLayer { rotationZ = -2.1f }
            .size(width = 72.dp, height = 18.dp)
            .background(Tape.copy(alpha = 0.62f), RoundedCornerShape(2.dp))
    )
}

/** 图标行：iconKeys ← BriefIcon.name（S2），逐字复用 drawBriefIcon */
@Composable
private fun IconRow(iconKeys: List<String>) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(18.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        iconKeys.take(4).forEach { key ->
            val icon = runCatching { StructureEngine.BriefIcon.valueOf(key) }.getOrNull() ?: return@forEach
            Canvas(Modifier.size(26.dp)) { drawBriefIcon(icon) }
        }
    }
}

/** 图标下方横向虚线（与 BriefingPanel:110-118 一致） */
@Composable
private fun DashLine() {
    Canvas(Modifier.fillMaxWidth().height(1.dp)) {
        drawLine(
            color = DashGray,
            start = Offset(0f, size.height / 2),
            end = Offset(size.width, size.height / 2),
            strokeWidth = 1.dp.toPx(),
            pathEffect = PathEffect.dashPathEffect(floatArrayOf(4f, 4f), 0f)
        )
    }
}

/** 章节卡：虚线环徽章 + 纵向时间轴/要点（与 BriefingPanel.PartCard 逐参数一致） */
@Composable
private fun PartCard(partIndex: Int, partTitle: String, times: List<String>, contents: List<String>) {
    Box(Modifier.fillMaxWidth().padding(top = 12.dp)) {
        Box(
            Modifier.fillMaxWidth()
                .shadow(3.dp, RoundedCornerShape(16.dp), clip = false)
                .background(CardWhite, RoundedCornerShape(16.dp))
        ) {
            TapeStrip(modifier = Modifier.align(Alignment.TopCenter).offset(y = (-13).dp))
            Column(Modifier.fillMaxWidth().padding(horizontal = 15.dp, vertical = 18.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Badge(partIndex)
                    Spacer(Modifier.width(11.dp))
                    Column {
                        // 5C-08：原来这里写死「PART %02d · 来意」，不管第几段都挂「来意」，
                        // 是彻头彻尾的假语义。现在只显示序号，标题交给 partTitle 承载。
                        Text("PART %02d".format(partIndex), fontSize = 10.sp, color = Accent, letterSpacing = 1.1.sp)
                        if (partTitle.isNotBlank()) {
                            Spacer(Modifier.height(3.dp))
                            Text(
                                partTitle, fontSize = 13.5.sp, color = Ink, lineHeight = 19.sp,
                                maxLines = 2, overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                }
                if (contents.isNotEmpty()) {
                    Spacer(Modifier.height(if (times.firstOrNull().isNullOrBlank()) 13.dp else 14.dp))
                    contents.forEachIndexed { i, text ->
                        TimelineRow(
                            timeLabel = times.getOrNull(i).orEmpty(),
                            text = text,
                            isLast = i == contents.lastIndex
                        )
                    }
                }
            }
        }
    }
}

/** 浅珊瑚粉虚线环圆形徽章（与 BriefingPanel.Badge 一致，序号改为 partIndex） */
@Composable
private fun Badge(partIndex: Int) {
    Box(Modifier.size(34.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            drawCircle(
                color = Coral,
                radius = size.minDimension / 2 - 1.dp.toPx(),
                style = Stroke(width = 1.4.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.2f, 3.4f), 0f))
            )
        }
        Text("%02d".format(partIndex), fontSize = 13.sp, color = DeepGreen, fontWeight = FontWeight.Medium)
    }
}

/** 单条时间轴：左圆点 + 竖虚线 + 右节点卡（与 BriefingPanel.TimelineRow 一致） */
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
                        start = Offset(size.width / 2, 0f), end = Offset(size.width / 2, size.height),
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
                Modifier.fillMaxWidth()
                    .background(NodeBg, RoundedCornerShape(9.dp))
                    .padding(horizontal = 10.dp, vertical = 8.dp)
            ) {
                Text(text, fontSize = 12.5.sp, color = Ink, lineHeight = 18.sp)
            }
        }
    }
}

/** 逐字复制自 BriefingPanel.drawBriefIcon（2dp 青绿描边，零图片资源） */
private fun DrawScope.drawBriefIcon(icon: StructureEngine.BriefIcon) {
    val w = size.width
    val h = size.height
    val stroke = Stroke(width = w * 0.075f, cap = androidx.compose.ui.graphics.StrokeCap.Round)
    val c = DeepGreen
    fun p(build: Path.() -> Unit): Path = Path().apply(build)
    when (icon) {
        StructureEngine.BriefIcon.DRILL -> {
            drawPath(p {
                moveTo(w * 0.10f, h * 0.42f); lineTo(w * 0.66f, h * 0.42f)
                lineTo(w * 0.66f, h * 0.26f); lineTo(w * 0.10f, h * 0.26f); close()
            }, c, style = stroke)
            drawPath(p {
                moveTo(w * 0.24f, h * 0.42f); lineTo(w * 0.32f, h * 0.78f)
                lineTo(w * 0.46f, h * 0.78f); lineTo(w * 0.44f, h * 0.42f)
            }, c, style = stroke)
            drawLine(c, Offset(w * 0.72f, h * 0.34f), Offset(w * 0.92f, h * 0.34f), strokeWidth = w * 0.055f)
        }
        StructureEngine.BriefIcon.BATTERY -> {
            drawRoundRect(c, Offset(w * 0.14f, h * 0.30f), androidx.compose.ui.geometry.Size(w * 0.60f, h * 0.42f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.06f), style = stroke)
            drawLine(c, Offset(w * 0.78f, h * 0.42f), Offset(w * 0.86f, h * 0.42f), strokeWidth = w * 0.06f)
            drawLine(c, Offset(w * 0.78f, h * 0.60f), Offset(w * 0.86f, h * 0.60f), strokeWidth = w * 0.06f)
            drawLine(c, Offset(w * 0.30f, h * 0.51f), Offset(w * 0.56f, h * 0.51f), strokeWidth = w * 0.05f)
        }
        StructureEngine.BriefIcon.MOLD -> {
            drawRoundRect(c, Offset(w * 0.10f, h * 0.16f), androidx.compose.ui.geometry.Size(w * 0.80f, h * 0.28f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.04f), style = stroke)
            drawRoundRect(c, Offset(w * 0.22f, h * 0.56f), androidx.compose.ui.geometry.Size(w * 0.56f, h * 0.28f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.04f), style = stroke)
            drawLine(c, Offset(w * 0.50f, h * 0.44f), Offset(w * 0.50f, h * 0.56f), strokeWidth = w * 0.05f)
        }
        StructureEngine.BriefIcon.GEAR -> {
            drawCircle(c, radius = w * 0.26f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
            drawCircle(c, radius = w * 0.09f, center = Offset(w * 0.5f, h * 0.5f), style = stroke)
            for (i in 0 until 6) {
                val a = Math.PI / 3 * i
                drawLine(c,
                    Offset((w * 0.5f + w * 0.30f * Math.cos(a)).toFloat(), (h * 0.5f + w * 0.30f * Math.sin(a)).toFloat()),
                    Offset((w * 0.5f + w * 0.40f * Math.cos(a)).toFloat(), (h * 0.5f + w * 0.40f * Math.sin(a)).toFloat()),
                    strokeWidth = w * 0.05f)
            }
        }
        StructureEngine.BriefIcon.RULER -> {
            drawRoundRect(c, Offset(w * 0.08f, h * 0.36f), androidx.compose.ui.geometry.Size(w * 0.84f, h * 0.26f),
                androidx.compose.ui.geometry.CornerRadius(w * 0.04f), style = stroke)
            for (i in 0..3) {
                val x = w * (0.22f + i * 0.17f)
                drawLine(c, Offset(x, h * 0.36f), Offset(x, h * 0.50f), strokeWidth = w * 0.04f)
            }
        }
        StructureEngine.BriefIcon.PRICE -> {
            drawPath(p {
                moveTo(w * 0.16f, h * 0.20f); lineTo(w * 0.54f, h * 0.20f)
                lineTo(w * 0.84f, h * 0.50f); lineTo(w * 0.50f, h * 0.84f)
                lineTo(w * 0.16f, h * 0.50f); close()
            }, c, style = stroke)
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
