package com.paoge.hearassist.selfcheck

import com.paoge.hearassist.selfcheck.summary.SummaryUiState

import android.os.Handler
import android.os.HandlerThread
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong
import java.util.concurrent.atomic.AtomicReference

/**
 * ==================== 进程级存活边界（Phase 1 重要声明，写死于类注释） ====================
 * 双前台服务（MicrophoneCaptureService / AudioPlaybackService）运行于同一进程，
 * oom_score_adj 按进程计算，任一服务被系统回收即代表整条音频链路失效。
 * Phase 1 仅验证「路由并发存活」，不代表通过了 ColorOS 17 的长时间后台保活验证。
 * ==========================================================================================
 */
object SelfCheckRepository {

    /**
     * Phase 5-B：进程内「手动改名」会话 id 集合。
     * 零数据库迁移实现（Room 保持 version=2，sessions 无 isManuallyRenamed 列）：
     * - 用户手动改名时把 id 记入本集合 → 自动命名跳过该会话；
     * - 进程重启后集合清空，但自动命名只在 title=="未命名会谈" 时触发，
     *   已改名会话的 title 非默认值，天然不会被自动覆盖 —— 兜底防覆盖。
     * 用 ConcurrentHashMap keySet：UI（首页改名）与后台协程（自动命名判定）跨线程访问安全。
     */
    private val manuallyRenamedIds: MutableSet<Long> = ConcurrentHashMap.newKeySet()

    fun markManuallyRenamed(id: Long) { manuallyRenamedIds.add(id) }
    fun isManuallyRenamed(id: Long): Boolean = manuallyRenamedIds.contains(id)

    // ==================== 状态枚举 ====================

    /**
     * 5-B' 澄清7：麦克风所有权（单一原子仲裁点）。
     * 主会话（MAIN_SESSION）与单句语音修订（SINGLE_SHOT）物理互斥，
     * 双方一律 compareAndSet(NONE→自己) 竞争，消灭 check-then-act 竞态窗口。
     */
    enum class MicOwner { NONE, MAIN_SESSION, SINGLE_SHOT }

    private val micOwner = AtomicReference(MicOwner.NONE)

    /** 原子争用：只有当前为 NONE 才能占住。返回 false 表示被对方持有（主会话运行中/单句修订中）。 */
    fun tryAcquireMic(who: MicOwner): Boolean = micOwner.compareAndSet(MicOwner.NONE, who)

    /** 归还所有权：只允许持有者本人归还（compareAndSet 防误清他人）。 */
    fun releaseMic(who: MicOwner) { micOwner.compareAndSet(who, MicOwner.NONE) }

    fun micOwnerNow(): MicOwner = micOwner.get()

    /** 路由状态：运行态严格四态 + 启动前初始态 IDLE */
    enum class RouteState {
        IDLE,               // 启动前初始态
        PREFERRED_BOUND,    // 偏好已绑定（setPreferredDevice 返回 true，尚未验证实际生效）
        ACTIVE_ROUTED,      // 实际已生效（目标蓝牙设备 ID 存在于 routedDevices 列表）
        ROUTING_UNCERTAIN,  // 状态不确定（实际列表无目标但有其他蓝牙设备，如多蓝牙共存/切车机，不触发断开报警）
        ROUTING_DEVIATED    // 路由已偏离（实际列表无任何蓝牙设备，触发报警）
    }

    /** 服务状态：SERVICE_START_FAILED 为独立分类，严禁混入路由四态误报为"路由冲突" */
    enum class ServiceStatus { NOT_STARTED, STARTING, RUNNING, START_FAILED, CRASHED }

    /** 综合诊断：严格区分「服务启动失败（后台限制）」「路由冲突/偏离」「短时路由并发通过」「长时间保活待验证」 */
    enum class Diagnosis {
        IDLE, RUNNING, PASS_SHORT_TERM, KEEPALIVE_PENDING,
        ROUTE_ALERT, ALERT_OBSERVED, SERVICE_LOST, START_FAILED
    }

    // ==================== UI 状态模型 ====================

    /** Phase 2 辅助模式框架：Phase 2 锁定 ENHANCE；CAPTION_ONLY 仅预留枚举，空壳字幕逻辑暂不实现 */
    enum class AssistMode { ENHANCE, CAPTION_ONLY }

