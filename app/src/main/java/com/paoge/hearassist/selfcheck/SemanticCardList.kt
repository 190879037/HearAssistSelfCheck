package com.paoge.hearassist.selfcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paoge.hearassist.selfcheck.semantic.SemanticBridge
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import com.paoge.hearassist.selfcheck.semantic.SemanticIndex

/**
 * v0.3 主链路渲染层：把 SemanticBridge.BriefingDoc 画成卡片。
 *
 * 这一段替代的是"图元只用来判类型、文本另走一套"的旧做法。
 * 现在卡片上的每一个数字、每一条待办，都直接来自引擎，并带着自己的回听坐标。
 * 点一下就能跳回原音那一句——这是 v0.3 契约里唯一算得上"功能"的东西，
 * 其余都是在保证这件事不被中间层弄丢。
 */
private val Ink = Color(0xFF1C1F26)
private val InkSub = Color(0xFF5B6270)
private val CardBg = Color(0xFFFFFFFF)
private val LineC = Color(0xFFE3E6EC)
private val Accent = Color(0xFF1F5EFF)
private val WarnBg = Color(0xFFFFF4E5)
private val WarnFg = Color(0xFFA35C00)

private fun mmss(ms: Long): String {
    val s = (ms.coerceAtLeast(0)) / 1000
    return "%02d:%02d".format(s / 60, s % 60)
}

/**
 * 时间标签：**没有时间轴就说没有**。
 *
 * 实录是纯文字时引擎给的 startMs 是 -1，此前这里 `?: 0L` 会把它印成 00:00，
 * 用户点上去跳到录音开头——那不是"没找到"，是骗他"在这儿"。
 * 合成/真机有坐标时正常显示分秒。
 */
private fun tsLabel(ms: Long?): String = if (ms == null || ms < 0) "时间未知" else mmss(ms)

private fun seekable(ms: Long?): Boolean = ms != null && ms >= 0

/** 卡片视图模型：把锁定块与普通块压成同一个形状，UI 不必到处分叉 */
private data class BlockView(
    val id: String,
    val fig: String,
    val title: String,
    val points: Map<String, SemanticEngine.PointV2>,
    val range: List<String>
)

/**
 * 图元枚举的人话名。
 *
 * 引擎里的 `bar_chart` / `compare_table` 是给机器和标尺认的，不是给用户看的；
 * 之前直接把枚举印在卡上，用户读到的是"bar_chart 3 个数据点"。枚举值本身一个不许改，
 * 只在展示层翻译。
 */
private fun figName(fig: String): String = when (fig) {
    SemanticEngine.Fig.BAR -> "柱状对比"
    SemanticEngine.Fig.CMP -> "对照表"
    SemanticEngine.Fig.RING -> "占比"
    SemanticEngine.Fig.MATRIX -> "评分"
    SemanticEngine.Fig.FALLBACK -> "要点"
    else -> "要点"
}

/** 声场徽章：右近场/左近场/远场/电话/mixed/未标注，一个都不许猜 */
@Composable
private fun AcousticChip(tag: String?) {
    val (txt, fg, bg) = when (tag) {
        "near_field_left" -> Triple("左近场", Color(0xFF1F5EFF), Color(0xFFF2F6FF))
        "near_field_right" -> Triple("右近场", Color(0xFF7C3AED), Color(0xFFF8F4FF))
        "near_field" -> Triple("近场", Color(0xFF1F5EFF), Color(0xFFF2F6FF))
        "far_field" -> Triple("远场", Color(0xFF0F7B4F), Color(0xFFF1FAF5))
        "telephony" -> Triple("电话", Color(0xFFC2410C), Color(0xFFFFF6EF))
        "mixed" -> Triple("多方位混合", Color(0xFFB4560B), Color(0xFFFFF7E8))
        "omnidirectional" -> Triple("全向", InkSub, Color(0xFFF1F2F6))
        else -> Triple("未标注", InkSub, Color(0xFFF1F2F6))
    }
    Box(
        Modifier.clip(RoundedCornerShape(20.dp)).background(bg).padding(horizontal = 7.dp, vertical = 2.dp)
    ) {
        Text(txt, fontSize = 10.sp, color = fg)
    }
}

@Composable
private fun SectionTitle(t: String) {
    Text(
        t, fontSize = 12.sp, color = InkSub, fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 14.dp, bottom = 6.dp)
    )
}

/**
 * 语义线一行。三类共用一个骨架，只在标签和副标题上分叉：
 *   待办 → 蓝，副标题带责任人/期限（有才显示，没有不编）
 *   问题 → 橙
 *   决定 → 绿
 *
 * 点击行为与数据点完全一致：跳到这条线所属 seg 的毫秒坐标，seek_maxdiff=0 不破例。
 */
