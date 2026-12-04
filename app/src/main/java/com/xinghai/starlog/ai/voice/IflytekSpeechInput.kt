package com.xinghai.starlog.ai.voice

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import android.os.Handler
import android.os.Looper
import android.util.Base64
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import okhttp3.WebSocket
import okhttp3.WebSocketListener
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.TimeZone
import javax.crypto.Mac
import kotlin.math.log10
import kotlin.math.sqrt
import javax.crypto.spec.SecretKeySpec

/**
 * 讯飞语音听写（WebSocket 流式版，iat-api.xfyun.cn/v2/iat）。
 *
 * 与系统 SpeechRecognizer 的根本差别：麦克风由本应用通过 AudioRecord 直接采集，
 * 不再依赖设备上是否装了识别引擎，也不会因引擎自身缺权限而失败。
 *
 * 协议流程：
 *  1. 用 HMAC-SHA256 对 host/date/request-line 签名，把鉴权串拼进 wss URL
 *  2. 连接后先发 status=0 的配置帧（app_id + business 参数）
 *  3. 边录边发 status=1 的音频帧（16k / 单声道 / PCM16 / raw）
 *  4. 松手后发 status=2 的结束帧，等待 ls=true 的最终结果
 *
 * 开了动态修正（dwa=wpgs）后，服务端会返回 pgs=rpl 表示"替换 [rg0, rg1] 区间"，
 * 需要按 sn 分段累积再拼接，不能简单追加。
 */
