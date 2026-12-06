package com.paoge.hearassist.selfcheck

import android.Manifest
import android.media.AudioDeviceInfo
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Phase 2 清听主界面（单 Activity + Jetpack Compose + Material 3 深色声学护眼主题）。
 *
 * 结构（自上而下）：
 * - 顶部状态悬浮胶囊：蓝牙设备名 + 连接健康绿点 + 进程内延迟读数 + AssistMode 框架
 *   （Phase 2 锁定 ENHANCE；CAPTION_ONLY 仅预留枚举，空壳字幕逻辑暂不实现）；
 * - 主屏声学控制台：一键启停大按钮 + 清听增益滑块（0~+24dB）+ 人声清晰度三档切换
 *   + 自己说话抑制卡片（副标题注明「基于近场能量检测，非精确声源识别」）+ 噪声门开关卡片；
 * - 底部折叠诊断抽屉：默认收起，一键展开/收起按钮醒目；完整保留 Phase 1 的 12 项
 *   自检指标、分行延迟展示与真实蓝牙编码字段。
 *
 * 启动时序沿用 Phase 1 红线：确定性串行 —— 先启动 MicrophoneCaptureService 并等待
 * startForeground 确认（StateFlow RUNNING），再启动 AudioPlaybackService；任一启动异常
 * 归类 SERVICE_START_FAILED，严禁混入路由四态误报。
 */
class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // 取证仪器：保护事件跨会话落盘（filesDir/protect.log），事后可 run-as 直接回溯
        ProtectLog.init(applicationContext)
        // Phase 4：热词库装载（首次启动灌入行业预设，之后只读表；解码线程用内存快照）
        HotwordStore.init(applicationContext)
        // 仅 debug 包：拿历史真实语料回归四层管道，产物 filesDir/pipe_selftest.txt
        PipeSelfTest.runIfDebuggable(applicationContext)
        // debug 预览注入：filesDir/preview_mode.txt 存在时灌入标杆语料，便于真机核对纪要模板视觉。
        // 用完删标记文件即可，不留任何残留数据。
        // PreviewInject 改由会话创建后注入（见 FlagshipScreen.startQingTing），
        // 否则语料落在 sessionId=0 时，自动命名条件 sessionId>0 永远不满足。
        // 第二章：Edge-to-Edge 全屏沉浸（#F4F6F5 背景穿透状态栏）
        androidx.core.view.WindowCompat.setDecorFitsSystemWindows(window, false)
        // Phase 5-B：单 Activity 状态驱动导航（不引入 navigation-compose）。
        // 关键：FlagshipScreen 常驻 Box 底层，切首页时只是被 HomeScreen 覆盖而非销毁 ——
        // 录音中的 sessionId/sessionTitle 等局部状态与字幕内存态得以完整保留，
        // 避免"回首页再进工作台，会话断了"的状态丢失。
        setContent {
            var showHome by remember { mutableStateOf(true) }
            var liveSessionId by remember { mutableStateOf(0L) }
            // 泡哥 2026-12-05 指令：点条目 → 成稿态精美纪要（详情页）；左滑「修改」→ 才进编辑。
            var detailSessionId by remember { mutableStateOf(0L) }
            // Phase 5-B：修订工作台目标会话（0=不开），入口只有详情页✎和列表左滑「修改」
            var reviseSessionId by remember { mutableStateOf(0L) }
            var reviseTick by remember { mutableStateOf(0) }   // 修订完成后 +1，详情页/纪要同步刷新
            androidx.compose.foundation.layout.Box(Modifier.fillMaxSize()) {
                FlagshipScreen(
                    onBackToHome = { showHome = true },
                    onSessionIdChanged = { liveSessionId = it },
                    onSummaryRevisionTick = reviseTick
                )
                if (showHome) {
                    HomeScreen(
                        onOpenSession = { detailSessionId = it },
                        onStartRecording = { showHome = false },
                        liveSessionId = liveSessionId,
                        onResumeLive = { showHome = false },
                        onRevise = { reviseSessionId = it }
                    )
                }
                if (detailSessionId > 0L) {
                    SessionDetailScreen(
                        sessionId = detailSessionId,
                        onBack = { detailSessionId = 0L },
                        onRevise = { reviseSessionId = it },
                        revisionTick = reviseTick
                    )
                }
                if (reviseSessionId > 0L) {
                    SessionRevisionSheet(
                        sessionId = reviseSessionId,
                        onDismiss = { reviseSessionId = 0L },
                        onRevised = { reviseTick++ }
                    )
                }
            }
        }
    }
}

