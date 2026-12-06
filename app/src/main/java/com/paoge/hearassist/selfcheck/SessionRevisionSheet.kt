package com.paoge.hearassist.selfcheck

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.paoge.hearassist.selfcheck.data.db.AppDatabase
import com.paoge.hearassist.selfcheck.summary.StructureBlockAdapter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * ==================== Phase 5-C · 5C-07 转写原文（纯文字就地编辑） ====================
 *
 * 交互模型对齐「电子书 / Typora 所见即所得」，参考微信 AI 录音笔的转写原文页：
 *
 *  - 打开即**锁定只读**：手指点正文什么都不发生，不出光标，跟看电子书一样；
 *  - 顶栏只有两个圆形图标——**左铅笔（编辑开关）、右复制**，不再有「复制/改标题/完成」三个文字按钮；
 *  - 点铅笔 → **整篇视觉零变化**地变成可编辑（无边框、无输入框装饰、不跳出一排按钮），
 *    点哪个字光标落哪个字；再点一次铅笔回到锁定，并把改动一次性落库；
 *  - **不挂逐句「改」「🎙」按钮，不显示 ✓已改 标记**——正文就是纯文字；
 *  - **录音进行中整篇只读**，铅笔置灰（避免与主会话抢麦克风，也避免边录边改对不上时间轴）；
 *  - **段落边界保留**：每个 segment 一条独立文本，段间留白分隔，允许段内任意改字，
 *    但不提供合并 / 拆分段落的能力——段落与原始时间轴必须一一对应，否则回读定位就断了。
 *
 * 数据纪律不变：改写只落 displayText（isCorrected=1），rawText 永不改动。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionRevisionSheet(
    sessionId: Long,
    /** 5C-07：录音中整篇只读，铅笔置灰 */
    recording: Boolean = false,
    onDismiss: () -> Unit,
    /** 关闭抽屉时若存在修订，批量重算一次后的回调 */
    onRevised: () -> Unit
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    val db = remember { AppDatabase.get(ctx) }
    val scope = rememberCoroutineScope()

    // 脏标记：抽屉内改写只落库，不逐句重算 blocks；关闭时批量重算一次，防止纪要卡片高频乱跳。
    var hasCorrection by remember { mutableStateOf(false) }

    var sessionTitle by remember { mutableStateOf("") }
    var renaming by remember { mutableStateOf(false) }

    // 5C-07：整篇编辑开关。false = 锁定只读，true = 整篇可编辑（视觉完全不变）。
    var editing by remember { mutableStateOf(false) }

    val segments by db.transcriptSegmentDao().observeBySession(sessionId)
        .collectAsState(initial = emptyList())

    // 草稿只记录「被改过的段落」segId -> 新文本；没动过的段落直接读 displayText。
    // 段落条目数由 segments 固定，天然禁止合并 / 拆分。
    var drafts by remember { mutableStateOf<Map<Long, TextFieldValue>>(emptyMap()) }

    // 录音中一律踢回锁定态，不给编辑权限
    LaunchedEffect(recording) {
        if (recording) editing = false
    }

    LaunchedEffect(sessionId) {
        db.sessionDao().getById(sessionId)?.let { sessionTitle = it.title }
    }

    /** 取走草稿中真正改过内容的段落（空串、与原文一致的一律丢弃，绝不写空句） */
    fun takePending(): List<Pair<Long, String>> {
        val pending = drafts.mapNotNull { (id, tfv) ->
            val seg = segments.firstOrNull { it.id == id } ?: return@mapNotNull null
            val t = tfv.text.trim()
            if (t.isEmpty() || t == seg.displayText) null else id to t
        }
        drafts = emptyMap()
        return pending
    }

    /** 点铅笔回到锁定：把改动一次性落库，但不关闭抽屉 */
    fun lockAndSave() {
        editing = false
        val pending = takePending()
        if (pending.isEmpty()) return
        hasCorrection = true
        scope.launch {
            withContext(Dispatchers.IO) {
                pending.forEach { (id, text) ->
                    db.transcriptSegmentDao().correctDisplayText(id, text)
                }
            }
        }
    }

    /** 关闭抽屉：先把未落库的草稿写进去，再批量重算一次纪要 */
    fun flushAndDismiss() {
        editing = false
        val pending = takePending()
        if (pending.isEmpty() && !hasCorrection) {
            onDismiss()
            return
        }
        hasCorrection = false
        scope.launch {
            if (pending.isNotEmpty()) {
                withContext(Dispatchers.IO) {
                    pending.forEach { (id, text) ->
                        db.transcriptSegmentDao().correctDisplayText(id, text)
                    }
                }
            }
            val texts = withContext(Dispatchers.IO) {
                db.transcriptSegmentDao().displayTextsOfSession(sessionId)
            }
            val title = withContext(Dispatchers.IO) {
                db.sessionDao().getById(sessionId)?.title.orEmpty()
            }
            val blocks = withContext(Dispatchers.Default) {
                StructureBlockAdapter.buildBlocks(texts, title)
            }
            SelfCheckRepository.setSummary(
                SelfCheckRepository.state.value.summary.copy(blocks = blocks)
            )
            onRevised()
            onDismiss()
        }
    }

    /** 转写原文全文复制 */
    fun copyAll() {
        scope.launch {
            val texts = withContext(Dispatchers.IO) {
                db.transcriptSegmentDao().displayTextsOfSession(sessionId)
            }
            val cm = ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE)
                as android.content.ClipboardManager
            cm.setPrimaryClip(
                android.content.ClipData.newPlainText("清听转写原文", texts.joinToString("\n"))
            )
            Toast.makeText(ctx, "已复制全文", Toast.LENGTH_SHORT).show()
        }
    }

    ModalBottomSheet(onDismissRequest = { flushAndDismiss() }) {
        Column(
            Modifier.fillMaxWidth().imePadding().verticalScroll(rememberScrollState())
                .padding(horizontal = 18.dp).padding(bottom = 24.dp)
        ) {
            // ---- 顶栏：左「转写原文」大字，右铅笔 + 复制两个圆图标 ----
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f)) {
                    Text(
                        "转写原文",
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                        color = QingInk,
                        modifier = Modifier.clickableClean { renaming = true }
                    )
                    Text(
                        sessionTitle,
                        fontSize = 11.sp,
                        color = QingInkSub,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                // 铅笔：编辑开关
                RoundIconButton(
                    active = editing,
                    enabled = !recording,
                    disabledHint = "停录后可编辑",
                    onClick = { if (editing) lockAndSave() else editing = true }
                ) {
                    PencilIcon(
                        color = when {
                            recording -> QingInkSub.copy(alpha = 0.35f)
                            editing -> Color.White
                            else -> QingAccent
                        },
                        size = 17.dp
                    )
                }
                Spacer(Modifier.width(10.dp))
                // 复制
                RoundIconButton(active = false, enabled = true, onClick = { copyAll() }) {
                    CopyIcon(color = QingAccent, size = 17.dp)
                }
            }

            Spacer(Modifier.height(12.dp))

            Text(
                when {
                    recording -> "录音进行中：整篇只读，停录后可编辑。原始识别稿（rawText）永不改动。"
                    editing -> "点铅笔锁定即保存。段落边界固定，段内可任意改字。"
                    else -> "点右上角铅笔可整篇编辑。原始识别稿（rawText）永不改动。"
                },
                fontSize = 11.sp,
                color = QingInkSub
            )
            Spacer(Modifier.height(10.dp))

            // ---- 正文：纯文字，一段一条，边界不可合并 / 拆分 ----
            Column(Modifier.fillMaxWidth()) {
                if (segments.isEmpty()) {
                    Text("本场暂无逐字稿", fontSize = 13.sp, color = QingInkSub)
                }
                segments.forEach { seg ->
                    // 5C-07：必须传 TextFieldValue 而不是 String。
                    // 字符串重载每次重组都会重建 selection（光标回到末尾），
                    // IME 的 commitText 就会按错误位置替换，实测会把原文中相邻的字吃掉。
                    val tfv = drafts[seg.id] ?: TextFieldValue(seg.displayText)
                    if (editing) {
                        BasicTextField(
                            value = tfv,
                            onValueChange = { drafts = drafts + (seg.id to it) },
                            modifier = Modifier.fillMaxWidth(),
                            textStyle = TextStyle(
                                fontSize = 13.sp,
                                color = QingInk,
                                lineHeight = 21.sp
                            ),
                            cursorBrush = SolidColor(QingAccent)
                        )
                    } else {
                        Text(
                            tfv.text,
                            fontSize = 13.sp,
                            color = QingInk,
                            lineHeight = 21.sp,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                    Spacer(Modifier.height(9.dp))
                }
            }
        }
    }

    // ---- 改标题：点标题文字进入（顶栏不再占按钮位，S3 裁决保留能力）----
    if (renaming) {
        var name by remember(sessionTitle) { mutableStateOf(sessionTitle) }
        AlertDialog(
            onDismissRequest = { renaming = false },
            title = { Text("修改标题", fontSize = 16.sp, color = QingInk) },
            text = {
                OutlinedTextField(
                    value = name,
                    onValueChange = { name = it },
                    singleLine = true,
                    textStyle = TextStyle(fontSize = 15.sp, color = QingInk)
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    val n = name.trim().ifBlank { "未命名会谈" }
                    renaming = false
                    sessionTitle = n
                    SelfCheckRepository.markManuallyRenamed(sessionId)
                    scope.launch { db.sessionDao().rename(sessionId, n); onRevised() }
                }) { Text("保存", color = QingAccent) }
            },
            dismissButton = { TextButton(onClick = { renaming = false }) { Text("取消", color = QingInkSub) } }
        )
    }
}

/**
 * 圆形图标按钮（5C-07）：顶栏专用。
 * active = true 时青绿实心 + 白色图标（表示「正在编辑」），否则淡青底 + 青绿图标。
 * enabled = false（录音中）时整颗变灰，点击只弹一句提示，不做任何状态变更。
 */
@Composable
private fun RoundIconButton(
    active: Boolean,
    enabled: Boolean,
    disabledHint: String = "",
    onClick: () -> Unit,
    content: @Composable () -> Unit
) {
    val ctx = androidx.compose.ui.platform.LocalContext.current
    Box(
        Modifier
            .size(34.dp)
            .background(
                when {
                    !enabled -> QingLineShade
                    active -> QingAccent
                    else -> QingAccentBg
                },
                CircleShape
            )
            .clickableClean {
                if (enabled) onClick()
                else if (disabledHint.isNotEmpty()) {
                    Toast.makeText(ctx, disabledHint, Toast.LENGTH_SHORT).show()
                }
            },
        contentAlignment = Alignment.Center
    ) {
        content()
    }
}

// 轻量底色（避免引新令牌，复用现有色值的派生）
private val QingLineShade = Color(0xFFEDF1F0)
