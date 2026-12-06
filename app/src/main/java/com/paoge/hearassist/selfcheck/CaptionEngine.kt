package com.paoge.hearassist.selfcheck

import android.content.Context
import android.util.Log
import java.io.File
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit

/**
 * ==================== Phase 3 实时字幕引擎（Look：纯离线流式 ASR） ====================
 *
 * 定稿范围（Phase 3 只做「打通出字」，高级三项归 Phase 4）：
 * - 旁路管线：采集线程 48kHz 原始 PCM（DSP 链之前）→ [Resampler48kTo16k] 多相重采样
 *   → 16kHz FIFO（有界，满则丢最旧块）→ 独立解码线程 → sherpa-onnx OnlineRecognizer 流式解码
 *   → partial/final 发布到 SelfCheckRepository；
 * - **绝不拖垮 20–35ms 音频链路**：重采样在采集线程内联（微秒级），JNI 解码全在本线程，
 *   与音频 worker 无锁争抢（唯一共享点是 Repository 的 AtomicLong/StateFlow，已是无锁发布）；
 * - ASR 吃**原始 PCM**，不经 DSP 增益/限幅（保证识别一致性）；
 * - CAPTION_ONLY 模式：字幕照常出字，环回入队被旁路跳过 → 耳机静音，实现「静音耳返面对面」。
 *
 * Phase 4 钩子（本次只埋数据结构，不写逻辑）：
 * 1. 每条 final 字幕带唯一自增 `segmentId`（Phase 4 改词回溯/热词学习的定位键）；
 * 2. `SessionMetadata` 会话头部字段（默认「未命名会谈」，中途可补录 → Phase 4 动态重汇总）；
 * 3. 全部字幕经 SelfCheckRepository 统一发布层（Phase 4 在此层挂 SQLite 落库，音频侧零改动）；
 * 4. 热词文件位预留：`files/sherpa/hotwords.txt`（存在即自动注入 hotwordsScore，Phase 4 填充内容）。
 *
 * 模型来源（不打进 APK，adb push 注入，换模型免重装）：
 *   /sdcard/Android/data/com.paoge.hearassist.selfcheck/files/sherpa/model/
 *   ├── encoder-*.onnx（优先 int8）
 *   ├── decoder-*.onnx
 *   ├── joiner-*.int8.onnx
 *   └── tokens.txt
 */
object CaptionEngine {

    // ==================== 状态与配置 ====================

    private var recognizer: com.k2fsa.sherpa.onnx.OnlineRecognizer? = null
    private var stream: com.k2fsa.sherpa.onnx.OnlineStream? = null
    private var decodeThread: Thread? = null

    /**
     * 离线标点恢复（sherpa-onnx OfflinePunctuation，ct-transformer zh-en）：
     * 仅对 final 定格句做一次推理（partial 永不处理），自动补逗号/句号。
     * 模型未部署时字幕照常出字，仅无标点（优雅降级，绝不因标点模型缺失挡出字）。
     */
    private var punctuator: com.k2fsa.sherpa.onnx.OfflinePunctuation? = null
    private val punctLock = Any()

    /** 16k 旁路 FIFO：有界 512 块（≈2.7s），满则丢最旧——ASR 积压绝不反压音频线程 */
    private val chunkQueue = LinkedBlockingQueue<FloatArray>(512)

    // ==================== 静默 VAD 门控（2026-12-03 泡哥定：防 ASR 静默幻觉） ====================
    // 一加 15 实证：无人说话时环境底噪送入 transducer 会产出碎片幻觉（「M.」「床呢?」）。
    // 能量迟滞门控：RMS ≥ 开门阈值开门（先回放回看缓冲防丢首字）；
    // 连续 700ms RMS < 关门阈值关门（噪声帧不进解码器）；开关门计数进日志防说谎。
    private const val GATE_OPEN_RMS = 200f      // 开门阈值（从 300 下调：更早开门，首字不憋着等音量）
    private const val GATE_CLOSE_RMS = 150f     // 关门阈值（迟滞下沿，防抖）
    private const val GATE_SILENCE_MS = 1500f   // 2026-12-06 放宽：700ms 朗读停顿即关门→引擎误判句末→碎成 3~5 字一条。改 1.5s
    private const val GATE_LOOKBACK_SAMPLES = 4000  // 回看缓冲容量（16k 下 250ms），开门瞬间回放
    private const val GATE_LOG_MIN_INTERVAL_MS = 2000L // 开关门日志防刷屏最小间隔
    /** 聚合粒度：16000Hz × 0.16s = 2560 样本——正好等于 zipformer 的 chunk 长度，
     *  每送一块就够推进一次解码，不会出现"差 40ms 再等一整块"的空转 */
    private const val AGG_SAMPLES = 2560

