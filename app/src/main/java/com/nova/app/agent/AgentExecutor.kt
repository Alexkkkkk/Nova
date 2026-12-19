package com.nova.app.agent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/** Executes explicit /run commands inside Nova's private app workspace. */
class AgentExecutor(private val root: File) {
    data class Result(val exitCode: Int, val output: String, val timedOut: Boolean = false)

    @Volatile
    private var activeProcess: Process? = null

    suspend fun run(command: String, timeoutSeconds: Long = 120L): Result = withContext(Dispatchers.IO) {
        root.mkdirs()
        val process = ProcessBuilder("sh", "-c", command)
            .directory(root)
            .redirectErrorStream(true)
            .start()
        activeProcess = process
        val output = StringBuilder()
        val reader = Thread {
            process.inputStream.bufferedReader().useLines { lines ->
                lines.forEach { line -> synchronized(output) { output.appendLine(line) } }
            }
        }.apply { isDaemon = true; start() }
        try {
            val finished = process.waitFor(timeoutSeconds, TimeUnit.SECONDS)
            if (!finished) {
                process.destroyForcibly()
                reader.join(1_000L)
                return@withContext Result(-1, output.toString().trim() + "\nКоманда остановлена по тайм-ауту.", true)
            }
            reader.join(1_000L)
            Result(process.exitValue(), output.toString().trim())
        } finally {
            activeProcess = null
            if (process.isAlive) process.destroyForcibly()
        }
    }

    fun cancel() {
        activeProcess?.destroyForcibly()
    }
}
