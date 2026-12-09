package com.museek.app.service

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.TimeUnit

data class TrackingSession(
    val videoId: String,
    val cpn: String,
    val playbackUrl: String?,
    val watchtimeUrl: String?,
    val durationSec: Double,
    val cookie: String?,
    val startedAtMs: Long = System.currentTimeMillis(),
    var lastSegmentStartSec: Double = 0.0,
    var completionSent: Boolean = false,
    var synced: Boolean = false
)

class YouTubeHistoryTracker(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .build()
) {
    companion object {
        private const val CPN_CHARS = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        private const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36"

        fun generateCpn(): String {
            val rng = SecureRandom()
            return buildString(16) {
                repeat(16) { append(CPN_CHARS[rng.nextInt(CPN_CHARS.length)]) }
            }
        }

        fun extractCookieValue(cookieStr: String?, name: String): String? {
            if (cookieStr.isNullOrBlank()) return null
            for (part in cookieStr.split(';')) {
                val idx = part.indexOf('=')
                if (idx <= 0) continue
                if (part.substring(0, idx).trim() == name) {
                    return part.substring(idx + 1).trim()
                }
            }
            return null
        }

        fun computeSapisidHash(
            sapisid: String,
            origin: String = "https://www.youtube.com",
            timestampSec: Long = System.currentTimeMillis() / 1000L
        ): String {
            val input = "$timestampSec $sapisid $origin"
            val digest = MessageDigest.getInstance("SHA-1").digest(input.toByteArray(Charsets.UTF_8))
            val hex = digest.joinToString("") { "%02x".format(it) }
            return "${timestampSec}_$hex"
        }

        fun buildAuthHeader(cookieStr: String, origin: String = "https://www.youtube.com", ts: Long = System.currentTimeMillis() / 1000L): String {
            val tokens = mutableListOf<String>()
            val sapisid = extractCookieValue(cookieStr, "SAPISID") ?: extractCookieValue(cookieStr, "__Secure-3PAPISID")
            val p1 = extractCookieValue(cookieStr, "__Secure-1PAPISID")
            val p3 = extractCookieValue(cookieStr, "__Secure-3PAPISID")
            if (!sapisid.isNullOrBlank()) tokens.add("SAPISIDHASH ${computeSapisidHash(sapisid, origin, ts)}")
            if (!p1.isNullOrBlank()) tokens.add("SAPISID1PHASH ${computeSapisidHash(p1, origin, ts)}")
            if (!p3.isNullOrBlank()) tokens.add("SAPISID3PHASH ${computeSapisidHash(p3, origin, ts)}")
            return tokens.joinToString(" ")
        }

        fun shouldTriggerFullRedBar(
            currentSec: Double,
            durationSec: Double,
            thresholdRatio: Double = 0.90,
            isEnded: Boolean = false
        ): Boolean {
            if (durationSec <= 0.0) return isEnded
            if (isEnded) return true
            if (currentSec / durationSec >= thresholdRatio) return true
            if (durationSec > 15.0 && (durationSec - currentSec) <= 8.0) return true
            return false
        }

        fun buildPlaybackPingUrl(baseUrl: String, videoId: String, cpn: String, durationSec: Double): String {
            val builder = baseUrl.toHttpUrlOrNull()?.newBuilder()
                ?: throw IllegalArgumentException("Invalid baseUrl: $baseUrl")
            builder.setQueryParameter("ver", "2")
            builder.setQueryParameter("cpn", cpn)
            builder.setQueryParameter("docid", videoId)
            if (durationSec > 0) builder.setQueryParameter("len", String.format(Locale.US, "%.0f", durationSec))
            builder.setQueryParameter("cmt", "0")
            builder.setQueryParameter("state", "playing")
            builder.setQueryParameter("muted", "0")
            builder.setQueryParameter("volume", "100")
            builder.setQueryParameter("rt", "0.100")
            builder.setQueryParameter("lact", "120")
            return builder.build().toString()
        }

        fun buildWatchtimePingUrl(
            baseUrl: String,
            videoId: String,
            cpn: String,
            st: Double,
            et: Double,
            cmt: Double,
            durationSec: Double,
            state: String,
            isFinal: Boolean,
            rt: Double = 10.0
        ): String {
            val builder = baseUrl.toHttpUrlOrNull()?.newBuilder()
                ?: throw IllegalArgumentException("Invalid baseUrl: $baseUrl")
            builder.setQueryParameter("ver", "2")
            builder.setQueryParameter("cpn", cpn)
            builder.setQueryParameter("docid", videoId)
            builder.setQueryParameter("st", String.format(Locale.US, "%.3f", st))
            builder.setQueryParameter("et", String.format(Locale.US, "%.3f", et))
            builder.setQueryParameter("cmt", String.format(Locale.US, "%.3f", cmt))
            if (durationSec > 0) builder.setQueryParameter("len", String.format(Locale.US, "%.3f", durationSec))
            builder.setQueryParameter("state", state)
            builder.setQueryParameter("muted", "0")
            builder.setQueryParameter("volume", "100")
            builder.setQueryParameter("rt", String.format(Locale.US, "%.3f", rt))
            builder.setQueryParameter("lact", "${(rt * 1000).toLong()}")
            if (isFinal) builder.setQueryParameter("final", "1")
            return builder.build().toString()
        }
    }

    fun startSession(videoId: String?, cookieStr: String?): TrackingSession {
        val cpn = generateCpn()
        if (videoId.isNullOrBlank() || cookieStr.isNullOrBlank()) {
            return TrackingSession(videoId ?: "", cpn, null, null, 0.0, null, synced = false)
        }
        return try {
            val origin = "https://www.youtube.com"
            val auth = buildAuthHeader(cookieStr, origin)
            val bodyJson = JSONObject().apply {
                put("videoId", videoId)
                put("cpn", cpn)
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20260301.00.00")
                        put("hl", "vi")
                        put("gl", "VN")
                    })
                })
            }
            val req = Request.Builder()
                .url("https://www.youtube.com/youtubei/v1/player?prettyPrint=false")
                .post(bodyJson.toString().toRequestBody("application/json; charset=utf-8".toMediaType()))
                .header("Cookie", cookieStr)
                .header("Authorization", auth)
                .header("Origin", origin)
                .header("Referer", "$origin/")
                .header("User-Agent", USER_AGENT)
                .header("X-Goog-AuthUser", "0")
                .build()

            val data = http.newCall(req).execute().use { res ->
                JSONObject(res.body?.string() ?: "{}")
            }
            val pt = data.optJSONObject("playbackTracking")
            val pbUrl = pt?.optJSONObject("videostatsPlaybackUrl")?.optString("baseUrl")?.ifBlank { null }
            val wtUrl = pt?.optJSONObject("videostatsWatchtimeUrl")?.optString("baseUrl")?.ifBlank { null }
            val dur = data.optJSONObject("videoDetails")?.optString("lengthSeconds", "0")?.toDoubleOrNull() ?: 0.0

            if (pbUrl != null) {
                val ping = buildPlaybackPingUrl(pbUrl, videoId, cpn, dur)
                val pingReq = Request.Builder()
                    .url(ping)
                    .get()
                    .header("Cookie", cookieStr)
                    .header("Authorization", buildAuthHeader(cookieStr, origin))
                    .header("Origin", origin)
                    .header("User-Agent", USER_AGENT)
                    .build()
                http.newCall(pingReq).execute().close()
            }

            TrackingSession(
                videoId = videoId,
                cpn = cpn,
                playbackUrl = pbUrl,
                watchtimeUrl = wtUrl,
                durationSec = dur,
                cookie = cookieStr,
                synced = pbUrl != null && wtUrl != null
            )
        } catch (_: Exception) {
            TrackingSession(videoId, cpn, null, null, 0.0, cookieStr, synced = false)
        }
    }

    fun reportProgress(
        session: TrackingSession,
        currentTimeSec: Double,
        durationSec: Double,
        thresholdRatio: Double = 0.90,
        isEnded: Boolean = false
    ): Boolean {
        val effectiveDur = maxOf(session.durationSec, durationSec)
        val clampedPos = currentTimeSec.coerceIn(0.0, effectiveDur.coerceAtLeast(currentTimeSec))
        val reachedFullBar = shouldTriggerFullRedBar(clampedPos, effectiveDur, thresholdRatio, isEnded)
        val sendFullBarNow = reachedFullBar && !session.completionSent

        if (session.watchtimeUrl.isNullOrBlank() || session.cookie.isNullOrBlank()) {
            if (sendFullBarNow) session.completionSent = true
            session.lastSegmentStartSec = clampedPos
            return false
        }

        val st = minOf(session.lastSegmentStartSec, clampedPos)
        val et = if (sendFullBarNow) effectiveDur else clampedPos
        val cmt = if (sendFullBarNow) effectiveDur else clampedPos
        val state = if (sendFullBarNow || isEnded) "ended" else "playing"
        val rt = ((System.currentTimeMillis() - session.startedAtMs) / 1000.0).coerceAtLeast(0.5)

        val pingUrl = buildWatchtimePingUrl(
            baseUrl = session.watchtimeUrl,
            videoId = session.videoId,
            cpn = session.cpn,
            st = st,
            et = et,
            cmt = cmt,
            durationSec = effectiveDur,
            state = state,
            isFinal = sendFullBarNow,
            rt = rt
        )

        return try {
            val req = Request.Builder()
                .url(pingUrl)
                .get()
                .header("Cookie", session.cookie)
                .header("Authorization", buildAuthHeader(session.cookie))
                .header("Origin", "https://www.youtube.com")
                .header("User-Agent", USER_AGENT)
                .build()
            http.newCall(req).execute().use { res ->
                session.lastSegmentStartSec = et
                if (sendFullBarNow) session.completionSent = true
                res.isSuccessful
            }
        } catch (_: Exception) {
            false
        }
    }
}