    @Volatile private var speechOpen = false
    /** 解码线程最近一次 rawText（供门控关闭后的超时定格判定，仅解码线程写） */
    @Volatile private var lastRawText = ""
    private var silenceMs = 0f                  // 仅采集线程访问
    private var gatedChunkCount = 0L            // 门控丢弃块计数（防说谎：开关门日志携带）
    private var asrProbe = 0L                   // 调试埋点：解码块计数（定位"有声音不出字"）
    /** 100ms 聚合缓冲：把 5.3ms 的小块攒成大块再送解码器，JNI 次数降一个数量级 */
    private val aggBuf = ArrayList<Float>(2048)
    private var lastPartialRaw = ""             // partial 去抖：rawText 未变不重跑文本管线
    private var speechOpenAtMs = 0L             // 门控开门时刻（测首字延迟）
    private var firstCharAtMs = 0L              // 本次发声首次出字时刻
    /** 相邻重复段去重（reset 后残留音频会重识别出同一句） */
    private var lastFinalNorm = ""
    private var lastFinalAtMs = 0L
    private val lookback = ArrayDeque<FloatArray>() // 16k 回看缓冲（开门时先回放，首字不丢）
    private var lookbackSamples = 0
    private var lastGateLogMs = 0L

    private val resampler = Resampler48kTo16k()

    @Volatile private var running = false

    /**
     * 模型目录（内部存储 filesDir，绕开 FUSE/scoped-storage 视图层）。
     * 2026-12-02 实证：adb push 到 external Android/data/<pkg>/files 后，shell 视图可见，
     * 但 App 进程内 File.isFile()=false（ColorOS 17 FUSE 沙箱对 shell 属主文件不可见），
     * 故改走内部存储：adb push /data/local/tmp → run-as cp 进 filesDir，100% 可靠。
     */
    fun modelDir(ctx: Context): File =
        File(ctx.filesDir, "sherpa/model")

    fun hotwordsFile(ctx: Context): File =
        File(ctx.filesDir, "sherpa/hotwords.txt")

    /** 标点模型目录（内部存储，与 ASR 模型同层：filesDir/sherpa/punct/model.onnx） */
    fun punctDir(ctx: Context): File =
        File(ctx.filesDir, "sherpa/punct")

    /** 模型文件齐备性检查（encoder/decoder/joiner/tokens） */
    fun checkModelFiles(ctx: Context): String? {
        val dir = modelDir(ctx)
        val enc = pickFile(dir, "encoder") ?: return "缺少 encoder-*.onnx"
        val dec = pickFile(dir, "decoder") ?: return "缺少 decoder-*.onnx"
        val joi = pickFile(dir, "joiner") ?: return "缺少 joiner-*.onnx"
        val tok = File(dir, "tokens.txt")
        if (!tok.isFile) return "缺少 tokens.txt"
        return null   // 齐备
    }

    /** 优先 int8 权重：encoder.int8.onnx > encoder.onnx */
    private fun pickFile(dir: File, prefix: String): File? {
        val int8 = File(dir, "$prefix-epoch-99-avg-1.int8.onnx")
        if (int8.isFile) return int8
        val any = dir.listFiles { f -> f.name.startsWith(prefix) && f.name.endsWith(".onnx") }
        return any?.firstOrNull()
    }

    // ==================== 生命周期 ====================

