package com.paoge.hearassist.selfcheck

import androidx.compose.animation.core.animate
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paoge.hearassist.selfcheck.data.db.AppDatabase
import com.paoge.hearassist.selfcheck.data.db.SessionEntity
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

/**
 * ==================== 首页 · 会议纪要清单 ====================
 *
 * 参照微信 AI 录音笔的列表形态（泡哥提供截图）：
 * 白卡列表（标题 + 日期时间 + 右侧三点）、左滑露出红色删除、底部悬浮「开始录音」。
 *
 * 与微信的两处刻意差异化：
 * 1. 删除除了左滑，还给了右侧三点菜单入口 —— 左滑是隐藏手势，不给第二个入口，
 *    用户会以为删不掉（微信这张截图里的痛点就是「找不到删除键」）。
 * 2. 点开能进详情改文字（微信的纪要是只读的）。
 */
@Composable
fun HomeScreen(
    onOpenSession: (Long) -> Unit,
    onStartRecording: () -> Unit,
    liveSessionId: Long,
    onResumeLive: () -> Unit,
    /** Phase 5-B：左滑「修改」→ 打开双模修订工作台（原稿 + Markdown） */
    onRevise: (Long) -> Unit
) {
    val ctx = LocalContext.current
    val db = remember { AppDatabase.get(ctx) }
    val scope = rememberCoroutineScope()

    val sessions by db.sessionDao().observeAll().collectAsState(initial = emptyList())

    // v0.4.1 一次性补齐：老会话（primaryDomain 还是 default）在这里补算一次并落盘。
    // 只跑一遍、只碰 default 的行；列表滚动路径永远只读落盘值，不做任何全文聚合。
    LaunchedEffect(Unit) {
        val stale = db.sessionDao().staleFacetsOnce()
        stale.forEach { s ->
            val texts = db.transcriptSegmentDao().displayTextsOfSession(s.id)
            if (texts.isNotEmpty()) {
                val f = com.paoge.hearassist.selfcheck.summary.SessionFacets.of(s.id, texts)
                db.sessionDao().updateFacets(s.id, f.domain, f.preview, f.styleIdx)
            }
        }
    }

    // 同一时刻只允许一行处于滑开态：开了 B 必须收回 A，否则整屏都是红块
    var openId by remember { mutableStateOf(-1L) }
    // B-01：pendingDelete 扩为列表 —— 单条（卡片菜单）与批量（管理态删除）共用同一二次确认弹窗
    var pendingDelete by remember { mutableStateOf<List<SessionEntity>>(emptyList()) }
    var renaming by remember { mutableStateOf<SessionEntity?>(null) }

    // 泡哥 12-05：管理勾选模式（京东式）。「管理」进入 → 条目前出现空心圈，点变青绿底白勾；
    // 顶部「管理」变「删除 / 完成」：删除清掉勾选项，完成退出回原态（不管删没删）。
    var manageMode by remember { mutableStateOf(false) }
    val checkedIds = remember { mutableStateListOf<Long>() }

    Surface(color = QingBg, modifier = Modifier.fillMaxSize()) {
        Box(Modifier.fillMaxSize()) {
            Column(Modifier.fillMaxSize()) {
                // ---- 顶部标题：抬头「记录」（聊天/饭局/会议/讨论都适用）----
                // 右侧角落稍偏下：「管理」；管理态换成「删除 / 完成」。
                Box(
                    Modifier
                        .fillMaxWidth()
                        .statusBarsPadding()
                        .padding(top = 10.dp, bottom = 10.dp)
                ) {
                    Text(
                        if (manageMode && checkedIds.isNotEmpty()) "已选 ${checkedIds.size} 项" else "记录",
                        fontSize = 17.sp, fontWeight = FontWeight.Medium, color = QingInk,
                        modifier = Modifier.align(Alignment.Center)
                    )
                    Row(
                        Modifier
                            .align(Alignment.CenterEnd)
                            .padding(end = 18.dp, top = 8.dp),   // 稍偏下一点
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        if (!manageMode) {
                            Text(
                                "管理",
                                fontSize = 14.sp, color = if (sessions.isEmpty()) QingInkSub else QingAccent,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickableClean(enabled = sessions.isNotEmpty()) {
                                    openId = -1L
                                    checkedIds.clear()
                                    manageMode = true
                                }
                            )
                        } else {
                            // 管理态：「删除」清掉勾选项（无勾选时置灰），「完成」退出回原态
                            Text(
                                "删除",
                                fontSize = 14.sp,
                                color = if (checkedIds.isEmpty()) QingInkSub else QingRed,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickableClean(enabled = checkedIds.isNotEmpty()) {
                                    // B-01：批量删除不再直删，统一置入 pendingDelete 走二次确认（与单条共用同一弹窗）。
                                    // checkedIds 的清空移到「确认删除」分支——取消时勾选必须保留，否则用户会误以为已删。
                                    val targets = checkedIds.filter { it != liveSessionId }
                                    openId = -1L
                                    pendingDelete = sessions.filter { it.id in targets }
                                }
                            )
                            // 5-B' 澄清1：删除/完成净距 20→28dp（≥24dp 门禁），杜绝单手误触破坏性删除
                            Spacer(Modifier.width(28.dp))
                            Text(
                                "完成",
                                fontSize = 14.sp, color = QingAccent, fontWeight = FontWeight.Medium,
                                modifier = Modifier.clickableClean {
                                    manageMode = false
                                    checkedIds.clear()
                                    openId = -1L
                                }
                            )
                        }
                    }
                }

                if (sessions.isEmpty()) {
                    EmptyState()
                } else {
                    LazyColumn(
                        modifier = Modifier.fillMaxSize(),
                        contentPadding = androidx.compose.foundation.layout.PaddingValues(
                            start = 16.dp, end = 16.dp, top = 4.dp, bottom = 120.dp
                        )
                    ) {
                        items(sessions, key = { it.id }) { s ->
                            SwipeSessionRow(
                                session = s,
                                live = s.id == liveSessionId,
                                open = openId == s.id,
                                manageMode = manageMode,
                                checked = s.id in checkedIds,
                                onToggleCheck = {
                                    if (s.id in checkedIds) checkedIds.remove(s.id) else checkedIds.add(s.id)
                                },
                                onOpen = { openId = if (openId == s.id) -1L else s.id },
                                onClick = {
                                    if (openId == s.id) {
                                        openId = -1L          // 滑开时先收回，不误进详情
                                    } else if (s.id == liveSessionId) {
                                        onResumeLive()
                                    } else {
                                        onOpenSession(s.id)
                                    }
                                },
                                onDelete = { pendingDelete = listOf(s) },
                                onRename = { renaming = s },
                                onRevise = { onRevise(s.id) }
                            )
                        }
                    }
                }
            }

            // ---- 底部悬浮「开始录音」----
            // 5-B' 任务①：管理态隐藏主 FAB（消除勾选底部记录时的误触）。
            // 澄清5：若主会话正在录音，胶囊隐藏但保留不可点击的「后台录音进行中」提示条，
            // 让用户明确录音仍在继续，绝不误以为已停止。
            if (!manageMode) {
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 22.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = QingAccent,
                        shadowElevation = 8.dp,
                        modifier = Modifier.clickableClean {
                            if (liveSessionId > 0L) onResumeLive() else onStartRecording()
                        }
                    ) {
                        Row(
                            Modifier.padding(horizontal = 26.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🎙", fontSize = 15.sp)
                            Spacer(Modifier.width(8.dp))
                            Text(
                                if (liveSessionId > 0L) "录音进行中" else "开始录音",
                                fontSize = 15.sp, color = Color.White, fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            } else if (liveSessionId > 0L) {
                // 管理态 + 录音中：只读提示条（无 click 修饰符，物理上不可误触）
                Box(
                    Modifier
                        .align(Alignment.BottomCenter)
                        .navigationBarsPadding()
                        .padding(bottom = 22.dp)
                ) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = QingAccentBg,
                        shadowElevation = 4.dp
                    ) {
                        Row(
                            Modifier.padding(horizontal = 20.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("🎙", fontSize = 13.sp)
                            Spacer(Modifier.width(7.dp))
                            Text(
                                "后台录音进行中（退出管理后可停止）",
                                fontSize = 12.5.sp, color = QingInk, fontWeight = FontWeight.Medium
                            )
                        }
                    }
                }
            }
        }
    }

    // ---- 删除确认（B-01：单条与批量共用同一弹窗，文案按数量分档）----
    pendingDelete.takeIf { it.isNotEmpty() }?.let { list ->
        val isBatch = list.size > 1
        AlertDialog(
            onDismissRequest = { pendingDelete = emptyList() },
            title = {
                Text(
                    if (isBatch) "删除这 ${list.size} 场纪要？" else "删除这场纪要？",
                    fontSize = 16.sp, color = QingInk
                )
            },
            text = {
                Text(
                    if (isBatch) "已选 ${list.size} 场纪要，及其全部逐字稿将被永久删除，无法恢复。"
                    else "「${list.first().title}」及全部逐字稿会被永久删除，无法恢复。",
                    fontSize = 13.sp, color = QingInkSub
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val ids = list.map { it.id }
                    pendingDelete = emptyList()
                    openId = -1L
                    scope.launch {
                        ids.forEach { db.sessionDao().deleteCascade(it) }
                        checkedIds.clear()
                    }
                }) { Text("删除", color = QingRed) }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = emptyList() }) { Text("取消", color = QingInkSub) }
            }
        )
    }

    // ---- 重命名 ----
    renaming?.let { s ->
        var name by remember(s.id) { mutableStateOf(s.title) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text("修改标题", fontSize = 16.sp, color = QingInk) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { newName -> name = newName },
                    singleLine = true,
                    textStyle = androidx.compose.ui.text.TextStyle(fontSize = 15.sp, color = QingInk)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val id = s.id
                    val n = name.trim().ifBlank { "未命名会谈" }
                    renaming = null
                    // Phase 5-B：标记手动改名，自动命名永不覆盖（熔断3候选A）
                    SelfCheckRepository.markManuallyRenamed(id)
                    scope.launch { db.sessionDao().rename(id, n) }
                }) { Text("保存", color = QingAccent) }
            },
            dismissButton = {
                TextButton(onClick = { renaming = null }) { Text("取消", color = QingInkSub) }
            }
        )
    }
}

