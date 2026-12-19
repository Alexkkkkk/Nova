package com.nova.app

import android.content.Context
import android.os.Build
import com.nova.app.data.SettingsRepository
import com.nova.app.network.GitHubClient
import java.io.File
import java.io.PrintWriter
import java.io.StringWriter
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Crash reporting without a third-party service.
 *
 * The crash is first written locally because the process is already failing. On
 * the next launch, a background thread sends the redacted report to GitHub only
 * when the user has connected GitHub in Nova settings.
 */
object CrashReporter {
    private const val REPORT_FILE = "pending-crash-report.txt"
    private const val OWNER = "Alexkkkkk"
    private const val REPOSITORY = "Nova"
    private const val MAX_REPORT_CHARS = 20_000
    private val installed = AtomicBoolean(false)

    fun install(context: Context) {
        if (!installed.compareAndSet(false, true)) return
        val appContext = context.applicationContext
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { thread, throwable ->
            runCatching { writeReport(appContext, thread, throwable) }
            previous?.uncaughtException(thread, throwable)
        }
    }

    fun sendPending(context: Context) {
        val appContext = context.applicationContext
        Thread {
            runCatching {
                val reportFile = File(appContext.filesDir, REPORT_FILE)
                if (!reportFile.isFile || reportFile.length() == 0L) return@runCatching
                val settings = SettingsRepository.get(appContext)
                val token = settings.githubToken.trim()
                if (token.isBlank()) return@runCatching

                val report = reportFile.readText(Charsets.UTF_8).take(MAX_REPORT_CHARS)
                GitHubClient().createIssue(
                    token = token,
                    owner = OWNER,
                    repository = REPOSITORY,
                    title = "Crash report: Nova ${appVersion(appContext)} on ${Build.MODEL.orUnknown()}",
                    body = report
                )
                reportFile.delete()
            }
        }.apply {
            name = "Nova-CrashReporter"
            isDaemon = true
            start()
        }
    }

    private fun writeReport(context: Context, thread: Thread, throwable: Throwable) {
        val report = buildString {
            appendLine("## Nova crash report")
            appendLine()
            appendLine("- App version: ${appVersion(context)}")
            appendLine("- Device: ${Build.MANUFACTURER.orUnknown()} ${Build.MODEL.orUnknown()}")
            appendLine("- Android: ${Build.VERSION.RELEASE.orUnknown()} (API ${Build.VERSION.SDK_INT})")
            appendLine("- ABI: ${Build.SUPPORTED_ABIS.firstOrNull().orUnknown()}")
            appendLine("- Thread: ${thread.name.take(120)}")
            appendLine()
            appendLine("### Last runtime checkpoint")
            appendLine("```")
            appendLine(RuntimeDiagnostics.format(context))
            appendLine("```")
            appendLine()
            appendLine("### Stack trace")
            appendLine("```")
            appendLine(redact(stackTrace(throwable)).take(MAX_REPORT_CHARS))
            appendLine("```")
            appendLine()
            appendLine("This report was collected locally and uploaded by Nova after the next launch.")
            appendLine("Chat messages and model contents are not included.")
        }
        val target = File(context.filesDir, REPORT_FILE)
        val temporary = File(context.filesDir, "$REPORT_FILE.tmp")
        temporary.writeText(report.take(MAX_REPORT_CHARS), Charsets.UTF_8)
        if (!temporary.renameTo(target)) {
            target.writeText(report.take(MAX_REPORT_CHARS), Charsets.UTF_8)
            temporary.delete()
        }
    }

    private fun stackTrace(throwable: Throwable): String = StringWriter().also {
        throwable.printStackTrace(PrintWriter(it))
    }.toString()

    private fun redact(value: String): String = value
        .replace(
            Regex("(?i)(authorization|bearer|token|api[_-]?key|password|secret)\\s*[:=]\\s*[^\\s,;]+"),
            "$1=[REDACTED]"
        )
        .replace(Regex("gh[pousr]_[A-Za-z0-9_\\-]+"), "[GITHUB_TOKEN_REDACTED]")

    private fun appVersion(context: Context): String = runCatching {
        @Suppress("DEPRECATION")
        context.packageManager.getPackageInfo(context.packageName, 0).versionName
    }.getOrNull().orUnknown()

    private fun String?.orUnknown(): String = this?.takeIf { it.isNotBlank() } ?: "unknown"
}
