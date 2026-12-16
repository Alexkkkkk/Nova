package com.nova.app.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

class ModelManager(
    private val context: Context,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(30, TimeUnit.SECONDS)
        .readTimeout(120, TimeUnit.SECONDS)
        .build()
) {
    private val modelsDir: File get() = File(context.filesDir, "models").apply { mkdirs() }

    fun modelFile(spec: ModelSpec): File = File(modelsDir, spec.fileName)
    private fun partFile(spec: ModelSpec): File = File(modelsDir, "${spec.id}.part")

    fun isDownloaded(spec: ModelSpec): Boolean = modelFile(spec).let { it.isFile && it.length() == spec.sizeBytes }

    suspend fun download(spec: ModelSpec, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        if (isDownloaded(spec)) { onProgress(1f); return@withContext modelFile(spec) }
        val target = modelFile(spec)
        val part = partFile(spec)
        val required = (spec.sizeBytes * 1.20).toLong()
        if (modelsDir.usableSpace < required) {
            error("Недостаточно места: нужно примерно ${required / 1_000_000} МБ")
        }
        var offset = if (part.isFile) part.length() else 0L
        if (offset > spec.sizeBytes) { part.delete(); offset = 0L }
        val request = Request.Builder().url(spec.downloadUrl).apply {
            if (offset > 0) header("Range", "bytes=$offset-")
        }.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body
            val resumed = offset > 0 && response.code == 206
            if (offset > 0 && !resumed) { part.delete(); offset = 0L }
            val serverLength = body.contentLength()
            if (serverLength > 0 && offset + serverLength != spec.sizeBytes && response.code == 200) {
                error("Размер модели на сервере не совпадает: ${serverLength} != ${spec.sizeBytes}")
            }
            val total = if (serverLength > 0) offset + serverLength else spec.sizeBytes
            body.byteStream().use { input ->
                part.outputStream().use { output ->
                    if (resumed) output.channel.position(offset)
                    else output.channel.truncate(0)
                    val buffer = ByteArray(64 * 1024)
                    var downloaded = offset
                    while (true) {
                        coroutineContext.ensureActive()
                        val count = input.read(buffer)
                        if (count <= 0) break
                        output.write(buffer, 0, count)
                        downloaded += count
                        onProgress((downloaded.toFloat() / total).coerceIn(0f, 1f))
                    }
                }
            }
        }
        if (part.length() != spec.sizeBytes) {
            part.delete()
            error("Неверный размер модели: ${part.length()} != ${spec.sizeBytes}")
        }
        if (!part.renameTo(target)) error("Не удалось сохранить модель")
        onProgress(1f)
        target
    }

    fun delete(spec: ModelSpec) {
        modelFile(spec).delete()
        partFile(spec).delete()
    }
}
