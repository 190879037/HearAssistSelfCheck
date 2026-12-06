package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.BlockSummaryView
import com.paoge.hearassist.selfcheck.summary.SummaryUiState
import com.paoge.hearassist.selfcheck.summary.StructureBlockAdapter
import com.paoge.hearassist.selfcheck.summary.SummaryBlock
import com.paoge.hearassist.selfcheck.summary.TitleBlock
import com.paoge.hearassist.selfcheck.summary.MarkdownLiteView
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.rememberScrollState

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.view.WindowManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.interaction.DragInteraction
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import com.paoge.hearassist.selfcheck.data.db.AppDatabase
import com.paoge.hearassist.selfcheck.data.db.HotwordRuleEntity
import com.paoge.hearassist.selfcheck.data.db.SessionEntity
import com.paoge.hearassist.selfcheck.data.db.TranscriptSegmentEntity
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * ==================== 第二章 · 旗舰级 UI/UX（对齐 iOS / ColorOS 17 / 微信 AI 录音笔） ====================
 *
 * 布局契约（开工令硬约束）：
 * - Edge-to-Edge：#F4F6F5 浅暖灰穿透状态栏；浅色模式 isAppearanceLightStatusBars=true；
 * - 顶部安全区严禁高频按钮：仅 历史/状态胶囊/蓝牙微标 三元素 + 会谈标题胶囊；
 * - 高频控制全收拢在底部 35%：状态切换胶囊 + 主控栏（调音面板/计时器/声波纹/红色主控钮）；
 * - 字幕卡片三档高度 0.22f/0.42f/0.75f 弹簧吸附；拉升仅 DragHandle 热区触发（pointerInput，
 *   严禁 nestedScroll 抢手势）；内部 LazyColumn 正向流（旧句上、新句沉底），回看锁定；
 * - Bottom Sheet 全部 imePadding 避让软键盘，确认按钮紧贴键盘上方；
 * - 屏幕常亮仅限录音/字幕活跃期（DisposableEffect 生命周期绑定）。
 */

// 主题令牌已提到 QingTheme.kt（首页与录音主屏共用同一套色，避免复制漂移）

