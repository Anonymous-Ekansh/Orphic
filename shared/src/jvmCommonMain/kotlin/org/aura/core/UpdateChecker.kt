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
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.withTimeoutOrNull

class UpdateChecker(
    private val http: HttpClient,
    private val repoSlug: String = "Anonymous-Ekansh/Orphic",
) {
    private val json = Json { ignoreUnknownKeys = true }

    suspend fun check(currentVersion: String): UpdateStatus = try {
        withTimeoutOrNull(8_000) {
            val response = http.get("https://api.github.com/repos/$repoSlug/releases/latest") {
                header(HttpHeaders.Accept, "application/vnd.github+json")
                header(HttpHeaders.UserAgent, "Orphic-Android")
            }
            when (response.status) {
                HttpStatusCode.NotFound -> UpdateStatus.UpToDate(currentVersion)
                HttpStatusCode.OK -> parse(currentVersion, json.parseToJsonElement(response.bodyAsText()).jsonObject)
                else -> UpdateStatus.Unavailable("Update check returned HTTP ${response.status.value}.")
            }
        } ?: UpdateStatus.Unavailable("The update check timed out.")
    } catch (cancel: CancellationException) {
        throw cancel
    } catch (_: Exception) {
        UpdateStatus.Unavailable("Couldn’t reach GitHub releases.")
    }

    internal fun parse(current: String, root: JsonObject): UpdateStatus {
        val tag = root["tag_name"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        val version = tag.removePrefix("v").removePrefix("V")
        if (!Regex("""\d{1,9}(?:\.\d{1,9}){1,3}""").matches(version) ||
            root["draft"]?.jsonPrimitive?.content == "true" || root["prerelease"]?.jsonPrimitive?.content == "true"
        ) return UpdateStatus.Unavailable("No stable release information is available.")
        if (compareVersions(current, version) >= 0) return UpdateStatus.UpToDate(current)

        // Only construct links under the configured repository. Never launch arbitrary release text.
        val releases = "https://github.com/$repoSlug/releases"
        val apks = (root["assets"] as? JsonArray).orEmpty().filterIsInstance<JsonObject>()
            .filter { it["state"]?.jsonPrimitive?.content == "uploaded" }
            .mapNotNull { it["name"]?.jsonPrimitive?.contentOrNull }
            .filter { Regex("""[A-Za-z0-9_-][A-Za-z0-9_.-]*\.apk""").matches(it) && !it.contains("debug", true) }
        val apk = apks.firstOrNull { it == "orphic-v$version-android.apk" } ?: apks.singleOrNull()
        val url = if (apk != null) "$releases/download/$tag/$apk" else "$releases/tag/$tag"
        val notes = root["body"]?.jsonPrimitive?.contentOrNull?.trim()?.take(3000)?.ifBlank { null }
        return UpdateStatus.Available(version, url, notes)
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
