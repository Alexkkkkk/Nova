package com.nova.app.ai

import com.nova.app.ai.local.EngineType

data class ModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val contextLength: Int,
    val minRamMb: Int,
    val layers: Int,
    val kvHeads: Int,
    val headDim: Int,
    val quantName: String = "q4_K_M",
    val kvElementBytes: Int = 2,
    /** Какой рантайм исполняет модель: Llamatik (GGUF) или LiteRT-LM (.litertlm). */
    val engine: EngineType = EngineType.LLAMATIK,
    val sha256: String? = null
) {
    val kvBytesPerToken: Long
        get() = layers.toLong() * kvHeads * headDim * 2L * kvElementBytes

    fun kvBytes(contextTokens: Int): Long = kvBytesPerToken * contextTokens.coerceAtLeast(1)

    /** Представление для модуля :ai-local. */
    fun toLocalSpec(): com.nova.app.ai.local.ModelSpec = com.nova.app.ai.local.ModelSpec(
        id = id,
        displayName = displayName,
        fileName = fileName,
        downloadUrl = downloadUrl,
        sizeBytes = sizeBytes,
        contextLength = contextLength,
        minRamMb = minRamMb,
        engineType = engine,
        quantName = quantName,
        layers = layers,
        kvHeads = kvHeads,
        headDim = headDim,
        kvElementBytes = kvElementBytes,
        sha256 = sha256
    )
}

object ModelCatalog {
    /** Nova ships one supported local model, tuned for Snapdragon 680-class devices. */
    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "qwen25-05b-q4km",
            displayName = "Qwen2.5 0.5B Q4_K_M",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491_400_032L,
            contextLength = 32_768,
            minRamMb = 1536,
            layers = 24,
            kvHeads = 2,
            headDim = 64,
            quantName = "q4_k_m",
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
        )
    )

    fun byId(id: String?): ModelSpec? = models.firstOrNull { it.id == id }
}
