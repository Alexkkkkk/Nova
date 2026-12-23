package com.nova.app.ai

import androidx.test.core.app.ApplicationProvider
import android.content.Context
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class AiLayerCoordinatorTest {
    @Test
    fun healthCheckAcceptsBothSupportedModelContainers() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        context.filesDir.mkdirs()
        val coordinator = AiLayerCoordinator(context)
        val suffix = System.nanoTime().toString()
        val gguf = File(context.cacheDir, "health-" + suffix + ".gguf")
        val litert = File(context.cacheDir, "health-" + suffix + ".LITERTLM")
        val unknown = File(context.cacheDir, "health-" + suffix + ".bin")
        try {
            gguf.writeBytes(ByteArray(1_100_000).also {
                it[0] = 0x47
                it[1] = 0x47
                it[2] = 0x55
                it[3] = 0x46
            })
            litert.writeBytes(ByteArray(1_100_000) { 0x01 })
            unknown.writeBytes(ByteArray(1_100_000) { 0x01 })

            assertTrue("GGUF with its magic must pass", coordinator.runHealthCheck(gguf.absolutePath, true))
            assertTrue("LiteRT-LM container must not be rejected as non-GGUF", coordinator.runHealthCheck(litert.absolutePath, true))
            assertFalse("Unknown model containers must be rejected", coordinator.runHealthCheck(unknown.absolutePath, true))
            assertFalse("A valid model is not healthy when its runtime is down", coordinator.runHealthCheck(gguf.absolutePath, false))
        } finally {
            gguf.delete()
            litert.delete()
            unknown.delete()
        }
    }
}
