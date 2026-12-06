package com.paoge.hearassist.selfcheck

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.media.AudioAttributes
import android.media.AudioDeviceCallback
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioTrack
import android.os.Build
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.coroutines.coroutineContext

/**
 * 前台服务二：蓝牙清听输出与路由巡检（foregroundServiceType="mediaPlayback"，通知 ID 1002）。
 *
 * 职责：
 * - AudioTrack（USAGE_MEDIA + CONTENT_TYPE_SPEECH）输出环回 PCM 或 440Hz 正弦提示音；
 *   AudioTrack.write() 为阻塞调用，运行于专用后台 IO worker 线程；
 * - setPreferredDevice 显式绑定蓝牙目标：返回 true 仅代表 PREFERRED_BOUND（偏好已绑定）；
 * - addOnRoutingChangedListener 强制传入绑定后台 worker 线程（HandlerThread）的 Handler，
 *   回调中不直接判定断开，而是立即触发一次「播放态门禁 + routedDevices 列表」核验；
 * - 每秒巡检（原因拆分）：非播放态 → 原因 A 计数；播放态但列表空 → 原因 B 计数；
 *   API 36 互斥列表判定 → ACTIVE_ROUTED / ROUTING_UNCERTAIN / ROUTING_DEVIATED；
 * - ACTION_AUDIO_BECOMING_NOISY 是「音频即将切换到扬声器」的预警，而非「已断开」的事后通知，
 *   且不覆盖多 A2DP 设备并发连接时的静默路由切换 —— 仅作为触发立即核验的信号。
 *
 * 严禁调用 audioManager.setMode(MODE_IN_COMMUNICATION) 或 setCommunicationDevice()。
 */
class AudioPlaybackService : Service() {

