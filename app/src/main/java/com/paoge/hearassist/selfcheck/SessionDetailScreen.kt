package com.paoge.hearassist.selfcheck

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.webkit.WebView
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paoge.hearassist.selfcheck.data.db.AppDatabase
import com.paoge.hearassist.selfcheck.summary.BlockSummaryView
import com.paoge.hearassist.selfcheck.summary.MarkdownLiteView
import com.paoge.hearassist.selfcheck.summary.StructureBlockAdapter
import com.paoge.hearassist.selfcheck.summary.TemplateRenderer
import com.paoge.hearassist.selfcheck.summary.SummaryBlock
import com.paoge.hearassist.selfcheck.semantic.SemanticBridge
import com.paoge.hearassist.selfcheck.semantic.SemanticEngine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 会话详情页（成稿态）—— 泡哥 2026-12-05 指令：
 * 「直接点击某一条会议纪要，应该是精美的纪要打开，而不是到编辑状态的纪要。」
 *
 * 职责边界：
 * - 点列表条目 → 打开本页（成稿态回看）；左滑「修改」→ 才进双模修订工作台（编辑态）。
 * - 渲染优先级（永久铁律）：summaryOverride 非空 → 人工修订版 Markdown（MarkdownLiteView）；
 *   否则 → 规则引擎 blocks（BlockSummaryView）。
 * - 数据源纪律（熔断2候选A）：全部走 DB 单向源，不碰内存 captionSegments。
 * - 修订完成后 revisionTick 变化 → 整页重载，人工版即时生效。
 */