    /**
     * 标点恢复模型异步加载（ASR 就绪后独立线程调用，不阻塞出字）。
     * 优雅降级：模型未部署 → 字幕照常出字仅无标点；加载失败 → 记日志并继续无标点模式。
     */
    private fun initPunctuatorAsync(ctx: Context) {
        Thread({
            try {
                val model = File(punctDir(ctx), "model.onnx")
                if (!model.isFile) {
                    SelfCheckRepository.addLog("[字幕] 标点模型未部署（files/sherpa/punct/model.onnx），暂不自动加标点")
                    return@Thread
                }
                val cfg = com.k2fsa.sherpa.onnx.OfflinePunctuationConfig(
                    model = com.k2fsa.sherpa.onnx.OfflinePunctuationModelConfig(
                        ctTransformer = model.absolutePath,
                        numThreads = 1,
                        debug = false,
                        provider = "cpu",
                    )
                )
                val p = com.k2fsa.sherpa.onnx.OfflinePunctuation(assetManager = null, config = cfg)
                synchronized(punctLock) {
                    punctuator?.release()
                    punctuator = p
                }
                SelfCheckRepository.addLog("[字幕] 标点恢复就绪（ct-transformer zh-en，final 自动补逗号句号）")
            } catch (e: Exception) {
                SelfCheckRepository.addLog("[字幕] 标点模型加载失败：${e.javaClass.simpleName} ${e.message}（无标点降级运行）")
            }
        }, "hearassist-punct-init").apply { start() }
    }

    /** final 句加标点（同步，仅解码线程调用；失败/未就绪时原样返回） */
    private fun punctuate(text: String): String {
        val p = synchronized(punctLock) { punctuator } ?: return text
        return try {
            p.addPunctuation(text).trim().ifEmpty { text }
        } catch (_: Exception) {
            text
        }
    }

    /** 后台加载模型（UI 启动清听时异步调用，状态经 Repository 发布） */
    fun prepareAsync(ctx: Context) {
        if (running) return
        val missing = checkModelFiles(ctx)
        if (missing != null) {
            SelfCheckRepository.setAsrStatus(SelfCheckRepository.AsrStatus.MODEL_MISSING)
            // 调试取证：App 视图下目录真实内容（exists/canRead/listFiles）
            val dir = modelDir(ctx)
            val listing = dir.listFiles()?.joinToString(", ") { it.name } ?: "listFiles()=null"
            SelfCheckRepository.addLog(
                "[字幕][调试] dir=${dir.absolutePath} exists=${dir.exists()} canRead=${dir.canRead()} 内容=[$listing]"
            )
            SelfCheckRepository.addLog("[字幕] 模型缺失：$missing（请 adb push 模型到 ${modelDir(ctx).absolutePath}）")
            return
        }
        SelfCheckRepository.setAsrStatus(SelfCheckRepository.AsrStatus.LOADING)
        SelfCheckRepository.addLog("[字幕] 模型加载中（bilingual zh-en streaming zipformer，首次约 2–4 秒）…")
        Thread({
            try {
                val dir = modelDir(ctx)
                val hwFile = hotwordsFile(ctx)
                // API 签名经 javap 对照 sherpa-onnx 2.0.1 AAR 实证（非猜测）：
                // encoder/decoder/joiner 在 OnlineTransducerModelConfig；热词在顶层 config；
                // 端点规则为 EndpointConfig(rule1/2/3 = EndpointRule)。
                val config = com.k2fsa.sherpa.onnx.OnlineRecognizerConfig(
                    featConfig = com.k2fsa.sherpa.onnx.FeatureConfig(
                        sampleRate = 16000, featureDim = 80, dither = 0f
                    ),
                    modelConfig = com.k2fsa.sherpa.onnx.OnlineModelConfig(
                        transducer = com.k2fsa.sherpa.onnx.OnlineTransducerModelConfig(
                            encoder = pickFile(dir, "encoder")!!.absolutePath,
                            decoder = pickFile(dir, "decoder")!!.absolutePath,
                            joiner = pickFile(dir, "joiner")!!.absolutePath,
                        ),
                        tokens = File(dir, "tokens.txt").absolutePath,
                        numThreads = 4,
                    ),
                    // 2026-12-06 回调：greedy_search 虽快但同音字全错（汉字→汉子），
                    // 准确率优先，改回 modified_beam_search 并加宽候选路径；chunk 320ms 才是节拍大头，beam 增加的开销占比很小。
                    decodingMethod = "modified_beam_search",
                    maxActivePaths = 8,
                    // Phase 4 热词钩子：hotwords.txt 存在即注入（内容由 Phase 4 学习机制填充）
                    hotwordsFile = if (hwFile.isFile) hwFile.absolutePath else "",
                    hotwordsScore = if (hwFile.isFile) 1.5f else 0f,
                    // 端点断句（2026-12-06 重定）：断句权交还引擎，不再由门控抢先切。
                    // rule1 尾部静音 2.0s → final（原 0.6s 过密，长句的自然气口全被切成碎段）
                    // rule2 无语音静音 2.5s；rule3 最长 20s 强制断句
                    endpointConfig = com.k2fsa.sherpa.onnx.EndpointConfig(
                        rule1 = com.k2fsa.sherpa.onnx.EndpointRule(
                            mustContainNonSilence = true, minTrailingSilence = 1.2f, minUtteranceLength = 0f
                        ),
                        rule2 = com.k2fsa.sherpa.onnx.EndpointRule(
                            mustContainNonSilence = false, minTrailingSilence = 2.5f, minUtteranceLength = 0f
                        ),
                        rule3 = com.k2fsa.sherpa.onnx.EndpointRule(
                            mustContainNonSilence = false, minTrailingSilence = 10.0f, minUtteranceLength = 0f
                        ),
                    ),
                    enableEndpoint = true,
                )
                val rec = com.k2fsa.sherpa.onnx.OnlineRecognizer(assetManager = null, config = config)
                val st = rec.createStream()
                recognizer = rec
                stream = st
                running = true
                SelfCheckRepository.setAsrStatus(SelfCheckRepository.AsrStatus.READY)
                SelfCheckRepository.addLog("[字幕] ASR 引擎就绪（16kHz 流式 · 端点断句 1.2s/2.5s/10s）")
                Log.d("HearAssist.ASR", "engine ready: enc=" + pickFile(dir, "encoder")?.name + " dec=" + pickFile(dir, "decoder")?.name + " joi=" + pickFile(dir, "joiner")?.name)
                // 标点恢复独立异步加载：绝不阻塞出字主线（模型就绪前 final 无标点，就绪后自动生效）
                initPunctuatorAsync(ctx)
                watchFeedFile(ctx)
                decodeLoop()
            } catch (e: Exception) {
                SelfCheckRepository.setAsrStatus(SelfCheckRepository.AsrStatus.ERROR)
                SelfCheckRepository.addLog("[字幕] ASR 引擎加载失败：${e.javaClass.simpleName} ${e.message}")
            }
        }, "hearassist-asr-decode").apply { start() }
    }

