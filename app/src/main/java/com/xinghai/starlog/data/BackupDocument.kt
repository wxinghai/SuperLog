package com.xinghai.starlog.data

import com.xinghai.starlog.ai.AiApiProtocol
import com.xinghai.starlog.ai.AiProviderConfig
import com.xinghai.starlog.domain.StoreSnapshot
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import org.json.JSONObject

/** A native backup document: the journal plus the model configuration it was exported with. */
internal data class BackupDocument(val snapshot: StoreSnapshot, val model: AiProviderConfig?)

internal object BackupDocuments {
    fun decode(document: String): BackupDocument {
        val (snapshot, model) = BackupCodec.decodeDocument(document)
        return BackupDocument(snapshot, model?.let(::model))
    }

    fun modelJson(config: AiProviderConfig) = JSONObject().put("provider", config.provider).put("name", config.name)
        .put("url", config.baseUrl).put("id", config.model)
        .put("protocol", if (config.protocol == AiApiProtocol.OPENAI_RESPONSES) "Responses" else "Chat Completions")

    private fun JsonObject.text(name: String): String? =
        (get(name) as? JsonPrimitive)?.takeIf { it.isString }?.content

    private fun model(value: JsonObject): AiProviderConfig {
        val provider = value.text("provider") ?: throw BackupValidationException("模型配置缺少服务商")
        val protocol = when (value.text("protocol")) {
            "Responses" -> AiApiProtocol.OPENAI_RESPONSES
            "Chat Completions" -> AiApiProtocol.OPENAI_CHAT
            else -> throw BackupValidationException("模型协议无效")
        }
        return AiProviderConfig(
            provider = if (provider == "自定义") "Custom" else provider,
            name = value.text("name") ?: provider,
            baseUrl = value.text("url") ?: "https://api.deepseek.com",
            model = value.text("id") ?: throw BackupValidationException("模型配置缺少模型名称"),
            protocol = protocol,
        )
    }
}
