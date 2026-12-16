package com.nova.app.ai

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
    val kvElementBytes: Int = 2
) {
    val kvBytesPerToken: Long
        get() = layers.toLong() * kvHeads * headDim * 2L * kvElementBytes

    fun kvBytes(contextTokens: Int): Long = kvBytesPerToken * contextTokens.coerceAtLeast(1)
}

object ModelCatalog {
    val models: List<ModelSpec> = listOf(
        ModelSpec("qwen25-05b-q4km-imatrix", "Qwen2.5 0.5B Q4_K_M imatrix (рекомендуется)",
            "Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/Qwen2.5-0.5B-Instruct-Q4_K_M.gguf",
            397_808_192L, 32_768, 1536, 24, 2, 64),
        ModelSpec("qwen25-05b-q40", "Qwen2.5 0.5B Q4_0 (компактная)",
            "qwen2.5-0.5b-instruct-q4_0.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_0.gguf",
            428_730_208L, 32_768, 1024, 24, 2, 64, "q4_0"),
        ModelSpec("qwen25-3b-q4km", "Qwen2.5 3B Q4_K_M",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            2_105_000_000L, 32_768, 3072, 36, 2, 128),
        ModelSpec("qwen3-4b-q4km", "Qwen3 4B Q4_K_M",
            "qwen3-4b-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            2_497_000_000L, 32_768, 4096, 36, 8, 128)
    )

    fun byId(id: String?): ModelSpec? = models.firstOrNull { it.id == id }
}
