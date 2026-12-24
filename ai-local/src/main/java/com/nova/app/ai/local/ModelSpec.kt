package com.nova.app.ai.local

/** Какой рантайм исполняет модель. */
enum class EngineType {
    /** llama.cpp через Llamatik: GGUF, CPU (+частичный GPU offload), MTP. */
    LLAMATIK,

    /** LiteRT-LM: .litertlm, GPU/NPU бэкенды. */
    LITERT
}

/**
 * Описание локальной модели.
 *
 * sizeBytes обязан совпадать с реальным Content-Length файла:
 * ModelManager считает загрузку завершённой только при точном совпадении,
 * поэтому «примерный» размер в байтах = бесконечная перекачка.
 */
data class ModelSpec(
    val id: String,
    val displayName: String,
    val fileName: String,
    val downloadUrl: String,
    val sizeBytes: Long,
    val contextLength: Int,
    val minRamMb: Int,
    val engineType: EngineType,
    val quantName: String = "q4_K",
    val layers: Int = 24,
    val kvHeads: Int = 2,
    val headDim: Int = 64,
    val kvElementBytes: Int = 2,
    /** Trusted SHA-256 from the pinned upstream model revision; null means size-only legacy validation. */
    val sha256: String? = null
) {
    val kvBytesPerToken: Long
        get() = layers.toLong() * kvHeads * headDim * 2L * kvElementBytes

    fun kvBytes(contextTokens: Int): Long = kvBytesPerToken * contextTokens.coerceAtLeast(1)
}

object ModelCatalog {
    /** Keep the runtime catalog in sync with the single app-supported model. */
    val models: List<ModelSpec> = listOf(
        ModelSpec(
            id = "qwen25-05b-q4km",
            displayName = "Qwen2.5 0.5B Q4_K_M",
            fileName = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            downloadUrl = "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sizeBytes = 491_400_032L,
            contextLength = 32_768,
            minRamMb = 1536,
            engineType = EngineType.LLAMATIK,
            quantName = "q4_K_M",
            layers = 24,
            kvHeads = 2,
            headDim = 64,
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"
        )
    )

    fun byId(id: String?): ModelSpec? = models.firstOrNull { it.id == id }
}