@Composable
private fun EmptyState() {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Text("还没有会议纪要", fontSize = 15.sp, color = QingInk)
            Spacer(Modifier.height(6.dp))
            Text("点下方按钮，边聊边出纪要", fontSize = 12.sp, color = QingInkSub)
        }
    }
}

/**
 * 左滑露删除按钮。
 *
 * 为什么不用 SwipeToDismissBox：那个是「滑走即删」，没有二次确认，误触就是数据没了。
 * 微信是滑开露出红块、再点一下才删 —— 多一次确认成本，正好防误删。
 */
@Composable
private fun SwipeSessionRow(
    session: SessionEntity,
    live: Boolean,
    open: Boolean,
    manageMode: Boolean,
    checked: Boolean,
    onToggleCheck: () -> Unit,
    onOpen: () -> Unit,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    onRename: () -> Unit,
    onRevise: () -> Unit
) {
    // 泡哥 12-05 三次纠偏「icon 参考京东图，但不要背景颜色」：
    // 京东 = 实心图标在上 + 小字在下、靠彩色竖条承托；这里去掉彩色竖条 / 白圆钮 / 阴影，
    // 只留浅灰槽底，图标改实心语义色（青绿/红）保证无底色仍可辨，下方配同色小字。
    val itemWidth = 56.dp
    val gap = 4.dp
    val edge = 12.dp
    val actionsWidth = itemWidth * 2 + gap + edge
    val actionPx = with(LocalDensity.current) { actionsWidth.toPx() }
    var dx by remember { mutableFloatStateOf(0f) }
    val scope = rememberCoroutineScope()

    // 外部开合（点开另一行 / 点菜单）时同步位移；管理态一律收回
    LaunchedEffect(open, manageMode) {
        val target = if (open && !manageMode) -actionPx else 0f
        if (dx != target) {
            animate(dx, target) { v, _ -> dx = v }
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .padding(vertical = 5.dp)
    ) {
        // 底层：浅灰槽 + 两个「实心图标在上 / 小字在下」操作格（贴右，仅滑开时可见）
        // 无任何圆钮底、阴影、彩色竖条 —— 图标与文字直接落在浅灰槽底上（泡哥「不要背景颜色」）。
        Row(
            Modifier.matchParentSize().background(QingBg),
            horizontalArrangement = Arrangement.End,
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 「修改」→ 双模修订工作台（实心青绿铅笔 + 小字）
            SwipeAction(itemWidth, QingAccent, "修改", onRevise) { PencilIcon(QingAccent, QingBg) }
            Spacer(Modifier.width(gap))
            // 「删除」→ 二次确认 + deleteCascade（实心红垃圾桶 + 小字）
            SwipeAction(itemWidth, QingRed, "删除", onDelete) { TrashIcon(QingRed, QingBg) }
            Spacer(Modifier.width(edge))
        }

        // 上层：卡片（管理态无滑动手势、左端加勾选圈、点击行=切换勾选）
        Row(
            Modifier
                .offset { IntOffset(dx.roundToInt(), 0) }
                .pointerInput(manageMode) {
                    if (manageMode) return@pointerInput   // 管理态禁左滑
                    detectHorizontalDragGestures(
                        onDragEnd = {
                            val settled = if (dx < -actionPx / 2f) -actionPx else 0f
                            if (settled != 0f) onOpen() else if (open) onOpen()
                            scope.launch { animate(dx, settled) { v, _ -> dx = v } }
                        },
                        onHorizontalDrag = { change, drag ->
                            change.consume()
                            dx = (dx + drag).coerceIn(-actionPx, 0f)
                        }
                    )
                },
            verticalAlignment = Alignment.CenterVertically
        ) {
            if (manageMode) {
                CheckboxCircle(
                    checked = checked,
                    modifier = Modifier
                        .padding(start = 14.dp)
                        .clickableClean { onToggleCheck() }
                )
                Spacer(Modifier.width(10.dp))
            }
            SessionCard(
                session, live,
                if (manageMode) onToggleCheck else onClick,
                onRename, onDelete,
                Modifier.weight(1f, fill = false)
            )
        }
    }
}

/**
 * 管理勾选圈（京东版式、本项目配色）：
 * 未选 = 空心浅灰圈；已选 = 青绿实心圆 + 白色对勾。
 */
@Composable
private fun CheckboxCircle(checked: Boolean, modifier: Modifier = Modifier) {
    Box(modifier.size(22.dp), contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val stroke = 2.dp.toPx()
            if (!checked) {
                drawCircle(QingLine, radius = size.minDimension / 2f - stroke / 2, style = Stroke(stroke))
            } else {
                drawCircle(QingAccent)
                val p = Path().apply {
                    moveTo(size.width * 0.24f, size.height * 0.52f)
                    lineTo(size.width * 0.42f, size.height * 0.70f)
                    lineTo(size.width * 0.78f, size.height * 0.32f)
                }
                drawPath(
                    p, Color.White,
                    style = Stroke(stroke * 1.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                )
            }
        }
    }
}

/**
 * 京东式左滑操作格：实心图标在上、同色小字在下，上下居中排列。
 * 刻意不加任何 background / shadow / 圆钮底 —— 泡哥「不要背景颜色」。
 */
@Composable
private fun SwipeAction(
    width: Dp,
    tint: Color,
    label: String,
    onClick: () -> Unit,
    icon: @Composable () -> Unit
) {
    Column(
        Modifier.width(width).clickableClean { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        icon()
        Spacer(Modifier.height(4.dp))
        Text(label, fontSize = 11.sp, color = tint, fontWeight = FontWeight.Medium)
    }
}

/**
 * 实心铅笔（京东式实心图标造型）—— 笔身平行四边形 + 笔尖三角，纯 Canvas Path 填充。
 * 无背景色时靠语义色实心保证可辨；cutColor 是槽底色，用于笔尾一道留白分隔。
 */
@Composable
private fun PencilIcon(tint: Color, cutColor: Color) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val body = Path().apply {
            moveTo(w * 0.30f, h * 0.66f)
            lineTo(w * 0.74f, h * 0.22f)
            lineTo(w * 0.84f, h * 0.32f)
            lineTo(w * 0.40f, h * 0.76f)
            close()
        }
        val tip = Path().apply {
            moveTo(w * 0.16f, h * 0.84f)
            lineTo(w * 0.30f, h * 0.66f)
            lineTo(w * 0.40f, h * 0.76f)
            close()
        }
        drawPath(body, tint)
        drawPath(tip, tint)
        // 笔尾一道槽底色细线，模拟实心图标的笔帽留白
        drawLine(cutColor, Offset(w * 0.70f, h * 0.26f),
            Offset(w * 0.80f, h * 0.36f), 1.6.dp.toPx(), StrokeCap.Round)
    }
}

