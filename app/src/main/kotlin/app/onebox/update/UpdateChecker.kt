package app.onebox.update

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.net.HttpURLConnection
import java.net.URL

/**
 * Reads the repo's latest GitHub Release and says whether it is newer than the installed build. Updating is a link to
 * the APK, opened in the browser: Android's own installer does the rest (no install permission in this app).
 */
object UpdateChecker {
    const val REPO = "manor7777/onebox"

    data class Release(val versionCode: Long, val versionName: String, val notes: String, val apkUrl: String, val pageUrl: String)

    private val tag = Regex("v?(\\d+\\.\\d+\\.(\\d+))")

    /** Tag `v0.1.N` means versionCode N (matches the Gradle build). */
    fun parse(json: String): Release? = runCatching {
        val o = Json.parseToJsonElement(json).jsonObject
        val m = tag.matchEntire(o["tag_name"]!!.jsonPrimitive.content) ?: return null
        val apk = o["assets"]!!.jsonArray.map { it.jsonObject }.firstOrNull { it["name"]!!.jsonPrimitive.content.endsWith(".apk") } ?: return null
        // Only ever offer a download hosted by this repository's GitHub releases.
        val apkUrl = apk["browser_download_url"]!!.jsonPrimitive.content
        if (!apkUrl.startsWith("https://github.com/$REPO/releases/")) return null
        Release(
            versionCode = m.groupValues[2].toLong(), versionName = m.groupValues[1],
            notes = (o["body"] as? JsonPrimitive)?.contentOrNull.orEmpty().trim(),
            apkUrl = apkUrl,
            pageUrl = (o["html_url"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.startsWith("https://github.com/$REPO/") } ?: "https://github.com/$REPO/releases/latest",
        )
    }.getOrNull()

    sealed interface Result {
        data class Found(val release: Release) : Result
        data object UpToDate : Result
        data class Failed(val message: String) : Result
    }

    /** Blocking; run on an IO dispatcher. */
    fun check(installedCode: Long): Result = try {
        val c = URL("https://api.github.com/repos/$REPO/releases/latest").openConnection() as HttpURLConnection
        c.setRequestProperty("Accept", "application/vnd.github+json")
        c.setRequestProperty("User-Agent", "Onebox")
        c.connectTimeout = 15_000; c.readTimeout = 15_000
        try {
            when (c.responseCode) {
                404 -> Result.Failed("No release found yet.")
                200 -> {
                    val r = parse(c.inputStream.bufferedReader().readText())
                    when {
                        r == null -> Result.Failed("The latest release has no APK attached.")
                        r.versionCode > installedCode -> Result.Found(r)
                        else -> Result.UpToDate
                    }
                }
                else -> Result.Failed("GitHub answered HTTP ${c.responseCode}.")
            }
        } finally { c.disconnect() }
    } catch (e: Exception) {
        Result.Failed("Couldn't reach GitHub. Check your connection.")
    }
}
