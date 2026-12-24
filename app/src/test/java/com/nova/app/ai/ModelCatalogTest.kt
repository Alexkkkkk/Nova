package com.nova.app.ai

import com.nova.app.ai.local.ModelCatalog as LocalModelCatalog
import com.nova.app.ai.local.EngineType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ModelCatalogTest {
    @Test
    fun appAndRuntimeExposeOnlyTheSameQwen05bQ4KmModel() {
        val appModels = ModelCatalog.models
        val runtimeModels = LocalModelCatalog.models
        assertEquals(1, appModels.size)
        assertEquals(1, runtimeModels.size)

        val appSpec = requireNotNull(ModelCatalog.byId("qwen25-05b-q4km"))
        val runtimeSpec = runtimeModels.single()
        assertEquals(appSpec.id, runtimeSpec.id)
        assertEquals("qwen2.5-0.5b-instruct-q4_k_m.gguf", appSpec.fileName)
        assertEquals(491_400_032L, appSpec.sizeBytes)
        assertEquals("q4_k_m", appSpec.quantName)
        assertEquals("74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", appSpec.sha256)
        assertEquals(appSpec.fileName, runtimeSpec.fileName)
        assertEquals(appSpec.sizeBytes, runtimeSpec.sizeBytes)
        assertEquals(appSpec.downloadUrl, runtimeSpec.downloadUrl)
        assertEquals(appSpec.sha256, runtimeSpec.sha256)
        assertEquals("https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf", appSpec.downloadUrl)
        assertEquals(EngineType.LLAMATIK, runtimeSpec.engineType)
        assertTrue(appModels.single().engine == EngineType.LLAMATIK)
    }
}