    /** Phase 3 ASR 引擎状态（字幕链路独立于音频链路，状态独立发布） */
    enum class AsrStatus { NOT_INIT, MODEL_MISSING, LOADING, READY, ERROR }

    /**
     * Phase 4 钩子①：final 字幕段带唯一自增 segmentId——
     * Phase 4 热词学习/改词回溯的定位键（「鲸立工具」→「精力工具」全篇替换时按 id 批量更新）。
     */
    data class CaptionSegment(
        val id: Long,
        val text: String,
        val rawText: String = "",   // ASR/标点模型原始输出（不可变红线：永不回写）
        val atMs: Long,
        /**
         * v0.4.1：起音噪声标记。true = 疑似录音起首的底噪幻觉（如「文那个」）。
         * 只影响 UI 默认折叠，text/rawText 与落库锚点完全保留（seek_maxdiff 恒为 0）。
         */
        val filtered: Boolean = false
    )

    /**
     * Phase 4 钩子②：会话元数据（默认「未命名会谈」，中途可补录 → Phase 4 触发全篇动态重汇总）。
     * Phase 3 只持久化于内存状态，SQLite 落库归 Phase 4。
     */
    data class SessionMetadata(
        val sessionTitle: String = "未命名会谈",
        val ourCompany: String = "",
        val theirCompany: String = "",
        val attendees: String = "",
        val topic: String = ""
    )

    data class SelfCheckUiState(
        val micStatus: ServiceStatus = ServiceStatus.NOT_STARTED,
        val playStatus: ServiceStatus = ServiceStatus.NOT_STARTED,
        /** 固定标注：如实说明音频源语义，严禁出现"降噪：开/关"字样 */
        val audioSourceLabel: String = "音频源：VOICE_RECOGNITION（系统预处理已关闭）",
        /** 高频指标（100ms 节流发布） */
        val rms: Int = 0,
        val totalBytesWritten: Long = 0L,
        val inProcessLoopbackLatencyMs: Float = 0f,
        /** 跳过计数分因（原因 A / 原因 B，严禁静默丢弃） */
        val skippedNotPlayingCount: Long = 0L,
        val skippedEmptyDevicesCount: Long = 0L,
        /** 环回开关与目标设备 */
        val loopbackEnabled: Boolean = false,
        val targetDeviceId: Int? = null,
        val targetDeviceName: String? = null,
        /** 目标设备原始 type（如实探测：TYPE_BLE_HEADSET=8 / TYPE_BLUETOOTH_A2DP 等，编码据此如实推导） */
        val targetDeviceType: Int? = null,
        /** 实际生效路由设备的原始 type（ACTIVE_ROUTED 时由巡检发布） */
        val routedDeviceType: Int? = null,
        /** Phase 2 DSP 设置（UI 镜像，真实值以 DspChain.DspParams 为准） */
        val eqPresetLabel: String = DspChain.EqPreset.OFFICE.label,
        val masterGainDb: Float = DspChain.DspParams.masterGainDb.toFloat(),
        val gateEnabled: Boolean = DspChain.DspParams.gateEnabled,
        val gateThresholdDbfs: Float = DspChain.DspParams.gateThresholdDbfs.toFloat(),
        val duckingEnabled: Boolean = DspChain.DspParams.duckingEnabled,
        val duckingDb: Float = DspChain.DspParams.duckingDb.toFloat(),
        val pauseLoopbackOnVoice: Boolean = DspChain.DspParams.pauseLoopbackOnVoice,
        /** Phase 2 辅助模式框架（Phase 2 锁定 ENHANCE，CAPTION_ONLY 留待 Phase 3 实装） */
        val assistMode: AssistMode = AssistMode.ENHANCE,
        /** Phase 3 字幕链路状态 */
        val asrStatus: AsrStatus = AsrStatus.NOT_INIT,
        val asrEnabled: Boolean = true,
        /** 流式 partial 字幕（未断句，持续刷新） */
        val partialCaption: String = "",
        /** Phase 4 钩子①：final 字幕段列表（新段在前，有界 50 段；SQLite 落库归 Phase 4） */
        val captionSegments: List<CaptionSegment> = emptyList(),
        /** Phase 4 钩子②：会话元数据（默认「未命名会谈」） */
        val sessionMetadata: SessionMetadata = SessionMetadata(),
        /** 路由四态与实际路由设备摘要 */
        val routeState: RouteState = RouteState.IDLE,
        val routedDevicesSummary: String = "",
        /** 警报区 */
        val micMutedAlert: Boolean = false,
        val routeDeviationAlert: Boolean = false,
        val serviceLostAlert: Boolean = false,
        /** 蓝牙输出在线状态：由 AudioManager.registerAudioDeviceCallback 驱动，
         *  与 AudioTrack 播放态彻底解耦（静音耳返/断流期间 track 已释放，仍能秒级感知断连）。 */
        val btOutputConnected: Boolean = false,
        /** 环回输出是否安全：只要输出落到扬声器/听筒，麦克风就会把自己的外放声再收回来，
         *  形成声学闭环 → 必然啸叫（用户接电话时被重啸叫的根因）。非耳机输出时环回必须禁止。 */
        val loopbackSafe: Boolean = false,
        /** 通话进行中（AudioManager.mode != MODE_NORMAL）：系统接管音频链路，环回暂停。 */
        val callActive: Boolean = false,
        val hasVoiceSignal: Boolean = false,
        val diagnosis: Diagnosis = Diagnosis.IDLE,
        /** Phase 5-A：结构化纪要视图状态（blocks + 灰度开关），单向原子发射的一部分 */
        val summary: SummaryUiState = SummaryUiState(),
        val logs: List<String> = emptyList()
    )

