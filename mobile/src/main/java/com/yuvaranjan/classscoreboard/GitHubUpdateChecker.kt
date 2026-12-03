package com.yuvaranjan.classscoreboard

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.TimeUnit

data class ReleaseUpdate(
    val tagName: String,
    val versionName: String,
    val releaseNotes: String,
    val apkName: String,
    val downloadUrl: String,
    val fileSizeBytes: Long
)

object GitHubUpdateChecker {

    private val client = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(15, TimeUnit.SECONDS)
        .build()

    fun normalizeVersion(raw: String): String {
        return raw.trim().removePrefix("v").removePrefix("V")
    }

    fun isNewerVersion(remoteTag: String, currentVersion: String): Boolean {
        val remoteParts = parseVersionParts(remoteTag)
        val currentParts = parseVersionParts(currentVersion)
        val maxLen = maxOf(remoteParts.size, currentParts.size)
        for (i in 0 until maxLen) {
            val r = remoteParts.getOrElse(i) { 0 }
            val c = currentParts.getOrElse(i) { 0 }
            if (r > c) return true
            if (r < c) return false
        }
        return false
    }

    private fun parseVersionParts(raw: String): List<Int> {
        val cleaned = normalizeVersion(raw)
        if (cleaned.isEmpty()) return listOf(0)
        return cleaned.split(".").map { segment ->
            val numeric = segment.substringBefore("-").filter { it.isDigit() }
            numeric.toIntOrNull() ?: 0
        }
    }

    suspend fun checkLatestRelease(
        currentVersion: String = BuildConfig.VERSION_NAME
    ): Result<ReleaseUpdate?> = withContext(Dispatchers.IO) {
        runCatching {
            val url = "https://api.github.com/repos/${BuildConfig.GITHUB_REPO}/releases/latest"
            val request = Request.Builder()
                .url(url)
                .addHeader("Accept", "application/vnd.github+json")
                .addHeader("User-Agent", "ClassScoreBoard-Android")
                .get()
                .build()

            client.newCall(request).execute().use { response ->
                if (response.code == 404) {
                    return@runCatching null
                }
                val body = response.body?.string().orEmpty()
                if (!response.isSuccessful) {
                    throw IllegalStateException("GitHub API HTTP ${response.code}")
                }
                val json = JSONObject(body)
                if (json.optBoolean("draft", false) || json.optBoolean("prerelease", false)) {
                    return@runCatching null
                }

                val tagName = json.optString("tag_name").trim()
                if (tagName.isEmpty() || !isNewerVersion(tagName, currentVersion)) {
                    return@runCatching null
                }

                val assets = json.optJSONArray("assets") ?: JSONArray()
                val apkAsset = findApkAsset(assets) ?: return@runCatching null

                ReleaseUpdate(
                    tagName = tagName,
                    versionName = normalizeVersion(tagName),
                    releaseNotes = json.optString("body").trim(),
                    apkName = apkAsset.getString("name"),
                    downloadUrl = apkAsset.getString("browser_download_url"),
                    fileSizeBytes = apkAsset.optLong("size", 0L)
                )
            }
        }
    }

    private fun findApkAsset(assets: JSONArray): JSONObject? {
        var firstApk: JSONObject? = null
        for (i in 0 until assets.length()) {
            val asset = assets.optJSONObject(i) ?: continue
            val name = asset.optString("name")
            if (name.endsWith(".apk", ignoreCase = true)) {
                if (name.startsWith("ClassScoreBoard", ignoreCase = true)) {
                    return asset
                }
                if (firstApk == null) {
                    firstApk = asset
                }
            }
        }
        return firstApk
    }
}
