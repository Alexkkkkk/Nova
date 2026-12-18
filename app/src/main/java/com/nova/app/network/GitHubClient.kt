package com.nova.app.network

import android.util.Base64
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.IOException
import java.net.URI
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit

/** Direct client for GitHub's REST API. The token is only sent to api.github.com. */
class GitHubClient {
    private val client = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    // Публичный GitHub-контекст необязателен для автономного ответа. При
    // проблемном VPN он не должен удерживать чат десятки секунд.
    private val publicClient = client.newBuilder()
        .connectTimeout(3, TimeUnit.SECONDS)
        .readTimeout(5, TimeUnit.SECONDS)
        .writeTimeout(5, TimeUnit.SECONDS)
        .callTimeout(6, TimeUnit.SECONDS)
        .build()

    data class GitHubUser(val login: String)

    data class CommitResult(
        val commitSha: String,
        val fileUrl: String?
    )

    /** Creates a GitHub Issue containing an already-redacted diagnostic report. */
    fun createIssue(
        token: String,
        owner: String,
        repository: String,
        title: String,
        body: String
    ) {
        require(owner.isNotBlank() && repository.isNotBlank()) { "Укажите корректный репозиторий" }
        require(title.isNotBlank()) { "Укажите заголовок Issue" }
        require(body.isNotBlank()) { "Отчёт об ошибке пуст" }
        val path = "/repos/${encodePathSegment(owner)}/${encodePathSegment(repository)}/issues"
        val payload = JSONObject()
            .put("title", title.take(200))
            .put("body", body.take(MAX_ISSUE_BODY_CHARS))
        execute(apiRequest("POST", path, token = token, body = payload.toString()))
    }

    /** Загружает только публичные данные GitHub по явной ссылке пользователя. */
    fun publicRepositoryContext(url: String): String? {
        val repository = parsePublicRepository(url) ?: return null
        val (owner, name) = repository
        val prefix = "/repos/${encodePathSegment(owner)}/${encodePathSegment(name)}"
        val repoJson = executePublic(prefix)
        val readme = runCatching {
            executePublic("$prefix/readme").optString("content")
                .replace("\\n", "")
                .takeIf { it.isNotBlank() }
                ?.let { Base64.decode(it, Base64.DEFAULT).toString(StandardCharsets.UTF_8) }
        }.getOrNull().orEmpty()
        return buildString {
            append("Репозиторий: ").append(repoJson.optString("full_name", "$owner/$name")).append('\n')
            append("Описание: ").append(repoJson.optString("description", "нет")).append('\n')
            append("Язык: ").append(repoJson.optString("language", "не указан")).append('\n')
            append("Звёзды: ").append(repoJson.optInt("stargazers_count", 0)).append('\n')
            if (readme.isNotBlank()) append("README:\n").append(readme.take(MAX_PUBLIC_CONTEXT_CHARS))
        }.take(MAX_PUBLIC_CONTEXT_CHARS)
    }

    fun verifyToken(token: String): GitHubUser {
        val json = execute(apiRequest("GET", "/user", token = token))
        val login = json.optString("login").takeIf { it.isNotBlank() }
            ?: throw IOException("GitHub не вернул имя пользователя")
        return GitHubUser(login)
    }

    /** Create a new file or update an existing one in a single GitHub commit. */
    fun commitFile(
        token: String,
        owner: String,
        repository: String,
        path: String,
        content: String,
        commitMessage: String,
        branch: String?
    ): CommitResult {
        val normalizedPath = path.trim().trim('/')
        if (normalizedPath.isBlank() || normalizedPath.split('/').any { it.isBlank() || it == "." || it == ".." }) {
            throw IllegalArgumentException("Укажите корректный относительный путь к файлу")
        }
        if (owner.isBlank() || repository.isBlank()) {
            throw IllegalArgumentException("Укажите владельца и имя репозитория")
        }
        if (commitMessage.isBlank()) {
            throw IllegalArgumentException("Укажите сообщение коммита")
        }
        val bytes = content.toByteArray(StandardCharsets.UTF_8)
        if (bytes.size > MAX_FILE_BYTES) {
            throw IllegalArgumentException("Размер файла превышает лимит Nova: 1 MiB")
        }

        val encodedPath = normalizedPath.split('/').joinToString("/") { encodePathSegment(it) }
        val contentsPath = "/repos/${encodePathSegment(owner)}/${encodePathSegment(repository)}/contents/$encodedPath"
        val query = branch?.trim()?.takeIf { it.isNotEmpty() }?.let { "?ref=${encodeQueryValue(it)}" }.orEmpty()
        val existingSha = findExistingFileSha(token, contentsPath + query)

        val payload = JSONObject()
            .put("message", commitMessage.trim())
            .put("content", Base64.encodeToString(bytes, Base64.NO_WRAP))
        existingSha?.let { payload.put("sha", it) }
        branch?.trim()?.takeIf { it.isNotEmpty() }?.let { payload.put("branch", it) }

        val request = apiRequest(
            method = "PUT",
            path = contentsPath,
            token = token,
            body = payload.toString()
        )
        val response = execute(request)
        val commitSha = response.optJSONObject("commit")?.optString("sha")
            ?.takeIf { it.isNotBlank() }
            ?: throw IOException("GitHub принял запрос, но не вернул SHA коммита")
        val fileUrl = response.optJSONObject("content")?.optString("html_url")
            ?.takeIf { it.isNotBlank() }
        return CommitResult(commitSha, fileUrl)
    }

