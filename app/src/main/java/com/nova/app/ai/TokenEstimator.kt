package com.nova.app.ai

/**
 * Приближённая оценка числа токенов без токенизатора.
 *
 * Nova работает на устройстве, где полноценный словарь BPE недоступен в UI-слое:
 * поэтому «расход за раунд» считается по простому правилу — слово длиной L даёт
 * (L + 3) / 4 токенов, каждый знак пунктуации или пробел-разделитель — один токен.
 * Значение всегда приблизительное и не является биллинговым.
 */
object TokenEstimator {

    fun estimate(text: String): Int {
        if (text.isBlank()) return 0
        var tokens = 0
        var wordLength = 0
        for (ch in text) {
            if (ch.isLetterOrDigit()) {
                wordLength++
            } else {
                if (wordLength > 0) {
                    tokens += (wordLength + 3) / 4
                    wordLength = 0
                }
                if (!ch.isWhitespace()) tokens += 1
            }
        }
        if (wordLength > 0) tokens += (wordLength + 3) / 4
        return tokens
    }
}