@Composable
private fun LineRow(
    line: SemanticIndex.SemLine,
    seg: SemanticEngine.Seg?,
    onSeek: (Long) -> Unit
) {
    val (tag, fg, bg) = when (line) {
        is SemanticIndex.SemLine.Act -> Triple("待办", Color(0xFF1F5EFF), Color(0xFFF2F6FF))
        is SemanticIndex.SemLine.Iss -> Triple("问题", Color(0xFFC2410C), Color(0xFFFFF6EF))
        is SemanticIndex.SemLine.Dec -> Triple("决定", Color(0xFF0F7B4F), Color(0xFFF1FAF5))
    }
    Row(
        Modifier.fillMaxWidth()
            .clickable(enabled = seekable(seg?.startMs)) { seg?.startMs?.let(onSeek) }
            .padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(4.dp)).background(bg)
                .padding(horizontal = 5.dp, vertical = 1.dp)
        ) { Text(tag, fontSize = 9.sp, color = fg, fontWeight = FontWeight.Bold) }
        Spacer(Modifier.width(8.dp))
        Column(Modifier.weight(1f)) {
            Text(
                line.text, fontSize = 13.sp, color = Ink,
                maxLines = 2, overflow = TextOverflow.Ellipsis
            )
            if (line is SemanticIndex.SemLine.Act &&
                (line.owner.isNotBlank() || line.deadline.isNotBlank())
            ) {
                Text(
                    listOfNotNull(
                        line.owner.takeIf { it.isNotBlank() }?.let { "责任人 $it" },
                        line.deadline.takeIf { it.isNotBlank() }?.let { "期限 $it" }
                    ).joinToString(" · "),
                    fontSize = 10.sp, color = InkSub, modifier = Modifier.padding(top = 2.dp)
                )
            }
        }
        Spacer(Modifier.width(6.dp))
        Text(tsLabel(seg?.startMs), fontSize = 10.sp, color = InkSub)
    }
}

/**
 * @param onSeek 点击条目回调：毫秒坐标。上层负责把播放器 seek 过去。
 */
