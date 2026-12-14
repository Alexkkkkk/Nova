package com.nova.app.ai

/**
 * Контракт AI-слоя Nova. Реализации не обязаны знать о UI, сети или хранилище.
 */
interface AiEngine {
    fun generate(messages: List<Pair<String, String>>): String
}

/**
 * Автономный движок по умолчанию.
 *
 * Работает полностью на устройстве: не открывает сетевые соединения, не требует
 * модели, регистрации или API-ключа. Это небольшой детерминированный слой
 * рассуждений для офлайн-режима, который можно заменить на более мощную локальную
 * реализацию, не меняя ChatViewModel и интерфейс приложения.
 */
class LocalAiEngine : AiEngine {
    override fun generate(messages: List<Pair<String, String>>): String {
        val prompt = messages.lastOrNull { it.first == "user" }
            ?.second
            ?.trim()
            .orEmpty()
        if (prompt.isEmpty()) return "Я готов помочь. Напишите вопрос или задачу."

        val normalized = prompt.lowercase()
        return when {
            normalized.matches(Regex(".*\\b(привет|здравствуй|добрый день|hello|hi)\\b.*")) ->
                "Привет! Я Nova и работаю в автономном режиме прямо на устройстве. Чем помочь?"

            normalized.contains("кто ты") || normalized.contains("что ты умеешь") ||
                normalized.contains("что умеешь") || normalized.contains("что можешь") ->
                "Я локальный AI-слой Nova. Я могу работать без интернета и внешних API-ключей, " +
                    "помогать структурировать мысли, объяснять темы и составлять планы."

            normalized.contains("план") || normalized.contains("шаг") || normalized.contains("сделать") ->
                planResponse(prompt)

            normalized.contains("объясни") || normalized.contains("что такое") ||
                normalized.contains("как работает") ->
                explanationResponse(prompt)

            normalized.contains("идея") || normalized.contains("придум") ->
                "Идея для старта:\n\n" +
                    "1. Сформулируйте одну проблему пользователя.\n" +
                    "2. Сделайте минимальный прототип без внешних сервисов.\n" +
                    "3. Проверьте сценарий на нескольких примерах.\n" +
                    "4. Добавьте только те функции, которые подтверждены обратной связью."

            else -> genericResponse(prompt)
        }
    }

    private fun planResponse(prompt: String): String =
        "Разложим задачу по шагам:\n\n" +
            "1. Уточнить результат: $prompt\n" +
            "2. Выделить входные данные и ограничения.\n" +
            "3. Реализовать минимальный рабочий вариант.\n" +
            "4. Проверить его на реальных примерах.\n" +
            "5. Улучшать только после проверки основного сценария."

    private fun explanationResponse(prompt: String): String =
        "Короткое объяснение запроса «$prompt»:\n\n" +
            "Сначала выделите основные понятия, затем свяжите их причинно-следственной " +
            "цепочкой и проверьте понимание простым примером. Если нужен более точный " +
            "разбор, добавьте контекст и ожидаемый результат."

    private fun genericResponse(prompt: String): String =
        "Я обработал запрос в автономном режиме.\n\n" +
            "Запрос: $prompt\n\n" +
            "Чтобы получить более полезный результат, укажите цель, ограничения и " +
            "формат ответа (например: список шагов, сравнение или готовый текст)."
}
