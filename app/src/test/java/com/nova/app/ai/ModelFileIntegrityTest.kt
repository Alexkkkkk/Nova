package com.nova.app.ai

import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelFileIntegrityTest {
    @Test
    fun acceptsOnlyGgufMagicWithinSizeLimit() {
        val directory = Files.createTempDirectory("nova-gguf-test").toFile()
        try {
            val goodBytes = ByteArray(1_048_576).apply {
                this[0] = 0x47; this[1] = 0x47; this[2] = 0x55; this[3] = 0x46
            }
            val badBytes = goodBytes.copyOf().apply { this[0] = 0 }
            val good = File(directory, "good.gguf").apply { writeBytes(goodBytes) }
            val badMagic = File(directory, "bad.gguf").apply { writeBytes(badBytes) }
            val tooLarge = File(directory, "large.gguf").apply { writeBytes(goodBytes) }

            assertTrue(ModelFileIntegrity.isGguf(good, maxBytes = goodBytes.size.toLong()))
            assertFalse(ModelFileIntegrity.isGguf(badMagic))
            assertFalse(ModelFileIntegrity.isGguf(tooLarge, maxBytes = goodBytes.size - 1L))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun validatesBundledModelAgainstExactSizeAndHash() {
        val directory = Files.createTempDirectory("nova-model-hash").toFile()
        try {
            val file = File(directory, "model.gguf").apply { writeText("verified model") }
            val expectedHash = ModelFileIntegrity.sha256(file)

            assertTrue(ModelFileIntegrity.isBundledModel(file, file.length(), expectedHash))
            assertFalse(ModelFileIntegrity.isBundledModel(file, file.length() + 1, expectedHash))
            assertFalse(ModelFileIntegrity.isBundledModel(file, file.length(), "0".repeat(64)))
        } finally {
            directory.deleteRecursively()
        }
    }

    @Test
    fun boundedCopyAcceptsAtLimit() {
        val output = ByteArrayOutputStream()
        val copied = ModelFileIntegrity.copyBounded(ByteArrayInputStream(byteArrayOf(1, 2, 3)), output, 3)

        assertEquals(3L, copied)
        assertEquals(3, output.size())
    }

    @Test(expected = IOException::class)
    fun boundedCopyRejectsOversizedInput() {
        ModelFileIntegrity.copyBounded(ByteArrayInputStream(ByteArray(5)), ByteArrayOutputStream(), 4)
    }

    @Test
    fun replacementPreservesCompleteNewFile() {
        val directory = Files.createTempDirectory("nova-atomic-model").toFile()
        try {
            val target = File(directory, "model.gguf").apply { writeText("old") }
            val part = File(directory, "model.gguf.part").apply { writeText("new") }

            ModelFileIntegrity.replaceAtomically(part, target)

            assertEquals("new", target.readText())
            assertFalse(part.exists())
        } finally {
            directory.deleteRecursively()
        }
    }
}
