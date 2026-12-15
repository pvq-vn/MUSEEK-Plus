package com.museek.app.service

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.core.content.FileProvider
import com.museek.app.model.AppUpdateInfo
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.TimeUnit

/**
 * Checks GitHub Releases (pvq-vn/MUSEEK-Plus) for newer Android APK releases,
 * downloads the APK with streaming progress into cacheDir/updates/, and invokes
 * the Android system package installer via FileProvider.
 */
class AppUpdateService(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()
) {
    companion object {
        const val GITHUB_OWNER = "pvq-vn"
        const val GITHUB_REPO = "MUSEEK-Plus"
        const val LATEST_RELEASE_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"
        const val RELEASES_LIST_API_URL = "https://api.github.com/repos/$GITHUB_OWNER/$GITHUB_REPO/releases?per_page=5"
        const val RELEASES_PAGE_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases"
        const val LATEST_RELEASE_WEB_URL = "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/latest"

        fun extractTagFromReleaseUrl(url: String?): String? {
            if (url.isNullOrBlank()) return null
            val m = Regex("/releases/tag/([^/?#]+)").find(url)
            return m?.groupValues?.get(1)?.trim()?.ifBlank { null }
        }

        fun normalizeVersion(raw: String?): String {
            if (raw.isNullOrBlank()) return ""
            val trimmed = raw.trim().removePrefix("v").removePrefix("V")
            val match = Regex("(\\d+(?:\\.\\d+)*)").find(trimmed)
            return match?.groupValues?.get(1) ?: trimmed
        }

        /**
         * Semantic version comparator returning true strictly when [remoteVersion] > [currentVersion].
         * Supports 2, 3, or 4 numeric dot-separated segments (e.g. "v1.2.0" > "1.1.0", "1.10.0" > "1.2.0").
         */
        fun isRemoteVersionNewer(currentVersion: String, remoteVersion: String): Boolean {
            val curNorm = normalizeVersion(currentVersion)
            val remNorm = normalizeVersion(remoteVersion)
            if (curNorm.isBlank() || remNorm.isBlank()) return false
            val curParts = curNorm.split('.').map { it.toIntOrNull() ?: 0 }
            val remParts = remNorm.split('.').map { it.toIntOrNull() ?: 0 }
            val maxLen = maxOf(curParts.size, remParts.size)
            for (i in 0 until maxLen) {
                val c = curParts.getOrElse(i) { 0 }
                val r = remParts.getOrElse(i) { 0 }
                if (r != c) return r > c
            }
            return false
        }

        /**
         * Parses a GitHub Release JSON object into [AppUpdateInfo] if the release version is newer
         * than [currentVersion]; returns null if already up to date (or draft).
         */
        fun parseReleaseIfNewer(releaseJson: JSONObject, currentVersion: String): AppUpdateInfo? {
            if (releaseJson.optBoolean("draft", false)) return null
            val tagName = releaseJson.optString("tag_name", "").trim()
            val name = releaseJson.optString("name", "").trim()
            val candidateVersion = normalizeVersion(tagName).ifBlank { normalizeVersion(name) }
            if (candidateVersion.isBlank()) return null
            if (!isRemoteVersionNewer(currentVersion, candidateVersion)) return null

            val htmlUrl = releaseJson.optString("html_url", "").ifBlank { RELEASES_PAGE_URL }
            val body = releaseJson.optString("body", "").trim()
            val publishedAt = releaseJson.optString("published_at", "").ifBlank { null }

            var apkUrl: String? = null
            var apkName: String? = null
            var apkSize = 0L
            val assets = releaseJson.optJSONArray("assets")
            if (assets != null) {
                val apkCandidates = mutableListOf<Triple<String, String, Long>>()
                for (i in 0 until assets.length()) {
                    val asset = assets.optJSONObject(i) ?: continue
                    val assetName = asset.optString("name", "").trim()
                    val downloadUrl = asset.optString("browser_download_url", "").trim()
                    val size = asset.optLong("size", 0L)
                    if (assetName.endsWith(".apk", ignoreCase = true) && downloadUrl.startsWith("http")) {
                        apkCandidates.add(Triple(assetName, downloadUrl, size))
                    }
                }
                val chosen = apkCandidates.firstOrNull { !it.first.contains("unsigned", ignoreCase = true) }
                    ?: apkCandidates.firstOrNull()
                if (chosen != null) {
                    apkName = chosen.first
                    apkUrl = chosen.second
                    apkSize = chosen.third
                }
            }

            return AppUpdateInfo(
                latestVersion = candidateVersion,
                currentVersion = normalizeVersion(currentVersion).ifBlank { currentVersion },
                releaseName = name.ifBlank { "MUSEEK+ v$candidateVersion" },
                releaseNotes = body.ifBlank { "Cải thiện hiệu năng và sửa lỗi trên phiên bản mới." },
                releasePageUrl = htmlUrl,
                apkDownloadUrl = apkUrl,
                apkFileName = apkName,
                apkSizeBytes = apkSize,
                publishedAt = publishedAt
            )
        }
    }

    /**
     * Queries GitHub Releases API for the newest non-draft release.
     * Returns [AppUpdateInfo] if a newer version exists, or null if up to date / no release published yet.
     */
    fun checkLatestRelease(currentVersion: String): AppUpdateInfo? {
        val req = Request.Builder()
            .url(LATEST_RELEASE_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MUSEEK-Plus-Android/$currentVersion")
            .build()

        http.newCall(req).execute().use { res ->
            if (res.isSuccessful) {
                val body = res.body?.string().orEmpty()
                if (body.isNotBlank()) {
                    return parseReleaseIfNewer(JSONObject(body), currentVersion)
                }
                return null
            }
            if (res.code == 403 || res.code == 429) {
                // Shared NAT/mobile IP hit GitHub unauthenticated API rate limit -> fallback to web redirect (no API rate limit!)
                return checkLatestReleaseViaWebFallback(currentVersion)
            }
            if (res.code != 404) {
                throw IllegalStateException("GitHub API HTTP ${res.code}")
            }
        }

        // Fallback to /releases list (handles repos whose latest release is marked prerelease or newly created)
        val fallbackReq = Request.Builder()
            .url(RELEASES_LIST_API_URL)
            .header("Accept", "application/vnd.github+json")
            .header("User-Agent", "MUSEEK-Plus-Android/$currentVersion")
            .build()
        http.newCall(fallbackReq).execute().use { res ->
            if (res.code == 403 || res.code == 429) {
                return checkLatestReleaseViaWebFallback(currentVersion)
            }
            if (!res.isSuccessful) {
                if (res.code == 404) return null
                throw IllegalStateException("GitHub API HTTP ${res.code}")
            }
            val arr = JSONArray(res.body?.string().orEmpty().ifBlank { "[]" })
            for (i in 0 until arr.length()) {
                val item = arr.optJSONObject(i) ?: continue
                if (item.optBoolean("draft", false)) continue
                return parseReleaseIfNewer(item, currentVersion)
            }
            return null
        }
    }

    /**
     * Rate-limit-free fallback using GitHub's public /releases/latest web redirect.
     */
    private fun checkLatestReleaseViaWebFallback(currentVersion: String): AppUpdateInfo? {
        val webReq = Request.Builder()
            .url(LATEST_RELEASE_WEB_URL)
            .header("User-Agent", "MUSEEK-Plus-Android/$currentVersion")
            .build()
        val finalUrl: String
        val htmlBody: String
        http.newCall(webReq).execute().use { res ->
            if (!res.isSuccessful) {
                if (res.code == 404) return null
                throw IllegalStateException("GitHub Web HTTP ${res.code}")
            }
            finalUrl = res.request.url.toString()
            htmlBody = res.body?.string().orEmpty()
        }
        val tag = extractTagFromReleaseUrl(finalUrl) ?: return null
        val latestVersion = normalizeVersion(tag)
        if (!isRemoteVersionNewer(currentVersion, latestVersion)) return null

        val apkMatch = Regex("""/$GITHUB_OWNER/$GITHUB_REPO/releases/download/[^"'\s<>]+\.apk""", RegexOption.IGNORE_CASE).find(htmlBody)
        val apkUrl = if (apkMatch != null) {
            "https://github.com${apkMatch.value}"
        } else {
            "https://github.com/$GITHUB_OWNER/$GITHUB_REPO/releases/download/$tag/MUSEEK-Plus-$tag-android.apk"
        }
        val apkName = apkUrl.substringAfterLast('/')
        return AppUpdateInfo(
            latestVersion = latestVersion,
            currentVersion = normalizeVersion(currentVersion).ifBlank { currentVersion },
            releaseName = "MUSEEK+ Android $tag",
            releaseNotes = "Đã có phiên bản mới $tag trên GitHub. Bấm Cập nhật ngay để tải và cài đặt tệp APK mới nhất.",
            releasePageUrl = finalUrl,
            apkDownloadUrl = apkUrl,
            apkFileName = apkName,
            apkSizeBytes = 0L
        )
    }

    /**
     * Streams the release APK to cacheDir/updates/ and reports progress (0f..1f, or -1f if unknown size).
     */
    fun downloadApk(
        context: Context,
        updateInfo: AppUpdateInfo,
        onProgress: (Float) -> Unit
    ): File {
        val downloadUrl = updateInfo.apkDownloadUrl
            ?: throw IllegalStateException("Phiên bản phát hành chưa đính kèm tệp APK.")
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean previous cached APKs so cache never bloats
        updatesDir.listFiles()?.forEach { old ->
            if (old.isFile && old.name.endsWith(".apk", ignoreCase = true)) {
                runCatching { old.delete() }
            }
        }
        val safeName = (updateInfo.apkFileName ?: "MUSEEK-Plus-v${updateInfo.latestVersion}.apk")
            .replace(Regex("[^A-Za-z0-9._-]"), "_")
        val destFile = File(updatesDir, safeName)

        val req = Request.Builder()
            .url(downloadUrl)
            .header("User-Agent", "MUSEEK-Plus-Android/${updateInfo.currentVersion}")
            .build()

        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                throw IllegalStateException("Không thể tải tệp APK (HTTP ${res.code}).")
            }
            val body = res.body ?: throw IllegalStateException("Dữ liệu tải về trống.")
            val totalBytes = body.contentLength().takeIf { it > 0L } ?: updateInfo.apkSizeBytes
            if (totalBytes <= 0L) onProgress(-1f)

            var downloaded = 0L
            var lastReportedPct = -1
            body.byteStream().use { input ->
                FileOutputStream(destFile).use { output ->
                    val buf = ByteArray(16 * 1024)
                    while (true) {
                        val read = input.read(buf)
                        if (read < 0) break
                        output.write(buf, 0, read)
                        downloaded += read
                        if (totalBytes > 0L) {
                            val ratio = (downloaded.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
                            val pct = (ratio * 100f).toInt()
                            if (pct != lastReportedPct) {
                                lastReportedPct = pct
                                onProgress(ratio)
                            }
                        }
                    }
                    output.flush()
                }
            }
        }
        onProgress(1f)
        return destFile
    }

    /**
     * Launches Android's system package installer for [apkFile] via FileProvider.
     * On Android 8.0+ without unknown-sources permission, prompts the user directly to allow installing.
     */
    fun launchApkInstaller(context: Context, apkFile: File): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !context.packageManager.canRequestPackageInstalls()) {
                val permIntent = Intent(
                    Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${context.packageName}")
                ).apply {
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(permIntent)
                return false
            }
            val apkUri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                apkFile
            )
            val installIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(apkUri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(installIntent)
            true
        } catch (_: Exception) {
            false
        }
    }
}
