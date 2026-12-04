package com.xinghai.starlog.ai

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import org.json.JSONArray
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.MessageDigest
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.suspendCancellableCoroutine
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import okhttp3.Call
import okhttp3.Callback
import okhttp3.Response
import java.io.IOException
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

data class AiProviderConfig(
    val provider: String = "DeepSeek",
    val name: String = "DeepSeek",
    val baseUrl: String = "https://api.deepseek.com",
    val model: String = "deepseek-chat",
    val protocol: AiApiProtocol = AiApiProtocol.OPENAI_CHAT,
)

data class IflytekConfig(
    val appId: String = "",
    val apiKey: String = "",
    val apiSecret: String = "",
)

enum class AiApiProtocol { OPENAI_CHAT, OPENAI_RESPONSES }

class AiProviderStore(context: Context) {
    private val preferences = context.applicationContext.getSharedPreferences("star_agent", Context.MODE_PRIVATE)

    fun read(): AiProviderConfig = AiProviderConfig(
        name = preferences.getString("name", "DeepSeek") ?: "DeepSeek",
        provider = (preferences.getString("provider", "DeepSeek") ?: "DeepSeek").let { if (it == "自定义") "Custom" else it },
        baseUrl = preferences.getString("baseUrl", "https://api.deepseek.com") ?: "https://api.deepseek.com",
        model = preferences.getString("model", "deepseek-chat") ?: "deepseek-chat",
        protocol = runCatching { AiApiProtocol.valueOf(preferences.getString("protocol", AiApiProtocol.OPENAI_CHAT.name)!!) }
            .getOrDefault(AiApiProtocol.OPENAI_CHAT),
    )

    fun isConfigured(): Boolean = preferences.getString("model", null) != null

    private fun publicSettings(config: AiProviderConfig) = preferences.edit().putString("provider", config.provider)
            .putString("protocol", config.protocol.name)
            .putString("name", config.name.trim().ifBlank { "自定义" })
            .putString("baseUrl", config.baseUrl.trim().trimEnd('/'))
            .putString("model", config.model.trim())

    fun restore(config: AiProviderConfig) {
        check(publicSettings(config).commit()) { "无法保存模型配置" }
    }

    fun save(config: AiProviderConfig, apiKey: String? = null) {
        publicSettings(config).apply()
        if (apiKey != null) writeSecret(config, apiKey)
    }

    fun apiKeyConfigured(config: AiProviderConfig = read()): Boolean = preferences.contains(storedKey(config))

    fun hasAnyApiKey(): Boolean = preferences.all.keys.any { it.startsWith("secret-") && !it.endsWith("-iv") }

    fun setApiKey(config: AiProviderConfig, value: String) = writeSecret(config, value.trim())

    fun readIflytek(): IflytekConfig = IflytekConfig(
        appId = (preferences.getString("iflytek_app_id", null) ?: com.xinghai.starlog.BuildConfig.IFLYTEK_APP_ID).trim(),
        apiKey = (preferences.getString("iflytek_api_key", null) ?: com.xinghai.starlog.BuildConfig.IFLYTEK_API_KEY).trim(),
        apiSecret = (preferences.getString("iflytek_api_secret", null) ?: com.xinghai.starlog.BuildConfig.IFLYTEK_API_SECRET).trim(),
    )

    fun saveIflytek(config: IflytekConfig) {
        preferences.edit()
            .putString("iflytek_app_id", config.appId.trim())
            .putString("iflytek_api_key", config.apiKey.trim())
            .putString("iflytek_api_secret", config.apiSecret.trim())
            .apply()
    }

    fun models(config: AiProviderConfig, apiKey: String): List<String> {
        val connection = open(endpoint(config.baseUrl, "/models"), apiKey, "GET")
        return connection.useConnection {
            val root = JSONObject(it.inputStream.bufferedReader().use { reader -> reader.readText() })
            val data = root.optJSONArray("data") ?: JSONArray()
            (0 until data.length()).mapNotNull { index -> data.optJSONObject(index)?.optString("id") }
                .filter { model -> model.isNotBlank() }.distinct().sorted()
        }
    }

    suspend fun complete(config: AiProviderConfig, apiKey: String, payload: JSONObject): JSONObject =
        suspendCancellableCoroutine { continuation ->
        if (!payload.has("model")) payload.put("model", config.model)
        val path = if (config.protocol == AiApiProtocol.OPENAI_RESPONSES) "/responses" else "/chat/completions"
        val request = Request.Builder().url(endpoint(config.baseUrl, path))
            .header("Authorization", "Bearer $apiKey")
            .header("x-api-key", apiKey)
            .header("Accept", "application/json")
            .post(payload.toString().toRequestBody(JSON_MEDIA_TYPE))
            .build()
        val call = httpClient.newCall(request)
        continuation.invokeOnCancellation { call.cancel() }
        call.enqueue(object : Callback {
            override fun onFailure(call: Call, error: IOException) {
                if (!continuation.isActive) return
                continuation.resumeWithException(error)
            }

            override fun onResponse(call: Call, response: Response) {
                response.use {
                    try {
                        if (!it.isSuccessful) error("模型服务请求失败（HTTP ${it.code}）")
                        val body = it.body?.string().orEmpty()
                        check(body.isNotBlank()) { "模型服务返回空响应" }
                        if (continuation.isActive) continuation.resume(JSONObject(body))
                    } catch (error: Exception) {
                        if (continuation.isActive) continuation.resumeWithException(error)
                    }
                }
            }
        })
    }

