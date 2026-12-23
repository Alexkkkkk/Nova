package com.nova.app.learning

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.nova.app.data.SettingsRepository
import com.nova.app.data.db.MessageEntity
import com.nova.app.data.db.NovaDatabase
import com.nova.app.network.GitHubClient
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.nio.file.AtomicMoveNotSupportedException
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.util.concurrent.TimeUnit

/**
 * Runs a privacy-preserving learning preparation cycle.
 * Public Nova repository documentation is stored locally as reference material;
 * it is not injected into prompts or promoted to memory. Training JSONL contains
 * only user/assistant pairs whose assistant reply received explicit thumbs-up.
 * No chats, memories, training data, tokens, or source code are uploaded.
 *
 * Actual LoRA weight training is not supported on Android; this prepares a private
 * dataset for the existing PC/Colab workflow.
 */
class SelfDevelopmentWorker(appContext: Context, params: WorkerParameters) :
    CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result = withContext(Dispatchers.IO) {
        val policy = SettingsRepository.get(applicationContext).selfDevelopmentSettings
        if (!policy.automaticTraining && !policy.trustedSourcesOnly) return@withContext Result.success()
        if (policy.requireWifi && !isOnWifi()) return@withContext Result.retry()

        try {
            val directory = File(applicationContext.filesDir, "self-development").apply { mkdirs() }
            if (policy.trustedSourcesOnly) {
                val docs = GitHubClient().publicRepositoryContext(TRUSTED_REPOSITORY)
                    ?: return@withContext Result.retry()
                atomicWrite(File(directory, "trusted-nova-repository.txt"), docs)
            }
            if (policy.automaticTraining) {
                val messages = NovaDatabase.get(applicationContext).chatDao().getAllMessages()
                atomicWrite(File(directory, "approved-training-examples.jsonl"), approvedExamples(messages))
            }
            Result.success()
        } catch (_: Exception) {
            Result.retry()
        }
    }

    private fun isOnWifi(): Boolean {
        val manager = applicationContext.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val network = manager.activeNetwork ?: return false
        val capabilities = manager.getNetworkCapabilities(network) ?: return false
        return capabilities.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
    }

    private fun atomicWrite(file: File, content: String) {
        val temp = File(file.parentFile, file.name + ".tmp")
        temp.writeText(content, Charsets.UTF_8)
        try {
            Files.move(
                temp.toPath(), file.toPath(),
                StandardCopyOption.REPLACE_EXISTING,
                StandardCopyOption.ATOMIC_MOVE
            )
        } catch (_: AtomicMoveNotSupportedException) {
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.REPLACE_EXISTING)
        }
    }

    private fun approvedExamples(messages: List<MessageEntity>): String =
        ApprovedTrainingDataset.from(messages)

    companion object {
        private const val WORK_NAME = "nova-safe-self-development"
        private const val TRUSTED_REPOSITORY = "https://github.com/Alexkkkkk/Nova"

        fun schedule(context: Context) {
            val policy = SettingsRepository.get(context).selfDevelopmentSettings
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(
                    if (policy.requireWifi) NetworkType.UNMETERED else NetworkType.CONNECTED
                )
                .setRequiresCharging(policy.backgroundOnlyWhileCharging)
                .setRequiresBatteryNotLow(true)
                .build()
            val request = PeriodicWorkRequestBuilder<SelfDevelopmentWorker>(24, TimeUnit.HOURS)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request
            )
        }
    }
}


/** Pure builder so the privacy gate can be regression-tested without Android services. */
internal object ApprovedTrainingDataset {
    fun from(messages: List<MessageEntity>): String = buildString {
        messages.groupBy { it.conversationId }.values.forEach { conversation ->
            var pendingUser: MessageEntity? = null
            conversation.sortedBy { it.createdAt }.forEach { message ->
                when (message.role) {
                    "user" -> pendingUser = message.takeIf { it.content.isNotBlank() }
                    "assistant" -> {
                        val user = pendingUser
                        if (user != null && message.feedback == 1 && message.content.isNotBlank()) {
                            val turns = JSONArray()
                                .put(JSONObject().put("role", "user").put("content", user.content))
                                .put(JSONObject().put("role", "assistant").put("content", message.content))
                            append(JSONObject().put("messages", turns).toString()).append('\n')
                        }
                        pendingUser = null
                    }
                }
            }
        }
    }
}
