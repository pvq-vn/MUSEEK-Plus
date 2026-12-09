package com.museek.app.model

import java.net.URI

object MultiPlatformUrlParser {

    fun parse(rawUrl: String?): ParsedMediaUrl? {
        if (rawUrl.isNullOrBlank()) return null
        val trimmed = rawUrl.trim()
        val uri = try {
            URI(trimmed)
        } catch (_: Exception) {
            return null
        }

        val host = (uri.host ?: return null).removePrefix("www.").lowercase()
        val path = uri.path ?: ""
        val queryParams = parseQuery(uri.rawQuery)

        if (host == "youtube.com" || host == "m.youtube.com" || host == "music.youtube.com" || host == "youtu.be") {
            val listId = queryParams["list"]
            val vParam = queryParams["v"]

            if (!listId.isNullOrBlank() && path.startsWith("/playlist")) {
                return ParsedMediaUrl("youtube", "playlist", listId, trimmed)
            }
            if (!listId.isNullOrBlank() && !path.startsWith("/watch")) {
                return ParsedMediaUrl("youtube", "playlist", listId, trimmed)
            }
            if (!listId.isNullOrBlank() && !vParam.isNullOrBlank() && (!listId.startsWith("RD") || listId.startsWith("RDCLAK"))) {
                return ParsedMediaUrl("youtube", "playlist", listId, trimmed)
            }
            if (!vParam.isNullOrBlank()) {
                return ParsedMediaUrl("youtube", "video", vParam, trimmed)
            }
            if (host == "youtu.be") {
                val id = path.trim('/').split('/').firstOrNull()
                if (!id.isNullOrBlank()) return ParsedMediaUrl("youtube", "video", id, trimmed)
            }
            val shortsMatch = Regex("^/(shorts|live|embed)/([a-zA-Z0-9_-]{6,})").find(path)
            if (shortsMatch != null) {
                return ParsedMediaUrl("youtube", "video", shortsMatch.groupValues[2], trimmed)
            }
        }

        if (host == "open.spotify.com") {
            val parts = path.trim('/').split('/').filter { it.isNotBlank() }
            val clean = if (parts.firstOrNull()?.startsWith("intl-") == true) parts.drop(1) else parts
            val type = clean.getOrNull(0)
            val id = clean.getOrNull(1)
            if (!id.isNullOrBlank() && (type == "playlist" || type == "album" || type == "track")) {
                return ParsedMediaUrl("spotify", type, id, trimmed)
            }
        }

        if (host == "zingmp3.vn") {
            val m = Regex("/(bai-hat|album|playlist)/[^/]+/([A-Z0-9]+)\\.html", RegexOption.IGNORE_CASE).find(path)
            if (m != null) {
                val kind = if (m.groupValues[1].equals("bai-hat", true)) "track" else "playlist"
                return ParsedMediaUrl("zingmp3", kind, m.groupValues[2], trimmed)
            }
        }

        if (host == "nhaccuatui.com") {
            val m = Regex("/(bai-hat|playlist)/[^.]+\\.([a-zA-Z0-9]+)\\.html", RegexOption.IGNORE_CASE).find(path)
            if (m != null) {
                val kind = if (m.groupValues[1].equals("bai-hat", true)) "track" else "playlist"
                return ParsedMediaUrl("nct", kind, m.groupValues[2], trimmed)
            }
        }

        return null
    }

    private fun parseQuery(rawQuery: String?): Map<String, String> {
        if (rawQuery.isNullOrBlank()) return emptyMap()
        val map = mutableMapOf<String, String>()
        for (pair in rawQuery.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0) {
                val k = pair.substring(0, idx)
                val v = pair.substring(idx + 1)
                map[k] = v
            }
        }
        return map
    }
}
