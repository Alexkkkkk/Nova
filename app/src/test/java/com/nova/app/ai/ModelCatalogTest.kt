package com.nova.app.ai

import org.junit.Assert.assertEquals
import com.nova.app.ai.local.ModelCatalog as LocalModelCatalog
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun qwen05bQ4KmUsesExactDownloadedFileMetadata() {
        val spec = ModelCatalog.byId("qwen25-05b-q4km")
        requireNotNull(spec)

        assertEquals("qwen2.5-0.5b-instruct-q4_k_m.gguf", spec.fileName)
        assertEquals(491_400_032L, spec.sizeBytes)
        assertEquals("q4_k_m", spec.quantName)
        assertEquals(
            "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            spec.sha256
        )
        assertEquals(
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            spec.downloadUrl
        )
    }

    @Test
    fun modelIdsAreUniqueAndAllDownloadsHavePositiveSize() {
        val ids = ModelCatalog.models.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        assertTrue(ModelCatalog.models.all { it.sizeBytes > 0L })
        assertTrue(ModelCatalog.models.all {
            it.fileName.isNotBlank() && it.downloadUrl.startsWith("https://")
        })
    }

    @Test
    fun appAndRuntimeModuleAgreeOnQwen05bQ4KmIntegrityMetadata() {
        val appSpec = requireNotNull(ModelCatalog.byId("qwen25-05b-q4km"))
        val runtimeSpec = requireNotNull(
            LocalModelCatalog.models.firstOrNull { it.fileName == appSpec.fileName }
        )

        assertEquals(appSpec.sizeBytes, runtimeSpec.sizeBytes)
        assertEquals(appSpec.downloadUrl, runtimeSpec.downloadUrl)
        assertEquals(appSpec.sha256, runtimeSpec.sha256)
        assertEquals(
            "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db",
            runtimeSpec.sha256
        )
    }

}