/**
 * 实心垃圾桶（京东式：实心提手 + 实心桶盖 + 实心梯形桶身 + 两道镂空竖线）。
 * 镂空用 cutColor（槽底色）画，视觉上透出浅灰底，不引入任何色块。
 */
@Composable
private fun TrashIcon(tint: Color, cutColor: Color) {
    Canvas(Modifier.size(22.dp)) {
        val w = size.width
        val h = size.height
        val bar = 2.4.dp.toPx()
        // 提手（实心横条）
        drawLine(tint, Offset(w * 0.40f, h * 0.14f), Offset(w * 0.60f, h * 0.14f), bar, StrokeCap.Round)
        // 提手到桶盖的短颈
        drawLine(tint, Offset(w * 0.50f, h * 0.14f), Offset(w * 0.50f, h * 0.22f), bar, StrokeCap.Butt)
        // 桶盖（实心横条，齐平端点）
        drawLine(tint, Offset(w * 0.16f, h * 0.25f), Offset(w * 0.84f, h * 0.25f), bar, StrokeCap.Butt)
        // 桶身（实心梯形）
        val bin = Path().apply {
            moveTo(w * 0.24f, h * 0.34f)
            lineTo(w * 0.76f, h * 0.34f)
            lineTo(w * 0.70f, h * 0.88f)
            lineTo(w * 0.30f, h * 0.88f)
            close()
        }
        drawPath(bin, tint)
        // 桶身内两道镂空竖线（京东实心图标的留白细节）
        val cut = 1.8.dp.toPx()
        drawLine(cutColor, Offset(w * 0.43f, h * 0.46f), Offset(w * 0.45f, h * 0.78f), cut, StrokeCap.Round)
        drawLine(cutColor, Offset(w * 0.57f, h * 0.46f), Offset(w * 0.55f, h * 0.78f), cut, StrokeCap.Round)
    }
}