// ==================== 深色声学护眼主题色板（暖橙 × 冷银微光渐变） ====================

private val AcousticDark = darkColorScheme(
    primary = Color(0xFFFF8A3D),          // 暖橙主色
    onPrimary = Color(0xFF1A1208),
    secondary = Color(0xFFB8C0CC),        // 冷银
    onSecondary = Color(0xFF141821),
    background = Color(0xFF0F1216),
    onBackground = Color(0xFFE8EAF0),
    surface = Color(0xFF171B22),          // 分组卡片
    onSurface = Color(0xFFE8EAF0),
    surfaceVariant = Color(0xFF20252E),
    onSurfaceVariant = Color(0xFF9AA3B2),
    outline = Color(0xFF3A4250)
)

private val OkGreen = Color(0xFF34C77B)
private val WarnOrange = Color(0xFFFF8A3D)
private val ErrRed = Color(0xFFFF6B6B)
private val InfoBlue = Color(0xFF5AA9FF)
private val UncertainPurple = Color(0xFFA78BFA)
private val OkGreenBg = Color(0xFF12291D)
private val WarnOrangeBg = Color(0xFF2E2115)
private val ErrRedBg = Color(0xFF331B1B)
private val InfoBlueBg = Color(0xFF16233A)
private val IdleGrayBg = Color(0xFF1E222A)
private val UncertainPurpleBg = Color(0xFF241D38)