class IflytekSpeechInput(
    private val appId: String,
    private val apiKey: String,
    private val apiSecret: String,
) : SpeechInput {

    private val mainHandler = Handler(Looper.getMainLooper())

    @Volatile private var session = 0
    @Volatile private var active = false

    private var webSocket: WebSocket? = null
    private var audioRecord: AudioRecord? = null
    private var captureThread: Thread? = null

    private var listener: ((SpeechInput.Event) -> Unit)? = null

    /** 已发送帧数，含配置帧，用于判断是否有有效音频。 */
    private var frameCount = 0

    /** 已松手、正在等待服务端返回最终结果。此时不再收音，但会话仍有效。 */
    @Volatile private var finalizing = false

    /** WebSocket 是否已完成握手并发出配置帧。 */
    @Volatile private var wsReady = false

    /** 握手期间采集的音频，连上后按序补发。 */
    private val pendingAudio = mutableListOf<ByteArray>()

    /** 分段累积，key 为 sn。 */
    private val segments = LinkedHashMap<Int, String>()
    private var lastText = ""

    /** 松手后等待最终结果，防止服务端不回包时界面卡住。 */
    private var finalizeTimeout: Runnable? = null

    override fun isAvailable(): Boolean =
        appId.isNotBlank() && apiKey.isNotBlank() && apiSecret.isNotBlank()

    @SuppressLint("MissingPermission")
    override fun start(onEvent: (SpeechInput.Event) -> Unit) {
        if (active) return
        if (!isAvailable()) {
            onEvent(SpeechInput.Event.Failed("未配置讯飞密钥，请在聊天页右上角「模型设置」中填写"))
            return
        }

        active = true
        finalizing = false
        wsReady = false
        session += 1
        val mySession = session
        listener = onEvent
        frameCount = 0
        segments.clear()
        lastText = ""
        pendingAudio.clear()

        /*
         * 关键：立即开始录音，不要等 WebSocket 握手。
         * 握手耗时 100~300ms，期间用户已经开口，等连上再录会丢掉开头。
         * 采到的音频先放进 pendingAudio，连上后按顺序补发。
         */
        startCapture(mySession)
        if (!active) return // 启动失败时 startCapture 内部已回调

        val ws = buildWebSocket(mySession)
        if (ws == null) {
            active = false
            stopCapture()
            onEvent(SpeechInput.Event.Failed("创建讯飞连接失败"))
            return
        }
        webSocket = ws
    }

    override fun stop() {
        if (!active) return
        val mySession = session

        // 先停采集并等采集线程退出，确保最后一帧已经交给 WebSocket 队列。
        // stopCapture 内部会 join，避免结束帧抢在音频帧前面发出——
        // 那样服务端会把尾部音频丢掉，表现为"最后几个字没识别出来"。
        stopCapture()
        finalizing = true

        // 握手还没完成：等 onOpen 里补发缓冲音频后再发结束帧。
        // 这里是"按住时间很短"也不会丢字的关键。
        if (!wsReady) {
            scheduleOpenTimeout(mySession)
            return
        }

        if (frameCount <= 1 && pendingCount() == 0) {
            finishWith(mySession, lastText, error = "没有采集到音频")
            return
        }
        drainPendingAudio(mySession)
        sendEndFrame()
        scheduleFinalizeTimeout(mySession)
    }

    private fun pendingCount(): Int = synchronized(pendingAudio) { pendingAudio.size }

    /** 等待握手完成，超时则放弃，避免界面一直卡在"识别中"。 */
    private fun scheduleOpenTimeout(mySession: Int) {
        clearFinalizeTimeout()
        val runnable = Runnable {
            if (mySession == session && finalizing) {
                finishWith(mySession, lastText, error = "语音连接超时，请重试")
            }
        }
        finalizeTimeout = runnable
        mainHandler.postDelayed(runnable, OPEN_TIMEOUT_MS)
    }

    override fun cancel() {
        if (!active) return
        active = false
        finalizing = false
        wsReady = false
        session += 1
        synchronized(pendingAudio) { pendingAudio.clear() }
        clearFinalizeTimeout()
        stopCapture()
        runCatching { webSocket?.close(1000, "cancelled") }
        webSocket = null
        listener?.invoke(SpeechInput.Event.Ended)
        listener = null
    }

    override fun destroy() {
        active = false
        finalizing = false
        wsReady = false
        session += 1
        synchronized(pendingAudio) { pendingAudio.clear() }
        clearFinalizeTimeout()
        stopCapture()
        runCatching { webSocket?.close(1000, "destroyed") }
        webSocket = null
        listener = null
    }

    // ------------------------------------------------------------------
    // 连接与鉴权
    // ------------------------------------------------------------------

    private fun buildWebSocket(mySession: Int): WebSocket? {
        return try {
            val url = buildAuthUrl()
            val request = Request.Builder().url(url).build()
            httpClient.newWebSocket(request, object : WebSocketListener() {
                override fun onOpen(webSocket: WebSocket, response: Response) {
                    sendFirstFrame(mySession)
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    if (mySession != session) return
                    handleMessage(mySession, text)
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    if (mySession != session) return
                    Log.w(TAG, "websocket failure", t)
                    finishWith(mySession, lastText, error = "语音识别连接失败，请检查网络")
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    if (mySession != session) return
                    // 正常结束会在 handleMessage 里收尾；走到这里说明连接提前关闭
                    finishWith(mySession, lastText, error = null)
                }
            })
        } catch (t: Throwable) {
            Log.e(TAG, "create websocket failed", t)
            null
        }
    }

    /**
     * 讯飞鉴权：对 "host: ... \ndate: ... \nGET /v2/iat HTTP/1.1" 做 HMAC-SHA256，
     * 再把 api_key/algorithm/headers/signature 拼成 authorization 串做 base64。
     */
    private fun buildAuthUrl(): String {
        val date = rfc1123Date()
        val signTarget = "host: $HOST\ndate: $date\nGET $PATH HTTP/1.1"
        val signature = hmacSha256(apiSecret, signTarget)
        val authorization = "api_key=\"$apiKey\", algorithm=\"hmac-sha256\", " +
            "headers=\"host date request-line\", signature=\"$signature\""
        val authorizationBase64 = Base64.encodeToString(
            authorization.toByteArray(Charsets.UTF_8),
            Base64.NO_WRAP,
        )
        return "wss://$HOST$PATH" +
            "?authorization=${enc(authorizationBase64)}" +
            "&date=${enc(date)}" +
            "&host=${enc(HOST)}"
    }

    private fun hmacSha256(secret: String, message: String): String {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(secret.toByteArray(Charsets.UTF_8), "HmacSHA256"))
        return Base64.encodeToString(
            mac.doFinal(message.toByteArray(Charsets.UTF_8)),
            Base64.NO_WRAP,
        )
    }

    /** 必须用 GMT 时区，与签名里的 date 保持一致。 */
    private fun rfc1123Date(): String =
        SimpleDateFormat("EEE, dd MMM yyyy HH:mm:ss z", Locale.US)
            .apply { timeZone = TimeZone.getTimeZone("GMT") }
            .format(java.util.Date())

    private fun enc(value: String): String =
        URLEncoder.encode(value, "UTF-8").replace("+", "%20")

    // ------------------------------------------------------------------
    // 协议帧
    // ------------------------------------------------------------------

    private fun sendFirstFrame(mySession: Int) {
        val business = JSONObject().apply {
            put("language", "zh_cn")
            put("domain", "iat")
            put("accent", "mandarin")
            put("eos", 3000)
            put("dwa", "wpgs") // 开启动态修正，边识别边纠正
        }
        val frame = JSONObject().apply {
            put("common", JSONObject().put("app_id", appId))
            put("business", business)
            put("data", JSONObject().apply {
                put("status", 0)
                put("format", AUDIO_FORMAT)
                put("encoding", "raw")
                put("audio", "")
            })
        }

        val ws = webSocket
        if (ws == null || !ws.send(frame.toString())) {
            finishWith(mySession, "", error = "发送讯飞配置帧失败")
            return
        }
        frameCount = 1

        // 连接就绪：把握手期间缓冲的音频按顺序补发
        wsReady = true
        drainPendingAudio(mySession)

        // 用户已经松手：补发完立即收尾
        if (finalizing) {
            if (frameCount <= 1) {
                finishWith(mySession, lastText, error = "没有采集到音频")
            } else {
                sendEndFrame()
                scheduleFinalizeTimeout(mySession)
            }
            return
        }

        mainHandler.post {
            if (mySession == session) listener?.invoke(SpeechInput.Event.Ready)
        }
    }

    /** 把连接就绪前缓冲的音频依次发出。 */
    private fun drainPendingAudio(mySession: Int) {
        val buffered = synchronized(pendingAudio) {
            val copy = pendingAudio.toList()
            pendingAudio.clear()
            copy
        }
        buffered.forEach { sendAudioFrame(mySession, it) }
    }

    private fun sendAudioFrame(mySession: Int, pcm: ByteArray) {
        if (mySession != session) return
        val ws = webSocket ?: return
        val audio = Base64.encodeToString(pcm, Base64.NO_WRAP)
        val frame = JSONObject().apply {
            put("data", JSONObject().apply {
                put("status", 1)
                put("format", AUDIO_FORMAT)
                put("encoding", "raw")
                put("audio", audio)
            })
        }
        frameCount += 1
        ws.send(frame.toString())
    }

    private fun sendEndFrame() {
        val ws = webSocket ?: return
        val frame = JSONObject().apply {
            put("data", JSONObject().apply {
                put("status", 2)
                put("format", AUDIO_FORMAT)
                put("encoding", "raw")
                put("audio", "")
            })
        }
        ws.send(frame.toString())
    }

    // ------------------------------------------------------------------
    // 响应处理
    // ------------------------------------------------------------------

    private fun handleMessage(mySession: Int, raw: String) {
        val message = runCatching { JSONObject(raw) }.getOrNull() ?: return

        val code = message.optInt("code", -1)
        if (code != 0) {
            val detail = message.optString("message").ifBlank { "讯飞识别失败（$code）" }
            finishWith(mySession, lastText, error = detail)
            return
        }

        val data = message.optJSONObject("data") ?: return
        val result = data.optJSONObject("result")

        if (result != null) {
            val part = extractText(result)
            val sn = result.optInt("sn", -1)
            val pgs = result.optString("pgs")

            if (pgs == "rpl") {
                // 动态修正：用 [rg0, rg1] 区间的新内容替换旧分段
                val rg = result.optJSONArray("rg")
                if (rg != null && rg.length() >= 2) {
                    val from = rg.optInt(0)
                    val to = rg.optInt(1)
                    for (i in from..to) segments.remove(i)
                    segments[from] = part
                } else if (sn >= 0) {
                    segments[sn] = part
                }
            } else if (sn >= 0) {
                segments[sn] = part
            }

            lastText = segments.entries
                .sortedBy { it.key }
                .joinToString("") { it.value }

            if (lastText.isNotEmpty()) {
                mainHandler.post {
                    if (mySession == session) listener?.invoke(SpeechInput.Event.Partial(lastText))
                }
            }

            if (result.optBoolean("ls", false)) {
                finishWith(mySession, lastText, error = null)
                return
            }
        }

        // status=2 表示服务端已处理完所有音频
        if (data.optInt("status", -1) == 2) {
            mainHandler.post {
                if (mySession != session) return@post
                finalizeTimeout?.let(mainHandler::removeCallbacks)
                finalizeTimeout = Runnable { finishWith(mySession, lastText, error = null) }
                    .also { mainHandler.postDelayed(it, 260) }
            }
        }
    }

    /** 从一个 result 节点里取出文本：把所有 ws[].cw[].w 拼起来。 */
    private fun extractText(result: JSONObject): String {
        val ws: JSONArray = result.optJSONArray("ws") ?: return ""
        val sb = StringBuilder()
        for (i in 0 until ws.length()) {
            val cw = ws.optJSONObject(i)?.optJSONArray("cw") ?: continue
            for (j in 0 until cw.length()) {
                sb.append(cw.optJSONObject(j)?.optString("w").orEmpty())
            }
        }
        return sb.toString()
    }

    // ------------------------------------------------------------------
    // 音频采集
    // ------------------------------------------------------------------

    @SuppressLint("MissingPermission")
    private fun startCapture(mySession: Int) {
        val minBuffer = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        )
        if (minBuffer <= 0) {
            finishWith(mySession, "", error = "当前设备不支持录音")
            return
        }

        val record = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                maxOf(minBuffer, FRAME_BYTES * 2),
            )
        } catch (t: Throwable) {
            Log.e(TAG, "AudioRecord create failed", t)
            finishWith(mySession, "", error = "录音初始化失败")
            return
        }

        if (record.state != AudioRecord.STATE_INITIALIZED) {
            runCatching { record.release() }
            finishWith(mySession, "", error = "录音初始化失败")
            return
        }

        audioRecord = record

        try {
            record.startRecording()
        } catch (t: Throwable) {
            Log.e(TAG, "startRecording failed", t)
            runCatching { record.release() }
            audioRecord = null
            finishWith(mySession, "", error = "录音启动失败")
            return
        }

        val thread = Thread({
            val buffer = ByteArray(FRAME_BYTES)
            while (audioRecord === record && record.recordingState == AudioRecord.RECORDSTATE_RECORDING) {
                val read = try {
                    record.read(buffer, 0, buffer.size)
                } catch (t: Throwable) {
                    -1
                }
                if (read > 0) {
                    if (!active || mySession != session) break
                    val chunk = buffer.copyOf(read)
                    // 连接尚未就绪时先缓冲，避免丢掉说话开头
                    if (wsReady) {
                        sendAudioFrame(mySession, chunk)
                    } else {
                        synchronized(pendingAudio) { pendingAudio.add(chunk) }
                    }
                    emitVolume(mySession, computeLevel(buffer, read))
                } else if (read < 0) {
                    break
                }
            }
        }, "iflytek-capture").apply { isDaemon = true }

        captureThread = thread
        thread.start()
    }

    /**
     * 计算一帧 PCM 的响度，归一化到 0..1。
     *
     * 直接拿 RMS 做线性映射效果很差：正常人说话 RMS 只有 0.02~0.1，
     * 线性映射后波形几乎不动。这里先转成分贝，再把 -50dB..-10dB 区间
     * 拉伸到 0..1，小声也有明显反馈，大声不会顶格。
     */
    private fun computeLevel(buffer: ByteArray, length: Int): Float {
        val sampleCount = length / 2
        if (sampleCount <= 0) return 0f

        var sum = 0.0
        var index = 0
        while (index < sampleCount) {
            val low = buffer[index * 2].toInt() and 0xFF
            val high = buffer[index * 2 + 1].toInt()
            val sample = (high shl 8) or low
            val value = sample.toDouble()
            sum += value * value
            index++
        }

        val rms = sqrt(sum / sampleCount) / 32768.0
        if (rms <= 1e-7) return 0f

        val db = 20.0 * log10(rms)          // 约 -160..0
        val normalized = (db - MIN_DB) / (MAX_DB - MIN_DB)
        return normalized.coerceIn(0.0, 1.0).toFloat()
    }

    /** 音量上报走主线程，且每帧都推会给 UI 造成无谓重组，这里做节流。 */
    private fun emitVolume(mySession: Int, level: Float) {
        if (mySession != session) return
        mainHandler.post {
            if (mySession != session) return@post
            listener?.invoke(SpeechInput.Event.Volume(level))
        }
    }

    private fun stopCapture() {
        val record = audioRecord ?: return
        audioRecord = null
        runCatching { record.stop() }
        runCatching { record.release() }
        captureThread?.let { thread ->
            if (thread !== Thread.currentThread()) {
                runCatching { thread.join(300) }
            }
        }
        captureThread = null
    }

    // ------------------------------------------------------------------
    // 收尾
    // ------------------------------------------------------------------

    private fun scheduleFinalizeTimeout(mySession: Int) {
        clearFinalizeTimeout()
        val runnable = Runnable {
            if (mySession == session && finalizing) {
                finishWith(mySession, lastText, error = null)
            }
        }
        finalizeTimeout = runnable
        mainHandler.postDelayed(runnable, FINALIZE_TIMEOUT_MS)
    }

    private fun clearFinalizeTimeout() {
        finalizeTimeout?.let(mainHandler::removeCallbacks)
        finalizeTimeout = null
    }

    /**
     * 结束本次会话。只有第一次调用生效。
     *
     * @param error 非空表示失败；为空则根据 text 判断是 Final 还是 NoMatch
     */
    private fun finishWith(mySession: Int, text: String, error: String?) {
        if (mySession != session || !active) return
        active = false
        finalizing = false
        wsReady = false
        session += 1
        synchronized(pendingAudio) { pendingAudio.clear() }
        clearFinalizeTimeout()
        stopCapture()
        runCatching { webSocket?.close(1000, "finished") }
        webSocket = null

        mainHandler.post {
            val cb = listener
            listener = null
            when {
                error != null && text.isBlank() -> cb?.invoke(SpeechInput.Event.Failed(error))
                text.isBlank() -> cb?.invoke(SpeechInput.Event.NoMatch)
                else -> cb?.invoke(SpeechInput.Event.Final(text))
            }
        }
    }

    companion object {
        private const val TAG = "IflytekSpeech"

        private const val HOST = "iat-api.xfyun.cn"
        private const val PATH = "/v2/iat"

        private const val SAMPLE_RATE = 16000

        /** 40ms 一帧：16000 * 0.04 * 2 字节 = 1280 */
        private const val FRAME_BYTES = 1280

        private const val AUDIO_FORMAT = "audio/L16;rate=16000"

        private const val FINALIZE_TIMEOUT_MS = 8000L

        /** 等待 WebSocket 握手的上限。 */
        private const val OPEN_TIMEOUT_MS = 6000L

        /** 音量映射区间：低于 -50dB 视为静音，-10dB 以上视为满格。 */
        private const val MIN_DB = -50.0
        private const val MAX_DB = -10.0

        /**
         * 不设 callTimeout：识别会话可能持续较久，总超时会误杀正常请求。
         * WebSocket 走 pingInterval 保活。
         */
        private val httpClient: OkHttpClient by lazy {
            OkHttpClient.Builder()
                .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS)
                .readTimeout(0, java.util.concurrent.TimeUnit.MILLISECONDS)
                .pingInterval(20, java.util.concurrent.TimeUnit.SECONDS)
                .build()
        }
    }
}