/** 字幕卡片三档高度（占全屏比，开工令锁死） */
private const val CARD_COMPACT = 0.22f
private const val CARD_HALF = 0.42f
private const val CARD_FULL = 0.75f

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FlagshipScreen(
    /** Phase 5-B：返回首页会议纪要清单 */
    onBackToHome: () -> Unit = {},
    /** Phase 5-B：会话 id 创建后上报，供首页识别"录音中"会话 */
    onSessionIdChanged: (Long) -> Unit = {},
    /** Phase 5-B：修订完成后递增，触发从 DB 重读 summaryOverride 优先渲染 */
    onSummaryRevisionTick: Int = 0
) {
    val ctx = LocalContext.current
    val st by SelfCheckRepository.state.collectAsState()
    val scope = rememberCoroutineScope()
    val db = remember { AppDatabase.get(ctx) }

    // ---- 状态栏字色联动（防坑：浅色背景必须深色状态栏图标）----
    val view = (ctx as Activity).window
    DisposableEffect(Unit) {
        val c = view.decorView
        c.systemUiVisibility = c.systemUiVisibility or android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR
        onDispose {
            c.systemUiVisibility = c.systemUiVisibility and android.view.View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR.inv()
        }
    }

    // ---- 屏幕常亮：仅清听/字幕活跃期（DisposableEffect 生命周期绑定，暂停/退出即恢复息屏）----
    DisposableEffect(st.micStatus, st.playStatus) {
        val running = st.micStatus == SelfCheckRepository.ServiceStatus.RUNNING &&
            st.playStatus == SelfCheckRepository.ServiceStatus.RUNNING
        if (running) view.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        onDispose { view.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON) }
    }

    // ---- 会话落库状态 ----
    var sessionId by remember { mutableStateOf(0L) }
    var sessionStartMs by remember { mutableStateOf(0L) }
    var sessionTitle by remember { mutableStateOf("未命名会谈") }
    var myCompany by remember { mutableStateOf("") }
    var theirCompany by remember { mutableStateOf("") }
    var lastSyncedSegId by remember { mutableStateOf(0L) }
    // Phase 5-B 自动命名：每个会话只尝试回写一次，避免防抖重算反复 rename
    var autoNamedSessionId by remember { mutableStateOf(0L) }
    // Phase 5-B 人工修订优先：当前会话的 summaryOverride（非空即优先渲染 Markdown，不被重算覆盖）
    var manualMarkdown by remember { mutableStateOf("") }

    // 会话落库 / 修订完成后，从 DB 重读人工修订版（单向 DB 源）
    LaunchedEffect(sessionId, onSummaryRevisionTick) {
        manualMarkdown = if (sessionId > 0L) {
            db.sessionDao().getById(sessionId)?.summaryOverride.orEmpty()
        } else ""
    }
    // 主控栏实高（px）：全览态给主控栏预留空间，保证任何档位下主控按钮永远可达
    var consoleHpx by remember { mutableStateOf(0f) }
    // 权限授予后续跑标志：主按钮点击时缺 RECORD_AUDIO → 弹系统框 → 授予后自动续跑启动链
    var needStartWhenGranted by remember { mutableStateOf(false) }

    // ---- 蓝牙输出设备 ----
    var btDevices by remember { mutableStateOf(PermissionHelper.listBluetoothOutputs(ctx)) }
    fun refreshDevices() { btDevices = PermissionHelper.listBluetoothOutputs(ctx) }
    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { grants ->
        refreshDevices()
        if (grants[android.Manifest.permission.RECORD_AUDIO] == true) {
            SelfCheckRepository.addLog("[启动] 麦克风权限已授予，续跑启动链")
            needStartWhenGranted = true
        }
    }
    LaunchedEffect(Unit) { refreshDevices() }
    // 服务侧断连/接入事件驱动列表刷新，避免面板显示旧设备名（用户可见矛盾）
    LaunchedEffect(st.btOutputConnected) { refreshDevices() }

    val running = st.micStatus == SelfCheckRepository.ServiceStatus.RUNNING &&
        st.playStatus == SelfCheckRepository.ServiceStatus.RUNNING

    // ===== 确定性串行启动（Phase 1 红线原样保留） =====
    fun startQingTing() = scope.launch {
        // 权限守卫：卸载重装/新设备首次启动时 RECORD_AUDIO 未授 → 先弹系统框，授予后由下方 LaunchedEffect 续跑
        if (ContextCompat.checkSelfPermission(ctx, android.Manifest.permission.RECORD_AUDIO)
            != android.content.pm.PackageManager.PERMISSION_GRANTED
        ) {
            SelfCheckRepository.addLog("[启动] 缺 RECORD_AUDIO 权限，先弹系统权限框")
            permLauncher.launch(arrayOf(android.Manifest.permission.RECORD_AUDIO))
            return@launch
        }
        // 5-B' 澄清7：单一麦克风原子仲裁——单句语音修订持有麦克风期间禁止启动主会话
        if (!SelfCheckRepository.tryAcquireMic(SelfCheckRepository.MicOwner.MAIN_SESSION)) {
            SelfCheckRepository.addLog("[启动] 麦克风正被单句语音修订占用，拒绝启动主会话")
            return@launch
        }
        SelfCheckRepository.resetForStart()
        // 环回通道 = 「清听」本体：旗舰 UI 启动即开启。
        // 否则 loopbackEnabled=false → 采集不入队 → 播放服务掉进 440Hz 正弦波分支（电流声根因）。
        SelfCheckRepository.setLoopback(true)
        // 【迁移补漏】旧屏由用户手选蓝牙输出（MainActivity.setTargetDevice），新屏此前未接线 →
        // 日志「未指定目标设备，走系统默认路由」→ 无法保证走 A2DP 媒体链路。此处自动绑定第一个 A2DP 耳机。
        val btOut = PermissionHelper.listBluetoothOutputs(ctx)
        val a2dp = btOut.firstOrNull { it.type == android.media.AudioDeviceInfo.TYPE_BLUETOOTH_A2DP }
            ?: btOut.firstOrNull()
        if (a2dp != null) {
            AudioPlaybackService.setTargetDevice(a2dp)
            val name = a2dp.productName?.toString()?.ifEmpty { "蓝牙设备" } ?: "蓝牙设备"
            SelfCheckRepository.setTarget(a2dp.id, name)
            SelfCheckRepository.setTargetDeviceType(a2dp.type)
            SelfCheckRepository.addLog("[路由] 目标设备绑定：$name（id=${a2dp.id}, type=${a2dp.type}）")
        } else {
            AudioPlaybackService.setTargetDevice(null)
            SelfCheckRepository.addLog("[路由] 未发现蓝牙输出设备，走系统默认路由")
        }
        SelfCheckRepository.addLog("[启动] 串行启动：Step1 MicrophoneCaptureService（等待前台确认）→ Step2 AudioPlaybackService")

        SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.STARTING)
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, MicrophoneCaptureService::class.java))
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[START-FAIL] startForegroundService(mic) 调用异常：${e.javaClass.simpleName} ${e.message}")
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            return@launch
        }
        val micOk = withTimeoutOrNull(6000) {
            SelfCheckRepository.state.first { it.micStatus != SelfCheckRepository.ServiceStatus.STARTING }
            SelfCheckRepository.state.value.micStatus == SelfCheckRepository.ServiceStatus.RUNNING
        }
        if (micOk != true) {
            SelfCheckRepository.addLog("[START-FAIL] 等待 MicrophoneCaptureService startForeground 确认超时")
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            return@launch
        }

        SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.STARTING)
        try {
            ContextCompat.startForegroundService(ctx, Intent(ctx, AudioPlaybackService::class.java))
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[START-FAIL] startForegroundService(playback) 调用异常：${e.javaClass.simpleName} ${e.message}")
            SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            return@launch
        }
        val playOk = withTimeoutOrNull(6000) {
            SelfCheckRepository.state.first { it.playStatus != SelfCheckRepository.ServiceStatus.STARTING }
            SelfCheckRepository.state.value.playStatus == SelfCheckRepository.ServiceStatus.RUNNING
        }
        if (playOk != true) {
            SelfCheckRepository.addLog("[START-FAIL] 等待 AudioPlaybackService startForeground 确认超时")
            SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
        }

        // —— Step 3：字幕引擎（独立后台加载，失败不影响音频链路）——
        CaptionEngine.prepareAsync(ctx)

        // —— Step 4：建会话记录（Room version=2，schema 本棒零改动）——
        sessionId = db.sessionDao().insert(
            SessionEntity(title = sessionTitle, myCompany = myCompany, theirCompany = theirCompany, createdAt = System.currentTimeMillis())
        )
        // Phase 5-B：上报会话 id，首页据此把该会话标为"录音中"并允许从首页秒回工作台
        onSessionIdChanged(sessionId)
        sessionStartMs = System.currentTimeMillis()
        lastSyncedSegId = 0L
        // debug 预览：会话已落库（sessionId>0）后再注入语料，让自动命名/纪要渲染能真实触发。
        // 标记文件由 adb 放置，用完即删，生产路径（无标记）完全不受影响。
        if (PreviewInject.isFlagged(ctx)) {
            PreviewInject.inject(ctx)
        }
    }

    // 权限授予后续跑：用户在系统框点「允许」→ 自动续跑启动链（不点则停在待命态）
    LaunchedEffect(needStartWhenGranted) {
        if (needStartWhenGranted) {
            needStartWhenGranted = false
            startQingTing()
        }
    }

    fun stopQingTing() {
        if (sessionId > 0L && sessionStartMs > 0L) {
            val dur = System.currentTimeMillis() - sessionStartMs
            scope.launch { db.sessionDao().updateDuration(sessionId, dur) }
        }
        SelfCheckRepository.releaseMic(SelfCheckRepository.MicOwner.MAIN_SESSION)
        SelfCheckRepository.prepareStop()
        SelfCheckRepository.setLoopback(false)   // 环回通道随会话关闭复位
        MicrophoneCaptureService.stop(ctx)
        AudioPlaybackService.stop(ctx)
        CaptionEngine.shutdown()
        CaptionOverlay.hide()
        // B-02 修复：停止后必须复位首页 live 标记。
        // 不复位会导致：列表项永久显示「· 录音中」，首页 FAB 变「录音进行中」，
        // 点它走 onResumeLive() 只回到工作台 —— 用户停录后再也无法开启新的一场会话。
        // 仅清上报值，不清内部 sessionId：已停会话的纪要仍需留在工作台可读。
        onSessionIdChanged(0L)
    }

    // ---- 转写片段增量落库（rawText 不可变 + displayText 归一双写）----
    LaunchedEffect(st.captionSegments) {
        val fresh = st.captionSegments.filter { it.id > lastSyncedSegId && sessionId > 0L }
        if (fresh.isNotEmpty()) {
            db.transcriptSegmentDao().insertAll(
                fresh.map {
                    TranscriptSegmentEntity(
                        sessionId = sessionId, rawText = it.rawText.ifBlank { it.text },
                        displayText = it.text,
                        startTimeMs = (it.atMs - sessionStartMs).coerceAtLeast(0L),
                        endTimeMs = (it.atMs - sessionStartMs).coerceAtLeast(0L),
                        filtered = it.filtered
                    )
                }
            )
            lastSyncedSegId = fresh.maxOf { it.id }
            // v0.4.1 列表差异化：会话侧把「领域 + 一行预览」一次性算好落盘，
            // 列表页只读这两列渲染色带与摘要，滚动时零全文聚合（不回表、不掉帧）。
            if (sessionId > 0L) {
                val allTexts = db.transcriptSegmentDao().displayTextsOfSession(sessionId)
                val f = com.paoge.hearassist.selfcheck.summary.SessionFacets.of(sessionId, allTexts)
                db.sessionDao().updateFacets(sessionId, f.domain, f.preview, f.styleIdx)
            }
        }
    }

    // ---- 悬浮字幕同步（录音笔式：旧句在上、新句沉底）----
    LaunchedEffect(st.partialCaption, st.captionSegments) {
        CaptionOverlay.update(
            st.captionSegments.filter { !it.filtered }.take(5).map { it.text }.reversed(),
            st.partialCaption
        )
    }

    // ---- Sheet 开关 ----
    var showTitleSheet by remember { mutableStateOf(false) }
    var showTuneSheet by remember { mutableStateOf(false) }
    // showHistorySheet 已废弃：历史会谈只读 sheet 由真正的首页清单（HomeScreen）替代，
    // 左上角 ⏱ 迁移为返回首页箭头。底层 sheet 代码一并删除，不留孤儿状态。

    // ---- 计时器（tabular-nums 防跳动）----
    var elapsedSec by remember { mutableStateOf(0) }
    LaunchedEffect(running) {
        elapsedSec = 0
        while (running) {
            kotlinx.coroutines.delay(1000)
            elapsedSec++
        }
    }
    val mm = elapsedSec / 60
    val ss = elapsedSec % 60
    val timeText = "%02d:%02d".format(mm, ss)

    // ---- 模式切换：静音耳返 / 清听+字幕 ----
    // assistMode: ASSIST=清听+字幕, CAPTION_ONLY=静音耳返（语义沿用 Phase 2/3）
    var modeAssist by remember { mutableStateOf(true) }
    // 模式语义：ENHANCE=清听+字幕（耳返增强），CAPTION_ONLY=静音耳返
    LaunchedEffect(modeAssist) {
        SelfCheckRepository.setAssistMode(if (modeAssist) SelfCheckRepository.AssistMode.ENHANCE else SelfCheckRepository.AssistMode.CAPTION_ONLY)
    }

    // ============ 5C-06：单一纪要主区 + 按需打开转写原文 ============
    // 取消「纪要 / 字幕」二选一：纪要常驻主区生长，录音时底栏上方悬浮最新 1~2 句原话，
    // 完整原文走顶栏纸张入口。不再有自动切页，用户心智只有一套版面。
    var showReviseSheet by remember { mutableStateOf(false) }
    var briefing by remember { mutableStateOf(StructureEngine.Briefing()) }  // 旧路径渲染数据（灰度 false 分支）
    // 重绘防抖：key 变化会取消上一个 LaunchedEffect → 天然 Throttle；
    // 规则引擎跑在 Default 线程，绝不在主线程做全篇正则解析。
    // Phase 5-A：同一后台协程同时产出旧 briefing 与新 blocks，两条路径消费同一份 displayTexts，
    // 共用 StructureEngine.compute —— 语义等价由代码结构保证。blocks 经 Repository 原子发射，
    // 子组件只读 st.summary，严禁私自持有 mutableStateOf。
    // key 含 sessionId：会话在录音启动后才落库，若字幕先攒够结构、sessionId 尚未就绪，
    // 需在 sessionId 赋值后再跑一次才能触发自动命名（Phase 5-B）
    LaunchedEffect(st.captionSegments.size, sessionTitle, theirCompany, sessionId) {
        if (st.captionSegments.isEmpty()) {
            briefing = StructureEngine.Briefing()
            SelfCheckRepository.setSummary(SummaryUiState(useBlockPipeline = st.summary.useBlockPipeline))
            return@LaunchedEffect
        }
        delay(300)
        // displayText 列表：segments 是「新段在前」，反转回时间正序后两条路径都消费它。
        // v0.4.1：filtered 的起音噪声不进纪要——但它仍在库里、可展开，锚点不丢。
        val aliveSegs = st.captionSegments.filter { !it.filtered }
        val texts = aliveSegs.sortedBy { it.atMs }.map { it.text }
        val (newBriefing, newBlocks) = withContext(Dispatchers.Default) {
            StructureEngine.build(aliveSegs, sessionTitle, theirCompany) to
                StructureBlockAdapter.buildBlocks(texts, sessionTitle, theirCompany)
        }
        briefing = newBriefing
        SelfCheckRepository.setSummary(
            st.summary.copy(blocks = newBlocks)   // 保留当前灰度开关，只原子替换 blocks
        )

        // ===== Phase 5-B 自动命名（熔断3候选A：一次性 + 零迁移防覆盖）=====
        // 条件：会话已落库、本会话尚未自动命名过、当前标题仍是默认名、且用户没手动改过名。
        // 标题取首个非空 TitleBlock.title（结构化引擎已产出的真实文本，不编造）。
        val firstTitle = newBlocks.filterIsInstance<TitleBlock>().firstOrNull()?.title?.trim().orEmpty()
        if (sessionId > 0L && autoNamedSessionId != sessionId &&
            sessionTitle == "未命名会谈" &&
            !SelfCheckRepository.isManuallyRenamed(sessionId) &&
            firstTitle.isNotBlank()
        ) {
            autoNamedSessionId = sessionId           // 先占位，防同轮重算重复 rename
            val sid = sessionId
            val newTitle = firstTitle
            scope.launch {
                db.sessionDao().rename(sid, newTitle)
                SelfCheckRepository.addLog("[自动命名] sid=$sid：「未命名会谈」→「$newTitle」")
            }
            sessionTitle = newTitle
        }
    }

    MaterialTheme(colorScheme = QingLight) {
        Surface(color = QingBg, modifier = Modifier.fillMaxSize()) {
            BoxWithConstraints(Modifier.fillMaxSize()) {
                val fullH = maxHeight

                Column(Modifier.fillMaxSize()) {
                    // ============ 顶部安全区（严禁高频按钮，仅三元素 + 标题胶囊） ============
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .statusBarsPadding()
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        // 左：返回首页会议纪要清单（Phase 5-B 迁移：原 ⏱ 只读历史 sheet
                        // 已被真正的首页清单替代，此位改返回箭头，底层 sheet 一并删除）
                        Box(
                            modifier = Modifier
                                .size(40.dp)
                                .shadow(3.dp, CircleShape, clip = false)
                                .clip(CircleShape)
                                .background(QingCard)
                                .clickableClean { onBackToHome() },
                            contentAlignment = Alignment.Center
                        ) {
                            Text("‹", fontSize = 26.sp, color = QingInk)
                        }
                        Spacer(Modifier.width(10.dp))
                        // 中：状态胶囊（青绿光点 + AI 实时转写中...）
                        StatusPill(running = running, timeText = timeText)
                        Spacer(Modifier.weight(1f))
                        // 右：蓝牙连接微标（纯展示）
                        // 在线态优先取服务侧设备回调（静音耳返 track 已释放时仍能秒级反映断开）；
                        // 未启动时退回本地枚举列表，避免冷启动瞬间误显示"未连接"
                        BtBadge(if (st.micStatus == SelfCheckRepository.ServiceStatus.RUNNING) st.btOutputConnected else btDevices.isNotEmpty())
                        Spacer(Modifier.width(6.dp))
                        // 转写原文入口（5C-06）：会话已落库即可查看并改写
                        Box(
                            Modifier.size(36.dp).clip(CircleShape)
                                .background(if (sessionId > 0L) QingCard else Color.Transparent)
                                .clickableClean { if (sessionId > 0L) showReviseSheet = true },
                            contentAlignment = Alignment.Center
                        ) {
                            PaperIcon(
                                color = if (sessionId > 0L) QingAccent else QingInkSub.copy(alpha = 0.35f),
                                size = 17.dp
                            )
                        }
                    }

                    // 会谈标题胶囊（点击 → 底部模态表单）
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                        horizontalArrangement = Arrangement.Center
                    ) {
                        Surface(
                            shape = RoundedCornerShape(50),
                            color = QingCard,
                            shadowElevation = 2.dp,
                            modifier = Modifier.clickableClean { if (!running) showTitleSheet = true }
                        ) {
                            Text(
                                if (running) sessionTitle else "$sessionTitle ✎",
                                fontSize = 13.sp, color = QingInkSub,
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 7.dp)
                            )
                        }
                    }

                    Spacer(Modifier.height(6.dp))

                    // ============ 5C-06：纪要主区常驻（原「纪要/字幕」二选一已取消） ============
                    // Phase 5-B 人工修订最高优先级：summaryOverride 非空 → 优先渲染人工 Markdown，
                    // 规则引擎重算永不覆盖（修订完成后由 onSummaryRevisionTick 触发重读）。
                    if (manualMarkdown.isNotBlank()) {
                        Column(
                            Modifier.weight(1f).verticalScroll(rememberScrollState())
                                .padding(horizontal = 16.dp, vertical = 8.dp)
                        ) {
                            Text("✎ 人工修订版", fontSize = 11.sp, color = QingAccent,
                                modifier = Modifier.padding(bottom = 8.dp))
                            MarkdownLiteView(manualMarkdown)
                        }
                    } else if (st.summary.useBlockPipeline) {
                        // Phase 5-A 灰度双轨：false=旧 BriefingPanel（完整保留），true=新 BlockSummaryView
                        BlockSummaryView(
                            blocks = st.summary.blocks,
                            listening = running,
                            modifier = Modifier.weight(1f)
                        )
                    } else {
                        BriefingPanel(
                            briefing = briefing,
                            listening = running,
                            modifier = Modifier.weight(1f)
                        )
                    }

                    // ============ 5C-06：录音中悬浮最新 1~2 句原话，停录平滑退场 ============
                    AnimatedVisibility(
                        visible = running,
                        enter = fadeIn(tween(220)) + slideInVertically(tween(220)) { it / 3 },
                        exit = fadeOut(tween(200)) + slideOutVertically(tween(200)) { it / 3 }
                    ) {
                        // 2026-12-06 泡哥定稿：6 行字幕机（旧句在上 / 新句向下追加 / partial 沉底）
                        // 整句不截断，按累计字数从最新往回回填，尽量把每行填满，不浪费行数。
                        // captionSegments 存储顺序是「新→旧」，这里反成「旧→新」，并做相邻去重
                        val recent = st.captionSegments.filter { !it.filtered }.take(8).reversed()
                            .map { it.text.trim() }
                            .fold(mutableListOf<String>()) { acc, t ->
                                if (t.isNotEmpty() && acc.lastOrNull() != t) acc.add(t)
                                acc
                            }
                        val allLines = buildList {
                            addAll(recent)
                            if (st.partialCaption.isNotBlank()) add(st.partialCaption + " …")
                        }
                        val picked = kotlin.collections.ArrayDeque<String>()
                        var acc = 0
                        for (i in allLines.indices.reversed()) {
                            val line = allLines[i]
                            if (picked.isNotEmpty() && acc + line.length > 168) break
                            picked.addFirst(line)
                            acc += line.length
                        }
                        val displayLines = if (picked.isEmpty()) listOf("正在倾听…") else picked.toList()
                        val capState = androidx.compose.foundation.lazy.rememberLazyListState()
                        // 打字机：模型每 320ms 吐一批 3~4 字，在批内逐字追打，视觉上连续而非"一次蹦几个字"
                        var typed by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf("") }
                        LaunchedEffect(st.partialCaption) {
                            val target = st.partialCaption
                            if (target.length > typed.length && target.startsWith(typed)) {
                                for (i in typed.length until target.length) {
                                    typed = target.substring(0, i + 1)
                                    kotlinx.coroutines.delay(32)
                                }
                            } else {
                                typed = target
                            }
                        }
                        // 只在 final 段增加时平滑滚动；partial 原地长字不触发滚动，避免每 160ms 打断动画
                        LaunchedEffect(recent.size) {
                            if (recent.isNotEmpty()) {
                                capState.animateScrollToItem((displayLines.size - 1).coerceAtLeast(0))
                            }
                        }
                        Box(
                            Modifier.fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 4.dp)
                                .height(100.dp)
                                .background(QingCard, RoundedCornerShape(12.dp))
                                .clickableClean { if (sessionId > 0L) showReviseSheet = true }
                                .padding(horizontal = 12.dp, vertical = 8.dp)
                        ) {
                            androidx.compose.foundation.lazy.LazyColumn(
                                state = capState,
                                modifier = Modifier.fillMaxSize(),
                                verticalArrangement = androidx.compose.foundation.layout.Arrangement.Bottom
                            ) {
                                items(displayLines.size) { i ->
                                    // 最后一行是正在说的话：逐字追打 + 下划线（composing 语义：有横线=还会变，定型即去掉）
                                    val isPartial = st.partialCaption.isNotBlank() && i == displayLines.lastIndex
                                    val body = if (isPartial) (if (typed.isEmpty()) "" else typed) + " …" else displayLines[i]
                                    Text(
                                        androidx.compose.ui.text.buildAnnotatedString {
                                            if (isPartial) {
                                                pushStyle(
                                                    androidx.compose.ui.text.SpanStyle(
                                                        textDecoration = androidx.compose.ui.text.style.TextDecoration.Underline
                                                    )
                                                )
                                                append(body)
                                                pop()
                                            } else append(body)
                                        },
                                        fontSize = 12.5.sp, color = QingInk,
                                        lineHeight = 16.5.sp,
                                        maxLines = 2,
                                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }

                    // ============ 底部拇指热区（35%）：白底主卡片 ============
                    BottomConsole(
                        modifier = Modifier.onSizeChanged { consoleHpx = it.height.toFloat() },
                        running = running,
                        modeAssist = modeAssist,
                        onModeChange = { modeAssist = it },
                        onOpenTune = { showTuneSheet = true },
                        timeText = timeText,
                        onStart = { startQingTing() },
                        onStop = { stopQingTing() }
                    )
                }
            }
        }
    }

    // ==================== Sheets（全部 imePadding 避让） ====================
    // 5C-06：转写原文抽屉（顶栏纸张 / 悬浮字幕条均可打开）。录音中只置灰「🎙」，键盘「改」可用。
    if (showReviseSheet && sessionId > 0L) {
        SessionRevisionSheet(
            sessionId = sessionId,
            recording = running,
            onDismiss = { showReviseSheet = false },
            onRevised = { }
        )
    }
    if (showTitleSheet) {
        ModalBottomSheet(onDismissRequest = { showTitleSheet = false }) {
            Column(
                Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)
            ) {
                Text("会谈信息", fontSize = 17.sp, fontWeight = FontWeight.Medium, color = QingInk)
                Spacer(Modifier.height(14.dp))
                LabeledField("会谈标题", sessionTitle) { sessionTitle = it }
                LabeledField("我方公司", myCompany) { myCompany = it }
                LabeledField("对方公司", theirCompany) { theirCompany = it }
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = { showTitleSheet = false },
                    colors = ButtonDefaults.buttonColors(containerColor = QingAccent),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) { Text("保存", fontSize = 15.sp, color = Color.White) }
            }
        }
    }

    if (showTuneSheet) {
        // 用户层只留「音量 + 一句话状态」；连点标题 5 次进开发者层看路由诊断与引擎日志
        var devMode by remember { mutableStateOf(false) }
        var titleTaps by remember { mutableStateOf(0) }
        ModalBottomSheet(onDismissRequest = { showTuneSheet = false }) {
            Column(
                Modifier.fillMaxWidth().imePadding().padding(horizontal = 20.dp).padding(bottom = 20.dp)
            ) {
                Text(
                    "清听音量",
                    fontSize = 17.sp, fontWeight = FontWeight.Medium, color = QingInk,
                    modifier = Modifier.clickableClean {
                        titleTaps++
                        if (titleTaps >= 5) { devMode = !devMode; titleTaps = 0 }
                    }
                )
                Spacer(Modifier.height(2.dp))
                Text("耳机里听到自己说话有多大声", fontSize = 12.sp, color = QingInkSub)
                Spacer(Modifier.height(6.dp))
                Text(
                    "+%.0f dB".format(st.masterGainDb),
                    fontSize = 22.sp, fontWeight = FontWeight.Light, color = QingAccent
                )
                Slider(
                    value = st.masterGainDb,
                    onValueChange = { SelfCheckRepository.setMasterGainDb(it) },
                    valueRange = 0f..24f,
                    colors = SliderDefaults.colors(
                        thumbColor = QingAccent, activeTrackColor = QingAccent
                    ),
                )
                Spacer(Modifier.height(4.dp))
                // 一行状态：把「为什么耳机里没声音」直接说成人话（防啸叫闸门是用户可见行为）
                // 判据用「服务侧 || 本地实时枚举」：待命态服务侧恒 false，只看它会误报「未接耳机」
                val btOn = st.btOutputConnected || btDevices.isNotEmpty()
                Text(
                    when {
                        !btOn -> "未接耳机，现在只出字幕"
                        st.micStatus != SelfCheckRepository.ServiceStatus.RUNNING -> "耳机已连接，启动后从这里出声"
                        st.callActive -> "通话中已自动暂停，挂断后自动恢复"
                        !st.loopbackSafe -> "当前是手机外放，已自动静音（会啸叫）"
                        else -> "耳机播放中"
                    },
                    fontSize = 13.sp,
                    color = if (btOn && !st.callActive && st.loopbackSafe) QingAccent else Color(0xFFD6453D)
                )
                if (devMode) {
                    Spacer(Modifier.height(10.dp))
                    Text(
                        "蓝牙输出：" + when {
                            !btOn -> "未连接"
                            btDevices.isEmpty() -> "已连接（服务侧确认）"
                            else -> btDevices.joinToString("、") {
                                it.productName?.toString()?.ifBlank { "蓝牙耳机" } ?: "蓝牙耳机"
                            }
                        },
                        fontSize = 12.sp, color = QingInkSub
                    )
                    Spacer(Modifier.height(3.dp))
                    Text(
                        "路由：" + when (st.routeState) {
                            SelfCheckRepository.RouteState.ACTIVE_ROUTED -> "正常（耳机）"
                            SelfCheckRepository.RouteState.ROUTING_DEVIATED -> "已偏离（不是耳机）"
                            SelfCheckRepository.RouteState.ROUTING_UNCERTAIN -> "待确认（当前无声属正常）"
                            else -> st.routeState.name
                        } + " ｜ 蓝牙在线：" + if (st.btOutputConnected) "是" else "否",
                        fontSize = 12.sp,
                        color = if (!st.btOutputConnected &&
                            st.routeState == SelfCheckRepository.RouteState.ROUTING_DEVIATED
                        ) Color(0xFFD6453D) else QingInkSub
                    )
                    Spacer(Modifier.height(8.dp))
                    // Phase 5-A 灰度开关：双态同源对比用，仅在开发者层出现，不污染用户层。
                    // 切换只改状态流里的开关，已算好的 blocks 与 briefing 都保留，同场录音可直接两态对比。
                    Row(
                        Modifier.fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(QingBg)
                            .clickableClean {
                                SelfCheckRepository.setUseBlockPipeline(!st.summary.useBlockPipeline)
                            }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("纪要渲染管线", fontSize = 12.sp, color = QingInk)
                            Text(
                                if (st.summary.useBlockPipeline) "Block（新）· ${st.summary.blocks.size} 块"
                                else "Briefing（旧）",
                                fontSize = 10.5.sp, color = QingInkSub
                            )
                        }
                        Text(
                            if (st.summary.useBlockPipeline) "新" else "旧",
                            fontSize = 12.sp, color = QingAccent
                        )
                    }
                    Spacer(Modifier.height(6.dp))
                    LazyColumn(
                        modifier = Modifier.fillMaxWidth().height(132.dp)
                            .clip(RoundedCornerShape(12.dp)).background(QingBg).padding(10.dp)
                    ) {
                        items(st.logs.takeLast(30).reversed()) { log ->
                            Text(log, fontSize = 10.sp, color = QingInkSub, lineHeight = 14.sp)
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                Button(
                    onClick = { showTuneSheet = false },
                    colors = ButtonDefaults.buttonColors(containerColor = QingAccent),
                    modifier = Modifier.fillMaxWidth().height(50.dp)
                ) { Text("完成", fontSize = 15.sp, color = Color.White) }
            }
        }
    }

}


/** 顶部状态胶囊：青绿光点 + 文案 */
@Composable
private fun StatusPill(running: Boolean, timeText: String) {
    Surface(shape = RoundedCornerShape(50), color = QingCard, shadowElevation = 2.dp) {
        Row(
            Modifier.padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(8.dp).clip(CircleShape)
                    .background(if (running) QingAccent else Color(0xFFB9C2C0))
            )
            Spacer(Modifier.width(7.dp))
            Text(
                if (running) "AI 实时转写中…" else "待命",
                fontSize = 12.sp, color = QingInk
            )
            if (running) {
                Spacer(Modifier.width(8.dp))
                Text(timeText, fontSize = 12.sp, color = QingInkSub,
                    style = TextStyle(fontFeatureSettings = "tnum"))
            }
        }
    }
}

