package com.nova.app.ai

/** Формат диалога, который ожидает конкретная GGUF-модель. */
enum class ChatTemplate {
    /** ChatML: Qwen, Yi, Hermes, большинство instruct-моделей. */
    CHATML,

    /** Llama 2 Chat: <<SYS>> + [INST]. */
    LLAMA2,

    /** Без разметки: `role: text` — для base-моделей и отладки. */
    PLAIN
}

/**
 * Сборка промпта из истории диалога.
 *
 * Вынесено отдельно от [LlamaCppEngine], потому что это чистая функция без
 * Android-зависимостей: её можно покрыть обычным JVM-тестом (см. `LlamaPromptTest`).
 */
object LlamaPrompt {

    private const val DEFAULT_MAX_CHARS = 8_000

    /**
     * @param messages история в порядке «сначала старое»; роли `user` / `assistant`.
     * @param systemPrompt системная инструкция (может быть null или пустой).
     * @param template формат разметки.
     * @param maxChars бюджет на весь промпт: старые реплики отбрасываются,
     *   системная инструкция и самые новые реплики сохраняются всегда.
     */
    fun render(
        messages: List<Pair<String, String>>,
        systemPrompt: String? = null,
        template: ChatTemplate = ChatTemplate.CHATML,
        maxChars: Int = DEFAULT_MAX_CHARS
    ): String {
        val turns = ArrayList<Pair<String, String>>(messages.size + 1)
        if (!systemPrompt.isNullOrBlank()) {
            turns += "system" to systemPrompt.trim()
        }
        messages.forEach { (role, text) ->
            if (text.isNotBlank()) turns += role to text.trim()
        }
        val clipped = clip(turns, maxChars)
        return when (template) {
            ChatTemplate.CHATML -> chatMl(clipped)
            ChatTemplate.LLAMA2 -> llama2(clipped)
            ChatTemplate.PLAIN -> plain(clipped)
        }
    }

    /** Оставляет системную реплику и самый свежий хвост диалога в пределах бюджета. */
    private fun clip(turns: List<Pair<String, String>>, maxChars: Int): List<Pair<String, String>> {
        if (maxChars <= 0) return turns
        val system = turns.firstOrNull()?.takeIf { it.first == "system" }
        val dialog = if (system != null) turns.drop(1) else turns

        val kept = ArrayDeque<Pair<String, String>>()
        var budget = maxChars - (system?.let { cost(it) } ?: 0)
        for (turn in dialog.asReversed()) {
            val turnCost = cost(turn)
            if (turnCost > budget) break
            budget -= turnCost
            kept.addFirst(turn)
        }

        val result = ArrayList<Pair<String, String>>(kept.size + 1)
        if (system != null) result += system
        result += kept
        return result
    }

    private fun cost(turn: Pair<String, String>): Int = turn.second.length + turn.first.length + 8

    private fun chatMl(turns: List<Pair<String, String>>): String = buildString {
        turns.forEach { (role, text) ->
            // Канонический ChatML: перевод строки только после служебного токена роли,
            // содержимое заканчивается сразу перед <|im_end|> (так делают Qwen/Yi/Hermes).
            append("<|im_start|>").append(role).append('\n')
            append(text)
            append("<|im_end|>\n")
        }
        append("<|im_start|>assistant\n")
    }

    private fun llama2(turns: List<Pair<String, String>>): String {
        val system = turns.firstOrNull { it.first == "system" }?.second
        val dialog = turns.filter { it.first != "system" }
        return buildString {
            append("<s>")
            dialog.forEachIndexed { index, (role, text) ->
                when (role) {
                    "assistant" -> append(' ').append(text).append(" </s>")
                    else -> {
                        append("[INST] ")
                        if (index == 0 && system != null) {
                            append("<<SYS>>\n").append(system).append("\n<</SYS>>\n\n")
                        }
                        append(text).append(" [/INST]")
                    }
                }
            }
        }
    }

    private fun plain(turns: List<Pair<String, String>>): String = buildString {
        turns.forEach { (role, text) ->
            append(role).append(": ").append(text).append("\n\n")
        }
        append("assistant: ")
    }
}