@Composable
private fun SessionCard(
    session: SessionEntity,
    live: Boolean,
    onClick: () -> Unit,
    onRename: () -> Unit,
    onDelete: () -> Unit,
    modifier: Modifier = Modifier
) {
    var menu by remember { mutableStateOf(false) }

    Surface(
        shape = RoundedCornerShape(18.dp),
        color = QingCard,
        shadowElevation = 1.dp,
        modifier = modifier.fillMaxWidth().clickableClean { onClick() }
    ) {
        Row(
            Modifier.fillMaxWidth().padding(end = 8.dp, top = 14.dp, bottom = 14.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // 左侧领域色带：整列唯一的色块，滚动时扫一眼就能分门别类（v0.4.1 差异化）
            Box(
                Modifier
                    .padding(start = 12.dp)
                    .width(4.dp)
                    .height(54.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(domainColor(session.primaryDomain))
            )
            Spacer(Modifier.width(12.dp))

            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    DomainBadge(session.primaryDomain, session.styleIdx)
                    Spacer(Modifier.width(8.dp))
                    if (live) {
                        Box(
                            Modifier.size(6.dp).clip(CircleShape).background(QingRed)
                        )
                        Spacer(Modifier.width(4.dp))
                    }
                    Text(
                        formatSessionTime(session.createdAt) +
                            if (live) " · 录音中" else if (session.durationMs > 0) " · ${(session.durationMs / 60000).coerceAtLeast(1)} 分钟" else "",
                        fontSize = 11.sp,
                        color = QingInkSub
                    )
                }
                Spacer(Modifier.height(5.dp))
                Text(
                    session.title.ifBlank { "未命名会谈" },
                    fontSize = 15.sp,
                    color = QingInk,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                if (session.previewLine.isNotBlank()) {
                    Spacer(Modifier.height(4.dp))
                    Text(
                        session.previewLine,
                        fontSize = 12.sp,
                        color = QingInkSub,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            // 三点菜单：左滑是隐藏手势，必须再给一个看得见的删除入口
            Box {
                Box(
                    Modifier
                        .size(38.dp)
                        .clip(CircleShape)
                        .clickableClean { menu = true },
                    contentAlignment = Alignment.Center
                ) {
                    Text("⋮", fontSize = 18.sp, color = QingInkSub)
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(
                        text = { Text("修改标题", fontSize = 14.sp) },
                        onClick = { menu = false; onRename() }
                    )
                    DropdownMenuItem(
                        text = { Text("删除", fontSize = 14.sp, color = QingRed) },
                        onClick = { menu = false; onDelete() }
                    )
                }
            }
        }
    }
}

/** 领域 → 色带色：四域各一色，历史未落盘会话落中性灰 */
private fun domainColor(domain: String): Color = when (domain) {
    "business" -> Color(0xFFB4653C)      // 商务：赭
    "management" -> Color(0xFF2E8B7A)    // 管理：青
    "manufacturing" -> Color(0xFF3A5A8C) // 制造：靛
    "legal" -> Color(0xFF6B4C8A)         // 法务：紫
    else -> Color(0xFF9AA0A6)            // 未归类：灰
}

/** 列表角标：领域小圆点 + 域名 + 版号（版号与详情页顶栏同一口径，同为 styleIdx+1） */
@Composable
private fun DomainBadge(domain: String, styleIdx: Int) {
    val c = domainColor(domain)
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(5.dp).clip(CircleShape).background(c))
        Spacer(Modifier.width(4.dp))
        Text(
            com.paoge.hearassist.selfcheck.summary.SessionFacets.domainLabel(domain),
            fontSize = 10.5.sp, color = c, fontWeight = FontWeight.Medium
        )
        Text(" · 版${(styleIdx % 60) + 1}", fontSize = 10.sp, color = QingInkSub)
    }
}

/** 微信格式是「12 月 3 日 13:44」；跨年才带年份，避免列表里全是年份噪音 */
private fun formatSessionTime(ms: Long): String {    val cal = Calendar.getInstance()
    val now = Calendar.getInstance()
    cal.timeInMillis = ms
    val pattern = if (cal.get(Calendar.YEAR) == now.get(Calendar.YEAR)) {
        "M 月 d 日 HH:mm"
    } else {
        "yyyy 年 M 月 d 日"
    }
    return SimpleDateFormat(pattern, Locale.CHINA).format(Date(ms))
}