    // ==================== 状态流 ====================

    private val _state = MutableStateFlow(SelfCheckUiState())
    val state: MutableStateFlow<SelfCheckUiState> = _state

    // ==================== 高频指标暂存区（音频 IO 线程写，100ms ticker 发布） ====================
    // 音频 worker 严禁直接高频刷 StateFlow，统一由此暂存 + 100ms 节流发布

    private val liveRms = AtomicLong(0)
    private val liveBytes = AtomicLong(0)
    private val liveLatencyNanos = AtomicLong(0)
    private val skippedNotPlaying = AtomicLong(0)      // 原因 A：非播放态跳过（播放链路稳定性）
    private val skippedEmptyDevices = AtomicLong(0)    // 原因 B：播放态但设备列表为空（底层路由查询异常）
    private val hasVoice = AtomicBoolean(false)

    // 期望停止标志（区分"主动停止"与"运行中被系统回收"）
    @Volatile private var expectMicStop = false
    @Volatile private var expectPlayStop = false

    // PASS 条件持续起点（短时通过 → 长时间保活待验证的升级计时）
    @Volatile private var passSinceNanos = 0L
    private const val KEEPALIVE_OBSERVE_NANOS = 180_000_000_000L  // 3 分钟观察窗（纳秒，与 System.nanoTime 同单位）

    init {
        // 100ms 节流发布器：UI 仅消费节流后的状态流，不直接持有或阻塞音频线程
        CoroutineScope(SupervisorJob() + Dispatchers.Default).launch {
            while (isActive) {
                delay(100)
                publishMetrics()
            }
        }
    }

    // ==================== 高频指标写入（音频 worker 调用） ====================

    fun setRms(v: Int) = liveRms.set(v.toLong())
    fun addBytes(n: Int) = liveBytes.addAndGet(n.toLong() * 2L)  // 16-bit PCM：帧数 × 2
    fun setLoopbackLatency(nanos: Long) = liveLatencyNanos.set(nanos)
    fun markVoice() = hasVoice.set(true)
    fun incSkippedNotPlaying() = skippedNotPlaying.incrementAndGet()
    fun incSkippedEmptyDevices() = skippedEmptyDevices.incrementAndGet()
    fun setLoopback(on: Boolean) = _state.update { it.copy(loopbackEnabled = on) }

    // ==================== Phase 2 DSP 设置（UI 写 → DspParams 单向同步） ====================

