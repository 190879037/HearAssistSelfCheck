package com.paoge.hearassist.selfcheck

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Log
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * ==================== Phase 5-B' 单句语音修订识别器（独立实例，不复用 CaptionEngine 单例） ====================
 *
 * 为什么独立实例：CaptionEngine 是非重入单例（@Volatile running + feed48k 唯一入口），
 * 与主会话共用会有状态污染风险（红军批准的熔断 1 候选 A）。本类只复用其公开的
 * [CaptionEngine.modelDir] / [CaptionEngine.hotwordsFile] 模型路径与同一 sherpa-onnx 引擎依赖；
 * OnlineRecognizerConfig 按澄清 3 同构复制（约 25 行），CaptionEngine 一行不动。
 *
 * 状态机（澄清 2）：IDLE → RECORDING → FINALIZING → IDLE；异常/取消/超时走 ABORTED 后归 IDLE。
 *  - FINALIZING 硬超时 3000ms：无论成败都释放互斥锁，单句推理卡死锁不死主会话录音。
 * 代际令牌（澄清 2）：AtomicLong，每次 start 递增；旧线程迟到的结果按令牌比对直接丢弃。
 * 采集上限（澄清 3）：10s 硬上限；强制收口时结果携带 truncated=true，由 UI 弹「已达上限」Toast。
 * 释放时序（澄清 4，致命级修正）：record.stop()（唤醒阻塞 read）→ stopped 标志 →
 *   worker.join(1500)（超时隔离防 ANR）→ record.release() → stream.release() → rec.release()
 *   → micOwner 仲裁复位（releaseMic）。
 * 麦克风仲裁（澄清 7）：入口 tryAcquireMic(SINGLE_SHOT) 原子竞争；任何出口 releaseMic。
 * 播放侧零触碰：本文件不 import / 不调用 AudioTrack、AudioPlaybackService、啸叫熔断任何符号。
 */
object SingleShotRecognizer {

    private const val TAG = "Qingting.SingleShot"

    /** 对外可见状态机（@Volatile 保证 UI 线程可见） */
    enum class State { IDLE, RECORDING, FINALIZING, ABORTED }

    /** 采集硬上限（澄清 3：6s → 10s） */
    private const val CAPTURE_HARD_CAP_MS = 10_000L
    /** FINALIZING 推理硬超时（澄清 2） */
    private const val FINALIZE_TIMEOUT_MS = 3_000L
    /** 外部取消路径的工作线程回收上限（澄清 4：超时隔离防 ANR） */
    private const val WORKER_JOIN_MS = 1_500L
    /** 与主采集一致：48kHz / 16-bit / 单声道 / 帧 256 样本（≈5.3ms） */
    private const val SAMPLE_RATE = 48_000
    private const val FRAME = 256

    /** 单句结果：text 为空串表示无可写内容；truncated=true 表示 10s 硬上限强制收口（UI 须 Toast 提示）。 */
    data class ShotResult(
        val text: String,
        val truncated: Boolean,
        val durationMs: Long,
        val aborted: Boolean,
        val reason: String
    )

    @Volatile
    private var state: State = State.IDLE

    /** 代际令牌：每次 start 递增；旧线程结果按令牌比对丢弃（澄清 2） */
    private val generation = AtomicLong(0L)

    // ---- 采集与识别资源（仅工作线程触达；引用置 null 即视为已释放） ----
    @Volatile private var record: AudioRecord? = null
    @Volatile private var worker: Thread? = null
    @Volatile private var stopped = false
    private val resourcesReleased = AtomicBoolean(false)

    private val main = Handler(Looper.getMainLooper())

    // ==================== 对外接口 ====================

    fun currentState(): State = state

    /** 连点防重入：非 IDLE 一律拒绝（RECORDING / FINALIZING / ABORTED 收尾中） */
    fun isIdle(): Boolean = state == State.IDLE