@Composable
fun AssistApp() {
    val ctx = LocalContext.current
    val st by SelfCheckRepository.state.collectAsState()
    val scope = rememberCoroutineScope()
    var drawerOpen by remember { mutableStateOf(false) }
    var overlayShown by remember { mutableStateOf(false) }

    var btDevices by remember { mutableStateOf(PermissionHelper.listBluetoothOutputs(ctx)) }
    fun refreshDevices() { btDevices = PermissionHelper.listBluetoothOutputs(ctx) }

    val permLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { refreshDevices() }

    LaunchedEffect(Unit) { refreshDevices() }

    // ===== 确定性串行启动（Phase 1 红线原样保留） =====
    fun startSelfCheck() = scope.launch {
        SelfCheckRepository.resetForStart()
        SelfCheckRepository.addLog("[启动] 串行启动：Step1 MicrophoneCaptureService（等待前台确认）→ Step2 AudioPlaybackService")

        SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.STARTING)
        try {
            ContextCompat.startForegroundService(ctx, android.content.Intent(ctx, MicrophoneCaptureService::class.java))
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
            ContextCompat.startForegroundService(ctx, android.content.Intent(ctx, AudioPlaybackService::class.java))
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
    }

    fun stopSelfCheck() {
        SelfCheckRepository.prepareStop()
        MicrophoneCaptureService.stop(ctx)
        AudioPlaybackService.stop(ctx)
        CaptionEngine.shutdown()
        CaptionOverlay.hide()
    }

    MaterialTheme(colorScheme = AcousticDark) {
        // 字幕状态变化 → 同步刷新悬浮字幕窗（未显示时为无害 no-op）
        // 录音笔式：顶部=当前 partial（说到哪亮到哪），下方=已定格句（新→旧向下），旧句滚出
        LaunchedEffect(st.partialCaption, st.captionSegments) {
            CaptionOverlay.update(st.captionSegments.take(3).map { it.text }.reversed(), st.partialCaption)
        }
        Surface(modifier = Modifier.fillMaxSize()) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp)
            ) {
                // ============ 顶部状态悬浮胶囊 ============
                StatusCapsule(st, btDevices)
                Spacer(Modifier.height(14.dp))

                // ============ 主屏声学控制台 ============
                SectionCard("声学控制台") {
                    val running = st.micStatus == SelfCheckRepository.ServiceStatus.RUNNING &&
                        st.playStatus == SelfCheckRepository.ServiceStatus.RUNNING
                    Button(
                        enabled = !running,
                        onClick = { startSelfCheck() },
                        colors = ButtonDefaults.buttonColors(containerColor = OkGreen, contentColor = Color(0xFF0B1F14)),
                        modifier = Modifier.fillMaxWidth().height(56.dp)
                    ) {
                        Text(if (running) "清听运行中…" else "启动清听", fontSize = 17.sp)
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(
                        enabled = running,
                        onClick = { stopSelfCheck() },
                        modifier = Modifier.fillMaxWidth()
                    ) { Text("停止清听") }
                    Spacer(Modifier.height(12.dp))

                    // 清听增益滑块 0 ~ +24dB
                    Text("清听音量增益：+%.1f dB".format(st.masterGainDb), fontSize = 14.sp)
                    Slider(
                        value = st.masterGainDb,
                        onValueChange = { SelfCheckRepository.setMasterGainDb(it) },
                        valueRange = 0f..24f
                    )
                    Spacer(Modifier.height(6.dp))

                    // 人声清晰度三档切换
                    Text("人声清晰度（2.5kHz 峰值均衡）", fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DspChain.EqPreset.entries.forEach { p ->
                            FilterChip(
                                selected = st.eqPresetLabel == p.label,
                                onClick = { SelfCheckRepository.setEqPreset(p) },
                                label = { Text(p.label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = WarnOrange.copy(alpha = 0.25f),
                                    selectedLabelColor = WarnOrange
                                )
                            )
                        }
                    }
                    Spacer(Modifier.height(10.dp))

                    // 环回/提示音模式
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = st.loopbackEnabled,
                            onCheckedChange = { SelfCheckRepository.setLoopback(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = WarnOrange)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(
                            if (st.loopbackEnabled) "麦克风环回增强（务必佩戴耳机）" else "440Hz 提示音模式",
                            fontSize = 14.sp
                        )
                    }
                    Spacer(Modifier.height(10.dp))

                    // 辅助模式（Phase 3 实装：ENHANCE 增强 / CAPTION_ONLY 静音耳返+字幕）
                    Text("辅助模式", fontSize = 14.sp)
                    Spacer(Modifier.height(6.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        listOf(
                            SelfCheckRepository.AssistMode.ENHANCE to "增强（耳返+字幕）",
                            SelfCheckRepository.AssistMode.CAPTION_ONLY to "字幕专用（静音耳返）"
                        ).forEach { (mode, label) ->
                            FilterChip(
                                selected = st.assistMode == mode,
                                onClick = { SelfCheckRepository.setAssistMode(mode) },
                                label = { Text(label, fontSize = 12.sp) },
                                colors = FilterChipDefaults.filterChipColors(
                                    selectedContainerColor = WarnOrange.copy(alpha = 0.25f),
                                    selectedLabelColor = WarnOrange
                                )
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))

                // ============ 实时字幕卡片（Phase 3 Look） ============
                SectionCard("实时字幕（纯离线 · Sherpa-ONNX）") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = st.asrEnabled,
                            onCheckedChange = { SelfCheckRepository.setAsrEnabled(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = WarnOrange)
                        )
                        Spacer(Modifier.width(10.dp))
                        val asrLabel = when (st.asrStatus) {
                            SelfCheckRepository.AsrStatus.NOT_INIT -> "待启动"
                            SelfCheckRepository.AsrStatus.MODEL_MISSING -> "模型缺失（需 adb push）"
                            SelfCheckRepository.AsrStatus.LOADING -> "模型加载中…"
                            SelfCheckRepository.AsrStatus.READY -> "引擎就绪"
                            SelfCheckRepository.AsrStatus.ERROR -> "加载失败"
                        }
                        Text(asrLabel, fontSize = 14.sp)
                    }
                    Text(
                        "会话：${st.sessionMetadata.sessionTitle}",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    Spacer(Modifier.height(8.dp))
                    // 录音笔式排版（2026-12-03 泡哥定稿）：旧句在上、新句向下追加、partial 沉底
                    st.captionSegments.take(3).reversed().forEach { seg ->
                        Text(
                            "${seg.text}",
                            fontSize = 17.sp,
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        Spacer(Modifier.height(4.dp))
                    }
                    if (st.partialCaption.isNotEmpty()) {
                        Text(
                            st.partialCaption + " …",
                            fontSize = 17.sp,
                            color = WarnOrange
                        )
                        Spacer(Modifier.height(6.dp))
                    }
                    if (st.partialCaption.isEmpty() && st.captionSegments.isEmpty()) {
                        Text(
                            "（说话后字幕将在此实时滚动）",
                            fontSize = 13.sp,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    Spacer(Modifier.height(8.dp))
                    OutlinedButton(onClick = {
                        if (overlayShown) {
                            CaptionOverlay.hide()
                            overlayShown = false
                        } else {
                            CaptionOverlay.show(ctx)
                            // 权限未授予时 show() 只拉起授权页、并未真正创建浮窗，
                            // 此时不翻转状态，避免按钮显示「关闭」但屏幕上无浮窗的假象。
                            overlayShown = PermissionHelper.isOverlayGranted(ctx)
                        }
                    }) {
                        Text(if (overlayShown) "关闭悬浮字幕" else "悬浮字幕（大字全屏可读）")
                    }
                }
                Spacer(Modifier.height(12.dp))

                // ============ 自己说话抑制卡片 ============
                SectionCard("自己说话抑制（Own-Voice Ducking）") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = st.duckingEnabled,
                            onCheckedChange = { SelfCheckRepository.setDuckingEnabled(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = WarnOrange)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(if (st.duckingEnabled) "抑制开启（默认）" else "已关闭", fontSize = 14.sp)
                    }
                    Text(
                        "基于近场能量检测，非精确声源识别。",
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                    Text(
                        "压低幅度：%.0f dB".format(-st.duckingDb),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Slider(
                        value = -st.duckingDb,           // 滑块向右 = 压得更狠（-6 → -24）
                        onValueChange = { SelfCheckRepository.setDuckingDb(-it) },
                        valueRange = 6f..24f
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = st.pauseLoopbackOnVoice,
                            onCheckedChange = { SelfCheckRepository.setPauseLoopbackOnVoice(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = WarnOrange)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text("说话时暂停环回", fontSize = 14.sp)
                    }
                    Text(
                        "副作用：开启后，你开口说话时对方声音的增强会暂时减弱。",
                        fontSize = 12.sp,
                        color = WarnOrange,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                Spacer(Modifier.height(12.dp))

                // ============ 噪声门卡片 ============
                SectionCard("噪声门（Noise Gate）") {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(
                            checked = st.gateEnabled,
                            onCheckedChange = { SelfCheckRepository.setGateEnabled(it) },
                            colors = SwitchDefaults.colors(checkedTrackColor = WarnOrange)
                        )
                        Spacer(Modifier.width(10.dp))
                        Text(if (st.gateEnabled) "已开启" else "已关闭（默认）", fontSize = 14.sp)
                    }
                    Text(
                        "阈值：%.0f dBFS（软拐点 · attack ≥5ms · release ≥100ms）".format(st.gateThresholdDbfs),
                        fontSize = 14.sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Slider(
                        value = st.gateThresholdDbfs,
                        onValueChange = { SelfCheckRepository.setGateThresholdDbfs(it) },
                        valueRange = -70f..-25f
                    )
                }
                Spacer(Modifier.height(12.dp))

                // ============ 底部折叠诊断抽屉 ============
                Card(
                    shape = RoundedCornerShape(16.dp),
                    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(Modifier.padding(16.dp)) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.SpaceBetween,
                            modifier = Modifier.fillMaxWidth()
                        ) {
                            Text("诊断抽屉（Phase 1 全量自检指标）", fontSize = 15.sp)
                            Button(onClick = { drawerOpen = !drawerOpen }) {
                                Text(if (drawerOpen) "收起 ▲" else "展开 ▼")
                            }
                        }
                        AnimatedVisibility(visible = drawerOpen) {
                            Column {
                                Spacer(Modifier.height(12.dp))
                                DiagnosticsContent(
                                    st = st,
                                    btDevices = btDevices,
                                    onRefresh = { refreshDevices() },
                                    onRequestPerms = {
                                        permLauncher.launch(PermissionHelper.required(ctx).toTypedArray())
                                    },
                                    onSelectDevice = { dev ->
                                        AudioPlaybackService.setTargetDevice(dev)
                                        val name = dev.productName?.toString()?.ifEmpty { "蓝牙设备" } ?: "蓝牙设备"
                                        SelfCheckRepository.setTarget(dev.id, name)
                                        SelfCheckRepository.setTargetDeviceType(dev.type)
                                        SelfCheckRepository.setRouteState(
                                            SelfCheckRepository.RouteState.PREFERRED_BOUND, "偏好：$name (id=${dev.id})"
                                        )
                                    }
                                )
                            }
                        }
                    }
                }
                Spacer(Modifier.height(24.dp))
            }
        }
    }
}

// ==================== 顶部状态胶囊 ====================

@Composable
private fun StatusCapsule(
    st: SelfCheckRepository.SelfCheckUiState,
    btDevices: List<AudioDeviceInfo> = emptyList()
) {
    val healthy = st.routeState == SelfCheckRepository.RouteState.ACTIVE_ROUTED &&
        st.micStatus == SelfCheckRepository.ServiceStatus.RUNNING &&
        st.playStatus == SelfCheckRepository.ServiceStatus.RUNNING

    // 如实探测：顶栏优先显示系统当前实际枚举到的蓝牙设备（冷启动未点选时不再谎报"未连接"）。
    // 点选目标（targetDeviceName）优先级最高——用户显式绑定优先；否则取系统枚举的第一个蓝牙输出。
    val enumerated = btDevices.firstOrNull()
    val shownName = st.targetDeviceName
        ?: enumerated?.productName?.toString()?.ifEmpty { "蓝牙设备" }
        ?: "未发现蓝牙设备"
    // 类型优先级：实际路由 > 点选目标 > 系统枚举（仍是如实探测，绝不伪造链路）
    val shownType = st.routedDeviceType ?: st.targetDeviceType ?: enumerated?.type
    // 连接健康点：系统已枚举到设备即视为"设备在线"（绿点），但真正 ACTIVE 仍看 healthy
    val deviceOnline = enumerated != null || st.targetDeviceName != null

    Card(
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier.size(10.dp)
                    .background(
                        if (healthy) OkGreen
                        else if (deviceOnline) WarnOrange  // 设备在线但未激活：橙点（如实区分"连着没用"与"没连"）
                        else Color(0xFF6B7280),
                        CircleShape
                    )
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    shownName,
                    fontSize = 15.sp, fontWeight = FontWeight.Medium
                )
                Text(codecLabelForType(shownType), fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(
                    "%.1f ms".format(st.inProcessLoopbackLatencyMs),
                    fontSize = 15.sp,
                    color = when {
                        st.inProcessLoopbackLatencyMs > 100f -> ErrRed
                        st.inProcessLoopbackLatencyMs > 35f -> WarnOrange
                        else -> OkGreen
                    }
                )
                Text(st.assistMode.name, fontSize = 11.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/**
 * 如实探测的设备类型/编码标签（Phase 2 定稿：严禁伪造）。
 * Run Plus 在一加 15 实测 type=8 = TYPE_BLE_HEADSET（LE Audio）；
 * 经典 A2DP 设备如实标 SBC/AAC；未连接时如实标"未连接"。
 */
private fun deviceCodecLabel(st: SelfCheckRepository.SelfCheckUiState): String =
    codecLabelForType(st.routedDeviceType ?: st.targetDeviceType)

/** 按设备类型返回如实标签（顶栏/诊断区共用，避免两处口径漂移） */
private fun codecLabelForType(type: Int?): String = when (type) {
    AudioDeviceInfo.TYPE_BLE_HEADSET ->
        "LE Audio（LC3 编码）· 如实探测 type=8"
    AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ->
        "经典 A2DP（SBC/AAC，系统协商）"
    AudioDeviceInfo.TYPE_BLUETOOTH_SCO ->
        "蓝牙 SCO/HFP（通话链路编码）"
    AudioDeviceInfo.TYPE_BUILTIN_SPEAKER -> "内置扬声器"
    AudioDeviceInfo.TYPE_WIRED_HEADPHONES, AudioDeviceInfo.TYPE_WIRED_HEADSET -> "有线耳机"
    null -> "未连接"
    else -> "设备类型 type=$type"
}

// ==================== 诊断抽屉内容（Phase 1 四大面板完整保留） ====================

@Composable
private fun DiagnosticsContent(
    st: SelfCheckRepository.SelfCheckUiState,
    btDevices: List<AudioDeviceInfo>,
    onRefresh: () -> Unit,
    onRequestPerms: () -> Unit,
    onSelectDevice: (AudioDeviceInfo) -> Unit
) {
    val ctx = LocalContext.current
    // —— ① 权限与蓝牙设备枚举 ——
    SectionCard("① 权限与蓝牙设备") {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusChip("麦克风", PermissionHelper.hasPermission(ctx, Manifest.permission.RECORD_AUDIO))
            StatusChip(
                "蓝牙连接",
                if (android.os.Build.VERSION.SDK_INT >= 31)
                    PermissionHelper.hasPermission(ctx, Manifest.permission.BLUETOOTH_CONNECT) else true
            )
            StatusChip(
                "通知",
                if (android.os.Build.VERSION.SDK_INT >= 33)
                    PermissionHelper.hasPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) else true
            )
        }
        Spacer(Modifier.height(10.dp))
        if (!PermissionHelper.allGranted(ctx)) {
            Button(onClick = onRequestPerms) { Text("一键申请缺失权限") }
            Spacer(Modifier.height(8.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { PermissionHelper.openOverlaySettings(ctx) }) {
                Text(if (PermissionHelper.isOverlayGranted(ctx)) "悬浮窗 已开" else "悬浮窗权限")
            }
            OutlinedButton(onClick = { PermissionHelper.openBatteryWhitelist(ctx) }) {
                Text(if (PermissionHelper.isIgnoringBatteryOptimizations(ctx)) "电池白名单 已开" else "电池白名单")
            }
        }
        Text(
            "ColorOS 17：设置 → 应用 → 清听 → 电池 → 允许后台运行；关闭智能省电限制。",
            fontSize = 12.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(top = 6.dp)
        )
        Spacer(Modifier.height(10.dp))
        if (btDevices.isEmpty()) {
            Text(
                "未发现蓝牙 A2DP / LE Audio 输出设备（模拟器属正常；真机请确认耳机已连接且权限已授权）",
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
        }
        btDevices.forEach { dev ->
            val name = dev.productName?.toString()?.ifEmpty { "蓝牙设备" } ?: "蓝牙设备"
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                RadioButton(
                    selected = st.targetDeviceId == dev.id,
                    onClick = { onSelectDevice(dev) }
                )
                Column {
                    Text(name, fontSize = 15.sp)
                    Text(
                        "id=${dev.id} · type=${dev.type}" + when (dev.type) {
                            AudioDeviceInfo.TYPE_BLE_HEADSET -> "（LE Audio）"
                            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP -> "（A2DP）"
                            else -> ""
                        },
                        fontSize = 12.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
        }
        OutlinedButton(onClick = onRefresh) { Text("刷新设备列表") }
    }

    // —— ② 实时指标 + 分行延迟（严禁合并成"总延迟"） ——
    SectionCard("② 实时状态") {
        Text(st.audioSourceLabel, fontSize = 13.sp, color = InfoBlue)
        Spacer(Modifier.height(8.dp))
        Text("实时音量 RMS（请对手机说话验证采集有效）", fontSize = 13.sp)
        Spacer(Modifier.height(6.dp))
        LinearProgressIndicator(
            progress = { (st.rms / 32767f).coerceIn(0f, 1f) },
            modifier = Modifier.fillMaxWidth()
        )
        Text("RMS = ${st.rms} / 32767", fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))
        Text("累计写入字节 totalBytesWritten = ${st.totalBytesWritten}", fontSize = 13.sp)
        Spacer(Modifier.height(8.dp))

        // 分行延迟第一行：进程内（目标 P95 ≤ 100ms，低延迟力争 20–35ms）
        val latency = st.inProcessLoopbackLatencyMs
        val latColor = when {
            latency > 100f -> ErrRed
            latency > 35f -> WarnOrange
            else -> OkGreen
        }
        Text(
            "进程内环回延迟：%.1f ms（目标 P95 ≤ 100ms，低延迟力争 20–35ms）".format(latency),
            fontSize = 13.sp,
            color = latColor
        )
        // 分行延迟第二行：蓝牙段（按实际设备类型如实标注，严禁合并"总延迟"）
        val btLine = when (st.routedDeviceType ?: st.targetDeviceType) {
            AudioDeviceInfo.TYPE_BLE_HEADSET ->
                "蓝牙段传输：LE Audio LC3（低延迟链路，段延迟由链路协商，不可控）"
            AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ->
                "蓝牙段传输：SBC/AAC + 蓝牙栈缓冲（约 250–350ms 端到端量级，不可控）"
            AudioDeviceInfo.TYPE_BLUETOOTH_SCO ->
                "蓝牙段传输：SCO/HFP（段延迟由链路协商，不可控）"
            null -> "蓝牙段传输：未连接"
            else -> "蓝牙段传输：段延迟由链路协商，不可控"
        }
        Text(btLine, fontSize = 12.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(
            "（两行延迟严禁相加合并：进程内为软件可控部分，蓝牙段为链路不可控部分）",
            fontSize = 11.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // —— ③ 路由四态指示器 + 跳过分因 ——
    SectionCard("③ 路由状态（四态）与巡检计数") {
        RouteStateIndicator(st)
        Spacer(Modifier.height(10.dp))
        val total = st.skippedNotPlayingCount + st.skippedEmptyDevicesCount
        Text(
            "总跳过 ${total} 次：非播放态 ${st.skippedNotPlayingCount} / 播放态空列表 ${st.skippedEmptyDevicesCount}",
            fontSize = 13.sp
        )
        Text(
            "非播放态跳过反映播放链路稳定性（A）；播放态空列表反映底层路由查询异常（B）。",
            fontSize = 11.5.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }

    // —— ④ 诊断卡片 ——
    DiagCard(st)
    Spacer(Modifier.height(4.dp))

    // —— 自检日志 ——
    SectionCard("自检日志（最新在前）") {
        if (st.logs.isEmpty()) Text("暂无日志", fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        st.logs.take(20).forEach { Text(it, fontSize = 12.sp, color = MaterialTheme.colorScheme.onSurfaceVariant) }
    }
}

// ==================== UI 小组件 ====================

@Composable
private fun SectionCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(title, fontSize = 15.sp)
            Spacer(Modifier.height(10.dp))
            content()
        }
    }
    Spacer(Modifier.height(12.dp))
}

@Composable
private fun StatusChip(label: String, ok: Boolean) {
    val bg = if (ok) OkGreenBg else ErrRedBg
    val fg = if (ok) OkGreen else ErrRed
    Box(
        modifier = Modifier
            .background(bg, RoundedCornerShape(999.dp))
            .padding(horizontal = 12.dp, vertical = 4.dp)
    ) {
        Text("$label ${if (ok) "已授权" else "未授权"}", fontSize = 12.sp, color = fg)
    }
}

/** 路由四态指示器（严格对应枚举；IDLE 为启动前初始态） */
@Composable
private fun RouteStateIndicator(st: SelfCheckRepository.SelfCheckUiState) {
    val (color, label, desc) = when (st.routeState) {
        SelfCheckRepository.RouteState.IDLE ->
            Triple(Color(0xFF6B7280), "未绑定", "尚未启动或未选择目标设备")
        SelfCheckRepository.RouteState.PREFERRED_BOUND ->
            Triple(InfoBlue, "PREFERRED_BOUND · 偏好已绑定", "setPreferredDevice 已受理，但尚未验证实际生效")
        SelfCheckRepository.RouteState.ACTIVE_ROUTED ->
            Triple(OkGreen, "ACTIVE_ROUTED · 实际已生效", "目标设备 ID 存在于实际路由列表")
        SelfCheckRepository.RouteState.ROUTING_UNCERTAIN ->
            Triple(UncertainPurple, "ROUTING_UNCERTAIN · 状态不确定", "实际列表无目标但有其他蓝牙设备（如切至车机），请确认当前输出设备")
        SelfCheckRepository.RouteState.ROUTING_DEVIATED ->
            Triple(ErrRed, "ROUTING_DEVIATED · 路由已偏离", "实际列表无任何蓝牙设备（疑似切回扬声器/有线），已触发报警")
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(14.dp).background(color, CircleShape))
        Spacer(Modifier.width(8.dp))
        Column {
            Text(label, fontSize = 14.sp, color = color)
            Text(desc, fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
    if (st.routedDevicesSummary.isNotEmpty()) {
        Spacer(Modifier.height(6.dp))
        Text("实际路由列表：${st.routedDevicesSummary}", fontSize = 11.5.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun DiagCard(st: SelfCheckRepository.SelfCheckUiState) {
    val triple = when (st.diagnosis) {
        SelfCheckRepository.Diagnosis.IDLE ->
            Triple(IdleGrayBg, "待启动", "启动清听后此处展示综合诊断结论。")
        SelfCheckRepository.Diagnosis.RUNNING ->
            Triple(InfoBlueBg, "清听运行中", "等待路由实际生效与有效声音信号；请对手机说话验证采集。")
        SelfCheckRepository.Diagnosis.PASS_SHORT_TERM ->
            Triple(OkGreenBg, "短时路由并发通过", "双服务并发运行 + 路由实际生效 + 采集有效，无警报。可继续挂机观察保活表现。")
        SelfCheckRepository.Diagnosis.KEEPALIVE_PENDING ->
            Triple(OkGreenBg, "长时间保活待验证", "短时通过已保持超过 3 分钟。不代表通过 ColorOS 17 长时间后台保活验证，请继续挂机观察或锁屏测试。")
        SelfCheckRepository.Diagnosis.ROUTE_ALERT ->
            Triple(WarnOrangeBg, "路由冲突/偏离",
                if (st.routeState == SelfCheckRepository.RouteState.ROUTING_UNCERTAIN)
                    "路由状态不确定（实际列表有其他蓝牙设备）。请确认当前输出设备后重试；异常时建议切换笔记本协同模式。"
                else
                    "蓝牙路由已偏离目标设备（无任何蓝牙输出）。请重新连接耳机；异常时建议切换笔记本协同模式。")
        SelfCheckRepository.Diagnosis.ALERT_OBSERVED ->
            Triple(WarnOrangeBg, "警报观察中（非路由类）",
                "麦克风输入被系统静音/抢占（连续 2 秒全零）。建议检查通话/语音助手占用来源，或切换笔记本协同模式。")
        SelfCheckRepository.Diagnosis.SERVICE_LOST ->
            Triple(ErrRedBg, "服务异常中断",
                "前台服务运行中被系统回收。建议切换笔记本协同模式，并回到前台重新启动清听。")
        SelfCheckRepository.Diagnosis.START_FAILED ->
            Triple(ErrRedBg, "服务启动失败（后台限制）",
                "startForeground 被系统拒绝或超时（Android 14+ 后台启动限制）。此为服务启动问题而非路由冲突；请回到前台点击「启动清听」重试。")
    }
    Card(
        shape = RoundedCornerShape(16.dp),
        colors = CardDefaults.cardColors(containerColor = triple.first),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(16.dp)) {
            Text(triple.second, fontSize = 15.sp)
            Spacer(Modifier.height(4.dp))
            Text(triple.third, fontSize = 13.sp, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}