    // ==================== 音频侧入口（采集线程调用，微秒级返回） ====================

    /**
     * 48kHz 原始帧旁路入队：能量门控 → 重采样（内联，微秒级）→ 16k FIFO。
     * 门控关闭期间噪声帧只进回看缓冲，不进解码器（防静默幻觉）。
     * FIFO 满时丢最旧块——识别积压绝不反压音频线程。
     */
    @Synchronized
    fun feed48k(buf: ShortArray, len: Int) {
        if (!running || len <= 0) return
        // RMS 能量判定（48k 原始帧，微秒级）
        var acc = 0.0
        for (i in 0 until len) { val v = buf[i].toDouble(); acc += v * v }
        val rms = kotlin.math.sqrt(acc / len).toFloat()

        val chunk16k = resampler.process(buf, len)
        if (chunk16k.isEmpty()) return

        if (speechOpen) {
            if (rms >= GATE_CLOSE_RMS) {
                silenceMs = 0f
            } else {
                silenceMs += len * 1000f / 48000f
                if (silenceMs >= GATE_SILENCE_MS) {
                    speechOpen = false
                    logGate("门控关闭（连续静默 ${GATE_SILENCE_MS.toInt()}ms，累计丢弃 $gatedChunkCount 块噪声）")
                }
                // 2026-12-06 断句权交还引擎：静音期不再"掐断喂入"，改用零幅静音顶上，
                // 让 sherpa 自己累计尾静音到 rule1 的 2.0s 判端点。原先直接 return 会让引擎
                // 看到"数据断流"，配合 0.6s 端点把长句切成 3~5 字碎条。
                if (silenceMs > 300f) {
                    gatedChunkCount++
                    java.util.Arrays.fill(chunk16k, 0f)
                }
            }
        } else {
            if (rms >= GATE_OPEN_RMS) {
                speechOpen = true
                speechOpenAtMs = System.currentTimeMillis()
                firstCharAtMs = 0L
                silenceMs = 0f
                // 回放回看缓冲：开门瞬间先补送近 250ms 音频，首字不丢
                var flushed = 0
                while (lookback.isNotEmpty()) {
                    val lb = lookback.removeFirst()
                    if (!chunkQueue.offer(lb)) { chunkQueue.poll(); chunkQueue.offer(lb) }
                    flushed++
                }
                lookbackSamples = 0
                logGate("门控开启（回放 $flushed 块回看缓冲，累计丢弃 $gatedChunkCount 块噪声）")
            } else {
                gatedChunkCount++
                // 关门期间噪声帧滚动进回看缓冲（开门时回放），不进解码器
                lookback.addLast(chunk16k)
                lookbackSamples += chunk16k.size
                while (lookbackSamples > GATE_LOOKBACK_SAMPLES && lookback.isNotEmpty()) {
                    lookbackSamples -= lookback.removeFirst().size
                }
                return
            }
        }

        // 2026-12-06 低延迟改造：采集回调只有 256 样本（5.3ms/块），179 次/秒的 JNI 调用纯属浪费。
        // 聚合到 100ms 再送解码器，JNI 次数降一个数量级，解码线程不再被高频调度打断。
        aggBuf.addAll(chunk16k.toList())
        if (aggBuf.size >= AGG_SAMPLES) {
            val out = FloatArray(aggBuf.size)
            for (i in out.indices) out[i] = aggBuf[i]
            aggBuf.clear()
            if (!chunkQueue.offer(out)) {
                chunkQueue.poll()
                chunkQueue.offer(out)
            }
        }
    }

