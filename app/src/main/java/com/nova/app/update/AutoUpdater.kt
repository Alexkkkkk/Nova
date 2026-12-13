package com.nova.app.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.File

/**
 * Автообновление: проверяет последний GitHub Release,
 * скачивает APK и запускает установку.
 */
object AutoUpdater {

    private const val REPO = "Alexkkkkk/Nova"
    private const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"

    private val client = OkHttpClient()

    data class UpdateInfo(
        val tagName: String,
        val versionName: String,
        val apkUrl: String,
        val releaseNotes: String?
    )

    /** Возвращает информацию об обновлении или null, если версия актуальна. */
    suspend fun checkUpdate(currentVersionName: String): UpdateInfo? =
        withContext(Dispatchers.IO) {
            runCatching {
                val request = Request.Builder()
                    .url(API_URL)
                    .header("Accept", "application/vnd.github+json")
                    .build()

                client.newCall(request).execute().use { response ->
                    if (!response.isSuccessful) return@withContext null
                    val body = response.body?.string() ?: return@withContext null
                    val json = JSONObject(body)

                    val latest = json.optString("tag_name").removePrefix("v")
                    if (compareVersions(latest, currentVersionName) <= 0) return@withContext null

                    val assets = json.optJSONArray("assets") ?: return@withContext null
                    val apk = (0 until assets.length())
                        .map { assets.getJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".apk") }
                        ?: return@withContext null

                    UpdateInfo(
                        tagName = json.optString("tag_name"),
                        versionName = latest,
                        apkUrl = apk.optString("browser_download_url"),
                        releaseNotes = json.optString("body").takeIf { it.isNotBlank() }
                    )
                }
            }.getOrNull()
        }

    /** Семантическое сравнение версий вида "0.2.1". */
    fun compareVersions(a: String, b: String): Int {
        val pa = a.split('.').map { it.trim().toIntOrNull() ?: 0 }
        val pb = b.split('.').map { it.trim().toIntOrNull() ?: 0 }
        for (i in 0 until maxOf(pa.size, pb.size)) {
            val x = pa.getOrElse(i) { 0 }
            val y = pb.getOrElse(i) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    /** Скачивает APK в кеш приложения и возвращает файл. */
    suspend fun downloadApk(url: String, context: Context): File =
        withContext(Dispatchers.IO) {
            val dir = File(context.cacheDir, "updates").apply { mkdirs() }
            val target = File(dir, "nova-update.apk")

            val request = Request.Builder().url(url).build()
            client.newCall(request).execute().use { response ->
                check(response.isSuccessful) { "Не удалось скачать APK: HTTP ${response.code}" }
                val source = response.body?.byteStream()
                    ?: error("Пустой ответ при скачивании APK")
                source.use { input ->
                    target.outputStream().use { output -> input.copyTo(output) }
                }
            }
            target
        }

    /** Запускает установку скачанного APK. */
    fun installApk(context: Context, apk: File) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            !context.packageManager.canRequestPackageInstalls()
        ) {
            // Нет разрешения на установку из неизвестных источников — просим пользователя
            context.startActivity(
                Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                )
            )
            return
        }
        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apk
        )
        val intent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or
                    Intent.FLAG_ACTIVITY_NEW_TASK
            )
        }
        context.startActivity(intent)
    }
}