@Composable
fun SessionDetailScreen(
    sessionId: Long,
    onBack: () -> Unit,
    /** 打开双模修订工作台（编辑态入口唯一走这里 / 列表左滑「修改」） */
    onRevise: (Long) -> Unit,
    /** 修订完成计数：变化即整页重载 */
    revisionTick: Int
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val db = remember { AppDatabase.get(ctx) }

    var title by remember { mutableStateOf("") }
    var createdAt by remember { mutableStateOf(0L) }
    var manualMarkdown by remember { mutableStateOf("") }
    var blocks by remember { mutableStateOf<List<SummaryBlock>>(emptyList()) }
    var loaded by remember { mutableStateOf(false) }

    /**
     * v0.3 主链路：图元卡片（SemanticBridge）与文本纪要（StructureBlockAdapter）并行装配。
     *
     * 为什么并存而不是直接替换：文本骨架那套版式是泡哥认可过的，图元是新增的一层。
     * 两条链各出各的，顶栏一键切换，谁出问题都不至于把另一条拖下水。
     */
    var semanticDoc by remember { mutableStateOf<SemanticBridge.BriefingDoc?>(null) }
    var showSemantic by remember { mutableStateOf(false) }
    /** 点击卡片后的回听坐标。真机联调时接 MediaPlayer.seekTo；当前先落状态，UI 可见 */
    var pendingSeek by remember { mutableStateOf<Long?>(null) }

    /**
     * 视觉模板（2026-12-05 泡哥指令）：没被否定的版式全部内置，可逐套切换。
     * 点顶栏「版式」循环切换皮肤；渲染失败自动回落 Compose 版，不影响阅读。
     */
    var styleIdx by remember(sessionId) { mutableStateOf(0) }
    var useTemplate by remember(sessionId) { mutableStateOf(true) }
    /** 用户手动点过「版N」后，装载完成不再覆盖他选的皮 */
    var styleTouched by remember(sessionId) { mutableStateOf(false) }

    // 原始转写全文（喂给图元检测）：结构句常被分块改写成表格行，图元只能从原文里找
    var rawTexts by remember(sessionId) { mutableStateOf<List<String>>(emptyList()) }

    // 整页数据装载：session 元信息 + displayTexts → 规则引擎 blocks（后台线程，不卡主线程）
    LaunchedEffect(sessionId, revisionTick) {
        loaded = false
        var autoStyle = -1
        withContext(Dispatchers.IO) {
            // getById 是 suspend 单条直查；sessionDao 无 allOnce（全表走 observeAll Flow）
            val s = db.sessionDao().getById(sessionId)
            title = s?.title ?: ""
            createdAt = s?.createdAt ?: 0L
            manualMarkdown = s?.summaryOverride ?: ""
            val texts = db.transcriptSegmentDao().aliveDisplayTextsOfSession(sessionId)
            rawTexts = texts
            blocks = if (texts.isEmpty()) emptyList()
            else StructureBlockAdapter.buildBlocks(texts, sessionTitle = title)

            // v0.3：同一份 DB 数据喂给图元引擎。带时间戳，才能点上就跳回那一句。
            // privacySanitized 传 true 的依据：进库的文本是端侧离线转写+用户可见的库内数据，
            // 不存在"外发在线模型"的路径（红线要求的脱敏是针对出站，不是针对本地库）。
            val segs = db.transcriptSegmentDao().entitiesOfSession(sessionId).map { e ->
                SemanticEngine.Seg(
                    id = "s_" + e.id.toString().padStart(3, '0'),
                    text = e.displayText,
                    conf = 0.95,               // 库内为人工确认过的展示文本，置信按高处理
                    startMs = e.startTimeMs,
                    endMs = e.endTimeMs,
                    acousticTag = null          // Room 12 还没有 acoustic 列，这里不编
                )
            }
            semanticDoc = if (segs.isEmpty()) null else runCatching {
                SemanticBridge.build(
                    sessionId = sessionId.toString(),
                    segs = segs,
                    sessionTitle = title,
                    privacySanitized = true
                )
            }.getOrNull()
            autoStyle = autoStyleIdx(sessionId, texts)
        }
        if (!styleTouched && autoStyle >= 0) styleIdx = autoStyle
        loaded = true
    }

    Column(Modifier.fillMaxSize().background(QingBg).statusBarsPadding()) {
        // ==================== 顶栏：返回 + 标题/日期 + 修改入口 ====================
        Row(
            Modifier.fillMaxWidth().background(QingCard).padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 返回（40dp 圆形白底，与录音主屏同款）
            Box(
                Modifier.size(40.dp)
                    .clickable(onClick = onBack),
                contentAlignment = Alignment.Center
            ) {
                Text("‹", fontSize = 26.sp, color = QingInk, fontWeight = FontWeight.Light)
            }
            Spacer(Modifier.width(6.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    title.ifBlank { "未命名会谈" },
                    fontSize = 16.sp, color = QingInk, fontWeight = FontWeight.Medium,
                    maxLines = 1, overflow = TextOverflow.Ellipsis
                )
                if (createdAt > 0L) {
                    Text(
                        SimpleDateFormat("yyyy年MM月dd日 HH:mm", Locale.getDefault()).format(Date(createdAt)),
                        fontSize = 11.sp, color = QingInkSub
                    )
                }
            }
            // 版式切换：循环预览内置视觉模板（报刊 / 工作流 / 访谈 / 官方 / 一图流）
            Box(
                Modifier.size(40.dp).clickable {
                    styleTouched = true
                    if (!useTemplate) useTemplate = true
                    else styleIdx++
                },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    if (useTemplate) "版${(styleIdx % 60) + 1}" else "原",
                    fontSize = 11.sp, color = QingAccent, fontWeight = FontWeight.Medium
                )
            }
            // v0.3 主链路视图切换：文本纪要 ⇄ 图元卡片
            if (semanticDoc != null) {
                Box(
                    Modifier.size(40.dp).clickable { showSemantic = !showSemantic },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier.clip(androidx.compose.foundation.shape.RoundedCornerShape(6.dp))
                            .background(if (showSemantic) QingAccent else Color.Transparent)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text(
                            "图",
                            fontSize = 12.sp,
                            color = if (showSemantic) Color.White else QingAccent,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
            // 转写原文入口（5C-06：对齐微信录音笔「纸张」图标；本工程在此额外开放改写）
            Box(
                Modifier.size(40.dp).clickable { onRevise(sessionId) },
                contentAlignment = Alignment.Center
            ) {
                PaperIcon(color = QingAccent, size = 19.dp)
            }
        }

        // ==================== 成稿态正文 ====================
        if (!loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text("加载中…", fontSize = 13.sp, color = QingInkSub)
            }
        } else if (manualMarkdown.isNotBlank()) {
            // 人工修订版最高优先级（永久铁律）：规则引擎重算永不覆盖
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)
            ) {
                Column(
                    Modifier.fillMaxWidth()
                        .background(QingCard, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                        .padding(horizontal = 18.dp, vertical = 16.dp)
                ) {
                    MarkdownLiteView(manualMarkdown)
                }
                Spacer(Modifier.height(24.dp))
            }
        } else if (showSemantic && semanticDoc != null) {
            // v0.3 图元卡片：每个数字、每条待办都带自己的回听坐标
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                pendingSeek?.let { ms ->
                    Box(
                        Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 8.dp)
                            .clip(androidx.compose.foundation.shape.RoundedCornerShape(8.dp))
                            .background(Color(0xFFF2F6FF))
                            .padding(horizontal = 12.dp, vertical = 8.dp)
                    ) {
                        Text(
                            "已定位到 %02d:%02d —— 播放器接入真机音频后此处直接 seek".format(ms / 1000 / 60, (ms / 1000) % 60),
                            fontSize = 11.sp, color = QingAccent
                        )
                    }
                }
                SemanticCardList(
                    doc = semanticDoc!!,
                    onSeek = { ms -> pendingSeek = ms },
                    modifier = Modifier.fillMaxWidth()
                )
            }
        } else if (blocks.isNotEmpty()) {
            // 规则引擎结构化纪要 → 走视觉模板（WebView 渲染），失败自动回落 Compose 版
            val dateText = remember(createdAt) {
                if (createdAt > 0L) SimpleDateFormat("yyyy年MM月dd日 HH:mm", Locale.getDefault()).format(Date(createdAt)) else ""
            }
            val html = remember(blocks, styleIdx, useTemplate, title, rawTexts) {
                if (useTemplate) TemplateRenderer.render(ctx, styleIdx, title, dateText, blocks, rawTexts) else ""
            }
            if (html.isNotBlank()) {
                AndroidView(
                    modifier = Modifier.fillMaxSize().background(Color.White),
                    factory = { c ->
                        WebView(c).apply {
                            settings.javaScriptEnabled = false
                            settings.domStorageEnabled = false
                            setBackgroundColor(android.graphics.Color.WHITE)
                            overScrollMode = WebView.OVER_SCROLL_NEVER
                        }
                    },
                    update = { wv -> wv.loadDataWithBaseURL(null, html, "text/html", "utf-8", null) }
                )
            } else {
                BlockSummaryView(blocks = blocks, listening = false, modifier = Modifier.fillMaxSize())
            }
        } else {
            // 诚实降级：内容不足生成纪要时，只给逐字稿，绝不硬造
            Column(
                Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(14.dp)
            ) {
                Text(
                    "这段录音内容较短，尚未生成结构化纪要。",
                    fontSize = 12.5.sp, color = QingInkSub
                )
                Spacer(Modifier.height(10.dp))
                Column(
                    Modifier.fillMaxWidth()
                        .background(QingCard, androidx.compose.foundation.shape.RoundedCornerShape(16.dp))
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    // 逐字稿兜底：从 DB 直读（与修订工作台同一数据源）
                    // 起音噪声不删除，排到尾部用灰字标〔噪声〕，点开留证可核对
                    var fallback by remember(sessionId) {
                        mutableStateOf(emptyList<com.paoge.hearassist.selfcheck.data.db.TranscriptSegmentDao.TranscriptLine>())
                    }
                    LaunchedEffect(sessionId) {
                        fallback = withContext(Dispatchers.IO) {
                            db.transcriptSegmentDao().transcriptLinesOfSession(sessionId)
                        }
                    }
                    if (fallback.isEmpty()) {
                        Text("本场暂无逐字稿", fontSize = 13.sp, color = QingInkSub)
                    }
                    fallback.forEach { t ->
                        Text(
                            if (t.filtered) "〔噪声〕${t.displayText}" else t.displayText,
                            fontSize = if (t.filtered) 12.sp else 14.sp,
                            color = if (t.filtered) QingInkSub else QingInk,
                            lineHeight = if (t.filtered) 18.sp else 21.sp
                        )
                        Spacer(Modifier.height(8.dp))
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

/**
 * 记录默认版式：不再一律「版1」。
 * 先按内容判骨架（长文带数据 / 长会谈 / 短会带数据 / 纯口语），
 * 再用 sessionId 定配色与密度——同一条记录每次进来稳定一致，不同记录各走各的皮。
 * 索引语义见 TemplateRenderer.styleAt：skel = i%6、col = (i/6)%10、den = (i/60)%5。
 */
private fun autoStyleIdx(sessionId: Long, texts: List<String>): Int {
    if (texts.isEmpty()) return 0
    // v0.4.1：皮肤结算与「会话落盘 / 列表角标」共用同一套算法，避免三处各算一套自相矛盾
    return com.paoge.hearassist.selfcheck.summary.SkinPick.styleIdx(sessionId, texts)
}