    /** 开关门日志（2s 防刷屏；语流中的正常开合不记） */
    private fun logGate(msg: String) {
        val now = System.currentTimeMillis()
        if (now - lastGateLogMs < GATE_LOG_MIN_INTERVAL_MS) return
        lastGateLogMs = now
        Log.d("HearAssist.VAD", msg)  // 2026-12-03 泡哥 60s 验收：落 logcat 供 vad_60s_verify.log 铁证抓取
        SelfCheckRepository.addLog("[字幕][VAD] $msg")
    }

    /** 新会话复位：清 FIFO + 重采样器历史 + 门控状态（严禁旧样本泄入新识别时间线） */
    fun resetSession() {
        chunkQueue.clear()
        resampler.reset()
        lookback.clear()
        lookbackSamples = 0
        speechOpen = false
        silenceMs = 0f
    }

    // ==================== 调试直喂（模拟器麦克风不通时的验收通道） ====================

    @Volatile private var feedWatchStarted = false

    /**
     * 监听 filesDir/asr_feed.wav（48kHz / 16-bit / 单声道）：
     * 文件出现即整段灌入 feed48k（含重采样 + VAD + 解码全链路），完成后改名 .done。
     * 仅供模拟器验收，真机走麦克风不受影响。
     */
    fun watchFeedFile(ctx: Context) {
        if (feedWatchStarted) return
        feedWatchStarted = true
        Thread({
            val src = File(ctx.filesDir, "asr_feed.wav")
            val done = File(ctx.filesDir, "asr_feed.done")
            while (true) {
                if (src.isFile && src.length() > 1000) {
                    SelfCheckRepository.addLog("[调试] 直喂文件就绪 ${src.length()} 字节，开始注入")
                    try { feedWav48k(src) } catch (e: Exception) {
                        SelfCheckRepository.addLog("[调试] 直喂失败：${e.javaClass.simpleName} ${e.message}")
                        Log.d("HearAssist.ASR", "feed FAIL: ${e.javaClass.simpleName} ${e.message}")
                    }
                    try { src.renameTo(done) } catch (_: Exception) {}
                    SelfCheckRepository.addLog("[调试] 直喂结束")
                }
                try { Thread.sleep(1500) } catch (_: InterruptedException) { return@Thread }
            }
        }, "hearassist-feed-watch").apply { start() }
    }

