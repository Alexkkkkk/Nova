package com.nova.app.ai

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking

/**
 * Собирает поток в строку для синхронного API (unit-тесты и legacy-вызовы).
 * В UI используйте сам Flow — иначе теряется стриминг.
 */
internal fun Flow<String>.blockingCollect(): String =
    runBlocking { toList().joinToString(separator = "") }

/** Первый непустой элемент потока или null. */
internal suspend fun Flow<String>.firstOrNullChunk(): String? =
    first()
