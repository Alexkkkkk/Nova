package com.nova.app.ai.memory

import androidx.room.withTransaction
import com.nova.app.data.db.MemoryCandidateEntity
import com.nova.app.data.db.MemoryEntity
import com.nova.app.data.db.NovaDatabase
import kotlinx.coroutines.flow.Flow
import java.util.Locale

/**
 * On-device, user-controlled memory.
 *
 * The extractor only proposes durable facts from high-confidence linguistic
 * patterns. Suggestions never enter the prompt until the user approves them.
 * Explicit "Запомни:" commands are handled separately and are saved immediately.
 */
class NovaMemoryManager(private val database: NovaDatabase) {
    private val dao = database.chatDao()

    val candidates: Flow<List<MemoryCandidateEntity>> = dao.observeMemoryCandidates()

    suspend fun remember(rawFact: String, source: String = "explicit"): Boolean {
        val fact = MemoryConsolidator.clean(rawFact) ?: return false
        return database.withTransaction {
            val existing = dao.getMemory().any {
                MemoryConsolidator.normalize(it.fact) == MemoryConsolidator.normalize(fact)
            }
            if (existing) return@withTransaction false
            dao.insertMemory(
                MemoryEntity(
                    fact = fact,
                    source = source,
                    createdAt = System.currentTimeMillis(),
                    updatedAt = System.currentTimeMillis()
                )
            )
            true
        }
    }

    suspend fun suggestFromUserMessage(message: String): Boolean {
        val candidate = MemoryExtractor.extract(message) ?: return false
        val normalized = MemoryConsolidator.normalize(candidate.fact)
        return database.withTransaction {
            val alreadyRemembered = dao.getMemory().any {
                MemoryConsolidator.normalize(it.fact) == normalized
            }
            val alreadySuggested = dao.getMemoryCandidates().any {
                MemoryConsolidator.normalize(it.fact) == normalized
            }
            if (alreadyRemembered || alreadySuggested) return@withTransaction false
            dao.insertMemoryCandidate(
                MemoryCandidateEntity(
                    fact = candidate.fact,
                    source = candidate.source,
                    confidence = candidate.confidence,
                    createdAt = System.currentTimeMillis()
                )
            )
            true
        }
    }

    suspend fun approve(candidateId: Long): Boolean = database.withTransaction {
        val candidate = dao.getMemoryCandidate(candidateId) ?: return@withTransaction false
        val normalized = MemoryConsolidator.normalize(candidate.fact)
        val duplicate = dao.getMemory().any {
            MemoryConsolidator.normalize(it.fact) == normalized
        }
        if (!duplicate) {
            val now = System.currentTimeMillis()
            dao.insertMemory(
                MemoryEntity(
                    fact = candidate.fact,
                    source = "approved:${candidate.source}",
                    createdAt = now,
                    updatedAt = now
                )
            )
        }
        dao.deleteMemoryCandidate(candidateId)
        !duplicate
    }

    suspend fun reject(candidateId: Long) = dao.deleteMemoryCandidate(candidateId)

    suspend fun clear() = database.withTransaction {
        dao.clearMemory()
        dao.clearMemoryCandidates()
    }

    suspend fun relevantFacts(query: String, maxFacts: Int = 6, maxTokens: Int = 180): List<String> {
        val facts = dao.getMemory().filter { it.fact.isNotBlank() }
        return MemoryRetriever.select(facts, query, maxFacts, maxTokens)
    }
}

data class MemorySuggestion(
    val fact: String,
    val source: String,
    val confidence: Double
)

object MemoryExtractor {
    private val patterns = listOf(
        Regex("""(?iu)\b(?:я предпочитаю|мне нравится|мне не нравится|я обычно|моя цель|моя задача|я работаю над|мой проект|я использую|всегда отвечай мне|отвечай мне)\b"""),
        Regex("""(?iu)\b(?:i prefer|i like|i dislike|i usually|my goal is|i am working on|my project is|i use|always answer me)\b""")
    )
    private val sensitive = Regex(
        """(?iu)(парол\w*|password|api[ _-]?key|access[ _-]?token|секретн\w* ключ|номер банковской карты|cvv|паспортн\w*|private key)"""
    )

    fun extract(message: String): MemorySuggestion? {
        val fact = message.trim().replace(Regex("""\s+"""), " ").trim()
        if (fact.length !in 12..500 || sensitive.containsMatchIn(fact)) return null
        if (fact.startsWith("/") || fact.contains("://")) return null
        val matched = patterns.firstOrNull { it.containsMatchIn(fact) } ?: return null
        val sentence = fact.takeWhile { it != '\n' }.trim().trimEnd('.', '!', '?', ';')
        if (sentence.length !in 12..240) return null
        val confidence = if (matched == patterns.first()) 0.88 else 0.86
        return MemorySuggestion(sentence, "conversation", confidence)
    }
}

object MemoryRanker {
    private val stopWords = setOf(
        "это", "как", "что", "для", "или", "при", "над", "мне", "меня", "мой", "моя",
        "мои", "the", "and", "for", "with", "that", "this", "you", "your"
    )

    fun tokens(text: String): Set<String> =
        Regex("""[\p{L}\p{N}]{3,}""").findAll(text.lowercase(Locale.ROOT))
            .map { it.value }.filterNot { it in stopWords }.toSet()

    fun score(fact: String, query: String): Int {
        val factTokens = tokens(fact)
        if (factTokens.isEmpty()) return 0
        val queryTokens = tokens(query)
        if (queryTokens.isEmpty()) return 1
        val overlap = factTokens.intersect(queryTokens).size
        return overlap * 10 + if (factTokens.any { it in queryTokens }) 1 else 0
    }
}

object MemoryRetriever {
    fun select(
        memories: List<MemoryEntity>,
        query: String,
        maxFacts: Int = 6,
        maxTokens: Int = 180
    ): List<String> {
        if (maxFacts <= 0 || maxTokens <= 0) return emptyList()
        val queryTokens = MemoryRanker.tokens(query)
        val ranked = memories
            .map { it.fact.trim() to MemoryRanker.score(it.fact, query) }
            .filter { it.first.isNotBlank() && (queryTokens.isEmpty() || it.second > 0) }
            .sortedWith(compareByDescending<Pair<String, Int>> { it.second })
        val selected = mutableListOf<String>()
        var usedTokens = 0
        for ((fact, _) in ranked) {
            if (selected.size >= maxFacts) break
            val cost = ((fact.length + 3) / 4).coerceAtLeast(1)
            if (usedTokens + cost > maxTokens) continue
            selected += fact
            usedTokens += cost
        }
        return selected
    }
}

object MemoryConsolidator {
    fun clean(raw: String): String? {
        val fact = raw.trim().replace(Regex("""\s+"""), " ")
            .trim().trimEnd('.', '!', '?', ';')
        if (fact.length !in 3..500) return null
        if (Regex("""(?iu)(password|пароль|api[ _-]?key|access[ _-]?token|private key|cvv)""")
                .containsMatchIn(fact)) return null
        return fact
    }

    fun normalize(fact: String): String =
        fact.lowercase(Locale.ROOT)
            .replace(Regex("""[^\p{L}\p{N}]+"""), " ")
            .trim()
}