    /** 解析 WAV（仅 48k/16bit/mono）并逐块灌入字幕链路；块间轻睡防 FIFO 溢出 */
    private fun feedWav48k(f: File) {
        val bytes = f.readBytes()
        val le = java.nio.ByteBuffer.wrap(bytes).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        var off = 12
        var dataStart = -1
        var dataLen = 0
        while (off + 8 <= bytes.size) {
            val id = String(bytes, off, 4, Charsets.US_ASCII)
            val sz = le.getInt(off + 4)
            if (id == "data") { dataStart = off + 8; dataLen = minOf(sz, bytes.size - (off + 8)); break }
            off += 8 + sz + (sz and 1)
        }
        if (dataStart < 0 || dataLen <= 0) throw IllegalStateException("WAV 无 data 块")
        Log.d("HearAssist.ASR", "feed wav: bytes=$dataLen")
        val buf = ShortArray(256)
        var i = dataStart
        var fed = 0
        var sq = 0.0
        var cnt = 0L
        val end = dataStart + dataLen - 512
        while (i <= end) {
            for (k in 0 until 256) buf[k] = le.getShort(i + k * 2)
            for (v in buf) { val d = v.toDouble(); sq += d * d; cnt++ }
            feed48k(buf, 256)
            i += 512
            fed++
            if (fed % 2000 == 0) Log.d("HearAssist.ASR", "feed prog fed=$fed rms=${String.format("%.1f", kotlin.math.sqrt(sq / cnt))}")
            if (fed % 16 == 0) try { Thread.sleep(40) } catch (_: InterruptedException) { return }   // 约 2 倍速，防 FIFO 丢块
        }
        Log.d("HearAssist.ASR", "feed done: chunks=$fed avgRms=${String.format("%.1f", kotlin.math.sqrt(sq / cnt))}")
    }

    /** 停止并释放（自检停止时调用；native 资源一次性释放，释放后可再次 prepareAsync） */
    fun shutdown() {
        running = false
        decodeThread?.join(1000)
        decodeThread = null
        chunkQueue.clear()
        try { stream?.release() } catch (_: Exception) {}
        try { recognizer?.release() } catch (_: Exception) {}
        stream = null
        recognizer = null
        synchronized(punctLock) {
            try { punctuator?.release() } catch (_: Exception) {}
            punctuator = null
        }
        SelfCheckRepository.setAsrStatus(SelfCheckRepository.AsrStatus.NOT_INIT)
    }

    /**
     * 显示层归一管线已收编至 CaptionTextNormalizer（红蓝军联合规格 2026-12-03）：
     * rawText 不可变，partial 只做已闭合词缩读还原+标点语种归一（无 smartCase 防闪烁），
     * final 顺序写死：①ct-transformer 标点 → ②缩读还原 → ③smartCase → ④标点/空格归一。
     * 详见 CaptionTextNormalizer.kt。
     */

    // ==================== 解码线程 ====================

    private fun decodeLoop() {
        decodeThread = Thread.currentThread()
        val rec = recognizer ?: return
        val st = stream ?: return
        var idlePolls = 0
        while (running) {
            val chunk = try { chunkQueue.poll(200, TimeUnit.MILLISECONDS) } catch (_: InterruptedException) { break }
            if (chunk == null) {
                // 2026-12-06 兜底定格：原来 200ms 空队列就抢先切段，长句被剁成 3~5 字碎条。
                // 现在连续空转 ≥2s（10×200ms）才兜底，正常情况下由 sherpa 自己按 2.0s 尾静音判端点。
                idlePolls++
                if (!speechOpen && lastRawText.isNotBlank() && idlePolls >= 10) {
                    finalizeSegment(rec, st, lastRawText)
                    lastRawText = ""
                }
                continue
            }
            idlePolls = 0
            // acceptWaveform(samples, sampleRate) 参数顺序经 javap 实证：float[] 在前、采样率在后
            st.acceptWaveform(chunk, 16000)

            while (rec.isReady(st)) rec.decode(st)

            // 本块峰值（既用于探针，也用于判断这句是不是真有声音）
            var chunkPeak = 0f
            for (v in chunk) { val a = kotlin.math.abs(v); if (a > chunkPeak) chunkPeak = a }

            // partial：节流发布（100ms 粒度来自 chunk 节奏，天然限频）
            // rawText（rec.getResult 结果）一行不改直接入管线，管线为纯函数产出 displayText
            val rawText = rec.getResult(st).text
            lastRawText = rawText
            asrProbe++
            if (asrProbe % 20L == 1L) {
                var pk = 0f
                for (v in chunk) { val a = kotlin.math.abs(v); if (a > pk) pk = a }
                Log.d("HearAssist.ASR", "probe#$asrProbe size=${chunk.size} peak=$pk raw='$rawText'")
            }
            // partial 去抖：rawText 没变就不重跑文本管线（原实现每块 5.3ms 跑一遍正则，纯浪费）
            if (rawText.isNotBlank() && rawText != lastPartialRaw) {
                lastPartialRaw = rawText
                // 字流节奏探针：每次文本变化打一条，用于量化"每多少毫秒吐一批字"
                Log.d("HearAssist.ASR", "FLOW t=${System.currentTimeMillis()} len=${rawText.length} peak=${String.format("%.3f", chunkPeak)}")
                SelfCheckRepository.setPartialCaption(CaptionTextNormalizer.normalizePartial(rawText))
                if (speechOpenAtMs > 0L && firstCharAtMs == 0L) {
                    firstCharAtMs = System.currentTimeMillis()
                    Log.d("HearAssist.ASR", "首字延迟=${firstCharAtMs - speechOpenAtMs}ms len=${rawText.length}")
                }
            }

            // 200 字软封顶（v0.4.1）：单段满 200 字、且这一块已经明显安静下来时强制落段。
            // 不设上限，一场连说三分钟会攒成一大坨，字幕区一屏刷不完、纪要也切不开。
            if (SegmentCapGate.shouldForceSplit(rawText.length, chunkPeak)) {
                Log.d("HearAssist.ASR", "force cut len=${rawText.length}")
                finalizeSegment(rec, st, rawText)
                lastRawText = ""
                continue
            }

            // 端点断句 → final 出段（Phase 4 钩子：segmentId 自增，落库定位键）
            // final 句过标点恢复（仅此一处、每句一次；partial 永不处理）
            if (rec.isEndpoint(st)) {
                finalizeSegment(rec, st, rawText)
                lastRawText = ""
            }
        }
    }

