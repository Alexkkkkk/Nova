package com.nova.app.ai

/**
 * Бюджет prompt для локального рантайма Nova.
 *
 * [LlamaCppEngine] создаётся с контекстом до 2048 токенов. Короткий бюджет уменьшает
 * задержку обработки длинной истории на CPU-устройствах; всё, что уходит в натив,
 * обязано укладываться в [PROMPT_TOKEN_BUDGET].
 *
 * Android-зависимостей нет: объект проверяется обычным JUnit-тестом
 * `app/src/test/java/com/nova/app/ai/PromptBudgetTest.kt`.
 */
object PromptBudget {

    /** Ограничиваем prefill на CPU: сохраняем свежий контекст, но не перегружаем старой историей. */
    const val PROMPT_TOKEN_BUDGET = 384

    /** Более консервативный prefill-бюджет для CPU-профиля Snapdragon 680. */
    const val SNAPDRAGON_680_PROMPT_TOKEN_BUDGET = 256

    fun forDeviceProfile(deviceProfile: String): Int = when (deviceProfile) {
        "snapdragon-680" -> SNAPDRAGON_680_PROMPT_TOKEN_BUDGET
        else -> PROMPT_TOKEN_BUDGET
    }

    /** Отдельный лимит для контекста, автоматически подмешиваемого по публичной ссылке. */
    const val GITHUB_CONTEXT_TOKEN_BUDGET = 256

    /** Обрезает текст так, чтобы оценка результата не превышала [budget]. */
    fun fit(text: String, budget: Int): String {
        if (budget <= 0) return ""
        if (TokenEstimator.estimate(text) <= budget) return text

        val suffix = "\n[контекст обрезан до бюджета $budget токенов]"
        val suffixCost = TokenEstimator.estimate(suffix)
        if (suffixCost < budget) {
            val prefix = longestPrefixWithin(text, budget - suffixCost)
            if (prefix.isNotEmpty()) {
                val marked = prefix + suffix
                if (TokenEstimator.estimate(marked) <= budget) return marked
            }
        }
        // Для крошечного бюджета сам маркер не помещается. Всё равно сохраняем
        // начало важного текста, а не возвращаем пустой вопрос пользователю.
        return longestPrefixWithin(text, budget)
    }

    /**
     * Оставляет свежие реплики, отбрасывая старые первыми. Последний вопрос пользователя
     * имеет приоритет и сохраняется (при необходимости — безопасно обрезанным).
     */
    fun fitHistory(
        history: List<Pair<String, String>>,
        budget: Int = PROMPT_TOKEN_BUDGET
    ): List<Pair<String, String>> {
        if (budget <= 0 || history.isEmpty()) return emptyList()
        val compactHistory = collapseConsecutiveDuplicateUserMessages(history)
        if (compactHistory.sumOf { TokenEstimator.estimate(it.second) } <= budget) return compactHistory

        val priorityIndex = compactHistory.indexOfLast { it.first == "user" }
            .takeIf { it >= 0 } ?: compactHistory.lastIndex
        val priorityMessage = compactHistory[priorityIndex]
        val priorityText = fit(priorityMessage.second, budget)
        val kept = mutableListOf(priorityIndex to (priorityMessage.first to priorityText))
        var remaining = (budget - TokenEstimator.estimate(priorityText)).coerceAtLeast(0)

        // System context carries memory and retrieved web/GitHub facts. Reserve
        // space for it before filling the remainder with older chat turns.
        compactHistory.forEachIndexed { index, message ->
            if (remaining <= 0 || index == priorityIndex || message.first != "system" ||
                message.second.isBlank()
            ) return@forEachIndexed
            val fitted = fit(message.second, remaining)
            val cost = TokenEstimator.estimate(fitted)
            if (cost > 0) {
                kept += index to ("system" to fitted)
                remaining -= cost
            }
        }

        val candidates = buildList {
            for (index in (priorityIndex - 1) downTo 0) add(index)
            for (index in compactHistory.lastIndex downTo (priorityIndex + 1)) add(index)
        }
        for (index in candidates) {
            if (remaining <= 0) break
            val message = compactHistory[index]
            if (message.first == "system" || message.second.isBlank()) continue
            val cost = TokenEstimator.estimate(message.second)
            if (cost <= remaining) {
                kept += index to message
                remaining -= cost
            }
        }
        return kept.sortedBy { it.first }.map { it.second }
    }

    private fun collapseConsecutiveDuplicateUserMessages(
        history: List<Pair<String, String>>
    ): List<Pair<String, String>> {
        val compact = ArrayList<Pair<String, String>>(history.size)
        for (message in history) {
            val previous = compact.lastOrNull()
            if (message.first == "user" && previous?.first == "user" &&
                message.second.trim() == previous.second.trim()
            ) {
                // Keep the newest instance so the current question retains priority.
                compact[compact.lastIndex] = message
            } else {
                compact += message
            }
        }
        return compact
    }

    private fun longestPrefixWithin(text: String, budget: Int): String {
        if (text.isEmpty() || budget <= 0) return ""
        var low = 0
        var high = text.length
        var best = 0
        while (low <= high) {
            val midpoint = (low + high) ushr 1
            val end = if (
                midpoint in 1 until text.length &&
                    text[midpoint - 1].isHighSurrogate() && text[midpoint].isLowSurrogate()
            ) midpoint - 1 else midpoint
            if (TokenEstimator.estimate(text.substring(0, end)) <= budget) {
                best = maxOf(best, end)
                low = midpoint + 1
            } else {
                high = midpoint - 1
            }
        }
        return text.substring(0, best)
    }
}
