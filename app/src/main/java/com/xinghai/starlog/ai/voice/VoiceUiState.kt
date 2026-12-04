package com.xinghai.starlog.ai.voice

import kotlin.math.abs

enum class VoicePhase { Listening, Finalizing, Cancelling }

/** 语音浮层的界面状态。 */
data class VoiceUiState(
    val phase: VoicePhase = VoicePhase.Listening,
    /** 当前音量，0..1，驱动波形幅度。 */
    val level: Float = 0f,
    /** 内层光斑的横向位置，0..1（占光晕宽度）。跟随手指。 */
    val spotX: Float = 0.5f,
    /** 内层光斑的纵向位置，0..1。 */
    val spotY: Float = 1f,
    /** 已录制秒数。 */
    val elapsedSeconds: Int = 0,
)

/**
 * 语音状态的纯变换规则。
 *
 * 所有函数返回 null 表示"没有变化"——调用方据此跳过写入，
 * 避免每帧都触发界面重组。这是原实现里就有的重组抑制，
 * 搬迁时保持原样。
 */
object VoiceSessionReducer {

    /** 光斑移动的死区：两轴变化都小于此值就丢弃。 */
    private const val SPOT_EPSILON = 0.005f

    /** 音量变化的死区。 */
    private const val LEVEL_EPSILON = 0.02f

    // 横向限制在 12%~88%，避免光斑贴边时被裁得太狠；
    // 纵向允许 0.5~1.15，手指略高于光晕顶部时仍能显示
    private const val SPOT_X_MIN = 0.12f
    private const val SPOT_X_MAX = 0.88f
    private const val SPOT_Y_MIN = 0.5f
    private const val SPOT_Y_MAX = 1.15f

    fun start(): VoiceUiState = VoiceUiState(phase = VoicePhase.Listening, level = 0f)

    fun spot(current: VoiceUiState, x: Float, y: Float): VoiceUiState? {
        val cx = x.coerceIn(SPOT_X_MIN, SPOT_X_MAX)
        val cy = y.coerceIn(SPOT_Y_MIN, SPOT_Y_MAX)
        if (abs(current.spotX - cx) < SPOT_EPSILON && abs(current.spotY - cy) < SPOT_EPSILON) {
            return null
        }
        return current.copy(spotX = cx, spotY = cy)
    }

    fun level(current: VoiceUiState, level: Float): VoiceUiState? {
        // 音量每帧都在变，只在变化明显时更新，避免界面过度重组
        if (abs(current.level - level) < LEVEL_EPSILON) return null
        return current.copy(level = level)
    }

    /** 手指越过光晕顶部时进入取消态；回到光晕内恢复。终态不可回退。 */
    fun hover(current: VoiceUiState, entering: Boolean): VoiceUiState? {
        if (current.phase == VoicePhase.Finalizing) return null
        val next = if (entering) VoicePhase.Cancelling else VoicePhase.Listening
        if (current.phase == next) return null
        return current.copy(phase = next)
    }

    fun finalizing(current: VoiceUiState): VoiceUiState =
        current.copy(phase = VoicePhase.Finalizing)
}

