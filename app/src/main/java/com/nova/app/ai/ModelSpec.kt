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
    val models: List<ModelSpec> = listOf(
        // Этот же Q4_K_M-файл скачивается scripts/prepare_local_model.sh и
        // вкладывается в release APK как assets/nova-model.gguf. Профиль обязан
        // совпадать с реальным GGUF: ModelManager проверяет размер побайтно.
        // The bundled model remains available for compatibility, but is not a
        // good default performance target on Snapdragon 680-class devices.
        ModelSpec("qwen25-15b-q4km", "Qwen2.5 1.5B Q4_K_M (встроенная, экспериментальная на слабых устройствах)",
            "Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            "https://huggingface.co/bartowski/Qwen2.5-1.5B-Instruct-GGUF/resolve/main/Qwen2.5-1.5B-Instruct-Q4_K_M.gguf",
            986_048_768L, 32_768, 2048, 28, 2, 128, "q4_k_m"),
        ModelSpec("qwen25-05b-q2k", "Qwen2.5 0.5B Q2_K (компактная, для слабых устройств)",
            "qwen2.5-0.5b-instruct-q2_k.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q2_k.gguf",
            415_182_688L, 8_192, 1024, 24, 2, 64, "q2_k"),
        // Official Qwen GGUF Content-Length: 491,400,032 bytes. ModelManager
        // validates this value byte-for-byte; do not use a rounded MB value.
        ModelSpec("qwen25-05b-q4km", "Qwen2.5 0.5B Q4_K_M (для Snapdragon 680)",
            "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_k_m.gguf",
            491_400_032L, 32_768, 1536, 24, 2, 64, "q4_k_m",
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db"),
        ModelSpec("qwen25-05b-q40", "Qwen2.5 0.5B Q4_0 (компактная)",
            "qwen2.5-0.5b-instruct-q4_0.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-0.5B-Instruct-GGUF/resolve/main/qwen2.5-0.5b-instruct-q4_0.gguf",
            428_730_208L, 32_768, 1024, 24, 2, 64, "q4_0"),
        ModelSpec("qwen25-3b-q4km", "Qwen2.5 3B Q4_K_M",
            "qwen2.5-3b-instruct-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen2.5-3B-Instruct-GGUF/resolve/main/qwen2.5-3b-instruct-q4_k_m.gguf",
            2_104_932_768L, 32_768, 3072, 36, 2, 128),
        ModelSpec("qwen3-4b-q4km", "Qwen3 4B Q4_K_M",
            "qwen3-4b-q4_k_m.gguf",
            "https://huggingface.co/Qwen/Qwen3-4B-GGUF/resolve/main/Qwen3-4B-Q4_K_M.gguf",
            2_497_280_256L, 32_768, 4096, 36, 8, 128),
        // LiteRT-LM: .litertlm исполняется на GPU/NPU через litertlm-android.
        ModelSpec("gemma4-e2b-litert", "Gemma 4 E2B (LiteRT-LM, GPU/NPU)",
            "gemma-4-E2B-it.litertlm",
            "https://huggingface.co/litert-community/gemma-4-E2B-it-litert-lm/resolve/main/gemma-4-E2B-it.litertlm",
            2_481_831_936L, 4096, 4096, 24, 2, 64, "litert", engine = EngineType.LITERT)
    )

    fun byId(id: String?): ModelSpec? = models.firstOrNull { it.id == id }
}