    /**
     * 启动一次单句采集识别。
     * @return false = 未启动（非空闲，或麦克风被主会话/另一次单句持有）。结果经 [onResult] 在主线程回调。
     */
    fun start(ctx: Context, onResult: (ShotResult) -> Unit): Boolean {
        if (state != State.IDLE) {
            Log.w(TAG, "start rejected: state=$state（连点防重入）")
            return false
        }
        // 澄清 7：单一原子仲裁点——主会话运行中/另一单句进行中，这里拿不到就拒绝
        if (!SelfCheckRepository.tryAcquireMic(SelfCheckRepository.MicOwner.SINGLE_SHOT)) {
            Log.w(TAG, "start rejected: mic owned by ${SelfCheckRepository.micOwnerNow()}")
            return false
        }

        val myGen = generation.incrementAndGet()
        stopped = false
        resourcesReleased.set(false)
        state = State.RECORDING
        SelfCheckRepository.addLog("[单句修订] 采集开始（gen=$myGen，上限 ${CAPTURE_HARD_CAP_MS / 1000}s）")

        val w = Thread({
            var rec: com.k2fsa.sherpa.onnx.OnlineRecognizer? = null
            var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
            var audio: AudioRecord? = null
            var text = ""
            var truncated = false
            var durationMs = 0L
            var aborted = false
            var reason = ""

            try {
                // ---- 模型齐备性（复用 CaptionEngine 公开路径方法）----
                val dir = CaptionEngine.modelDir(ctx)
                val hwFile = CaptionEngine.hotwordsFile(ctx)
                val enc = pickFile(dir, "encoder")
                val dec = pickFile(dir, "decoder")
                val joi = pickFile(dir, "joiner")
                val tok = File(dir, "tokens.txt")
                if (enc == null || dec == null || joi == null || !tok.isFile) {
                    aborted = true; reason = "模型文件缺失"; return@Thread
                }

                // ---- config 同构复制（澄清 3；与 CaptionEngine.start 同参，热词照注入）----
                val config = com.k2fsa.sherpa.onnx.OnlineRecognizerConfig(
                    featConfig = com.k2fsa.sherpa.onnx.FeatureConfig(
                        sampleRate = 16000, featureDim = 80, dither = 0f
                    ),
                    modelConfig = com.k2fsa.sherpa.onnx.OnlineModelConfig(
                        transducer = com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig(
                            encoder = enc.absolutePath,
                            decoder = dec.absolutePath,
                            joiner = joi.absolutePath,
                        ),
                        tokens = tok.absolutePath,
                        numThreads = 2,
                    ),
                    decodingMethod = "modified_beam_search",
                    maxActivePaths = 4,
                    hotwordsFile = if (hwFile.isFile) hwFile.absolutePath else "",
                    hotwordsScore = if (hwFile.isFile) 1.5f else 0f,
                    // 单句收口只依赖 rule1（说话后尾静音 1.0s）；10s 硬上限兜底，无需 rule2/rule3
                    endpointConfig = com.k2fsa.sherpa.onnx.EndpointConfig(
                        rule1 = com.k2fsa.sherpa.onnx.EndpointRule(
                            mustContainNonSilence = true, minTrailingSilence = 1.0f, minUtteranceLength = 0f
                        ),
                        rule2 = com.k2fsa.sherpa.onnx.EndpointRule(
                            mustContainNonSilence = false, minTrailingSilence = 9999f, minUtteranceLength = 0f
                        ),
                        rule3 = com.k2fsa.sherpa.onnx.EndpointRule(
                            mustContainNonSilence = false, minTrailingSilence = 9999f, minUtteranceLength = 0f
                        ),
                    ),
                    enableEndpoint = true,
                )
                val recognizer = com.k2fsa.sherpa.onnx.OnlineRecognizer(assetManager = null, config = config)
                val st = recognizer.createStream()
                rec = recognizer
                stream = st

                // ---- 采集（与主采集同参：VOICE_RECOGNITION / 48k / 16bit / 单声道）----
                val minBuf = AudioRecord.getMinBufferSize(
                    SAMPLE_RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT
                )
                @SuppressLint("MissingPermission") // App 已持有 RECORD_AUDIO 运行时权限（主功能同源）
                val a = AudioRecord(
                    MediaRecorder.AudioSource.VOICE_RECOGNITION, SAMPLE_RATE,
                    AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT,
                    (minBuf * 3 / 2).coerceAtLeast(SAMPLE_RATE) // 1.5x minBuf，且 ≥1s 容量
                )
                if (a.state != AudioRecord.STATE_INITIALIZED) {
                    aborted = true; reason = "AudioRecord 初始化失败"; return@Thread
                }
                audio = a
                val resampler = Resampler48kTo16k()   // 每次全新实例，杜绝历史样本泄入
                val buf = ShortArray(FRAME)

                a.startRecording()
                state = State.RECORDING
                val t0 = System.currentTimeMillis()

                // ---- 采集循环：endpoint rule1 正常收口 / 10s 硬上限强制收口 / stopped 外部取消 ----
                while (!stopped) {
                    durationMs = System.currentTimeMillis() - t0
                    if (durationMs >= CAPTURE_HARD_CAP_MS) {
                        truncated = true
                        reason = "单句已达时长上限，已自动收口，请核对末尾"
                        break
                    }
                    val n = a.read(buf, 0, FRAME)   // 阻塞读；外部取消靠 record.stop() 唤醒
                    if (n <= 0) continue
                    val f16k = resampler.process(buf, n)
                    // acceptWaveform(samples, sampleRate)：float[] 在前、采样率在后（CaptionEngine.kt:346 javap 实证同款）
                    if (f16k.isNotEmpty()) st.acceptWaveform(f16k, 16000)
                    if (durationMs >= 500 && recognizer.isEndpoint(st)) break   // rule1：尾静音 1.0s
                }

                // ---- FINALIZING：补尾 + 推理收口，3000ms 硬超时（澄清 2）----
                state = State.FINALIZING
                if (!stopped) st.inputFinished()
                val deadline = System.currentTimeMillis() + FINALIZE_TIMEOUT_MS
                while (System.currentTimeMillis() < deadline) {
                    if (!recognizer.isReady(st)) break
                    recognizer.decode(st)
                }
                if (recognizer.isReady(st)) {
                    // 推理未在 3s 内收敛：按 ABORTED 处理（绝不带病落库）
                    aborted = true; reason = "单句推理超时"; text = ""
                } else {
                    text = recognizer.getResult(st).text.trim()
                }
            } catch (e: Exception) {
                aborted = true; reason = "单句修订异常：${e.message}"
                Log.w(TAG, "shot failed", e)
            } finally {
                // ---- 澄清 4 释放时序（工作线程自身退出路径）----
                // 线程内：先自停录音（此时 read 已随循环退出），再依序 release；
                // 外部取消路径由 [cancel] 负责 stop→join→本段同样被执行（resourcesReleased CAS 防双重释放）。
                if (resourcesReleased.compareAndSet(false, true)) {
                    try { audio?.stop() } catch (_: Exception) {}
                    try { audio?.release() } catch (_: Exception) {}
                    try { stream?.release() } catch (_: Exception) {}
                    try { rec?.release() } catch (_: Exception) {}
                }
                record = null
                // 仲裁复位 + 状态归位 + 令牌校验后回调（澄清 2/7）
                SelfCheckRepository.releaseMic(SelfCheckRepository.MicOwner.SINGLE_SHOT)
                state = State.IDLE
                val g = generation.get()
                val result = if (aborted) {
                    ShotResult(text = "", truncated = truncated, durationMs = durationMs,
                        aborted = true, reason = reason)
                } else {
                    ShotResult(text = text, truncated = truncated, durationMs = durationMs,
                        aborted = false, reason = reason)
                }
                main.post {
                    if (generation.get() != g) {
                        Log.w(TAG, "丢弃迟到结果（gen $g ≠ 当前 ${generation.get()}）")
                    } else {
                        onResult(result)
                    }
                }
            }
        }, "single-shot-asr").also {
            worker = it
            it.start()
        }
        return true
    }

