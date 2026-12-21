package com.nova.app.agent

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * Runs a deliberately small, read-only set of diagnostic commands in Nova's
 * private workspace. Commands are passed directly to ProcessBuilder; no shell
 * is involved, so shell operators, substitutions and command chaining cannot run.
 */
class AgentExecutor(private val root: File) {
    data class Result(val exitCode: Int, val output: String, val timedOut: Boolean = false)

    @Volatile
    private var activeProcess: Process? = null

    suspend fun run(command: String, timeoutSeconds: Long = DEFAULT_TIMEOUT_SECONDS): Result =
        withContext(Dispatchers.IO) {
            require(command.length <= MAX_COMMAND_CHARS) { "Команда слишком длинная." }
            require(timeoutSeconds in 1L..MAX_TIMEOUT_SECONDS) { "Недопустимый тайм-аут команды." }

            val args = parseCommand(command)
            val executable = args.first()
            require(executable in ALLOWED_COMMANDS) {
                "Команда '$executable' запрещена. Разрешены: ${ALLOWED_COMMANDS.sorted().joinToString(", ")}."
            }
            validateArguments(args.drop(1))

            if (!root.exists() && !root.mkdirs()) {
                error("Не удалось создать рабочую папку Nova.")
            }
            val workspace = root.canonicalFile
            require(workspace.isDirectory) { "Рабочий путь Nova не является папкой." }

            val process = ProcessBuilder(args)
                .directory(workspace)
                .redirectErrorStream(true)
                .start()
            activeProcess = process
            val output = StringBuilder()
            val reader = Thread {
                process.inputStream.bufferedReader().useLines { lines ->
                    lines.forEach { line ->
                        synchronized(output) {
                            if (output.length < MAX_OUTPUT_CHARS) {
                                val remaining = MAX_OUTPUT_CHARS - output.length
                                output.append(line.take(remaining.coerceAtLeast(0)))
                                if (output.length < MAX_OUTPUT_CHARS) output.append('\n')
                            }
                        }
                    }
                }
            }.apply { isDaemon = true; start() }

            try {
                val deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(timeoutSeconds)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val remaining = deadline - System.nanoTime()
                    if (remaining <= 0L) {
                        terminate(process)
                        reader.join(1_000L)
                        return@withContext Result(
                            -1,
                            outputSnapshot(output) + "\nКоманда остановлена по тайм-ауту.",
                            true
                        )
                    }
                    if (process.waitFor(minOf(remaining, TimeUnit.MILLISECONDS.toNanos(200)), TimeUnit.NANOSECONDS)) {
                        reader.join(1_000L)
                        val text = outputSnapshot(output)
                        val capped = if (text.length >= MAX_OUTPUT_CHARS) "$text\n[Вывод обрезан]" else text
                        return@withContext Result(process.exitValue(), capped)
                    }
                }
                @Suppress("UNREACHABLE_CODE")
                Result(-1, "")
            } catch (cancelled: CancellationException) {
                terminate(process)
                reader.join(1_000L)
                throw cancelled
            } finally {
                if (activeProcess === process) activeProcess = null
                if (process.isAlive) terminate(process)
            }
        }

    fun cancel() {
        activeProcess?.let(::terminate)
    }

    private fun parseCommand(command: String): List<String> {
        val trimmed = command.trim()
        require(trimmed.isNotEmpty()) { "Укажите команду после /run." }
        // Intentionally support simple whitespace-separated arguments only.
        // Quotes and shell metacharacters are rejected rather than interpreted.
        require(trimmed.all { it.isLetterOrDigit() || it in " _-./:@+=," }) {
            "Недопустимые символы. /run поддерживает только простые аргументы без shell-синтаксиса."
        }
        val args = trimmed.split(Regex("\\s+"))
        require(args.size <= MAX_ARGUMENTS) { "Слишком много аргументов." }
        return args
    }

    private fun validateArguments(arguments: List<String>) {
        for (arg in arguments) {
            require(arg.length <= MAX_ARGUMENT_CHARS) { "Аргумент слишком длинный." }
            // Prevent path traversal and absolute-path reads outside the workspace.
            if (arg.startsWith("-")) {
                // Options such as grep --file=/absolute/path must not bypass path checks.
                require(!arg.contains('/') && !arg.contains("..")) {
                    "Пути в параметрах команд запрещены."
                }
            } else if (arg.contains('/') || arg == "." || arg == "..") {
                require(!arg.startsWith("/") && arg.split('/').none { it == ".." }) {
                    "Доступ разрешён только к файлам внутри рабочей папки Nova."
                }
            }
        }
    }

    private fun outputSnapshot(output: StringBuilder): String =
        synchronized(output) { output.toString().trim() }

    private fun terminate(process: Process) {
        process.destroy()
        try {
            if (!process.waitFor(250, TimeUnit.MILLISECONDS)) process.destroyForcibly()
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            process.destroyForcibly()
        }
    }

    private companion object {
        val ALLOWED_COMMANDS = setOf("pwd", "ls", "cat", "head", "tail", "wc", "grep")
        const val DEFAULT_TIMEOUT_SECONDS = 30L
        const val MAX_TIMEOUT_SECONDS = 120L
        const val MAX_COMMAND_CHARS = 2_048
        const val MAX_ARGUMENTS = 32
        const val MAX_ARGUMENT_CHARS = 512
        const val MAX_OUTPUT_CHARS = 64 * 1024
    }
}