/** 蓝牙微标（纯展示） */
@Composable
private fun BtBadge(connected: Boolean) {
    Box(
        Modifier.size(28.dp).clip(CircleShape)
            .background(if (connected) QingAccentBg else Color.Transparent),
        contentAlignment = Alignment.Center
    ) {
        Text("🎧", fontSize = 13.sp, color = if (connected) QingAccent else QingInkSub)
    }
}

/**
 * 字幕卡片：三档高度弹簧吸附 + DragHandle 热区拉升 + 正向 LazyColumn + 回看锁定。
 * 高度动画用 animateFloatAsState(spring)，拖拽只改 fraction 目标值。
 */
@Composable
private fun CaptionCard(
    st: SelfCheckRepository.SelfCheckUiState,
    running: Boolean,
    fullH: Dp,
    reservedBottomPx: Float = 0f,   // 主控栏实高（px）：全览态给主控栏留出常驻空间，保证"没地方关闭"不再发生
    onCopy: () -> Unit
) {
    var target by remember { mutableStateOf(CARD_COMPACT) }
    val fraction by animateFloatAsState(
        targetValue = target,
        animationSpec = spring(dampingRatio = 0.8f, stiffness = 380f),
        label = "cardFrac"
    )
    // 全览态：卡片吃满主控栏以上的全部空间；紧凑/半屏态仍按三档比例
    val cardH = if (fraction >= CARD_FULL - 0.01f && reservedBottomPx > 0f)
        fullH - 16.dp - with(LocalDensity.current) { reservedBottomPx.toDp() }
    else fullH * fraction

    val listState = rememberLazyListState()
    val scope = rememberCoroutineScope()
    // 正向流数据：旧→新 + partial 沉底；filtered 的起音噪声整体挪到尾部灰字区
    val finals = remember(st.captionSegments) {
        val asc = st.captionSegments.reversed()
        asc.filter { !it.filtered } + asc.filter { it.filtered }
    }
    // 列表总条目（finals + partial 沉底项）
    val itemCount = finals.size + if (st.partialCaption.isNotEmpty()) 1 else 0

    // ===== 跟滚（字幕满屏自动上顶）=====
    // 第 2 次返工根因：旧实现跟滚条件里带 !isScrollInProgress —— 程序自身 snap 滚动也会置该标志，
    // 滚动未复位的瞬间新句到达 → 跳过滚动；滚动一停又用「索引落后」判定用户在回看 → 永久锁死。
    // 现在彻底解耦：只有「系统拖拽事件」才代表人在操作，程序滚动永不参与判定，也不再自锁。
    var userDragging by remember { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }
    LaunchedEffect(listState) {
        listState.interactionSource.interactions.collect { it ->
            android.util.Log.d("HearAssist.Scroll", "dragEvent=${it::class.simpleName}")
            when (it) {
                is DragInteraction.Start -> userDragging = true
                is DragInteraction.Stop, is DragInteraction.Cancel -> {
                    userDragging = false
                    // 松手瞬间判定：只要内容被推离底部（还能继续往下滚）→ 进入回看锁定，显示「↓回到最新」；
                    // 停在底部 → 恢复自动跟滚。用 canScrollForward 而非「最后一项是否可见」：
                    // 卡片只有 22% 高时最后一项几乎总可见，旧判定会导致用户想翻历史却一直被拉回底部。
                    reviewing = listState.canScrollForward
                    android.util.Log.d(
                        "HearAssist.Scroll",
                        "release canScrollFwd=${listState.canScrollForward} reviewing=$reviewing"
                    )
                }
            }
        }
    }

    // 新句到达即贴底（snap，抗 100ms 级高频；拖拽中跳过避免与手指打架）
    // 【关键】key 必须用「最新一条的 id」而不是 size：captionSegments 上限 50 条，
    // 满 50 后 size 恒为 50，用 size 做 key 会让跟滚在第 50 句之后彻底失效 —— 用户看到的就是「满屏不往上顶」。
    val newestSegId = st.captionSegments.firstOrNull()?.id ?: 0L
    LaunchedEffect(newestSegId, st.partialCaption, itemCount) {
        if (finals.isNotEmpty() && !userDragging && !reviewing) {
            listState.scrollToItem((itemCount - 1).coerceAtLeast(0))
            android.util.Log.d(
                "HearAssist.Scroll",
                "follow -> idx=${itemCount - 1} total=${itemCount} drag=$userDragging review=$reviewing"
            )
        }
    }

    Box(
        Modifier
            .fillMaxWidth()
            .height(cardH)
            .padding(horizontal = 12.dp)
            .shadow(6.dp, RoundedCornerShape(24.dp), clip = false)
            .clip(RoundedCornerShape(24.dp))
            .background(QingCard)
    ) {
        Column(Modifier.fillMaxSize()) {
            // ---- DragHandle：36x4 指示条，热区 48dp 高（仅此热区响应拉升，物理隔离内部滚动手势） ----
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(48.dp)
                    .pointerInput(Unit) {
                        detectVerticalDragGestures(
                            onVerticalDrag = { change, dragAmount ->
                                change.consume()
                                // 上拉（负值）升高档位，下拉降低；弹簧吸附在 target 变化时自动完成
                                val delta = -dragAmount / size.height.toFloat()
                                val next = target + delta * 1.6f
                                target = next.coerceIn(CARD_COMPACT, CARD_FULL)
                            },
                            onDragEnd = {
                                // 吸附到最近档位
                                target = when (target) {
                                    in 0f..((CARD_COMPACT + CARD_HALF) / 2) -> CARD_COMPACT
                                    in ((CARD_COMPACT + CARD_HALF) / 2)..((CARD_HALF + CARD_FULL) / 2) -> CARD_HALF
                                    else -> CARD_FULL
                                }
                            }
                        )
                    },
                contentAlignment = Alignment.Center
            ) {
                Box(
                    Modifier
                        .size(width = 36.dp, height = 4.dp)
                        .clip(RoundedCornerShape(2.dp))
                        .background(QingLine)
                )
            }

            // ---- 标题行（展开态显示一键复制） ----
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text("实时转写", fontSize = 12.sp, color = QingInkSub)
                Spacer(Modifier.weight(1f))
                if (target >= CARD_FULL) {
                    Surface(
                        shape = RoundedCornerShape(50),
                        color = QingAccentBg,
                        modifier = Modifier.clickableClean { onCopy() }
                    ) {
                        Text("⧉ 一键复制逐字稿", fontSize = 11.sp, color = QingAccent,
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp))
                    }
                }
            }

            // ---- 正向 LazyColumn：旧句在上、新句向下追加、Partial 沉底 ----
            // weight(1f) 而非 fillMaxSize：拖拽条已占 48dp，用 fillMaxSize 会撑出父容器把最新一行裁到卡片外
            LazyColumn(
                state = listState,
                modifier = Modifier.weight(1f).fillMaxWidth()
                    .padding(horizontal = 16.dp),
                contentPadding = PaddingValues(top = 2.dp, bottom = 12.dp)
            ) {
                if (finals.isEmpty() && st.partialCaption.isEmpty()) {
                    item {
                        Text(
                            if (running) "说话后字幕将在此实时滚动…" else "启动清听后开始转写",
                            fontSize = 13.sp, color = QingInkSub,
                            modifier = Modifier.padding(vertical = 14.dp)
                        )
                    }
                }
                items(finals, key = { it.id }) { seg ->
                    // filtered = 起音噪声：排到列表尾部、灰色小字显示。
                    // 不删不清，用户滚到底仍能看到原文（红军令：rawText 与锚点必须保留）。
                    if (seg.filtered) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text(
                                "〔噪声〕",
                                fontSize = 10.sp, color = QingInkSub,
                                modifier = Modifier.padding(vertical = 5.dp, horizontal = 4.dp)
                            )
                            Text(
                                seg.text,
                                fontSize = 12.sp, color = QingInkSub, lineHeight = 17.sp,
                                modifier = Modifier.padding(vertical = 5.dp)
                            )
                        }
                    } else {
                        Text(
                            seg.text,
                            fontSize = 15.sp, color = QingInk, lineHeight = 22.sp,
                            modifier = Modifier.padding(vertical = 5.dp)
                        )
                    }
                }
                if (st.partialCaption.isNotEmpty()) {
                    item {
                        Text(
                            st.partialCaption + " …",
                            fontSize = 15.sp, color = QingInkSub, lineHeight = 22.sp,
                            modifier = Modifier.padding(vertical = 5.dp)
                        )
                    }
                }
            }
        }

        // 回看锁定提示：点击滚回最新（内部滚动触顶不外传，LazyColumn 自吞 overscroll）
        if (reviewing) {
            Surface(
                shape = RoundedCornerShape(50),
                color = QingInk.copy(alpha = 0.85f),
                shadowElevation = 4.dp,
                modifier = Modifier
                    .align(Alignment.TopCenter)
                    .padding(top = 54.dp)
                    .clickableClean {
                        reviewing = false
                        scope.launch {
                            listState.animateScrollToItem((itemCount - 1).coerceAtLeast(0))
                        }
                    }
            ) {
                Text("↓ 回到最新", fontSize = 11.sp, color = Color.White,
                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp))
            }
        }
    }
}