    fun setEqPreset(p: DspChain.EqPreset) {
        DspChain.DspParams.eqPreset = p
        _state.update { it.copy(eqPresetLabel = p.label) }
    }
    fun setMasterGainDb(db: Float) {
        DspChain.DspParams.masterGainDb = db.toDouble()
        _state.update { it.copy(masterGainDb = db) }
    }
    fun setGateEnabled(on: Boolean) {
        DspChain.DspParams.gateEnabled = on
        _state.update { it.copy(gateEnabled = on) }
    }
    fun setGateThresholdDbfs(db: Float) {
        DspChain.DspParams.gateThresholdDbfs = db.toDouble()
        _state.update { it.copy(gateThresholdDbfs = db) }
    }
    fun setDuckingEnabled(on: Boolean) {
        DspChain.DspParams.duckingEnabled = on
        _state.update { it.copy(duckingEnabled = on) }
    }
    fun setDuckingDb(db: Float) {
        DspChain.DspParams.duckingDb = db.toDouble()
        _state.update { it.copy(duckingDb = db) }
    }
    fun setPauseLoopbackOnVoice(on: Boolean) {
        DspChain.DspParams.pauseLoopbackOnVoice = on
        _state.update { it.copy(pauseLoopbackOnVoice = on) }
    }
    fun setTargetDeviceType(type: Int?) = _state.update { it.copy(targetDeviceType = type) }
    fun setRoutedDeviceType(type: Int?) = _state.update { it.copy(routedDeviceType = type) }

    // ==================== Phase 3 字幕链路（统一发布层，Phase 4 在此挂 SQLite） ====================

    private var segmentIdCounter = 0L

    fun setAsrStatus(s: AsrStatus) = _state.update { it.copy(asrStatus = s) }
    fun setAsrEnabled(on: Boolean) = _state.update { it.copy(asrEnabled = on) }
    fun setPartialCaption(text: String) = _state.update { it.copy(partialCaption = text) }

    /** final 字幕出段（segmentId 自增 = Phase 4 改词回溯定位键；新段在前，有界 50 段） */
    fun addCaptionSegment(text: String, rawText: String = "", filtered: Boolean = false) {
        val seg = CaptionSegment(id = ++segmentIdCounter, text = text, rawText = rawText, atMs = System.currentTimeMillis(), filtered = filtered)
        _state.update { s -> s.copy(captionSegments = (listOf(seg) + s.captionSegments).take(50)) }
    }

    fun setAssistMode(m: AssistMode) = _state.update { it.copy(assistMode = m) }

    /** Phase 4 钩子②：元数据中途补录入口（补录后触发动态重汇总归 Phase 4） */
    fun updateSessionMetadata(meta: SessionMetadata) = _state.update { it.copy(sessionMetadata = meta) }

    /**
     * Phase 5-A：一次性原子替换整个 SummaryUiState（blocks 与 useBlockPipeline 同帧生效）。
     * 后台协程算出新 blocks 后调用；子组件只读 st.summary，严禁私自持有 mutableStateOf。
     */
    fun setSummary(summary: SummaryUiState) = _state.update { it.copy(summary = summary) }

    /** 仅切灰度开关，保留已算好的 blocks（开发者层双态对比用）。 */
    fun setUseBlockPipeline(on: Boolean) = _state.update { it.copy(summary = it.summary.copy(useBlockPipeline = on)) }

    // ==================== 状态与警报（事件级，即时推送） ====================

    fun setMicStatus(s: ServiceStatus) = _state.update { it.copy(micStatus = s) }
    fun setPlayStatus(s: ServiceStatus) = _state.update { it.copy(playStatus = s) }

    fun setTarget(id: Int?, name: String?) = _state.update {
        it.copy(targetDeviceId = id, targetDeviceName = name)
    }

    fun setRouteState(route: RouteState, devicesSummary: String = "") = _state.update {
        it.copy(routeState = route, routedDevicesSummary = devicesSummary)
    }

    fun raiseMicMutedAlert() {
        if (!_state.value.micMutedAlert) {
            addLog("[警报②] 麦克风输入连续 2000ms 有效读取但 PCM 全零：疑似被系统高优先级通话/语音助手静音或抢占，建议切换笔记本协同模式")
            _state.update { it.copy(micMutedAlert = true) }
        }
    }

