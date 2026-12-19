package com.nova.app.ai

/**
 * Контракт AI-слоя Nova. Реализации не обязаны знать о UI, сети или хранилище.
 */
interface AiEngine {
    fun generate(messages: List<Pair<String, String>>): String
}

/**
 * Rule-based fallback-заглушка по умолчанию, а не языковая AI-модель.
 *
 * Работает полностью на устройстве: не открывает сетевые соединения, не требует
 * модели, регистрации или API-ключа. Это небольшой детерминированный набор
 * шаблонов и regex для безопасного ответа при отсутствии настоящей локальной
 * модели; его можно заменить на более мощную реализацию без изменения UI.
 */
class LocalAiEngine : AiEngine {
    // Границы слов определяем средствами Kotlin Char, чтобы избежать
    // несовместимых regex-флагов и падения при создании ChatViewModel.
    private fun containsGreeting(text: String): Boolean {
        for (phrase in GREETINGS) {
            var start = text.indexOf(phrase)
            while (start >= 0) {
                val end = start + phrase.length
                val leftBoundary = start == 0 || !text[start - 1].isWordCharacter()
                val rightBoundary = end == text.length || !text[end].isWordCharacter()
                if (leftBoundary && rightBoundary) return true
                start = text.indexOf(phrase, start + 1)
            }
        }
        return false
    }

    private fun Char.isWordCharacter(): Boolean = isLetterOrDigit() || this == '_'

    override fun generate(messages: List<Pair<String, String>>): String {
        val prompt = messages.lastOrNull { it.first == "user" }
            ?.second
            ?.trim()
            .orEmpty()
        if (prompt.isEmpty()) return "Я готов помочь. Напишите вопрос или задачу."

        val normalized = prompt.lowercase()
        return when {
            containsGreeting(normalized) ->
                "Привет! Я Nova и работаю в автономном режиме прямо на устройстве. Чем помочь?"

            normalized.contains("кто ты") || normalized.contains("что ты умеешь") ||
                normalized.contains("что умеешь") || normalized.contains("что можешь") ->
                "Я rule-based fallback-заглушка Nova, а не языковая AI-модель. " +
                    "Настоящий локальный AI inference выполняется через импортированную GGUF-модель."

            normalized.contains("самообслуж") -> serviceResponse()

            normalized.contains("самообуч") || normalized.contains("само обуч") ||
                normalized.contains("обучи") || normalized.contains("обучить") ||
                normalized.contains("обучение") || normalized.contains("тренировк") ->
                selfLearningResponse(prompt)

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

    private companion object {
        val GREETINGS = listOf("привет", "здравствуй", "добрый день", "hello", "hi")
    }

    private fun serviceResponse(): String =
        "Режима «самообслуживания» у меня нет: я автономный офлайн-слой Nova. " +
            "Вот что я умею прямо сейчас:\n\n" +
            "1. Объяснять тему: напишите «объясни …» или «что такое …».\n" +
            "2. Составлять план: напишите «составь план …».\n" +
            "3. Предлагать идеи: напишите «идея: …».\n" +
            "4. Рассказать, как обучить собственную модель: напишите «обучи свой AI-слой»."

    private fun selfLearningResponse(prompt: String): String =
        "Обучение Nova выполняется офлайн, на компьютере, а не в чате — внутри приложения " +
            "веса модели не меняются. План действий:\n\n" +
            "1. Подготовьте корпус текста в файле data.txt (UTF-8, только текст, на который у вас есть права).\n" +
            "2. Учебная модель: python -m training.train --data data.txt --steps 1000 --out checkpoints/nova.pt\n" +
            "   (продолжить обучение: добавить --resume checkpoints/nova.pt; осмысленное обучение требует GPU).\n" +
            "3. Для настоящего чата в приложении дообучите Qwen2.5 (например, 1.5B): " +
            "python -m training.finetune_qwen --data data.txt --out qwen-nova-lora,\n" +
            "   затем сконвертируйте чекпоинт в GGUF через llama.cpp (convert_hf_to_gguf.py + llama-quantize).\n" +
            "4. В приложении: Настройки → Собственный AI-слой → Импортировать GGUF-модель.\n\n" +
            "Сейчас я отвечаю встроенным офлайн-движком (шаблоны, а не нейросеть), " +
            "поэтому запрос «$prompt» не запускает обучение автоматически."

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
