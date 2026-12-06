package com.paoge.hearassist.selfcheck

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.SystemClock
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

/**
 * 前台服务一：麦克风采集（foregroundServiceType="microphone"，通知 ID 1001）。
 *
 * 职责：
 * - VOICE_RECOGNITION 源持续采集（Phase 2：48kHz / 16-bit PCM / 单声道，帧 256 样本≈5.3ms），
 *   严禁 VOICE_RECOGNITION 改为 VOICE_COMMUNICATION；
 * - 累计绝对字节索引 totalBytesWritten（实际读取帧数 × 2）；
 * - 实时 RMS 计算与采集静音检测（连续 2 秒有效读取但 PCM 全零 → 警报②）；
 * - 环回模式开启时：DspChain 单回调级联处理本帧 → 为每帧 PCM 附带采集完成时间戳，
 *   经 LoopbackBus（固定 2 帧 DROP_OLDEST 丢帧水坝）送播放侧测延迟。
 *
 * 线程约束：AudioRecord.read() 为阻塞调用，运行于本服务内部创建的
 * 专用后台音频 IO worker 线程，严禁在 Compose 主线程调用。
 * 高频指标（RMS / 字节计数）只写入 SelfCheckRepository 暂存区，由其 100ms 节流发布。
 */
class MicrophoneCaptureService : Service() {