    fun raiseRouteDeviationAlert() {
        if (!_state.value.routeDeviationAlert) {
            addLog("[警报③] 路由巡检：实际输出设备列表中已无任何蓝牙设备 → 路由已偏离（疑似切回内置扬声器/有线）")
            _state.update { it.copy(routeDeviationAlert = true) }
        }
    }

    /** 蓝牙输出在线状态（AudioDeviceCallback 驱动，与 AudioTrack 播放态解耦） */
    fun setBtOutputConnected(on: Boolean) {
        if (_state.value.btOutputConnected != on) {
            _state.update { it.copy(btOutputConnected = on) }
        }
    }

    /** 环回安全性（输出是否落到耳机）：设备回调驱动，与 AudioTrack 播放态解耦 */
    fun setLoopbackSafe(safe: Boolean) {
        if (_state.value.loopbackSafe != safe) {
            _state.update { it.copy(loopbackSafe = safe) }
        }
    }

    /** 通话态（AudioManager.mode != MODE_NORMAL）：系统接管音频，环回必须让路 */
    fun setCallActive(active: Boolean) {
        if (_state.value.callActive != active) {
            _state.update { it.copy(callActive = active) }
        }
    }

    /** 运行中服务被系统回收：聚合状态立即报警（区别于主动停止） */
    fun raiseServiceLostAlert(who: String) {
        addLog("[警报④] $who 运行中被系统回收停止 → 服务异常中断，建议切换笔记本协同模式")
        _state.update { it.copy(serviceLostAlert = true) }
    }

    fun addLog(msg: String) = _state.update { s ->
        s.copy(logs = (listOf(msg) + s.logs).take(60))
    }

    // ==================== 停止协议（区分主动停止 vs 系统回收） ====================

    /** UI 主动停止：两个服务的 onDestroy 都按"预期内"处理 */
    fun prepareStop() {
        expectMicStop = true
        expectPlayStop = true
    }

    /** 服务 onDestroy 消费标志：false 表示并非主动停止 → 属于被系统回收 */
    fun consumeExpectedMicStop(): Boolean {
        val v = expectMicStop; expectMicStop = false; return v
    }

    fun consumeExpectedPlayStop(): Boolean {
        val v = expectPlayStop; expectPlayStop = false; return v
    }

    // ==================== 会话复位 ====================

    fun resetForStart() {
        liveRms.set(0); liveBytes.set(0); liveLatencyNanos.set(0)
        skippedNotPlaying.set(0); skippedEmptyDevices.set(0); hasVoice.set(false)
        passSinceNanos = 0L
        expectMicStop = false; expectPlayStop = false
        DspChain.reset()   // DSP 滤波器/包络状态归零（滤波器历史不清会导致新会话起始爆音）
        CaptionEngine.resetSession()   // ASR 旁路 FIFO + 重采样历史清零
        segmentIdCounter = 0L
        _state.update {
            it.copy(
                micStatus = ServiceStatus.NOT_STARTED,
                playStatus = ServiceStatus.NOT_STARTED,
                routeState = RouteState.IDLE,
                routedDevicesSummary = "",
                micMutedAlert = false,
                routeDeviationAlert = false,
                serviceLostAlert = false,
                hasVoiceSignal = false,
                rms = 0,
                totalBytesWritten = 0,
                inProcessLoopbackLatencyMs = 0f,
                skippedNotPlayingCount = 0,
                skippedEmptyDevicesCount = 0,
                partialCaption = "",
                captionSegments = emptyList()
            )
        }
    }

    // ==================== 100ms 节流发布与诊断推导 ====================

    private fun publishMetrics() {
        _state.update { s ->
            s.copy(
                rms = liveRms.get().toInt(),
                totalBytesWritten = liveBytes.get(),
                inProcessLoopbackLatencyMs = liveLatencyNanos.get() / 1_000_000f,
                skippedNotPlayingCount = skippedNotPlaying.get(),
                skippedEmptyDevicesCount = skippedEmptyDevices.get(),
                hasVoiceSignal = hasVoice.get(),
                diagnosis = computeDiagnosis(s)
            )
        }
    }