/** 底部主控台：状态切换胶囊 + 主控栏 */
@Composable
private fun BottomConsole(
    modifier: Modifier = Modifier,
    running: Boolean,
    modeAssist: Boolean,
    onModeChange: (Boolean) -> Unit,
    onOpenTune: () -> Unit,
    timeText: String,
    onStart: () -> Unit,
    onStop: () -> Unit
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
        color = QingCard,
        shadowElevation = 10.dp,
    ) {
        Column(
            Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .imePadding()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            // ---- 状态切换胶囊（大拇指单手可触） ----
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(50)).background(QingBg).padding(3.dp),
                horizontalArrangement = Arrangement.SpaceEvenly
            ) {
                ModeChip("静音耳返", !modeAssist, Modifier.weight(1f)) { onModeChange(false) }
                ModeChip("清听+字幕", modeAssist, Modifier.weight(1f)) { onModeChange(true) }
            }

            Spacer(Modifier.height(14.dp))

            // ---- 主控栏：调音 | 计时器+声波纹 | 主控（方案A：语义化重绘）----
            Row(verticalAlignment = Alignment.CenterVertically) {
                // 左：调音面板（矢量图标 + 9.sp 标签；弃用 emoji 🎚，跨端渲染不一致）
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                    modifier = Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickableClean { onOpenTune() }
                        .padding(horizontal = 6.dp, vertical = 4.dp)
                ) {
                    Box(
                        Modifier.size(40.dp).clip(CircleShape).background(QingBg),
                        contentAlignment = Alignment.Center
                    ) { TuneIcon(QingInkSub, 18.dp) }
                    Spacer(Modifier.height(3.dp))
                    Text("调音", fontSize = 9.sp, color = QingInkSub)
                }

                Spacer(Modifier.weight(1f))

                // 中：计时器 + 纯视觉声波纹（严禁绑定手势）
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Waveform(active = running)
                    Spacer(Modifier.height(4.dp))
                    Text(timeText, fontSize = 15.sp, color = QingInk,
                        style = TextStyle(fontFeatureSettings = "tnum"))
                }

                Spacer(Modifier.weight(1f))

                // 右：64dp 主控钮（外环 4dp/15% 提示可点；停止态白色麦克风，录音态白色方块）
                Box(
                    Modifier
                        .size(72.dp)
                        .clip(CircleShape)
                        .background(
                            if (running) QingRed.copy(alpha = 0.15f)
                            else QingAccent.copy(alpha = 0.15f)
                        )
                        .clickableClean { if (running) onStop() else onStart() },
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        Modifier
                            .size(64.dp)
                            .clip(CircleShape)
                            .background(if (running) QingRed else QingAccent),
                        contentAlignment = Alignment.Center
                    ) {
                        if (running) {
                            Box(
                                Modifier.size(20.dp).clip(RoundedCornerShape(4.dp))
                                    .background(Color.White)
                            )
                        } else {
                            MicIcon(Color.White, 24.dp)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ModeChip(label: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Box(
        modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) QingCard else Color.Transparent)
            .clickableClean { onClick() }
            .padding(vertical = 9.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            label, fontSize = 13.sp,
            color = if (selected) QingInk else QingInkSub
        )
    }
}

