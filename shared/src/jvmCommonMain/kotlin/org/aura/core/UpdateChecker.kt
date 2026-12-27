package org.aura.core

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.header
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

sealed interface UpdateStatus {
    data class UpToDate(val currentVersion: String) : UpdateStatus
    data class Available(val version: String, val url: String, val notes: String?) : UpdateStatus
    data class Unavailable(val message: String) : UpdateStatus
}

/**
 * User-triggered GitHub Releases update checker (never runs automatically in the background).
 */
class UpdateChecker(
    private val http: HttpClient,
    private val repoSlug: String = "Anonymous-Ekansh/AURA",
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(currentVersion: String): UpdateStatus = runCatching {
        val res = http.get("https://api.github.com/repos/$repoSlug/releases/latest") {
            header(HttpHeaders.Accept, "application/vnd.github+json")
            header(HttpHeaders.UserAgent, "Orphic-Android")
        }
        when (res.status) {
            HttpStatusCode.NotFound -> return UpdateStatus.UpToDate(currentVersion)
            HttpStatusCode.OK -> {
                val root = json.parseToJsonElement(res.bodyAsText()).jsonObject
                val tag = root["tag_name"]?.jsonPrimitive?.content?.trim().orEmpty()
                val htmlUrl = root["html_url"]?.jsonPrimitive?.content?.trim()
                    ?: "https://github.com/$repoSlug/releases"
                val notes = root["body"]?.jsonPrimitive?.content?.trim()?.take(240)?.ifBlank { null }
                if (tag.isBlank()) return UpdateStatus.UpToDate(currentVersion)
                val cleanTag = tag.removePrefix("v").removePrefix("V")
                if (compareVersions(currentVersion, cleanTag) < 0) {
                    UpdateStatus.Available(cleanTag, htmlUrl, notes)
                } else {
                    UpdateStatus.UpToDate(currentVersion)
                }
            }
            else -> UpdateStatus.Unavailable("Update check returned HTTP ${res.status.value}.")
        }
    }.getOrElse {
        UpdateStatus.Unavailable("Couldn’t reach GitHub releases.")
    }

    companion object {
        fun compareVersions(a: String, b: String): Int {
            val pa = a.removePrefix("v").removePrefix("V").split('.', '-', '+')
                .takeWhile { it.all(Char::isDigit) && it.isNotEmpty() }.map { it.toInt() }
            val pb = b.removePrefix("v").removePrefix("V").split('.', '-', '+')
                .takeWhile { it.all(Char::isDigit) && it.isNotEmpty() }.map { it.toInt() }
            val n = maxOf(pa.size, pb.size)
            for (i in 0 until n) {
                val va = pa.getOrElse(i) { 0 }
                val vb = pb.getOrElse(i) { 0 }
                if (va != vb) return va.compareTo(vb)
            }
            return 0
        }
    }
}
