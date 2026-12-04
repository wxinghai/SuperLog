package com.xinghai.starlog.ai.voice

/**
 * 语音输入引擎的抽象。
 *
 * 界面层只跟这套事件打交道，具体是讯飞、系统识别还是其它实现，
 * 由 [SpeechInputFactory] 决定，替换引擎不影响 UI。
 */
interface SpeechInput {

    /** 识别过程中对外的事件。 */
    sealed interface Event {
        /** 引擎已就绪，开始收音。 */
        data object Ready : Event

        /** 实时中间结果（会不断被后续结果覆盖）。 */
        data class Partial(val text: String) : Event

        /**
         * 当前音量，归一化到 0..1，用于驱动波形动画。
         * 采集侧每帧上报一次。
         */
        data class Volume(val level: Float) : Event

        /** 最终结果。 */
        data class Final(val text: String) : Event

        /** 没听到有效内容，属正常情况，不应作为错误提示。 */
        data object NoMatch : Event

        /** 失败，reason 已是可直接展示给用户的中文文案。 */
        data class Failed(val reason: String) : Event

        /** 会话已结束（取消或正常收尾）。 */
        data object Ended : Event
    }

    /** 引擎是否可用（如密钥是否配置齐全）。 */
    fun isAvailable(): Boolean

    /** 开始一次识别会话。 */
    fun start(onEvent: (Event) -> Unit)

    /**
     * 请求收尾：播完已录音频并等待最终结果。
     * 之后会收到 [Event.Final] / [Event.NoMatch] / [Event.Failed] 之一。
     */
    fun stop()

    /** 立即取消，不产生最终结果。 */
    fun cancel()

    /** 释放资源。 */
    fun destroy()
}

