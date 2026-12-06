package com.paoge.hearassist.selfcheck.summary

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paoge.hearassist.selfcheck.QingAccent
import com.paoge.hearassist.selfcheck.QingAccentBg
import com.paoge.hearassist.selfcheck.QingInk
import com.paoge.hearassist.selfcheck.QingInkSub

/**
 * ==================== Phase 5-B · 轻量 Markdown 子集渲染（纯 Compose，零第三方库） ====================
 *
 * 只支持派单令蓝军锁定的最小语法集，其余原样渲染（绝不引入 Markdown 库）：
 *  - `#` / `##` / `###` 标题（22 / 18 / 16 sp）
 *  - `>` 引用（青绿淡底卡片）
 *  - `-` 无序列表（前置圆点）
 *  - `**加粗**`（行内加粗，SpanStyle）
 *  - 空行 = 段落间距
 *
 * 用途：会话纪要人工修订版（sessions.summaryOverride）的优先渲染。
 * 人工修订优先铁律：只要 summaryOverride 非空，Must 优先渲染它，规则引擎重算永不覆盖。
 */

/** 把 List<SummaryBlock> 格式化为可读 Markdown，作为模式 B 编辑器的初始值。 */
fun blocksToMarkdown(blocks: List<SummaryBlock>): String {
    if (blocks.isEmpty()) return ""
    val out = StringBuilder()
    blocks.forEach { b ->
        when (b) {
            is MetaBlock -> {
                if (b.categoryTag.isNotBlank()) out.append("> 📌 ${b.categoryTag}\n\n")
            }
            is TitleBlock -> {
                if (b.title.isNotBlank()) out.append("# ${b.title}\n")
                if (b.summary.isNotBlank()) out.append("${b.summary}\n")
                out.append("\n")
            }
            is StickyNoteBlock -> {
                if (b.topics.isNotEmpty()) {
                    out.append("## ${b.label.ifBlank { "核心议题" }}\n")
                    b.topics.forEach { out.append("- $it\n") }
                    out.append("\n")
                }
            }
            is TimelineBlock -> {
                if (b.partTitle.isNotBlank()) out.append("## ${b.partTitle}\n")
                b.nodes.forEach { n ->
                    val time = if (n.time.isNotBlank()) "${n.time}：" else ""
                    out.append("- $time${n.content}\n")
                }
                out.append("\n")
            }
            is BulletListBlock -> {
                if (b.partTitle.isNotBlank()) out.append("## ${b.partTitle}\n")
                b.items.forEach { out.append("- $it\n") }
                out.append("\n")
            }
        }
    }
    return out.toString().trimEnd() + "\n"
}

/** 渲染人工修订版 Markdown（逐行解析子集）。 */
@Composable
fun MarkdownLiteView(markdown: String, modifier: Modifier = Modifier) {
    Column(modifier.fillMaxWidth()) {
        markdown.lineSequence().forEach { raw ->
            val line = raw.trimEnd()
            when {
                line.startsWith("### ") -> MdHeading(line.removePrefix("### "), 16.sp)
                line.startsWith("## ") -> MdHeading(line.removePrefix("## "), 18.sp)
                line.startsWith("# ") -> MdHeading(line.removePrefix("# "), 22.sp)
                line.startsWith("> ") -> MdQuote(line.removePrefix("> "))
                line.startsWith("- ") -> MdBullet(line.removePrefix("- "))
                line.isBlank() -> Spacer(Modifier.height(8.dp))
                else -> MdParagraph(line)
            }
        }
    }
}

@Composable
private fun MdHeading(text: String, size: androidx.compose.ui.unit.TextUnit) {
    Text(
        annotateBold(text),
        fontSize = size,
        fontWeight = FontWeight.Medium,
        color = QingInk,
        lineHeight = size * 1.35f,
        modifier = Modifier.padding(top = 6.dp, bottom = 4.dp)
    )
}

@Composable
private fun MdQuote(text: String) {
    Surface(shape = RoundedCornerShape(10.dp), color = QingAccentBg) {
        Text(
            annotateBold(text),
            fontSize = 13.sp,
            color = QingAccent,
            lineHeight = 19.sp,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 9.dp)
        )
    }
    Spacer(Modifier.height(4.dp))
}

@Composable
private fun MdBullet(text: String) {
    Row(Modifier.fillMaxWidth().padding(vertical = 3.dp), verticalAlignment = Alignment.Top) {
        Box(
            Modifier.size(6.dp).padding(top = 7.dp)
                .then(Modifier.background(QingAccent, RoundedCornerShape(50)))
        )
        Spacer(Modifier.width(10.dp))
        Text(annotateBold(text), fontSize = 13.sp, color = QingInk, lineHeight = 19.sp,
            modifier = Modifier.weight(1f))
    }
}

@Composable
private fun MdParagraph(text: String) {
    Text(annotateBold(text), fontSize = 13.sp, color = QingInk, lineHeight = 20.sp,
        modifier = Modifier.padding(vertical = 2.dp))
}

/** 解析行内 `**加粗**`；无加粗时直接返回原文（避免多余 AnnotatedString 开销）。 */
private fun annotateBold(text: String): androidx.compose.ui.text.AnnotatedString {
    if (!text.contains("**")) return androidx.compose.ui.text.AnnotatedString(text)
    return buildAnnotatedString {
        var i = 0
        while (i < text.length) {
            val start = text.indexOf("**", i)
            if (start < 0) { append(text.substring(i)); break }
            if (start > i) append(text.substring(i, start))
            val end = text.indexOf("**", start + 2)
            if (end < 0) { append(text.substring(start)); break }
            withStyle(SpanStyle(fontWeight = FontWeight.Bold)) {
                append(text.substring(start + 2, end))
            }
            i = end + 2
        }
    }
}