    private fun computeDiagnosis(s: SelfCheckUiState): Diagnosis {
        val now = System.nanoTime()
        val passConditions = s.routeState == RouteState.ACTIVE_ROUTED &&
            s.hasVoiceSignal &&
            s.micStatus == ServiceStatus.RUNNING &&
            s.playStatus == ServiceStatus.RUNNING &&
            !s.micMutedAlert && !s.routeDeviationAlert && !s.serviceLostAlert
        if (!passConditions) passSinceNanos = 0L
        else if (passSinceNanos == 0L) passSinceNanos = now

        return when {
            // 服务启动失败：独立分类（后台限制），严禁混入路由四态
            s.micStatus == ServiceStatus.START_FAILED || s.playStatus == ServiceStatus.START_FAILED ->
                Diagnosis.START_FAILED
            // 运行中被系统回收：服务异常中断
            s.micStatus == ServiceStatus.CRASHED || s.playStatus == ServiceStatus.CRASHED ->
                Diagnosis.SERVICE_LOST
            // 路由已偏离 或 状态不确定：路由冲突/偏离类
            s.routeState == RouteState.ROUTING_DEVIATED || s.routeState == RouteState.ROUTING_UNCERTAIN ->
                Diagnosis.ROUTE_ALERT
            // 非路由类警报（麦克风被静音/抢占）
            s.micMutedAlert -> Diagnosis.ALERT_OBSERVED
            // 短时通过保持超过观察窗 → 升级为"长时间保活待验证"
            passConditions && now - passSinceNanos >= KEEPALIVE_OBSERVE_NANOS -> Diagnosis.KEEPALIVE_PENDING
            passConditions -> Diagnosis.PASS_SHORT_TERM
            else -> Diagnosis.RUNNING
        }
    }
}

/**
 * 进程内共享音频 worker 总线：
 * - callback 线程：承载 AudioTrack.addOnRoutingChangedListener 的 Handler —— 强制后台线程回调，
 *   严禁传入主线程 Handler(Looper.getMainLooper())；
 * - 阻塞式 AudioRecord.read / AudioTrack.write 各自运行在服务内部创建的专用后台 IO worker 线程上
 *   （等价于 HandlerThread / limitedParallelism(1) 的隔离语义），严禁在 Compose 主线程调用。
 */
object AudioWorkerBus {
    private val callbackThread = HandlerThread("hearassist-audio-callback").apply { start() }

    /** 绑定到后台音频 worker 线程的 Handler（仅供 RoutingChangedListener 使用） */
    val callbackHandler = Handler(callbackThread.looper)
}

/**
 * 环回帧总线（Phase 2 定稿：固定 2 帧 DROP_OLDEST 丢帧水坝，严禁无界队列）：
 * - 帧单位严格锁定 256 样本 @48kHz ≈ 5.3ms，2 帧队列上限 ≈ 10.6ms；
 * - 严禁以 minBufferSize 作为帧单位；
 * - 队列满时直接丢弃最旧帧（DROP_OLDEST），绝不阻塞采集线程——
 *   蓝牙段瞬时卡顿宁可丢帧，不积累延迟（积压会直接体现为延迟读数飙升）；
 * - 播放侧在每次 AudioTrack.play() 前强制清空本队列（见 AudioPlaybackService.startTrackSafely），
 *   确保暂停/恢复或路由重连恢复播放时无历史帧残留。
 *
 * 语义：inProcessLoopbackLatencyMs = 「采集完成 → 播放写入完成」的进程内纯软件延迟，
 * 不含蓝牙编码与耳机缓冲（蓝牙段延迟分行独立展示，严禁与进程内延迟合并成"总延迟"）。
 */
object LoopbackBus {
    class Frame(val data: ShortArray, val len: Int, val captureNanos: Long)

    /** 固定 2 帧容量：队列上限 ≈ 10.6ms（256 样本 ≈ 5.3ms × 2） */
    private val queue = LinkedBlockingQueue<Frame>(2)

    /** DROP_OLDEST：满队列丢弃最旧帧后入队，采集线程永不阻塞 */
    fun enqueue(frame: Frame) {
        if (!queue.offer(frame)) {
            queue.poll()
            queue.offer(frame)
        }
    }

    fun dequeue(timeoutMs: Long): Frame? = queue.poll(timeoutMs, TimeUnit.MILLISECONDS)

    fun clear() = queue.clear()
}