    fun supportsVision(config: AiProviderConfig): Boolean = when {
        config.provider.equals("DeepSeek", ignoreCase = true) -> false
        else -> true
    }

    companion object {
        const val KEY_ALIAS = "star-agent-api-key"

        fun compressImage(bytes: ByteArray, maxDimension: Int = 1600, quality: Int = 82): ByteArray {
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
            require(bounds.outWidth > 0 && bounds.outHeight > 0) { "无法读取此图片格式" }
            var sample = 1
            while (maxOf(bounds.outWidth / sample, bounds.outHeight / sample) > maxDimension * 2) sample *= 2
            val source = BitmapFactory.decodeByteArray(bytes, 0, bytes.size,
                BitmapFactory.Options().apply { inSampleSize = sample })
                ?: error("无法读取此图片格式")
            val scale = minOf(1f, maxDimension.toFloat() / maxOf(source.width, source.height))
            val bitmap = if (scale < 1f) Bitmap.createScaledBitmap(source,
                (source.width * scale).toInt().coerceAtLeast(1),
                (source.height * scale).toInt().coerceAtLeast(1), true) else source
            return try {
                java.io.ByteArrayOutputStream().use { output ->
                    check(bitmap.compress(Bitmap.CompressFormat.JPEG, quality, output)) { "图片压缩失败" }
                    output.toByteArray()
                }
            } finally {
                if (bitmap !== source) bitmap.recycle()
                source.recycle()
            }
        }
    }

    fun getApiKey(config: AiProviderConfig = read()): String = readSecret(config)

    private fun open(url: String, apiKey: String, method: String): HttpURLConnection =
        (URL(url).openConnection() as HttpURLConnection).apply {
            requestMethod = method
            connectTimeout = 20_000
            readTimeout = 45_000
            setRequestProperty("Authorization", "Bearer $apiKey")
            setRequestProperty("x-api-key", apiKey)
            setRequestProperty("Accept", "application/json")
        }

    private fun endpoint(baseUrl: String, suffix: String): String {
        val base = baseUrl.trimEnd('/')
        if (base.endsWith("/v1")) return base + suffix
        return "$base/v1$suffix"
    }

    private val JSON_MEDIA_TYPE = "application/json; charset=utf-8".toMediaType()

    private val httpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, java.util.concurrent.TimeUnit.SECONDS)
            .readTimeout(45, java.util.concurrent.TimeUnit.SECONDS)
            .callTimeout(90, java.util.concurrent.TimeUnit.SECONDS)
            .build()
    }

    private fun <T> HttpURLConnection.useConnection(block: (HttpURLConnection) -> T): T {
        try {
            val code = responseCode
            if (code !in 200..299) {
                error("模型服务请求失败（HTTP $code）")
            }
            return block(this)
        } finally {
            disconnect()
        }
    }

    private fun writeSecret(config: AiProviderConfig, value: String) {
        val key = storedKey(config)
        val ivKey = "$key-iv"
        if (value.isBlank()) {
            preferences.edit().remove(key).remove(ivKey).apply()
            return
        }
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, encryptionKey())
        val encrypted = cipher.doFinal(value.toByteArray(StandardCharsets.UTF_8))
        preferences.edit().putString(key, Base64.encodeToString(encrypted, Base64.NO_WRAP))
            .putString(ivKey, Base64.encodeToString(cipher.iv, Base64.NO_WRAP)).apply()
    }

    private fun readSecret(config: AiProviderConfig): String {
        val key = storedKey(config)
        val encrypted = preferences.getString(key, null) ?: return ""
        val iv = Base64.decode(preferences.getString("$key-iv", null), Base64.NO_WRAP)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, encryptionKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(Base64.decode(encrypted, Base64.NO_WRAP)), StandardCharsets.UTF_8)
    }

    private fun storedKey(config: AiProviderConfig): String {
        val current = secretKey(config)
        if (config.provider != "Custom" || preferences.contains(current)) return current
        return secretKey(config.copy(provider = "自定义")).takeIf(preferences::contains) ?: current
    }

    private fun secretKey(config: AiProviderConfig): String {
        val identity = "${config.provider}|${config.baseUrl.trim().trimEnd('/')}|${config.protocol.name}"
        val digest = MessageDigest.getInstance("SHA-256").digest(identity.toByteArray(StandardCharsets.UTF_8))
        return "secret-${Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)}"
    }

    private fun encryptionKey(): SecretKey {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        (store.getKey(KEY_ALIAS, null) as? SecretKey)?.let { return it }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(KeyGenParameterSpec.Builder(KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT)
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setRandomizedEncryptionRequired(true).build())
        return generator.generateKey()
    }

}

internal object AiAttachmentImageProcessor {
    fun compress(bytes: ByteArray, maxDimension: Int = 1600, quality: Int = 82): ByteArray =
        AiProviderStore.compressImage(bytes, maxDimension, quality)
}