    companion object {
        private const val TAG = "HearAssist.Mic"
        const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "hearassist_mic_channel"

        // Phase 2 锁定：48kHz / 16-bit PCM / 单声道（Listen 通道），严禁 VOICE_COMMUNICATION；
        // 256 样本 @48kHz ≈ 5.33ms 单帧，DSP 单回调级联处理（见 DspChain）
        const val SAMPLE_RATE = 48000
        const val FRAME_SIZE = 256   // 严格锁定：256 样本 ≈ 5.3ms，严禁以 minBufferSize 作为帧单位

        /** 单帧时长（ms，浮点精确值），供静音检测/平滑常数换算 */
        const val FRAME_MS_FLOAT = FRAME_SIZE * 1000f / SAMPLE_RATE

        /** 环回输出安全增益（播放侧 0.25 防啸叫；采集侧负责时间戳与入队） */
        private const val SILENT_ALERT_MS = 2000

        @Volatile private var running = false

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context, Intent(context, MicrophoneCaptureService::class.java)
            )
        }

        fun stop(context: Context) {
            context.stopService(Intent(context, MicrophoneCaptureService::class.java))
        }
    }

    private var record: AudioRecord? = null
    private var ioThread: Thread? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (running) return START_NOT_STICKY
        running = true

        // ============ startForeground：失败必须独立归类 SERVICE_START_FAILED ============
        try {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            )
        } catch (e: Exception) {
            // ForegroundServiceStartNotAllowedException 等：服务启动失败（后台限制），非路由问题
            SelfCheckRepository.addLog("[START-FAIL] MicrophoneCaptureService.startForeground 异常：${e.javaClass.simpleName} ${e.message}")
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            running = false
            stopSelf()
            return START_NOT_STICKY
        }
        SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.RUNNING)
        SelfCheckRepository.addLog("[服务] MicrophoneCaptureService 进入前台 RUNNING（通知 1001）")

        startCapture()
        return START_NOT_STICKY
    }

    override fun onBind(intent: Intent?): android.os.IBinder? = null

    private fun startCapture() {
        ioThread = Thread({ runCapture() }, "hearassist-capture-io").apply { start() }
    }

    private fun runCapture() {
        // ============ RECORD_AUDIO 运行时权限门禁（严禁用 @SuppressLint 绕过）============
        // 权限被用户拒绝或运行时撤销时，AudioRecord 构造会抛 SecurityException；
        // 显式前置检查并安全退出，避免把权限问题误报为路由/采集故障。
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO)
            != PackageManager.PERMISSION_GRANTED
        ) {
            ProtectLog.record("采集启动失败：缺少 RECORD_AUDIO 权限")
            SelfCheckRepository.addLog("[START-FAIL] 缺少 RECORD_AUDIO 运行时权限，无法创建 AudioRecord")
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            running = false
            stopSelf()
            return
        }

        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
        )
        // Phase 2 低延迟：缓冲区压至 minBufferSize 的 1.5–2 倍以内，且至少容纳 2 帧。
        // 注：javap 实证 AudioRecord 无 PERFORMANCE_MODE 低延迟 API（AudioTrack 专属），
        // 采集侧低延迟靠小缓冲 + 固定 256 样本帧 + 2 帧丢帧水坝实现。
        val recBufSize = maxOf(
            (minBuf * 3 / 2),
            FRAME_SIZE * 2 * 2
        )

        val rec: AudioRecord = try {
            AudioRecord.Builder()
                .setAudioSource(MediaRecorder.AudioSource.VOICE_RECOGNITION)
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setSampleRate(SAMPLE_RATE)
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setChannelMask(AudioFormat.CHANNEL_IN_MONO)
                        .build()
                )
                .setBufferSizeInBytes(recBufSize)
                .build()
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[FAIL] AudioRecord 创建异常：${e.message}")
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            running = false
            stopSelf()
            return
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            SelfCheckRepository.addLog("[FAIL] 麦克风初始化异常：state != STATE_INITIALIZED（请检查 RECORD_AUDIO 权限或被高优先级应用占用）")
            rec.release()
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.START_FAILED)
            running = false
            stopSelf()
            return
        }
        if (rec.channelCount != 1) {
            SelfCheckRepository.addLog("[警告] 实际通道数=${rec.channelCount}（期望单声道），继续自检但数据可能异常")
        }

        // 【SCO 阻断】显式绑定内置麦克风：蓝牙耳机连接时系统可能把采集切到耳机麦克风（HFP/SCO），
        // SCO 链路常开会让耳机持续底噪（用户报「电流声」的另一来源，与 440Hz 遗留物叠加）。
        try {
            val am = getSystemService(Context.AUDIO_SERVICE) as AudioManager
            val builtin = am.getDevices(AudioManager.GET_DEVICES_INPUTS)
                .firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            if (builtin != null) {
                val ok = rec.setPreferredDevice(builtin)
                SelfCheckRepository.addLog(
                    "[采集] 输入绑定内置麦 → " + if (ok) "成功（阻断 SCO 上行底噪）" else "系统忽略偏好，巡检监控"
                )
            } else {
                SelfCheckRepository.addLog("[警告] 未找到内置麦克风设备，走系统默认输入")
            }
        } catch (e: Exception) {
            SelfCheckRepository.addLog("[警告] 输入设备绑定异常：${e.message}")
        }

        val buf = ShortArray(FRAME_SIZE)
        rec.startRecording()
        record = rec
        SelfCheckRepository.addLog("[采集] AudioRecord 就绪：VOICE_RECOGNITION / 48kHz / 16-bit / 单声道 / 帧 256 样本≈5.3ms / 缓冲 1.5x minBuf")
        ProtectLog.record("采集会话开始（字幕开始收录）")

        var silentMs = 0f
        var micAlertRaised = false

        // 【防啸叫·采集侧独立通话判定】不依赖 AudioPlaybackService 是否存活。
        // 2026-12-04 13:42 外卖来电事故暴露的结构性漏洞：callActive 只有耳返服务会写，
        // 一旦耳返服务缺席/被回收，采集侧就完全看不见通话，照样把麦克风信号灌进扬声器。
        // 采集侧是啸叫闭环的物理入口，必须自己看一眼系统音频模式（约每 0.5 秒一次，开销可忽略）。
        var modeTick = 0
        var callLocal = false

        while (running) {
            if (++modeTick >= 90) {   // 90 帧 × 5.3ms ≈ 0.48s
                modeTick = 0
                callLocal = try {
                    (getSystemService(Context.AUDIO_SERVICE) as AudioManager).mode != AudioManager.MODE_NORMAL
                } catch (_: Exception) {
                    false
                }
                if (callLocal != SelfCheckRepository.state.value.callActive) {
                    SelfCheckRepository.setCallActive(callLocal)
                    ProtectLog.record(
                        if (callLocal) "采集侧独立判定：通话/录音接管音频 → 环回断流（字幕继续）"
                        else "采集侧独立判定：音频模式恢复 NORMAL → 环回可继续"
                    )
                }
            }

            val n = rec.read(buf, 0, FRAME_SIZE)   // 阻塞调用，运行于专用 IO worker 线程
            if (n < 0) {
                SelfCheckRepository.addLog("[FAIL] AudioRecord.read 错误码 $n（采集流异常，常见于被系统高优先级应用抢占）")
                break
            }

            // 绝对字节索引：只累计「实际读取」的字节数，严禁用缓冲区大小或时长推算
            SelfCheckRepository.addBytes(n)

            val rms = computeRms(buf, n)
            SelfCheckRepository.setRms(rms)
            if (rms > 0) {
                SelfCheckRepository.markVoice()
                silentMs = 0f
            } else {
                silentMs += FRAME_MS_FLOAT
                if (silentMs >= SILENT_ALERT_MS && !micAlertRaised) {
                    micAlertRaised = true
                    SelfCheckRepository.raiseMicMutedAlert()
                }
            }

            // Phase 3 ASR 旁路：必须在 DSP 之前喂入（ASR 吃原始 PCM，不经增益/限幅）。
            // feed48k 内联重采样（微秒级）+ 有界 FIFO，绝不反压音频线程。
            val uiSnapshot = SelfCheckRepository.state.value
            if (uiSnapshot.asrEnabled && n > 0) {
                CaptionEngine.feed48k(buf, n)
            }

            // 环回模式：DSP 单回调级联（HPF→EQ→噪声门→Ducking→主增益+软限幅）
            // 就地完成后携采集完成时间戳入队（延迟测量基线，见 LoopbackBus 注释）。
            // 注意：RMS 为输入侧原始电平，必须在 DSP 之前计算；DSP 只作用于环回输出路径。
            // CAPTION_ONLY（静音耳返）：字幕照常出字，环回入队跳过 → 耳机静音。
            // 【防啸叫·红线】输出不是耳机（扬声器/听筒）或系统处于通话模式时，采集侧直接不入队：
            // 否则麦克风→扬声器→麦克风构成声学闭环，必然自激啸叫（用户接电话时被重啸叫的根因）。
            if (uiSnapshot.loopbackEnabled &&
                uiSnapshot.assistMode != SelfCheckRepository.AssistMode.CAPTION_ONLY &&
                uiSnapshot.loopbackSafe && !callLocal && n > 0   // callLocal：采集侧自判，不信外部服务是否活着
            ) {
                if (DspChain.process(buf, n)) {
                    val out = ShortArray(n)
                    for (i in 0 until n) out[i] = buf[i]
                    LoopbackBus.enqueue(LoopbackBus.Frame(out, n, SystemClock.elapsedRealtimeNanos()))
                } else {
                    // 「说话时暂停环回」开关生效：本帧静音入队，保持播放流活跃
                    LoopbackBus.enqueue(
                        LoopbackBus.Frame(ShortArray(n), n, SystemClock.elapsedRealtimeNanos())
                    )
                }
            }
        }

        try { rec.stop() } catch (_: IllegalStateException) {}
        rec.release()
        record = null
        LoopbackBus.clear()
        ProtectLog.record("采集会话结束（字幕停止收录）")
        SelfCheckRepository.addLog("[采集] 采集循环退出")
    }

    private fun computeRms(buf: ShortArray, n: Int): Int {
        if (n <= 0) return 0
        var acc = 0.0
        for (i in 0 until n) {
            val v = buf[i].toDouble()
            acc += v * v
        }
        return kotlin.math.sqrt(acc / n).toInt()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, "清听·采集", NotificationManager.IMPORTANCE_LOW)
            )
        }
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("清听 · 采集运行中")
            .setContentText("VOICE_RECOGNITION 源采集（系统预处理已关闭）")
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        running = false
        ioThread?.join(800)
        if (!SelfCheckRepository.consumeExpectedMicStop()) {
            // 并非主动停止 → 运行中被系统回收：聚合状态立即报警
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.CRASHED)
            SelfCheckRepository.raiseServiceLostAlert("MicrophoneCaptureService")
        } else {
            SelfCheckRepository.setMicStatus(SelfCheckRepository.ServiceStatus.NOT_STARTED)
        }
        Log.i(TAG, "onDestroy")
        super.onDestroy()
    }
}