    private fun findExistingFileSha(token: String, pathWithQuery: String): String? {
        val request = apiRequest("GET", pathWithQuery, token = token)
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (response.isSuccessful) {
                val sha = runCatching { JSONObject(body).optString("sha") }.getOrNull()
                return sha?.takeIf { it.isNotBlank() }
                    ?: throw IOException("GitHub не вернул SHA существующего файла")
            }
            if (response.code == 404) return null
            throw apiError(response.code, body)
        }
    }

    private fun apiRequest(
        method: String,
        path: String,
        token: String,
        body: String? = null
    ): Request {
        val builder = Request.Builder()
            .url("https://api.github.com$path")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Nova-Android")
            .header("Authorization", "Bearer ${token.trim()}")
        if (body == null) builder.method(method, null)
        else builder.method(method, body.toRequestBody("application/json; charset=utf-8".toMediaType()))
        return builder.build()
    }

    private fun execute(request: Request): JSONObject {
        client.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            return try {
                JSONObject(body)
            } catch (error: Exception) {
                throw IOException("GitHub вернул некорректный JSON", error)
            }
        }
    }

    private fun executePublic(path: String): JSONObject {
        val request = Request.Builder()
            .url("https://api.github.com$path")
            .header("Accept", "application/vnd.github+json")
            .header("X-GitHub-Api-Version", "2022-11-28")
            .header("User-Agent", "Nova-Android")
            .get()
            .build()
        publicClient.newCall(request).execute().use { response ->
            val body = response.body?.string().orEmpty()
            if (!response.isSuccessful) throw apiError(response.code, body)
            return JSONObject(body)
        }
    }

    private fun parsePublicRepository(url: String): Pair<String, String>? = runCatching {
        val uri = URI(url.trim())
        if (uri.scheme != "https" || uri.host.lowercase() != "github.com") return null
        val parts = uri.path.trim('/').split('/').filter { it.isNotBlank() }
        if (parts.size < 2) return null
        val owner = parts[0]
        val name = parts[1].removeSuffix(".git")
        if (owner.isBlank() || name.isBlank()) null else owner to name
    }.getOrNull()

    private fun apiError(status: Int, body: String): IOException {
        val message = runCatching { JSONObject(body).optString("message") }
            .getOrNull()
            ?.takeIf { it.isNotBlank() }
        val explanation = when (status) {
            401 -> "Токен недействителен или истёк"
            403 -> "GitHub запретил действие. Проверьте права токена на Issues: Read and write и доступ к репозиторию"
            404 -> "Репозиторий или файл не найден либо токен не имеет к нему доступа"
            409 -> "Файл изменился параллельно. Обновите данные и повторите отправку"
            422 -> "GitHub отклонил файл, ветку или сообщение коммита"
            else -> message ?: "Ошибка GitHub API"
        }
        return IOException("GitHub API HTTP $status: $explanation")
    }

    private fun encodePathSegment(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    private fun encodeQueryValue(value: String): String =
        URLEncoder.encode(value, StandardCharsets.UTF_8.name()).replace("+", "%20")

    companion object {
        private const val MAX_FILE_BYTES = 1024 * 1024
        private const val MAX_PUBLIC_CONTEXT_CHARS = 5_000
        private const val MAX_ISSUE_BODY_CHARS = 20_000
    }
}
