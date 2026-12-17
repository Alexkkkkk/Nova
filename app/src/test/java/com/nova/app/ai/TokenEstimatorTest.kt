package com.nova.app.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TokenEstimatorTest {

    @Test
    fun blankTextHasNoTokens() {
        assertEquals(0, TokenEstimator.estimate(""))
        assertEquals(0, TokenEstimator.estimate("   \n\t"))
    }

    @Test
    fun shortSentenceIsCounted() {
        val tokens = TokenEstimator.estimate("Привет, Nova!")
        assertTrue("ожидалось 3..6 токенов, получено $tokens", tokens in 3..6)
    }

    @Test
    fun longerTextHasMoreTokens() {
        val short = TokenEstimator.estimate("Nova")
        val long = TokenEstimator.estimate("Nova — локальный ассистент, который работает без сети.")
        assertTrue("длинный текст должен давать больше токенов: $short vs $long", long > short)
    }

    @Test
    fun estimateGrowsWithRepeatedWords() {
        val tokens = TokenEstimator.estimate("токены ".repeat(100))
        assertTrue("ожидалось не меньше 100 токенов, получено $tokens", tokens >= 100)
    }
}