@Composable
fun SemanticCardList(
    doc: SemanticBridge.BriefingDoc,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier
) {
    val out = doc.semantic
    val allBlocks = buildList {
        out.lockedBlocks.forEach { lb ->
            add(BlockView(lb.blockId, lb.primitiveType, "", lb.points, lb.sourceSeg))
        }
        out.blocks.forEach { b ->
            add(BlockView(b.id, b.figure, b.title, b.points, b.segRange))
        }
    }

    Column(modifier.fillMaxWidth().padding(horizontal = 14.dp)) {

        if (doc.structureReady && doc.headline.isNotBlank()) {
            Text(
                doc.headline, fontSize = 20.sp, color = Ink, fontWeight = FontWeight.SemiBold,
                modifier = Modifier.padding(top = 12.dp)
            )
            if (doc.summary.isNotBlank()) {
                Text(doc.summary, fontSize = 12.sp, color = InkSub, modifier = Modifier.padding(top = 4.dp))
            }
        }

        allBlocks.forEach { bv ->
            val bid = bv.id
            val fig = bv.fig
            val points = bv.points
            val lines = SemanticIndex.linesIn(out, bv.range)
            // 卡外标题用块自己的标题（引擎给的"月度排产"这类），没有就退到图元人话名；
            // 卡内 badge 固定用图元名，两者不再同字重复
            SectionTitle(
                when {
                    bid.startsWith("b_4") -> "锁定块 · $bid"
                    bv.title.isNotBlank() -> bv.title
                    else -> figName(fig)
                }
            )
            Column(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                    .background(CardBg)
                    .padding(14.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (bid.startsWith("b_4")) "已锁定" else figName(fig),
                        fontSize = 11.sp, color = Accent, fontWeight = FontWeight.Bold
                    )
                    Spacer(Modifier.width(8.dp))
                    // 没有数据点、但有语义线的卡，不该在标题上说"0 个数据点"——
                    // 它是有内容的，只是内容不是数字。
                    Text(
                        when {
                            points.isNotEmpty() && lines.isNotEmpty() -> "${points.size} 个数据点 · ${lines.size} 条要点"
                            points.isNotEmpty() -> "${points.size} 个数据点"
                            lines.isNotEmpty() -> "${lines.size} 条要点"
                            else -> "无数据点"
                        },
                        fontSize = 11.sp, color = InkSub,
                        modifier = Modifier.weight(1f)
                    )
                    AcousticChip(null)
                }
                if (points.isEmpty() && lines.isEmpty()) {
                    // 兜底：既无点又无线，给一句原文当"这段在讲什么"。
                    // 直接取区间首句，不改写、不总结——宁可朴素，不许编。
                    val raw = doc.segs.firstOrNull { it.id == bv.range.firstOrNull() }?.text
                    Text(
                        raw ?: "没过熔断，没有可渲染的数据点（不画假图）",
                        fontSize = 11.sp, color = InkSub,
                        maxLines = 3, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }
                points.entries.sortedBy { it.key }.forEach { (pid, p) ->
                    val span = p.sourceSeg.firstOrNull()
                    val seg = doc.segs.firstOrNull { it.id == span }
                    Row(
                        Modifier.fillMaxWidth()
                            .clickable(enabled = seekable(seg?.startMs)) {
                                seg?.startMs?.let(onSeek)
                            }
                            .padding(vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            p.label, fontSize = 14.sp, color = Ink, fontWeight = FontWeight.Medium,
                            maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        if (p.provenance.userLocked) {
                            Box(
                                Modifier.clip(RoundedCornerShape(4.dp)).background(WarnBg)
                                    .padding(horizontal = 5.dp, vertical = 1.dp)
                            ) { Text("已改", fontSize = 9.sp, color = WarnFg) }
                            Spacer(Modifier.width(6.dp))
                        }
                        Text(
                            "${p.value.toLong()}${p.unit}", fontSize = 15.sp, color = Ink,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(Modifier.width(10.dp))
                        AcousticChip(seg?.acousticTag)
                        Spacer(Modifier.width(6.dp))
                        Text(tsLabel(seg?.startMs), fontSize = 11.sp, color = InkSub)
                    }
                }
                // 第二轨：语义线入卡。没有这几行，一张"3 条待办 0 个数据点"的卡
                // 在界面上就是空白——引擎抽出来的东西前端不接，等于没抽。
                lines.forEach { line ->
                    LineRow(line, doc.segs.firstOrNull { it.id == line.segId }, onSeek)
                }
            }
        }

        if (out.pending.isNotEmpty()) {
            SectionTitle("待确认 · ${out.pending.size} 条")
            out.pending.forEach { pd ->
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 10.dp).clip(RoundedCornerShape(12.dp))
                        .background(CardBg).padding(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            Modifier.clip(RoundedCornerShape(5.dp)).background(WarnBg)
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) { Text("待定", fontSize = 10.sp, color = WarnFg, fontWeight = FontWeight.Bold) }
                        Spacer(Modifier.width(8.dp))
                        Text(pd.term, fontSize = 15.sp, color = Ink, fontWeight = FontWeight.SemiBold)
                    }
                    // 单段多待办：一条一段，勾掉一条不影响另一条
                    pd.subItems.forEach { sub ->
                        val subSeg = doc.segs.firstOrNull { it.id == sub.segId }
                        Row(
                            Modifier.fillMaxWidth()
                                .clickable(enabled = seekable(subSeg?.startMs)) {
                                    subSeg?.startMs?.let(onSeek)
                                }
                                .padding(start = 10.dp, top = 8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                Modifier.clip(RoundedCornerShape(4.dp)).background(Color(0xFFF0F2F7))
                                    .padding(horizontal = 6.dp, vertical = 1.dp)
                            ) { Text(sub.term, fontSize = 10.sp, color = InkSub) }
                            Spacer(Modifier.width(8.dp))
                            Text(
                                sub.snippet, fontSize = 12.sp, color = InkSub,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Text(tsLabel(subSeg?.startMs), fontSize = 11.sp, color = InkSub)
                        }
                    }
                }
            }
        }

        if (out.facts.isNotEmpty() || out.decisions.isNotEmpty()) {
            SectionTitle("已确认 · ${out.facts.size + out.decisions.size} 条")
            (out.facts + out.decisions).forEach { (name, segs) ->
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp))
                        .background(CardBg).padding(14.dp)
                ) {
                    Text(name, fontSize = 14.sp, color = Ink, fontWeight = FontWeight.SemiBold)
                    Text(
                        "来源 ${segs.joinToString(",")}",
                        fontSize = 10.sp, color = InkSub, modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
        }

        if (out.unclearItems.isNotEmpty()) {
            SectionTitle("低置信 · 留在模糊池")
            out.unclearItems.forEach { u ->
                Column(
                    Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(RoundedCornerShape(12.dp))
                        .background(CardBg).padding(14.dp)
                ) {
                    Text(u.raw, fontSize = 13.sp, color = Ink, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        "置信 ${(u.conf * 100).toInt()}% · 不进纪要",
                        fontSize = 10.sp, color = InkSub, modifier = Modifier.padding(top = 4.dp)
                    )
                }
            }
        }

        if (allBlocks.isEmpty() && out.pending.isEmpty() && out.unclearItems.isEmpty()) {
            Text(
                "这一场没有可出图的内容（不画假图）",
                fontSize = 13.sp, color = InkSub, modifier = Modifier.padding(20.dp)
            )
        }
        Spacer(Modifier.padding(bottom = 30.dp))
    }
}