    companion object {
        private const val TAG = "HearAssist.Play"
        const val NOTIFICATION_ID = 1002
        private const val CHANNEL_ID = "hearassist_play_channel"

        const val SAMPLE_RATE = MicrophoneCaptureService.SAMPLE_RATE
        private const val FRAME_SIZE = MicrophoneCaptureService.FRAME_SIZE
        private const val ROUTE_POLL_MS = 1000L

        /**
         * 【防啸叫·快速安全巡检周期】200ms。
         * 事故教训（2026-12-04 13:42 外卖来电）：1 秒一次的巡检即使发现路由偏离也只报警不断流，
         * 而来电抢占 A2DP 到啸叫起振只需几百毫秒。安全判定必须比巡检快，且发现即断流。
         */
        private const val SAFETY_POLL_MS = 200L

        /** 熔断时长：路由/通话跳闸后强制静音窗口，给声学反馈路径留足衰减时间 */
        private const val TRIP_MUTE_MS = 800L

        @Volatile private var running = false

        /**
         * 【熔断截止时刻】从 writer 线程局部变量提升为类级字段：
         * 快速安全巡检（协程）与路由巡检都需要在同一时刻拉起熔断，
         * 若仍是 writer 私有，巡检发现危险也只能干看着。elapsedRealtime 基准。
         */
        @Volatile private var emergencyUntilMs = 0L

        /** UI 侧选定的目标蓝牙设备（运行中切换会在下一轮巡检时重新绑定） */
        @Volatile private var targetDeviceInfo: AudioDeviceInfo? = null
        @Volatile private var lastBoundDeviceId: Int? = null
        @Volatile private var apiTooLowLogged = false

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, AudioPlaybackService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, AudioPlaybackService::class.java))
        }

        fun setTargetDevice(info: AudioDeviceInfo?) {
            targetDeviceInfo = info
        }
    }

    @Volatile private var audioTrack: AudioTrack? = null   // writer 线程 / 巡检协程 / onDestroy 三处并发访问
    private var audioDeviceCallback: AudioDeviceCallback? = null
    private var modeChangedListener: AudioManager.OnModeChangedListener? = null
    private var writerThread: Thread? = null
    private var routingListener: AudioTrack.OnRoutingChangedListener? = null
    private var becomingNoisyRegistered = false
    private val patrolScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    /** 蓝牙断开预警接收器：不直接判定断开，仅触发音频 worker 立即执行一次核验 */
    private val becomingNoisyReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            if (intent?.action == AudioManager.ACTION_AUDIO_BECOMING_NOISY) {
                SelfCheckRepository.addLog("[警报①] 预警广播触发：音频即将切换到扬声器（此广播非「已断开」通知，且不覆盖多 A2DP 并发静默切换）→ 立即执行路由核验")
                AudioWorkerBus.callbackHandler.post { patrolOnce() }
            }
        }
    }

    override fun onCreate() {
        super.onCreate()
        ContextCompat.registerReceiver(
            this,
            becomingNoisyReceiver,
            IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY),
            ContextCompat.RECEIVER_NOT_EXPORTED
        )
        becomingNoisyRegistered = true
        registerDeviceCallback()
        registerModeListener()
        updateLoopbackSafety()
    }

    /**
     * 【防啸叫红线】环回输出只在「耳机」上安全。
     * 输出落到扬声器/听筒时，麦克风拾到的正是自己刚放出去的声音，形成声学闭环 →
     * 无论增益多大都会自激啸叫（用户接电话时被重啸叫的直接原因：通话把 A2DP 抢走，
     * 输出回落到手机扬声器，而环回仍在往扬声器灌麦克风信号）。
     * 判定与 track 播放态无关，任何时刻都可计算。
     */
    private fun updateLoopbackSafety() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val outs = try {
            am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).toList()
        } catch (_: Exception) {
            emptyList()
        }
        val safeDev = outs.firstOrNull { isSafeOutputType(it.type) }
        val safe = safeDev != null
        val wasSafe = SelfCheckRepository.state.value.loopbackSafe
        SelfCheckRepository.setLoopbackSafe(safe)
        if (wasSafe != safe) {
            if (safe) {
                val name = safeDev?.productName?.toString()?.ifBlank { "耳机" } ?: "耳机"
                SelfCheckRepository.addLog("[保护] 输出已切到耳机（$name）→ 环回恢复")
                Log.w("HearAssist.Route", "loopback safe -> $name")
            } else {
                SelfCheckRepository.addLog("[保护] 输出不是耳机（扬声器/听筒）→ 环回已自动静音，仅出字幕（防啸叫）")
                Log.w("HearAssist.Route", "loopback unsafe -> speaker/earpiece, loopback muted")
            }
        }
    }

    /**
     * 【防啸叫·通话让路】监听 AudioManager 模式：通话/录音等非 NORMAL 模式下系统接管音频链路，
     * 环回继续送声会与通话语音叠加甚至啸叫，必须暂停。
     */
    private fun registerModeListener() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
        val listener = AudioManager.OnModeChangedListener { mode ->
            val active = mode != AudioManager.MODE_NORMAL
            SelfCheckRepository.setCallActive(active)
            // 回调与 200ms 轮询双通道：这里落盘是为了事后判断「ROM 回调到底投递了没有」
            ProtectLog.recordQuiet("MODE_CALLBACK mode=$mode active=$active")
            if (active) {
                ProtectLog.record("[保护] 系统音频模式切换为 $mode（通话/录音接管）→ 环回暂停防啸叫")
                Log.w("HearAssist.Route", "audio mode=$mode, loopback paused")
            } else {
                ProtectLog.record("[保护] 系统音频模式恢复 NORMAL → 环回可继续")
                Log.w("HearAssist.Route", "audio mode=NORMAL, loopback resumed")
            }
        }
        try {
            am.addOnModeChangedListener(
                java.util.concurrent.Executor { r -> AudioWorkerBus.callbackHandler.post(r) },
                listener
            )
            modeChangedListener = listener
            // 注册瞬间对齐一次当前模式，避免"注册前已在通话中"漏判
            val m = am.mode
            SelfCheckRepository.setCallActive(m != AudioManager.MODE_NORMAL)
            ProtectLog.record("[保护] 音频模式监听已注册（当前 mode=$m，NORMAL=0）")
        } catch (e: Exception) {
            ProtectLog.record("[警告] 音频模式监听注册失败：${e.message}（已由 200ms 轮询独立兜底）")
        }
    }

    /** 环回安全的输出类型：蓝牙耳机/助听器、有线耳机/USB 耳机（声学上不会自我闭环） */
    private fun isSafeOutputType(type: Int): Boolean =
        isBluetoothType(type) ||
            type == AudioDeviceInfo.TYPE_HEARING_AID ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADPHONES ||
            type == AudioDeviceInfo.TYPE_WIRED_HEADSET ||
            type == AudioDeviceInfo.TYPE_USB_HEADSET

    /**
     * 【红蓝军联合令 · 架构解耦】蓝牙输出在线/断开监听与 AudioTrack 播放态彻底解耦。
     * 旧巡检依赖 audioTrack.routedDevices，静音耳返/无帧断流期间 track 已释放 → 巡检直接返回 →
     * 拔耳机/关蓝牙后顶栏微标与诊断面板会卡死在在线态（"修好一个点、弄瞎一条线"）。
     * 系统级 AudioDeviceCallback 不依赖任何 track 生命周期，断连毫秒级触发。
     */
    private fun registerDeviceCallback() {
        val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
        val cb = object : AudioDeviceCallback() {
            override fun onAudioDevicesAdded(addedDevices: Array<out AudioDeviceInfo>) {
                val btAdded = addedDevices.filter { isBluetoothType(it.type) }
                if (btAdded.isEmpty()) return
                val names = btAdded.joinToString("、") { it.productName?.toString() ?: "蓝牙设备" }
                SelfCheckRepository.addLog("[路由事件] 蓝牙输出接入：$names")
                Log.w("HearAssist.Route", "device added: $names")
                SelfCheckRepository.setBtOutputConnected(true)
                // 重连后旧 AudioDeviceInfo 句柄失效：清除绑定，由 write 循环重建时重新绑定
                lastBoundDeviceId = null
                targetDeviceInfo = addedDevices.firstOrNull { isBluetoothType(it.type) } ?: targetDeviceInfo
                updateLoopbackSafety()   // 输出变化即重算环回安全性（防啸叫闸门）
                patrolOnce()   // 立即核验一轮，不等轮询
            }

            override fun onAudioDevicesRemoved(removedDevices: Array<out AudioDeviceInfo>) {
                val btRemoved = removedDevices.filter { isBluetoothType(it.type) }
                if (btRemoved.isEmpty()) return
                val names = btRemoved.joinToString("、") { it.productName?.toString() ?: "蓝牙设备" }
                // 无论 AudioTrack 处于 PLAYING / PAUSED / 已释放，都必须立即报警并刷新顶栏
                SelfCheckRepository.addLog("[警报③] 蓝牙输出断开：$names → 立即触发路由偏离报警")
                Log.w("HearAssist.Route", "device removed: $names")
                SelfCheckRepository.setBtOutputConnected(false)
                SelfCheckRepository.setRouteState(
                    SelfCheckRepository.RouteState.ROUTING_DEVIATED,
                    "蓝牙已断开：$names"
                )
                SelfCheckRepository.raiseRouteDeviationAlert()
                lastBoundDeviceId = null
                targetDeviceInfo = null   // 断连后旧句柄必须清，否则重连前巡检会拿死句柄比对
                updateLoopbackSafety()    // 蓝牙掉线 → 输出大概率回落扬声器 → 立即掐环回防啸叫
            }
        }
        audioDeviceCallback = cb
        try {
            am.registerAudioDeviceCallback(cb, AudioWorkerBus.callbackHandler)
            // 注册瞬间立即拉取初始快照，避免"注册前已断开"漏报
            val btNow = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS).filter {
                isBluetoothType(it.type)
            }
            SelfCheckRepository.setBtOutputConnected(btNow.isNotEmpty())
            SelfCheckRepository.addLog(
                "[路由事件] 设备回调已注册，当前蓝牙输出 ${if (btNow.isEmpty()) "无" else btNow.size.toString() + " 个"}"
            )
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[警告] AudioDeviceCallback 注册失败：${e.message}")
        }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        running = true

        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            )
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[START-FAIL] AudioPlaybackService.startForeground 异常：${e.javaClass.simpleName} ${e.message}")
            SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            running = false
            stopSelf()
            return START_NOT_STICKY
        }
        SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.RUNNING)
        SelfCheckRepository.addLog("[服务] AudioPlaybackService 进入前台 RUNNING（通知 1002）")

        // 【防啸叫】仅在输出安全（耳机）时才预建 AudioTrack：
        // 外放/通话中预建等于给扬声器开一条音频流，是被啸叫的物理入口，一律延后到闸门放行。
        val stNow = SelfCheckRepository.state.value
        if (stNow.loopbackSafe && !stNow.callActive &&
            stNow.assistMode != SelfCheckRepository.AssistMode.CAPTION_ONLY
        ) {
            setupTrack()
        } else {
            SelfCheckRepository.addLog("[保护] 当前输出不适合环回（非耳机/通话中）→ 不创建音频流，仅出字幕")
        }
        startWriterLoop()
        patrolScope.launch { safetyLoop() }
        patrolScope.launch { patrolLoop() }
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    // ==================== AudioTrack 初始化与路由监听 ====================

    private fun setupTrack() {
        releaseTrack()   // 幂等：重建前先释放旧实例，杜绝 AudioTrack 句柄泄漏
        val outMinBuf = AudioTrack.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        // Phase 2 低延迟：缓冲区压至 minBufferSize 的 1.5–2 倍以内，且至少容纳 2 帧（256 样本×2字节×2）
        val trackBufBytes = maxOf((outMinBuf * 3 / 2), FRAME_SIZE * 2 * 2)
        val track = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build()
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setSampleRate(SAMPLE_RATE)
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build()
            )
            // Phase 2：低延迟性能模式（API 26+，minSdk 29 满足）
            .setPerformanceMode(AudioTrack.PERFORMANCE_MODE_LOW_LATENCY)
            .setTransferMode(AudioTrack.MODE_STREAM)
            .setBufferSizeInBytes(trackBufBytes)
            .build()

        // 如实汇报实际缓冲区毫秒数（验收要求：装机后汇报 AudioRecord/AudioTrack 缓冲区毫秒数）
        val trackBufMs = trackBufBytes * 1000f / (SAMPLE_RATE * 2)
        SelfCheckRepository.addLog(
            "[缓冲] AudioTrack 缓冲 %.0f 字节 ≈ %.1f ms（minBufferSize=%d，压缩至 %.1f 倍）"
                .format(trackBufBytes.toFloat(), trackBufMs, outMinBuf, trackBufBytes.toFloat() / outMinBuf)
        )

        // 显式绑定偏好路由：返回 true 仅更新为 PREFERRED_BOUND（偏好已绑定，未验证实际生效）
        val target = targetDeviceInfo
        if (target != null) {
            val ok = track.setPreferredDevice(target)
            if (ok) {
                lastBoundDeviceId = target.id
                SelfCheckRepository.setRouteState(
                    SelfCheckRepository.RouteState.PREFERRED_BOUND,
                    "偏好：${target.productName} (id=${target.id})"
                )
                SelfCheckRepository.addLog("[路由] setPreferredDevice 成功 → PREFERRED_BOUND（偏好已绑定，待巡检验证实际生效）")
            } else {
                lastBoundDeviceId = null
                SelfCheckRepository.addLog("[警告] setPreferredDevice 返回 false，系统忽略偏好路由，完全依赖巡检监控")
            }
        } else {
            lastBoundDeviceId = null
            SelfCheckRepository.addLog("[路由] 未指定目标设备，走系统默认路由")
        }

        // 监听器强制绑定后台音频 worker 线程 Handler，严禁主线程 Handler(Looper.getMainLooper())
        routingListener = object : AudioTrack.OnRoutingChangedListener {
            override fun onRoutingChanged(implTrack: AudioTrack) {
                // 运行于 AudioWorkerBus.callbackHandler 对应的后台线程；
                // 不在回调中直接判定断开，立即执行一轮「门禁 + 列表」核验
                SelfCheckRepository.addLog("[路由事件] RoutingChanged 回调触发 → 立即核验")
                patrolOnce()
            }
        }
        track.addOnRoutingChangedListener(routingListener, AudioWorkerBus.callbackHandler)
        audioTrack = track
    }

    // ==================== 播放写循环（专用后台 IO worker 线程） ====================

    /**
     * Phase 2 定稿红线：**每次 AudioTrack.play() 调用前强制清空应用层队列**
     * （不仅限于服务首次启动时清空一次），确保暂停/恢复或路由重连恢复播放时无历史帧残留。
     */
    private fun startTrackSafely(track: AudioTrack) {
        LoopbackBus.clear()   // 红线：play 前清空 2 帧丢帧水坝，杜绝旧帧残留
        track.play()
    }

    /**
     * 物理释放 AudioTrack：静音耳返时必须做。
     * pause()+flush() 不足以让 A2DP 流 suspend（各 OEM/蓝牙栈行为不一），
     * 只有 stop()+release() 释放音频资源，AudioFlinger 才会关闭 output stream，
     * 蓝牙链路进入 suspend，耳机功放（DAC）才真正休眠，底噪消失。
     * 幂等：audioTrack 为 null 时直接返回。
     */
    private fun releaseTrack() {
        val t: AudioTrack
        synchronized(this) {
            t = audioTrack ?: return
            audioTrack = null
        }
        routingListener?.let { l ->
            try { t.removeOnRoutingChangedListener(l) } catch (_: Exception) {}
        }
        try { t.pause() } catch (_: IllegalStateException) {}
        try { t.flush() } catch (_: IllegalStateException) {}
        try { t.stop() } catch (_: IllegalStateException) {}
        try { t.release() } catch (_: Exception) {}
        SelfCheckRepository.addLog("[静音耳返] AudioTrack 已 stop+release（A2DP 流断开，蓝牙功放休眠）")
    }

    /**
     * 安全写入：write 可能因 track 被并发 release 抛 IllegalStateException。
     * 非主线程未捕获异常 = 进程被杀（P1-1），必须在此吞掉并按需重建。
     */
    private inline fun safeWrite(
        track: AudioTrack,
        buf: ShortArray,
        len: Int,
        onFailure: () -> Unit
    ) {
        try {
            track.write(buf, 0, len, AudioTrack.WRITE_BLOCKING)
        } catch (e: IllegalStateException) {
            SelfCheckRepository.addLog("[警告] write 失败（track 状态异常）：${e.message} → 触发重建")
            onFailure()
        }
    }

    private fun startWriterLoop() {
        writerThread = Thread({
            val outBuf = ShortArray(FRAME_SIZE)
            var track = audioTrack
            if (track != null) startTrackSafely(track)   // 首次播放同样先清队列
            // 无帧断流：连续 >300ms 取不到环回帧 = 采集未入队/链路异常。
            // 此时继续写静音帧会让 A2DP 流永久常开 → 耳机功放持续通电 → 底噪常驻（本次事故的结构根因）。
            var lastFrameAtNanos = 0L
            val idleTimeoutNanos = 300_000_000L
            // 【啸叫熔断】物理防线之外的第二道网：输出持续贴满量程 ≥1.5 秒 → 判定自激，强制静音。
            var clipRunFrames = 0
            var howlCount = 0
            // 熔断窗口由类级字段 emergencyUntilMs 统一管理（快速巡检也会拉起）

            while (running) {
                // 【静音耳返 = 物理释放】CAPTION_ONLY 时 stop+release，切回 ENHANCE 时重建。
                // 【防啸叫闸门】以下三种情况一律不许出声（release 掉 track，物理断流）：
                //   ① 静音耳返；② 输出不是耳机（扬声器/听筒 → 必然声学自激啸叫）；
                //   ③ 通话/录音接管音频（AudioManager 非 NORMAL 模式）。
                val st = SelfCheckRepository.state.value
                // 熔断窗口期内不出声（给声学反馈路径足够时间衰减，避免"放开又起振"的死循环）
                if (SystemClock.elapsedRealtime() < emergencyUntilMs) {
                    releaseTrack()
                    track = null
                    lastFrameAtNanos = 0L
                    Thread.sleep(100)
                    continue
                }
                if (st.assistMode == SelfCheckRepository.AssistMode.CAPTION_ONLY ||
                    !st.loopbackSafe || st.callActive
                ) {
                    releaseTrack()
                    track = null
                    lastFrameAtNanos = 0L
                    Thread.sleep(100)
                    continue
                }
                // 无 track：先取帧，取到才重建（避免无帧时反复建删空转）
                if (track == null) {
                    val pending = LoopbackBus.dequeue(20)
                    if (pending == null) { Thread.sleep(20); continue }
                    setupTrack()
                    val rebuilt = audioTrack
                    if (rebuilt == null) { Thread.sleep(100); continue }
                    track = rebuilt
                    startTrackSafely(track)
                    lastFrameAtNanos = SystemClock.elapsedRealtimeNanos()
                    SelfCheckRepository.addLog("[清听] AudioTrack 已重建并恢复播放")
                    System.arraycopy(pending.data, 0, outBuf, 0, pending.len)
                    safeWrite(track, outBuf, pending.len) {
                        releaseTrack(); track = null
                    }
                    SelfCheckRepository.setLoopbackLatency(
                        SystemClock.elapsedRealtimeNanos() - pending.captureNanos
                    )
                    continue
                }
                if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
                    LoopbackBus.clear()   // 红线：play 前清队列，杜绝旧帧残留
                    try { track.play() } catch (_: IllegalStateException) {}
                }
                // 环回：从 2 帧丢帧水坝出队带时间戳的帧，write 消费时测量进程内延迟。
                // 队列空 → 写静音帧防 underrun 计数虚高（仅 ENHANCE 模式会走到这里）。
                // 【Phase 1 遗留已清除】原 else 分支的 440Hz 正弦波为自检调试音，永久移除。
                val frame = LoopbackBus.dequeue(20)
                if (frame != null) {
                    lastFrameAtNanos = SystemClock.elapsedRealtimeNanos()
                    System.arraycopy(frame.data, 0, outBuf, 0, frame.len)
                    // 熔断判定：连续多帧贴满量程 = 典型自激啸叫（正常说话经软限幅不会持续满量程）
                    var peak = 0
                    for (i in 0 until frame.len) {
                        val v = outBuf[i].toInt()
                        val a = if (v < 0) -v else v
                        if (a > peak) peak = a
                    }
                    clipRunFrames = if (peak >= 31000) clipRunFrames + 1 else 0
                    if (clipRunFrames >= 75) {   // 75 帧 × 20ms ≈ 1.5 秒
                        howlCount++
                        val muteMs = if (howlCount >= 3) 30_000L else 8_000L
                        emergencyUntilMs = SystemClock.elapsedRealtime() + muteMs
                        clipRunFrames = 0
                        LoopbackBus.clear()
                        releaseTrack()
                        track = null
                        SelfCheckRepository.addLog(
                            "[保护] 检测到啸叫（输出连续满量程 1.5s，第 $howlCount 次）→ 强制静音 ${muteMs / 1000}s"
                        )
                        Log.w("HearAssist.Route", "HOWL detected -> mute ${muteMs}ms (count=$howlCount)")
                        continue
                    }
                    safeWrite(track, outBuf, frame.len) {
                        releaseTrack(); track = null
                    }
                    SelfCheckRepository.setLoopbackLatency(
                        SystemClock.elapsedRealtimeNanos() - frame.captureNanos
                    )
                } else {
                    // 短抖动（<300ms）写静音防 underrun；超过 300ms 无帧 → 判定采集断流，
                    // 释放 AudioTrack 让 A2DP 进 suspend，杜绝「永久静音流」把耳机功放养着。
                    val now = SystemClock.elapsedRealtimeNanos()
                    if (lastFrameAtNanos != 0L && now - lastFrameAtNanos > idleTimeoutNanos) {
                        SelfCheckRepository.addLog("[断流] 300ms 无环回帧 → 释放 AudioTrack（防 A2DP 常开底噪）")
                        releaseTrack()
                        track = null
                        lastFrameAtNanos = 0L
                        continue
                    }
                    java.util.Arrays.fill(outBuf, 0, FRAME_SIZE, 0.toShort())
                    safeWrite(track, outBuf, FRAME_SIZE) {
                        releaseTrack(); track = null
                    }
                }
            }
            releaseTrack()
        }, "hearassist-playback-writer").apply { start() }
    }

    // ==================== 路由巡检引擎（原因拆分 + 互斥列表判定） ====================

    /**
     * 【防啸叫·快速安全巡检 200ms】独立于路由巡检，只做一件事：发现危险立刻物理断流。
     *
     * 为什么不复用 OnModeChangedListener：
     * ColorOS 存在系统级回调不投递/延迟投递的可能，而"通话接管音频"是毫秒级事件。
     * 一旦回调哑火，环回就会带着麦克风信号往听筒/扬声器灌 → 必然啸叫。
     * 因此采用「回调负责毫秒级响应 + 轮询负责兜底不哑火」双通道，读的是全局 AudioManager.mode，
     * 与任何厂商回调实现无关，VoLTE 来电（MODE_IN_CALL=2）/ 通话中（=3）一律命中。
     */
    private suspend fun safetyLoop() {
        var beat = 0
        while (running && coroutineContext.isActive) {
            try {
                safetyOnce()
                if (beat++ == 0) {
                    // 心跳只记一次：证明 200ms 兜底通道确实在跑（下次事故可据此排除"通道没活着"）
                    val m = try {
                        (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode
                    } catch (_: Exception) { -1 }
                    ProtectLog.recordQuiet("安全巡检就绪：周期 ${SAFETY_POLL_MS}ms，当前 mode=$m")
                }
            } catch (_: Exception) {
                // 巡检自身异常绝不允许杀掉保护链
            }
            delay(SAFETY_POLL_MS)
        }
    }

    private fun safetyOnce() {
        if (!running) return
        val am = try {
            getSystemService(Context.AUDIO_SERVICE) as AudioManager
        } catch (_: Exception) {
            return
        }

        // —— 闸门 ①：系统音频模式非 NORMAL（通话 / 录音 / 语音助手接管） ——
        val mode = try { am.mode } catch (_: Exception) { AudioManager.MODE_NORMAL }
        val inCall = mode != AudioManager.MODE_NORMAL
        if (inCall != SelfCheckRepository.state.value.callActive) {
            SelfCheckRepository.setCallActive(inCall)
            ProtectLog.record(
                if (inCall) "通话/录音接管音频 mode=$mode → 环回立即断流（字幕继续收录）"
                else "系统音频模式恢复 NORMAL → 环回可继续"
            )
        }
        if (inCall) {
            emergencyUntilMs = maxOf(emergencyUntilMs, SystemClock.elapsedRealtime() + TRIP_MUTE_MS)
            if (audioTrack != null) {
                releaseTrack()
                ProtectLog.recordQuiet("TRIP 通话模式强制断流")
            }
            return
        }

        // —— 闸门 ②：track 在播但实际路由已不是耳机（A2DP 被抢占后回落听筒/扬声器） ——
        val t = audioTrack ?: return
        if (Build.VERSION.SDK_INT < 36) return
        val routed = try { t.routedDevices } catch (_: Exception) { emptyList() }
        if (routed.isEmpty()) return
        if (routed.none { isSafeOutputType(it.type) }) {
            val names = routed.joinToString("、") { it.productName?.toString() ?: "设备${it.type}" }
            emergencyUntilMs = SystemClock.elapsedRealtime() + TRIP_MUTE_MS
            releaseTrack()
            ProtectLog.record("实际路由偏离到「$names」（非耳机）→ 熔断 ${TRIP_MUTE_MS}ms 防啸叫")
        }
    }

    private suspend fun patrolLoop() {
        while (running && coroutineContext.isActive) {
            delay(ROUTE_POLL_MS)
            patrolOnce()
        }
    }

    /**
     * 单轮巡检（同步，可在 callback 线程或 Default 协程执行）：
     * 1. 前置门禁：playState != PLAYING → 跳过并递增原因 A（非播放态，反映播放链路稳定性）；
     * 2. API 36 列表接口：PLAYING 但 routedDevices 为空 → 递增原因 B（底层路由查询异常）；
     * 3. 互斥判定：目标 ID 在列表 → ACTIVE_ROUTED；不在但有其他蓝牙设备 → ROUTING_UNCERTAIN；
     *    无任何蓝牙设备 → ROUTING_DEVIATED（触发报警）。
     */
    private fun patrolOnce() {
        if (!running) return  // 销毁守卫：服务已停止立即返回，杜绝残留任务访问已释放资源
        val track = audioTrack
        // 【红蓝军回归令】静音耳返 / 无帧断流期间 track 已释放，绝不允许整条路由巡检就此瞎掉。
        // 用 AudioManager 设备快照兜底（秒级），与 AudioDeviceCallback（毫秒级）双保险。
        if (track == null) {
            try {
                val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
                val btAlive = am.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                    .any { isBluetoothType(it.type) }
                Log.w("HearAssist.Route", "patrol(no-track) btAlive=$btAlive")
                SelfCheckRepository.setBtOutputConnected(btAlive)
                updateLoopbackSafety()   // 巡检兜底：无回调场景（通话抢路由）也要重算防啸叫闸门
                if (btAlive) {
                    SelfCheckRepository.setRouteState(
                        SelfCheckRepository.RouteState.ROUTING_UNCERTAIN,
                        "静音耳返中：蓝牙在线（track 已释放，无音频流）"
                    )
                } else {
                    SelfCheckRepository.setRouteState(
                        SelfCheckRepository.RouteState.ROUTING_DEVIATED,
                        "静音耳返中：蓝牙输出已断开"
                    )
                    SelfCheckRepository.raiseRouteDeviationAlert()
                }
            } catch (_: Exception) {}
            return
        }

        // 运行中 UI 切换了目标设备 → 先重新绑定偏好
        val target = targetDeviceInfo
        if (target != null && target.id != lastBoundDeviceId) {
            val ok = track.setPreferredDevice(target)
            if (ok) {
                lastBoundDeviceId = target.id
                SelfCheckRepository.setRouteState(
                    SelfCheckRepository.RouteState.PREFERRED_BOUND,
                    "偏好：${target.productName} (id=${target.id})"
                )
                SelfCheckRepository.addLog("[路由] 运行中重新绑定：${target.productName} (id=${target.id})")
            } else {
                SelfCheckRepository.addLog("[警告] 运行中重新绑定 setPreferredDevice 失败")
            }
            return
        }

        // —— 前置门禁 1：播放态校验（防假阴性 + 原因拆分，严禁静默丢弃）——
        if (track.playState != AudioTrack.PLAYSTATE_PLAYING) {
            SelfCheckRepository.incSkippedNotPlaying()   // 原因 A：非播放态（暂停或瞬时 underrun 窗口）
            return
        }

        // —— API 36 列表接口：getRoutedDevices()（List<AudioDeviceInfo>），严禁单数 getRoutedDevice()——
        if (Build.VERSION.SDK_INT < 36) {
            if (!apiTooLowLogged) {
                apiTooLowLogged = true
                SelfCheckRepository.addLog("[警告] 当前系统低于 Android 16，路由列表接口不可用，巡检降级（请在一加 15 / API 36 设备上验证）")
            }
            return
        }
        val devices: List<AudioDeviceInfo> = try {
            track.routedDevices
        } catch (e: Exception) {
            SelfCheckRepository.incSkippedEmptyDevices()  // 查询异常按原因 B 归类
            return
        }

        // —— 前置门禁 2：播放态但设备列表为空 → 原因 B（严禁静默丢弃）——
        if (devices.isEmpty()) {
            SelfCheckRepository.incSkippedEmptyDevices()
            return
        }

        // —— 互斥列表判定 ——
        val summary = devices.joinToString(" / ") { "${it.productName}(id=${it.id})" }
        val targetId = lastBoundDeviceId
        when {
            targetId != null && devices.any { it.id == targetId } -> {
                SelfCheckRepository.setRouteState(SelfCheckRepository.RouteState.ACTIVE_ROUTED, summary)
                // 如实发布实际路由设备原始 type（编码/延迟分行展示据此推导，严禁伪造 A2DP/LC3）
                SelfCheckRepository.setRoutedDeviceType(devices.firstOrNull()?.type)
            }
            devices.any { isBluetoothType(it.type) } ->
                SelfCheckRepository.setRouteState(SelfCheckRepository.RouteState.ROUTING_UNCERTAIN, summary)
            else -> {
                SelfCheckRepository.setRouteState(SelfCheckRepository.RouteState.ROUTING_DEVIATED, summary)
                SelfCheckRepository.raiseRouteDeviationAlert()
                // 【只报警不断流 = 没保护】2026-12-04 来电啸叫事故的直接教训：
                // 巡检已判定路由偏离，却仍让 track 继续往听筒灌声音，用户只能靠"着急挂电话"自救。
                emergencyUntilMs = SystemClock.elapsedRealtime() + TRIP_MUTE_MS
                releaseTrack()
                ProtectLog.record("路由巡检判定偏离（$summary）→ 已物理断流，熔断 ${TRIP_MUTE_MS}ms")
            }
        }
    }

    /** 任意 TYPE_BLUETOOTH_*（经典 A2DP/SCO 与 BLE Headset 均算蓝牙设备） */
    private fun isBluetoothType(type: Int): Boolean =
        type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP ||
            type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
            type == AudioDeviceInfo.TYPE_BLE_HEADSET

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "清听·输出", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_lock_silent_mode_off)
            .setContentTitle("清听 · 输出运行中")
            .setContentText("蓝牙清听路由绑定与巡检进行中")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        // 清空后台回调队列残留任务，防止销毁后旧任务触发 patrolOnce 产生竞态异常
        AudioWorkerBus.callbackHandler.removeCallbacksAndMessages(null)
        patrolScope.cancel()
        writerThread?.join(800)
        releaseTrack()   // 统一释放路径（含 removeListener / stop / release）
        audioDeviceCallback?.let { cb ->
            try {
                (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                    .unregisterAudioDeviceCallback(cb)
            } catch (_: Exception) {}
        }
        audioDeviceCallback = null
        modeChangedListener?.let { l ->
            // removeOnModeChangedListener 为 API 31+，minSdk 29 必须显式守卫
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    (getSystemService(Context.AUDIO_SERVICE) as AudioManager)
                        .removeOnModeChangedListener(l)
                } catch (_: Exception) {}
            }
        }
        modeChangedListener = null
        lastBoundDeviceId = null
        if (becomingNoisyRegistered) {
            try { unregisterReceiver(becomingNoisyReceiver) } catch (_: Exception) {}
            becomingNoisyRegistered = false
        }
        if (!SelfCheckRepository.consumeExpectedPlayStop()) {
            SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.CRASHED)
            SelfCheckRepository.raiseServiceLostAlert("AudioPlaybackService")
        } else {
            SelfCheckRepository.setPlayStatus(SelfCheckRepository.ServiceStatus.NOT_STARTED)
        }
        Log.i(TAG, "onDestroy")
        super.onDestroy()
    }
}