/** 麦克风矢量图标（自绘，零依赖：Core 图标库不含 Mic，避免为单个图标引入 icons-extended 撑包体） */
@Composable
private fun MicIcon(color: Color, boxSize: Dp) {
    Canvas(Modifier.size(boxSize)) {
        val w = size.width
        val h = size.height
        val stroke = w * 0.13f
        // 胶囊本体
        val capW = w * 0.38f
        val capH = h * 0.54f
        drawRoundRect(
            color = color,
            topLeft = Offset((w - capW) / 2f, h * 0.05f),
            size = androidx.compose.ui.geometry.Size(capW, capH),
            cornerRadius = CornerRadius(capW / 2f, capW / 2f)
        )
        // 下方承接 U 形弧
        val arcR = w * 0.28f
        drawArc(
            color = color,
            startAngle = 0f, sweepAngle = 180f, useCenter = false,
            topLeft = Offset((w - arcR * 2f) / 2f, h * 0.34f),
            size = androidx.compose.ui.geometry.Size(arcR * 2f, arcR * 2f),
            style = Stroke(width = stroke, cap = StrokeCap.Round)
        )
        // 竖杆
        drawLine(
            color = color,
            start = Offset(w / 2f, h * 0.34f + arcR),
            end = Offset(w / 2f, h * 0.94f),
            strokeWidth = stroke, cap = StrokeCap.Round
        )
    }
}

