package com.nova.app.ai

/**
 * Бюджет prompt для локального рантайма Nova.
 *
 * [LlamaCppEngine] создаётся с contextTokens = 2048 и maxTokens = 384, поэтому всё,
 * что уходит в натив, обязано укладываться в [PROMPT_TOKEN_BUDGET]. Раньше обрезка жила
 * приватными функциями внутри ChatViewModel: её нельзя было вызвать из JVM-теста, и
 * выход за контекст (ошибка декодирования или падение внутри JNI) не ловился ничем.
 *
 * Android-зависимостей нет: объект проверяется обычным JUnit-тестом
 * `app/src/test/java/com/nova/app/ai/PromptBudgetTest.kt`.
 */
object PromptBudget {

    /** 2048 контекста минус 384 на ответ минус запас на служебные токены шаблона ChatML. */
    const val PROMPT_TOKEN_BUDGET = 1536

    /** Отдельный лимит для контекста, автоматически подмешиваемого по публичной ссылке. */
    const val GITHUB_CONTEXT_TOKEN_BUDGET = 512

    /**
     * Обрезает текст до [budget] токенов по оценке [TokenEstimator], сохраняя начало,
     * и помечает обрезку маркером. Если бюджет меньше самого маркера, возвращает пустую
     * строку: пустой контекст безопаснее, чем заведомый выход за лимит рантайма.
     */
    fun fit(text: String, budget: Int): String {
        if (budget <= 0) return ""
        if (TokenEstimator.estimate(text) <= budget) return text
        val suffix = "\n[контекст обрезан до бюджета $budget токенов]"
        val bodyBudget = budget - TokenEstimator.estimate(suffix)
        if (bodyBudget <= 0) return ""
        var limit = (bodyBudget * 4).coerceAtLeast(1).coerceAtMost(text.length)
        var cut = text.take(limit)
        while (cut.isNotEmpty() && TokenEstimator.estimate(cut) > bodyBudget) {
            limit = (limit * 3) / 4
            cut = text.take(limit)
        }
        return cut + suffix
    }

    /**
     * Оставляет только реплики, влезающие в [PROMPT_TOKEN_BUDGET]: старые отбрасываются
     * первыми, последняя реплика (вопрос пользователя) сохраняется всегда.
     */
    fun fitHistory(history: List<Pair<String, String>>): List<Pair<String, String>> {
        if (history.sumOf { TokenEstimator.estimate(it.second) } <= PROMPT_TOKEN_BUDGET) return history
        val kept = ArrayDeque<Pair<String, String>>()
        var total = 0
        for (index in history.indices.reversed()) {
            val message = history[index]
            val text = if (TokenEstimator.estimate(message.second) > PROMPT_TOKEN_BUDGET) {
                fit(message.second, PROMPT_TOKEN_BUDGET)
            } else {
                message.second
            }
            val cost = TokenEstimator.estimate(text)
            if (total + cost > PROMPT_TOKEN_BUDGET && kept.isNotEmpty()) break
            kept.addFirst(message.first to text)
            total += cost
        }
        return kept.toList()
    }
}
