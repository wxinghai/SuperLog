package com.xinghai.starlog.ai.voice

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** 一次录音的结局，交给上层转成业务动作。 */
sealed interface VoiceResult {
    /** 识别出文字，可以直接发送。 */
    data class Transcript(val text: String) : VoiceResult

    /** 用户上滑取消。 */
    data object Cancelled : VoiceResult

    /** 按得太短，可能是误触。 */
    data object TooShort : VoiceResult

    /** 引擎报错（含未授权、设备不支持）。 */
    data class Failed(val reason: String) : VoiceResult
}

/**
 * 语音输入的状态机。
 *
 * 持有引擎实例、录音计时、识别回调与"松手后等结果"的兜底超时。
 * 界面层只负责把手指事件喂进来，并订阅 [state] 画浮层。
 *
 * 生命周期严格等于持有它的 Composable：结束时必须调用 [release]。
 * 刻意不做成 ViewModel——它绑定 pointer 手势与 composition 生命周期，
 * 里面的时序（320ms 退场、3 秒兜底）都是照着动效调出来的。
 */
class VoiceInputController(
    private val speech: SpeechInput,
    private val scope: CoroutineScope,
    private val onResult: (VoiceResult) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {

    private val _state = MutableStateFlow<VoiceUiState?>(null)
    val state: StateFlow<VoiceUiState?> = _state.asStateFlow()

    /** 是否正在录制（手势层用它在权限缺失时吞掉事件）。 */
    var isRecording: Boolean = false
        private set

    private var lastPartial = ""
    private var startedAt = 0L
    private var tickerJob: Job? = null
    private var finalizeJob: Job? = null

    /**
     * 开始录音。
     *
     * 调用方必须先确保麦克风权限已授予——这里只管引擎。
     * 已在录制时重复调用会被忽略。
     */
    fun begin() {
        if (isRecording) return
        if (!speech.isAvailable()) {
            onResult(VoiceResult.Failed("当前设备不支持语音识别"))
            return
        }

        isRecording = true
        lastPartial = ""
        startedAt = now()
        _state.value = VoiceSessionReducer.start()

        speech.start { event ->
            when (event) {
                // 中间结果只用于最后兜底，界面不展示
                is SpeechInput.Event.Partial -> lastPartial = event.text

                is SpeechInput.Event.Volume -> {
                    _state.value?.let { current ->
                        VoiceSessionReducer.level(current, event.level)?.let { _state.value = it }
                    }
                }

                is SpeechInput.Event.Final -> conclude(event.text)

                SpeechInput.Event.NoMatch -> conclude(lastPartial)

                is SpeechInput.Event.Failed -> {
                    if (isRecording) {
                        isRecording = false
                        stopTimers()
                        _state.value = null
                        onResult(VoiceResult.Failed(event.reason))
                    }
                }

                SpeechInput.Event.Ended,
                SpeechInput.Event.Ready,
                -> Unit
            }
        }

        startTicker()
    }

    /**
     * 手指拖动。坐标为窗口坐标（px），与光晕区域比较。
     *
     * 每次移动都更新光斑，并重算是否越过光晕顶部——
     * reducer 内部会丢弃无变化的更新，等于原来的"只在翻转时通知"。
     */
    fun onDrag(
        x: Float,
        y: Float,
        windowHeightPx: Float,
        windowWidthPx: Float,
        glowHeightPx: Float,
    ) {
        val current = _state.value ?: return

        val spotX = if (windowWidthPx > 0f) x / windowWidthPx else 0.5f
        val glowTop = windowHeightPx - glowHeightPx
        val spotY = if (glowHeightPx > 0f) (y - glowTop) / glowHeightPx else 1f

        VoiceSessionReducer.spot(current, spotX, spotY)?.let { _state.value = it }

        // 取消判定：手指越过光晕顶部
        val hovering = y < glowTop
        VoiceSessionReducer.hover(_state.value ?: return, hovering)?.let { _state.value = it }
    }

    /** 手指上滑越界后松手：取消，不发送。 */
    fun cancel() {
        speech.cancel()
        conclude(null)
    }

    /** 手指正常松手：请求最终结果，并武装兜底超时。 */
    fun commit() {
        speech.stop()
        _state.value = _state.value?.let { VoiceSessionReducer.finalizing(it) }
        armFinalizeTimeout()
    }

    /** 页面销毁时释放引擎。 */
    fun release() {
        stopTimers()
        _state.value = null
        isRecording = false
        speech.destroy()
    }

    /**
     * 结束录音并决定结局。commit 为 null 表示取消。
     *
     * 注意 elapsed 是在回调到达时算的，包含识别等待时间——
     * 这是原有语义，"太短"判定因此很少命中，但改动会改变观感。
     */
    private fun conclude(commit: String?) {
        if (!isRecording) return
        isRecording = false
        stopTimers()
        _state.value = null

        val elapsed = now() - startedAt
        when {
            commit == null -> onResult(VoiceResult.Cancelled)

            commit.isBlank() && elapsed < MIN_RECORD_MS -> onResult(VoiceResult.TooShort)

            commit.isBlank() -> onResult(VoiceResult.Transcript(lastPartial))

            else -> onResult(VoiceResult.Transcript(commit))
        }
    }

    /** 录制计时，兼作 60 秒上限。 */
    private fun startTicker() {
        tickerJob?.cancel()
        tickerJob = scope.launch {
            while (isRecording) {
                val elapsedMs = now() - startedAt
                if (elapsedMs >= MAX_RECORD_MS) {
                    speech.stop()
                    _state.value = _state.value?.let { VoiceSessionReducer.finalizing(it) }
                    armFinalizeTimeout()
                    break
                }
                val seconds = (elapsedMs / 1000L).toInt().coerceAtLeast(0)
                _state.value?.let { current ->
                    if (current.phase != VoicePhase.Finalizing && current.elapsedSeconds != seconds) {
                        _state.value = current.copy(elapsedSeconds = seconds)
                    }
                }
                delay(TICK_MS)
            }
        }
    }

    /** 松手后等待识别最终结果的超时兜底。 */
    private fun armFinalizeTimeout() {
        finalizeJob?.cancel()
        finalizeJob = scope.launch {
            delay(FINALIZE_TIMEOUT_MS)
            if (isRecording) conclude(lastPartial)
        }
    }

    private fun stopTimers() {
        tickerJob?.cancel()
        tickerJob = null
        finalizeJob?.cancel()
        finalizeJob = null
    }

    companion object {
        /**
         * 误触判定阈值。
         * 只把明显的手滑/点按算作"太短"，正常说话即使识别没出结果，
         * 也应该走"没听清"而不是"太短"。
         */
        const val MIN_RECORD_MS = 200L
        const val MAX_RECORD_MS = 60_000L
        const val FINALIZE_TIMEOUT_MS = 3_000L
        private const val TICK_MS = 200L
    }
}


