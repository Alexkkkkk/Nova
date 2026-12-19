package com.nova.app

import android.app.ActivityManager
import android.content.Context
import android.os.Debug
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * Lightweight crash breadcrumbs written synchronously before native/runtime steps.
 * This survives a process kill or a native SIGSEGV and explains what happened on
 * the next launch, when an uncaught Kotlin exception is no longer available.
 */
object RuntimeDiagnostics {
    data class Event(
        val time: Long,
        val layer: String,
        val stage: String,
        val detail: String
    )

    data class Snapshot(
        val stage: String = "not started",
        val detail: String = "",
        val updatedAt: Long = 0L,
        val model: String = "",
        val contextTokens: Int = 0,
        val availableMb: Long = 0L,
        val processPssKb: Int = 0
    )

    private const val PREFS = "runtime-diagnostics"
    private const val MAX_DETAIL = 600
    private const val MAX_EVENTS = 40
    private val current = AtomicReference(Snapshot())
    private val live = MutableStateFlow(Snapshot())
    private val events = MutableStateFlow<List<Event>>(emptyList())

    /** Observable state for the open Debug dialog. */
    fun observe(context: Context): StateFlow<Snapshot> {
        if (live.value.updatedAt == 0L) live.value = current(context)
        return live
    }

    fun observeEvents(): StateFlow<List<Event>> = events

    fun mark(
        context: Context,
        stage: String,
        detail: String = "",
        model: String = "",
        contextTokens: Int = 0
    ) {
        val snapshot = snapshot(context, stage, detail, model, contextTokens)
        current.set(snapshot)
        live.value = snapshot
        events.value = (events.value + Event(
            time = snapshot.updatedAt,
            layer = layerFor(stage),
            stage = snapshot.stage,
            detail = snapshot.detail
        )).takeLast(MAX_EVENTS)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs.edit()
            .putString("previousStage", prefs.getString("stage", ""))
            .putString("previousDetail", prefs.getString("detail", ""))
            .putLong("previousUpdatedAt", prefs.getLong("updatedAt", 0L))
            .putString("previousModel", prefs.getString("model", ""))
            .putInt("previousContextTokens", prefs.getInt("contextTokens", 0))
            .putLong("previousAvailableMb", prefs.getLong("availableMb", 0L))
            .putInt("previousProcessPssKb", prefs.getInt("processPssKb", 0))
            .putString("stage", snapshot.stage)
            .putString("detail", snapshot.detail)
            .putLong("updatedAt", snapshot.updatedAt)
            .putString("model", snapshot.model)
            .putInt("contextTokens", snapshot.contextTokens)
            .putLong("availableMb", snapshot.availableMb)
            .putInt("processPssKb", snapshot.processPssKb)
            .apply()
    }

    /** Refresh only volatile memory counters without changing the checkpoint stage/time. */
    fun refresh(context: Context) {
        val old = current(context)
        val am = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memory)
        val pss = Debug.MemoryInfo()
        Debug.getMemoryInfo(pss)
        live.value = old.copy(
            availableMb = memory.availMem / 1_000_000L,
            processPssKb = pss.totalPss
        )
    }

    fun current(context: Context): Snapshot {
        val live = current.get()
        if (live.updatedAt != 0L) return live
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        return Snapshot(
            stage = prefs.getString("stage", "not started") ?: "not started",
            detail = prefs.getString("detail", "").orEmpty(),
            updatedAt = prefs.getLong("updatedAt", 0L),
            model = prefs.getString("model", "").orEmpty(),
            contextTokens = prefs.getInt("contextTokens", 0),
            availableMb = prefs.getLong("availableMb", 0L),
            processPssKb = prefs.getInt("processPssKb", 0)
        )
    }

    fun format(context: Context): String {
        val s = current(context)
        val prefs = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val previousStage = prefs.getString("previousStage", "").orEmpty()
        return buildString {
            if (previousStage.isNotBlank()) {
                appendLine("previous process checkpoint: $previousStage")
                prefs.getString("previousDetail", "").orEmpty().takeIf { it.isNotBlank() }
                    ?.let { appendLine("previous checkpoint detail: $it") }
                prefs.getLong("previousAvailableMb", 0L).takeIf { it > 0 }
                    ?.let { appendLine("previous checkpoint available: $it MB") }
                appendLine()
            }
            appendLine("last runtime checkpoint: ${s.stage}")
            if (s.updatedAt != 0L) appendLine("checkpoint time: ${java.util.Date(s.updatedAt)}")
            if (s.detail.isNotBlank()) appendLine("checkpoint detail: ${s.detail}")
            if (s.model.isNotBlank()) appendLine("checkpoint model: ${File(s.model).name}")
            if (s.contextTokens > 0) appendLine("checkpoint context: ${s.contextTokens} tokens")
            if (s.availableMb > 0) appendLine("checkpoint available: ${s.availableMb} MB")
            if (s.processPssKb > 0) appendLine("checkpoint process PSS: ${s.processPssKb} kB")
        }.trimEnd()
    }

    private fun snapshot(
        context: Context,
        stage: String,
        detail: String,
        model: String,
        contextTokens: Int
    ): Snapshot {
        val am = context.getSystemService(ActivityManager::class.java)
        val memory = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memory)
        val pss = Debug.MemoryInfo()
        Debug.getMemoryInfo(pss)
        return Snapshot(
            stage = stage.take(120),
            detail = detail.replace('\n', ' ').take(MAX_DETAIL),
            updatedAt = System.currentTimeMillis(),
            model = model,
            contextTokens = contextTokens,
            availableMb = memory.availMem / 1_000_000L,
            processPssKb = pss.totalPss
        )
    }

    private fun layerFor(stage: String): String = when {
        stage.startsWith("app-") -> "APP"
        stage.startsWith("initialize:memory") -> "MEMORY"
        stage.startsWith("initialize:model") || stage.startsWith("initialize:download") -> "MODEL"
        stage.startsWith("initialize:jni") || stage.contains("llamatik") || stage.startsWith("ready:") -> "JNI"
        stage.startsWith("generate:") -> "GENERATION"
        stage.startsWith("import:") -> "IMPORT"
        stage.startsWith("update:") -> "UPDATE"
        else -> "RUNTIME"
    }
}