/** 调音矢量图标：三轨三推子，替代 emoji 🎚 */
@Composable
private fun TuneIcon(color: Color, boxSize: Dp) {
    Canvas(Modifier.size(boxSize)) {
        val w = size.width
        val h = size.height
        val xs = listOf(w * 0.22f, w * 0.50f, w * 0.78f)
        val knobY = listOf(h * 0.36f, h * 0.64f, h * 0.46f)
        xs.forEachIndexed { i, x ->
            drawLine(
                color = color.copy(alpha = 0.45f),
                start = Offset(x, h * 0.10f), end = Offset(x, h * 0.90f),
                strokeWidth = w * 0.07f, cap = StrokeCap.Round
            )
            drawCircle(color = color, radius = w * 0.12f, center = Offset(x, knobY[i]))
        }
    }
}

/** 纯视觉声波纹：5 柱，活跃时呼吸，非手势目标 */
@Composable
private fun Waveform(active: Boolean) {
    val transition = rememberInfiniteTransition(label = "wave")
    val phase by transition.animateFloat(
        initialValue = 0f, targetValue = (2 * Math.PI).toFloat(),
        animationSpec = infiniteRepeatable(tween(900), RepeatMode.Restart),
        label = "phase"
    )
    Canvas(Modifier.size(width = 64.dp, height = 22.dp)) {
        val n = 5
        val bw = 5.dp.toPx()
        val gap = (size.width - n * bw) / (n - 1)
        for (i in 0 until n) {
            // 方案A：静止态最小高度 0.18→0.35，避免被压成一条点线、误读为进度指示
            val base = if (active) (0.35f + 0.6f * Math.abs(Math.sin(phase + i * 0.9)).toFloat()) else 0.35f
            val h = size.height * base.coerceIn(0.12f, 1f)
            drawRoundRect(
                color = QingAccent.copy(alpha = if (active) 0.9f else 0.35f),
                topLeft = Offset(i * (bw + gap), (size.height - h) / 2),
                size = androidx.compose.ui.geometry.Size(bw, h),
                cornerRadius = CornerRadius(bw / 2, bw / 2)
            )
        }
    }
}

