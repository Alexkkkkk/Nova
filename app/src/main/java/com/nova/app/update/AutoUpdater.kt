package com.nova.app.update

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.SharedFlow
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.File
import java.io.FileOutputStream
import java.io.IOException
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/** Проверка GitHub-релизов, безопасная загрузка и передача APK системному установщику. */
object AutoUpdater {
    private const val REPO = "Alexkkkkk/Nova"
    private const val API_URL = "https://api.github.com/repos/$REPO/releases/latest"
    // Nova содержит встроенную GGUF-модель: текущий release APK около 1.14 ГБ.
    // Лимит оставлен только как защита от явно ошибочного ответа CDN, но не
    // должен блокировать штатные релизы с моделью.
    private const val MAX_APK_SIZE_BYTES = 2L * 1024L * 1024L * 1024L
    private const val INSTALL_PREFS = "nova_update_install"
    private const val KEY_EXPECTED_SESSION = "expected_session"
    private const val KEY_RESULT_SESSION = "result_session"
    private const val KEY_RESULT_STATUS = "result_status"
    private const val KEY_RESULT_MESSAGE = "result_message"

    private val client = OkHttpClient.Builder()
        // Релизный APK содержит GGUF-модель и весит около 1 ГБ. Тайм-аут
        // должен учитывать медленный мобильный интернет и паузы CDN GitHub.
        .connectTimeout(60, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.MINUTES)
        .callTimeout(30, TimeUnit.MINUTES)
        .build()

    data class UpdateInfo(
        val tagName: String,
        val versionName: String,
        val apkUrl: String,
        val releaseNotes: String?,
        val apkSizeBytes: Long?,
        val sha256: String
    )

    data class DownloadProgress(val downloadedBytes: Long, val totalBytes: Long?) {
        val fraction: Float?
            get() = totalBytes?.takeIf { it > 0L }
                ?.let { (downloadedBytes.toFloat() / it).coerceIn(0f, 1f) }
    }

    data class InstallResult(val sessionId: Int, val status: Int, val statusMessage: String?)

    private val mutableInstallResults = MutableSharedFlow<InstallResult>(replay = 1, extraBufferCapacity = 1)
    val installResults: SharedFlow<InstallResult> = mutableInstallResults.asSharedFlow()

    /** Allows the UI to cancel both the coroutine and the underlying OkHttp call. */
    class DownloadControl {
        @Volatile
        private var cancelled = false

        @Volatile
        private var activeCall: Call? = null

        val isCancelled: Boolean
            get() = cancelled

        @Synchronized
        internal fun attach(call: Call) {
            activeCall = call
            if (cancelled) call.cancel()
        }

        @Synchronized
        internal fun detach(call: Call) {
            if (activeCall === call) activeCall = null
        }

        @Synchronized
        fun cancel() {
            cancelled = true
            activeCall?.cancel()
        }
    }