    /**
     * 外部取消（UI 返回/弹层关闭时调用；幂等）。
     * 澄清 4 严格时序：record.stop()（唤醒阻塞 read）→ stopped 标志 → join(1500)（超时隔离）
     * → 资源释放由工作线程 finally 段执行（CAS 防双释放）→ 若 join 超时则本路径兜底复位仲裁与状态。
     */
    fun cancel() {
        stopped = true
        try { record?.stop() } catch (_: Exception) {}   // 先唤醒阻塞中的 read()
        val w = worker
        if (w != null && w.isAlive) {
            try { w.join(WORKER_JOIN_MS) } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
        }
        if (w == null || !w.isAlive) return   // 线程已退出/从未启动：释放与复位由其 finally 完成
        // join 超时隔离：工作线程仍卡住（极端场景），本路径兜底，绝不让互斥锁锁死 App
        generation.incrementAndGet()   // 令牌作废：旧线程结果即使将来出来也按代际丢弃
        if (resourcesReleased.compareAndSet(false, true)) {
            try { record?.release() } catch (_: Exception) {}
        }
        record = null
        SelfCheckRepository.releaseMic(SelfCheckRepository.MicOwner.SINGLE_SHOT)
        state = State.IDLE
    }

    /** 优先 int8 权重：encoder.int8.onnx > encoder.onnx（与 CaptionEngine.pickFile 同构，澄清 3 批准复制） */
    private fun pickFile(dir: File, prefix: String): File? {
        val int8 = File(dir, "$prefix-epoch-99-avg-1.int8.onnx")
        if (int8.isFile) return int8
        val any = dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".onnx") }
        return any?.firstOrNull()
    }
}