/** 底部模态表单字段 */
@Composable
private fun LabeledField(label: String, value: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value,
        onValueChange = onChange,
        label = { Text(label, fontSize = 12.sp) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = QingAccent,
            cursorColor = QingAccent
        ),
        modifier = Modifier.fillMaxWidth().padding(vertical = 5.dp)
    )
}

/**
 * Phase 4 双档切换胶囊：纪要（结构化图文）/ 字幕（逐字流）。
 * 设计取舍：不做左右分栏（手机竖屏空间不够），也不做长卷里叠浮层（现有 CaptionCard 有三档弹簧手势，
 * 叠层会打架）。先用分段控件把两件事分开，等泡哥看过真机视觉再决定要不要合并成长卷。
 */
@Composable
private fun ViewTabRow(selected: Int, onSelect: (Int) -> Unit) {
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.Center
    ) {
        Row(
            Modifier
                .background(Color(0xFFE8EEEB), RoundedCornerShape(50))
                .padding(3.dp)
        ) {
            listOf("纪要", "字幕").forEachIndexed { i, label ->
                Surface(
                    shape = RoundedCornerShape(50),
                    color = if (selected == i) Color.White else Color.Transparent,
                    shadowElevation = if (selected == i) 2.dp else 0.dp,
                    modifier = Modifier.clickableClean { onSelect(i) }
                ) {
                    Text(
                        label,
                        fontSize = 12.sp,
                        color = if (selected == i) QingInk else QingInkSub,
                        fontWeight = if (selected == i) FontWeight.Medium else FontWeight.Normal,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 6.dp)
                    )
                }
            }
        }
    }
}
