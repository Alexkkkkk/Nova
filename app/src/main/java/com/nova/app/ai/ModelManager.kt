package com.nova.app.ai

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.MessageDigest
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

    fun isDownloaded(spec: ModelSpec): Boolean = modelFile(spec).let { file ->
        file.isFile && file.length() == spec.sizeBytes &&
            (spec.sha256 == null || sha256(file).equals(spec.sha256, ignoreCase = true))
    }

    suspend fun download(spec: ModelSpec, onProgress: (Float) -> Unit): File = withContext(Dispatchers.IO) {
        if (isDownloaded(spec)) { onProgress(1f); return@withContext modelFile(spec) }
        val target = modelFile(spec)
        val part = partFile(spec)
        var offset = if (part.isFile) part.length() else 0L

        // A previous attempt may have downloaded the entire file but failed before
        // promotion. Verify it locally instead of issuing an invalid Range at EOF.
        if (offset == spec.sizeBytes) {
            val completePartIsValid = spec.sha256?.let { sha256(part).equals(it, ignoreCase = true) } ?: true
            if (completePartIsValid) {
                if (target.exists() && !target.delete()) error("Не удалось заменить повреждённую модель")
                if (!part.renameTo(target)) error("Не удалось сохранить модель")
                onProgress(1f)
                return@withContext target
            }
            part.delete()
            offset = 0L
        } else if (offset > spec.sizeBytes) {
            part.delete()
            offset = 0L
        }

        val required = (spec.sizeBytes * 1.20).toLong()
        if (modelsDir.usableSpace < required) {
            error("Недостаточно места: нужно примерно ${required / 1_000_000} МБ")
        }
        val request = Request.Builder().url(spec.downloadUrl).apply {
            if (offset > 0) header("Range", "bytes=$offset-")
        }.build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) error("HTTP ${response.code}")
            val body = response.body
            val resumed = offset > 0 && response.code == 206
            if (response.code == 206 && !resumed) {
                part.delete()
                error("Сервер вернул частичный ответ без корректного Range-запроса.")
            }
            if (offset > 0 && !resumed) { part.delete(); offset = 0L }
            if (resumed && response.header("Content-Range")?.startsWith("bytes $offset-") != true) {
                part.delete()
                error("Сервер вернул некорректный Content-Range; загрузка начата заново.")
            }
            val serverLength = body.contentLength()
            if (serverLength > 0 && offset + serverLength != spec.sizeBytes && response.code == 200) {
                error("Размер модели на сервере не совпадает: ${serverLength} != ${spec.sizeBytes}")
            }
            val total = if (serverLength > 0) offset + serverLength else spec.sizeBytes
            body.byteStream().use { input ->
                FileOutputStream(part, resumed).use { output ->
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
            val actualSize = part.length()
            part.delete()
            error("Неверный размер модели: $actualSize != ${spec.sizeBytes}")
        }
        spec.sha256?.let { expected ->
            val actual = sha256(part)
            if (!actual.equals(expected, ignoreCase = true)) {
                part.delete()
                error("SHA-256 модели не совпадает с доверенным значением; файл удалён.")
            }
        }
        if (target.exists() && !target.delete()) error("Не удалось заменить повреждённую модель")
        if (!part.renameTo(target)) error("Не удалось сохранить модель")
        onProgress(1f)
        target
    }

    fun delete(spec: ModelSpec) {
        modelFile(spec).delete()
        partFile(spec).delete()
    }

    private fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}
