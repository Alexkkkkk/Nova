package com.nova.app.ai

import java.io.File
import java.io.InputStream
import java.io.OutputStream
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/** Validation helpers for packaged and user-imported local model files. */
object ModelFileIntegrity {
    const val BUNDLED_MODEL_SIZE_BYTES = 491_400_032L
    const val BUNDLED_MODEL_SHA256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
    const val MAX_IMPORTED_MODEL_BYTES = 4L * 1024L * 1024L * 1024L
    private const val MIN_GGUF_BYTES = 1_048_576L
    private val GGUF_MAGIC = byteArrayOf(0x47, 0x47, 0x55, 0x46)
    private data class VerifiedStamp(val length: Long, val lastModified: Long)
    private val verifiedBundledFiles = ConcurrentHashMap<String, VerifiedStamp>()

    fun isBundledModel(file: File): Boolean {
        if (!file.isFile || file.length() != BUNDLED_MODEL_SIZE_BYTES) return false
        val stamp = VerifiedStamp(file.length(), file.lastModified())
        val key = file.absolutePath
        if (verifiedBundledFiles[key] == stamp) return true
        val valid = runCatching {
            sha256(file).equals(BUNDLED_MODEL_SHA256, ignoreCase = true)
        }.getOrDefault(false)
        if (valid) verifiedBundledFiles[key] = stamp
        else verifiedBundledFiles.remove(key)
        return valid
    }

    internal fun isBundledModel(file: File, expectedSize: Long, expectedSha256: String): Boolean =
        file.isFile && file.length() == expectedSize && sha256(file).equals(expectedSha256, ignoreCase = true)

    fun isGguf(file: File, maxBytes: Long = MAX_IMPORTED_MODEL_BYTES): Boolean {
        if (!file.isFile || file.length() !in MIN_GGUF_BYTES..maxBytes) return false
        return runCatching {
            file.inputStream().use { input ->
                val magic = ByteArray(GGUF_MAGIC.size)
                input.read(magic) == magic.size && magic.contentEquals(GGUF_MAGIC)
            }
        }.getOrDefault(false)
    }

    fun sha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().buffered().use { input ->
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                digest.update(buffer, 0, count)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(Locale.ROOT, it.toInt() and 0xff) }
    }

    /** Copies at most [maxBytes], failing before an oversized provider exhausts app storage. */
    @Throws(IOException::class)
    fun copyBounded(input: InputStream, output: OutputStream, maxBytes: Long): Long {
        require(maxBytes > 0L)
        val buffer = ByteArray(64 * 1024)
        var total = 0L
        while (true) {
            val count = input.read(buffer)
            if (count < 0) return total
            if (count == 0) continue
            if (total > maxBytes - count) throw IOException("Размер модели превышает лимит ${maxBytes} байт")
            output.write(buffer, 0, count)
            total += count
        }
    }

    /** Same-directory replacement; the previous valid file survives a failed move. */
    @Throws(IOException::class)
    fun replaceAtomically(source: File, target: File) {
        try {
            Files.move(
                source.toPath(), target.toPath(),
                StandardCopyOption.ATOMIC_MOVE,
                StandardCopyOption.REPLACE_EXISTING
            )
        } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
            Files.move(source.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }
}
