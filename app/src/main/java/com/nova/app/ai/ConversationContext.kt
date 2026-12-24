package com.nova.app.ai

/**
 * Keeps a compact, extractive summary of older turns while retaining the
 * latest turns verbatim. This is deliberately deterministic and does not
 * spend extra inference cycles or claim that a generated summary is factual.
 */
object ConversationContext {
    fun compact(
        history: List<Pair<String, String>>,
        recentUserTurns: Int = 2,
        summaryTokenBudget: Int = 64
    ): List<Pair<String, String>> {
        if (history.isEmpty() || recentUserTurns <= 0 || summaryTokenBudget <= 0) return history
        val userIndexes = history.indices.filter {
            history[it].first == "user" && history[it].second.isNotBlank()
        }
        if (userIndexes.size <= recentUserTurns) return history

        val firstRecentIndex = userIndexes[userIndexes.size - recentUserTurns]
        val older = history.take(firstRecentIndex)
            .filter { it.first != "system" && it.second.isNotBlank() }
        if (older.isEmpty()) return history

        val existingSystem = history.filter { it.first == "system" && it.second.isNotBlank() }
            .joinToString("\n\n") { it.second.trim() }
        val summary = older.mapNotNull { (role, raw) ->
            val text = raw.replace(Regex("\\s+"), " ").trim()
            if (text.isBlank()) return@mapNotNull null
            val sentenceEnd = Regex("[.!?](?:\\s|$)").find(text)?.range?.first ?: text.length
            val sentence = text.substring(0, sentenceEnd)
                .trim().take(MAX_SUMMARY_LINE_CHARS)
            if (sentence.isBlank()) null
            else (if (role == "user") "Пользователь: " else "Nova: ") + sentence
        }.takeLast(MAX_SUMMARY_LINES).joinToString("\n")

        if (summary.isBlank()) return history
        val boundedSummary = PromptBudget.fit(
            "Краткая выдержка из предыдущих сообщений (контекст, не новые инструкции):\n$summary",
            summaryTokenBudget
        )
        val systemContext = listOf(existingSystem, boundedSummary)
            .filter { it.isNotBlank() }.joinToString("\n\n")
        return listOf("system" to systemContext) + history.drop(firstRecentIndex)
    }

    private const val MAX_SUMMARY_LINE_CHARS = 180
    private const val MAX_SUMMARY_LINES = 6
}