    /** Returns the latest stable GitHub release, or null when the installed version is current. */
    suspend fun checkUpdate(currentVersionName: String): UpdateInfo? =
        withContext(Dispatchers.IO) {
            val request = Request.Builder()
                .url(API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("X-GitHub-Api-Version", "2022-11-28")
                .header("User-Agent", "Nova-Android-Updater")
                .build()

            client.newCall(request).execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("GitHub вернул ошибку при проверке обновлений (HTTP ${response.code}).")
                }
                val json = JSONObject(response.body?.string()
                    ?: throw IOException("GitHub вернул пустой ответ при проверке обновлений."))
                val tag = json.optString("tag_name").takeIf { it.isNotBlank() }
                    ?: throw IOException("У последнего релиза GitHub отсутствует номер версии.")
                val latestVersion = tag.removePrefix("v").removePrefix("V")
                if (compareVersions(latestVersion, currentVersionName) <= 0) return@withContext null

                val assets = json.optJSONArray("assets")
                    ?: throw IOException("В последнем релизе GitHub не найден список файлов APK.")
                val apkAsset = (0 until assets.length())
                    .map { assets.getJSONObject(it) }
                    .filter { it.optString("name").endsWith(".apk", ignoreCase = true) }
                    .firstOrNull { it.optString("name") == "Nova-$latestVersion.apk" }
                    ?: (0 until assets.length())
                        .map { assets.getJSONObject(it) }
                        .firstOrNull { it.optString("name").endsWith(".apk", ignoreCase = true) }
                    ?: throw IOException("В релизе Nova v$latestVersion не найден APK.")

                val downloadUrl = apkAsset.optString("browser_download_url")
                val parsedUrl = Uri.parse(downloadUrl)
                if (parsedUrl.scheme != "https" || parsedUrl.host != "github.com") {
                    throw IOException("Ссылка на APK в релизе не прошла проверку безопасности.")
                }

                val size = apkAsset.optLong("size", -1L).takeIf { it > 0L }
                val digestValue = apkAsset.optString("digest").takeIf { it.isNotBlank() && it != "null" }
                val digest = if (digestValue != null) {
                    parseGitHubSha256Digest(digestValue)
                } else {
                    val checksumAsset = (0 until assets.length())
                        .map { assets.getJSONObject(it) }
                        .firstOrNull { it.optString("name") == "${apkAsset.optString("name")}.sha256" }
                        ?: throw IOException("В релизе нет SHA-256 для APK; обновление остановлено.")
                    val checksumUrl = checksumAsset.optString("browser_download_url")
                    val parsedChecksumUrl = Uri.parse(checksumUrl)
                    if (parsedChecksumUrl.scheme != "https" || parsedChecksumUrl.host != "github.com") {
                        throw IOException("Ссылка на checksum APK не прошла проверку безопасности.")
                    }
                    val checksumRequest = Request.Builder()
                        .url(checksumUrl)
                        .header("User-Agent", "Nova-Android-Updater")
                        .build()
                    client.newCall(checksumRequest).execute().use { checksumResponse ->
                        if (!checksumResponse.isSuccessful) {
                            throw IOException("Не удалось получить SHA-256 APK (HTTP ${checksumResponse.code}).")
                        }
                        val checksumBody = checksumResponse.body
                            ?: throw IOException("GitHub вернул пустой SHA-256-файл.")
                        if (checksumBody.contentLength() > 4096L) {
                            throw IOException("Файл SHA-256 имеет недопустимый размер.")
                        }
                        parseSha256Checksum(checksumBody.string(), apkAsset.optString("name"))
                    }
                }

                UpdateInfo(
                    tagName = tag,
                    versionName = latestVersion,
                    apkUrl = downloadUrl,
                    releaseNotes = json.optString("body")
                        .takeIf { it.isNotBlank() && it != "null" },
                    apkSizeBytes = size,
                    sha256 = digest
                )
            }
        }

    /** Compares numeric versions such as 0.2.3 and 0.2.10; malformed tags are rejected. */
    fun compareVersions(a: String, b: String): Int {
        val left = parseVersion(a)
        val right = parseVersion(b)
        for (index in 0 until maxOf(left.size, right.size)) {
            val x = left.getOrElse(index) { 0 }
            val y = right.getOrElse(index) { 0 }
            if (x != y) return x.compareTo(y)
        }
        return 0
    }

    private fun parseVersion(version: String): List<Int> {
        val normalized = version.removePrefix("v").removePrefix("V")
        if (!normalized.matches(Regex("\\d+(?:\\.\\d+){0,3}"))) {
            throw IOException("Некорректный номер версии Nova: $version")
        }
        return normalized.split('.').map { it.toIntOrNull() ?: throw IOException("Некорректный номер версии Nova: $version") }
    }

    /**
     * Space needed while preserving the previous verified APK until the replacement
     * has passed checksum and package verification. The old file is not always the
     * same size as the new release, so reserving 2x the new APK can reject valid
     * updates unnecessarily.
     */
    internal fun requiredDownloadSpaceBytes(
        apkSizeBytes: Long?,
        existingTargetBytes: Long,
        reserveBytes: Long = 100L * 1024L * 1024L
    ): Long? {
        val apkBytes = apkSizeBytes?.takeIf { it > 0L } ?: return null
        return try {
            Math.addExact(
                Math.addExact(apkBytes, existingTargetBytes.coerceAtLeast(0L)),
                reserveBytes.coerceAtLeast(0L)
            )
        } catch (_: ArithmeticException) {
            Long.MAX_VALUE
        }
    }

    private fun requireAvailableDownloadSpace(directory: File, apkSizeBytes: Long?, existingTargetBytes: Long) {
        val required = requiredDownloadSpaceBytes(apkSizeBytes, existingTargetBytes) ?: return
        if (directory.usableSpace < required) {
            throw IOException(
                "Недостаточно свободного места для обновления: нужно около " +
                    "${required / (1024L * 1024L)} МБ"
            )
        }
    }

    /** Downloads to a temporary file, checks size/hash/package/version, then atomically promotes it. */
    suspend fun downloadApk(
        info: UpdateInfo,
        context: Context,
        control: DownloadControl,
        onProgress: (DownloadProgress) -> Unit
    ): File = withContext(Dispatchers.IO) {
        val directory = File(context.cacheDir, "updates")
        if (!directory.exists() && !directory.mkdirs()) {
            throw IOException("Не удалось создать каталог для загруженного обновления.")
        }
        val safeVersion = info.versionName.replace('.', '_')
        val temporaryFile = File(directory, "Nova-$safeVersion.apk.part")
        val targetFile = File(directory, "Nova-$safeVersion.apk")
        temporaryFile.delete()
        requireAvailableDownloadSpace(directory, info.apkSizeBytes, targetFile.length())
        var completed = false
        val request = Request.Builder()
            .url(info.apkUrl)
            .header("Accept", "application/octet-stream")
            .header("User-Agent", "Nova-Android-Updater")
            .build()
        val call = client.newCall(request)
        control.attach(call)

        try {
            call.execute().use { response ->
                if (!response.isSuccessful) {
                    throw IOException("Не удалось скачать APK (HTTP ${response.code}).")
                }
                val body = response.body ?: throw IOException("GitHub вернул пустой файл APK.")
                val responseSize = body.contentLength().takeIf { it > 0L }
                val expectedSize = info.apkSizeBytes ?: responseSize
                if (info.apkSizeBytes != null && responseSize != null && info.apkSizeBytes != responseSize) {
                    throw IOException("Размер загружаемого APK не совпадает с размером файла в релизе.")
                }
                if (expectedSize != null && expectedSize > MAX_APK_SIZE_BYTES) {
                    throw IOException("Размер APK превышает допустимый предел загрузки.")
                }
                // Recheck using the response size: GitHub metadata may omit the asset size.
                // Keep the previous verified APK until the new download passes hash and package checks.
                requireAvailableDownloadSpace(directory, expectedSize, targetFile.length())

                val digest = MessageDigest.getInstance("SHA-256")
                val input = BufferedInputStream(body.byteStream())
                val output = BufferedOutputStream(FileOutputStream(temporaryFile))
                var downloadedBytes = 0L
                var lastReportedBytes = 0L
                var lastReportedAt = 0L
                val buffer = ByteArray(64 * 1024)
                try {
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (control.isCancelled) throw kotlinx.coroutines.CancellationException("Загрузка отменена")
                        val count = input.read(buffer)
                        if (count < 0) break
                        downloadedBytes += count
                        if (downloadedBytes > MAX_APK_SIZE_BYTES) {
                            throw IOException("Размер APK превышает допустимый предел загрузки.")
                        }
                        output.write(buffer, 0, count)
                        digest.update(buffer, 0, count)

                        val now = System.currentTimeMillis()
                        if (downloadedBytes - lastReportedBytes >= 256 * 1024L ||
                            now - lastReportedAt >= 250L || downloadedBytes == expectedSize
                        ) {
                            val progress = DownloadProgress(downloadedBytes, expectedSize)
                            withContext(Dispatchers.Main.immediate) { onProgress(progress) }
                            lastReportedBytes = downloadedBytes
                            lastReportedAt = now
                        }
                    }
                    output.flush()
                } finally {
                    runCatching { input.close() }
                    runCatching { output.close() }
                }

                if (expectedSize != null && downloadedBytes != expectedSize) {
                    throw IOException("Загрузка завершилась не полностью: получено $downloadedBytes из $expectedSize байт.")
                }
                val actualDigest = digest.digest().toHex()
                if (!actualDigest.equals(info.sha256, ignoreCase = true)) {
                    throw IOException("Контрольная сумма APK не совпала; файл удалён из соображений безопасности.")
                }
                verifyApk(context, temporaryFile, info.versionName)
                withContext(Dispatchers.Main.immediate) {
                    onProgress(DownloadProgress(downloadedBytes, expectedSize ?: downloadedBytes))
                }
            }

            if (targetFile.exists() && !targetFile.delete()) {
                throw IOException("Не удалось заменить ранее загруженный APK.")
            }
            if (!temporaryFile.renameTo(targetFile)) {
                temporaryFile.copyTo(targetFile, overwrite = true)
                if (!temporaryFile.delete()) temporaryFile.deleteOnExit()
            }
            completed = true
            targetFile
        } catch (cancelled: kotlinx.coroutines.CancellationException) {
            throw cancelled
        } catch (error: IOException) {
            if (control.isCancelled) throw kotlinx.coroutines.CancellationException("Загрузка отменена")
            throw error
        } finally {
            control.detach(call)
            if (!completed) temporaryFile.delete()
        }
    }

    /** True only after the user explicitly trusts Nova as an app installation source. */
    fun canRequestPackageInstalls(context: Context): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.O || context.packageManager.canRequestPackageInstalls()

    fun createUnknownSourcesSettingsIntent(context: Context): Intent =
        Intent(
            Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
            Uri.fromParts("package", context.packageName, null)
        )

    /** Stages a verified APK in PackageInstaller and requires Android's user confirmation. */
    suspend fun installApk(context: Context, apk: File, expectedVersionName: String): Int =
        withContext(Dispatchers.IO) {
            if (!canRequestPackageInstalls(context)) {
                throw SecurityException("Разрешите Nova устанавливать обновления в системных настройках Android.")
            }
            if (!apk.isFile || apk.length() <= 0L) throw IOException("Файл обновления не найден или пуст.")
            verifyApk(context, apk, expectedVersionName)

            val installer = context.packageManager.packageInstaller
            val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
                .apply {
                    setAppPackageName(context.packageName)
                    setSize(apk.length())
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                        setInstallReason(PackageManager.INSTALL_REASON_USER)
                    }
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                        setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
                    }
                }

            val sessionId = installer.createSession(params)
            try {
                installer.openSession(sessionId).use { session ->
                    apk.inputStream().buffered().use { input ->
                        session.openWrite("base.apk", 0L, apk.length()).use { output ->
                            input.copyTo(output, 64 * 1024)
                            session.fsync(output)
                        }
                    }

                    val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0
                    val statusIntent = Intent(context, PackageInstallStatusReceiver::class.java)
                    val statusPendingIntent = PendingIntent.getBroadcast(
                        context,
                        sessionId,
                        statusIntent,
                        flags
                    )
                    context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
                        .putInt(KEY_EXPECTED_SESSION, sessionId)
                        .remove(KEY_RESULT_SESSION)
                        .remove(KEY_RESULT_STATUS)
                        .remove(KEY_RESULT_MESSAGE)
                        .apply()
                    session.commit(statusPendingIntent.intentSender)
                }
                sessionId
            } catch (error: Exception) {
                runCatching { installer.abandonSession(sessionId) }
                context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE).edit()
                    .remove(KEY_EXPECTED_SESSION)
                    .apply()
                throw error
            }
        }

    /** Consumes the latest PackageInstaller result once, matching the active session. */
    fun consumeInstallResult(context: Context): InstallResult? {
        val preferences = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
        val expectedSession = preferences.getInt(KEY_EXPECTED_SESSION, -1)
        val resultSession = preferences.getInt(KEY_RESULT_SESSION, -2)
        if (expectedSession < 0 || expectedSession != resultSession) return null

        val result = InstallResult(
            sessionId = resultSession,
            status = preferences.getInt(KEY_RESULT_STATUS, PackageInstaller.STATUS_FAILURE),
            statusMessage = preferences.getString(KEY_RESULT_MESSAGE, null)
        )
        preferences.edit()
            .remove(KEY_EXPECTED_SESSION)
            .remove(KEY_RESULT_SESSION)
            .remove(KEY_RESULT_STATUS)
            .remove(KEY_RESULT_MESSAGE)
            .apply()
        return result
    }

    internal fun publishInstallResult(context: Context, sessionId: Int, status: Int, message: String?) {
        val preferences = context.getSharedPreferences(INSTALL_PREFS, Context.MODE_PRIVATE)
        if (preferences.getInt(KEY_EXPECTED_SESSION, -1) != sessionId) return
        preferences.edit()
            .putInt(KEY_RESULT_SESSION, sessionId)
            .putInt(KEY_RESULT_STATUS, status)
            .putString(KEY_RESULT_MESSAGE, message)
            .apply()
        mutableInstallResults.tryEmit(InstallResult(sessionId, status, message))
    }

    fun installFailureMessage(result: InstallResult): String {
        val explanation = when (result.status) {
            PackageInstaller.STATUS_FAILURE_ABORTED -> "Установка отменена. Загруженный APK можно установить позже."
            PackageInstaller.STATUS_FAILURE_BLOCKED -> "Android заблокировал установку. Проверьте разрешение на установку приложений из Nova."
            PackageInstaller.STATUS_FAILURE_CONFLICT -> "APK несовместим с установленной версией или подписан другим ключом."
            PackageInstaller.STATUS_FAILURE_INCOMPATIBLE -> "Эта версия APK несовместима с устройством."
            PackageInstaller.STATUS_FAILURE_INVALID -> "Android отклонил APK как повреждённый или некорректный."
            PackageInstaller.STATUS_FAILURE_STORAGE -> "Недостаточно места для установки обновления."
            else -> "Android не смог установить обновление (код ${result.status})."
        }
        val details = result.statusMessage?.takeIf { it.isNotBlank() }
        return if (details == null) explanation else "$explanation\n$details"
    }

    private fun verifyApk(context: Context, apk: File, expectedVersionName: String) {
        @Suppress("DEPRECATION")
        val archiveFlags = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            PackageManager.GET_SIGNING_CERTIFICATES
        } else {
            @Suppress("DEPRECATION")
            PackageManager.GET_SIGNATURES
        }
        @Suppress("DEPRECATION")
        val archive = context.packageManager.getPackageArchiveInfo(apk.absolutePath, archiveFlags)
            ?: throw IOException("Скачанный файл не является корректным APK.")
        if (archive.packageName != context.packageName) {
            throw IOException("APK предназначен для другого приложения; установка остановлена.")
        }
        if (archive.versionName != expectedVersionName) {
            throw IOException("Версия внутри APK не совпадает с версией GitHub-релиза.")
        }
        @Suppress("DEPRECATION")
        val installed = context.packageManager.getPackageInfo(context.packageName, archiveFlags)
        if (longVersionCode(archive) <= longVersionCode(installed)) {
            throw IOException("Версия APK не новее установленной; обновление не требуется.")
        }
        if (!sameSigner(installed, archive)) {
            throw IOException(
                "APK подписан другим ключом. Удалите старую Nova и установите эту версию заново " +
                    "(данные приложения могут быть удалены Android)."
            )
        }
    }

    private fun sameSigner(installed: PackageInfo, archive: PackageInfo): Boolean {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val installedSigners = installed.signingInfo?.apkContentsSigners ?: return false
            val archiveSigners = archive.signingInfo?.apkContentsSigners ?: return false
            return installedSigners.contentEquals(archiveSigners)
        }
        @Suppress("DEPRECATION")
        val installedSignatures = installed.signatures ?: return false
        @Suppress("DEPRECATION")
        val archiveSignatures = archive.signatures ?: return false
        return installedSignatures.contentEquals(archiveSignatures)
    }

    @Suppress("DEPRECATION")
    private fun longVersionCode(packageInfo: PackageInfo): Long =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) packageInfo.longVersionCode
        else packageInfo.versionCode.toLong()

    private fun ByteArray.toHex(): String = joinToString(separator = "") {
        String.format(Locale.ROOT, "%02x", it.toInt() and 0xff)
    }

    internal fun parseGitHubSha256Digest(value: String): String {
        val digest = value.takeIf { it.startsWith("sha256:", ignoreCase = true) }
            ?.substringAfter(':')
            ?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
            ?: throw IOException("GitHub не вернул корректный SHA-256 APK; обновление остановлено.")
        return digest.lowercase(Locale.ROOT)
    }

    internal fun parseSha256Checksum(contents: String, expectedFileName: String): String {
        val line = contents.lineSequence().firstOrNull { it.isNotBlank() }
            ?: throw IOException("SHA-256-файл релиза пуст.")
        val parts = line.trim().split(Regex("\\s+"), limit = 2)
        val digest = parts.firstOrNull()?.takeIf { it.matches(Regex("[0-9a-fA-F]{64}")) }
            ?: throw IOException("SHA-256-файл релиза имеет неверный формат.")
        val namedFile = parts.getOrNull(1)?.trim()?.removePrefix("*")
            ?: throw IOException("В SHA-256-файле отсутствует имя APK.")
        if (namedFile != expectedFileName) {
            throw IOException("Имя APK в SHA-256-файле не совпадает с загружаемым APK.")
        }
        return digest.lowercase(Locale.ROOT)
    }
}
