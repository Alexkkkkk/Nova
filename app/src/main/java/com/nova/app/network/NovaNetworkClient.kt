package com.nova.app.network

import android.util.Base64
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.SecureRandom
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Opt-in encrypted client for Nova Network.
 * The relay receives only an opaque AES-GCM envelope.
 */
class NovaNetworkClient(
    private val baseUrl: String,
    private val deviceId: String,
    private val deviceToken: String,
    networkKey: ByteArray,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .writeTimeout(15, TimeUnit.SECONDS)
        .callTimeout(30, TimeUnit.SECONDS)
        .build()
) {
    private val key = SecretKeySpec(networkKey.copyOf(32), "AES")
    private val jsonType = "application/json; charset=utf-8".toMediaType()

    suspend fun send(networkId: String, kind: String, plaintext: String): Boolean = withContext(Dispatchers.IO) {
        require(kind in setOf("memory", "training_example", "message"))
        val encrypted = encrypt(plaintext.toByteArray(Charsets.UTF_8))
        val eventId = java.util.UUID.randomUUID().toString()
        val body = JSONObject()
            .put("eventId", eventId)
            .put("networkId", networkId)
            .put("senderDeviceId", deviceId)
            .put("kind", kind)
            .put("ciphertext", encrypted.first)
            .put("nonce", encrypted.second)
            .put("createdAt", System.currentTimeMillis())
            .toString()
        execute("/v1/events", "POST", body).isSuccessful
    }

    suspend fun receive(networkId: String, after: Long): List<ReceivedEvent> = withContext(Dispatchers.IO) {
        val url = "$baseUrl/v1/events?networkId=${encode(networkId)}&deviceId=${encode(deviceId)}&after=$after"
        val response = execute(url.removePrefix(baseUrl), "GET", null)
        if (!response.isSuccessful) return@withContext emptyList()
        val root = JSONObject(response.body?.string().orEmpty())
        val result = mutableListOf<ReceivedEvent>()
        val events = root.optJSONArray("events") ?: return@withContext result
        for (i in 0 until events.length()) {
            val event = events.getJSONObject(i)
            val plaintext = decrypt(event.getString("ciphertext"), event.getString("nonce"))
            result += ReceivedEvent(
                eventId = event.getString("eventId"),
                kind = event.getString("kind"),
                plaintext = plaintext,
                createdAt = event.optLong("createdAt")
            )
        }
        result
    }

    suspend fun acknowledge(eventId: String): Boolean = withContext(Dispatchers.IO) {
        val body = JSONObject().put("deviceId", deviceId).put("eventId", eventId).toString()
        execute("/v1/events/ack", "POST", body).isSuccessful
    }

    private fun encrypt(data: ByteArray): Pair<String, String> {
        val nonce = ByteArray(12).also(SecureRandom()::nextBytes)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key, GCMParameterSpec(128, nonce))
        return Base64.encodeToString(cipher.doFinal(data), Base64.NO_WRAP) to
            Base64.encodeToString(nonce, Base64.NO_WRAP)
    }

    private fun decrypt(ciphertext: String, nonce: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key, GCMParameterSpec(128, Base64.decode(nonce, Base64.NO_WRAP)))
        return cipher.doFinal(Base64.decode(ciphertext, Base64.NO_WRAP)).toString(Charsets.UTF_8)
    }

    private fun execute(path: String, method: String, body: String?): okhttp3.Response {
        val requestBody = body?.toRequestBody(jsonType)
        val request = Request.Builder().url(baseUrl.trimEnd('/') + path)
            .header("Authorization", "Bearer $deviceToken")
            .apply { if (method == "POST") post(requestBody ?: "{}".toRequestBody(jsonType)) else get() }
            .build()
        return http.newCall(request).execute()
    }

    private fun encode(value: String) = java.net.URLEncoder.encode(value, Charsets.UTF_8.name())

    data class ReceivedEvent(val eventId: String, val kind: String, val plaintext: String, val createdAt: Long)
}