    /** 定格出段：normalizeFinal + 标点恢复 + 清 partial + reset 流（仅解码线程调用） */
    private fun finalizeSegment(rec: com.k2fsa.sherpa.onnx.OnlineRecognizer, st: com.k2fsa.sherpa.onnx.OnlineStream, rawText: String) {
        val seg = rawText.trim()
        if (seg.isNotEmpty()) {
            val punctuated = punctuate(seg)
            // 四层文本管道：Stage1 叠字折叠 → Stage2 热词+实体保护 → Stage3 ITN → Stage4 盘古之白
            // 热词规则走内存快照（HotwordStore.current()），解码线程不做任何 IO
            val norm = CaptionTextNormalizer.normalizeFinal(punctuated, HotwordStore.current())
            // 2026-12-06 去重：reset 后队列里残留的本句尾音会被重新识别一次，造成相邻两条一模一样
            val now = System.currentTimeMillis()
            if (norm == lastFinalNorm && now - lastFinalAtMs < 2500L) {
                Log.d("HearAssist.ASR", "drop dup segment: ${norm.take(16)}")
            } else {
                lastFinalNorm = norm
                lastFinalAtMs = now
                // 起音脏字只折叠不删除：保留 rawText / 锚点，UI 默认收起、可展开
                val isFirst = SelfCheckRepository.state.value.captionSegments.isEmpty()
                // 首段如果是孤零零一个字，一律按起音噪声折叠：
                // 实测 ASR 起音幻觉不止"嗯/那个"，还会吐"那""本"这类任意单字，
                // 单字段在会议开场没有任何信息价值，且 rawText 原样保留可展开。
                // 起音幻觉的字面是随机的：实测同一段音频先后被解成"那""本""个人"，
                // 靠词表穷举永远追不上。改按结构判——在第一个有效段出现之前，所有 ≤3 字的碎片
                // 都是起音噪声（常连出两条："个人" + "那个。"）。折叠只影响默认展示与纪要引用，
                // rawText 与时间锚点原样保留，逐字稿可展开核对。
                val segsNow = SelfCheckRepository.state.value.captionSegments
                val folded = CaptionFoldGate.shouldFold(segsNow.map { it.filtered }, norm)
                if (folded) Log.d("HearAssist.ASR", "fold head noise: '$norm'")
                SelfCheckRepository.addCaptionSegment(norm, rawText = punctuated, filtered = folded)
            }
        }
        SelfCheckRepository.setPartialCaption("")
        lastPartialRaw = ""
        firstCharAtMs = 0L
        speechOpenAtMs = 0L   // 强制下一次发声重新计首字延迟（否则会从上次开门一路累加，数字失真）
        rec.reset(st)
    }
}
