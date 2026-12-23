package com.museek.app.service

import com.museek.app.model.ChartArtistItem
import com.museek.app.model.ChartCountry
import com.museek.app.model.ChartRankedTrack
import com.museek.app.model.ChartTab
import com.museek.app.model.ChartTrend
import com.museek.app.model.MultiPlatformUrlParser
import com.museek.app.model.Track
import com.museek.app.model.YouTubeChartPlaylistResult
import com.museek.app.model.YouTubeChartsOverview
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder
import java.util.Base64
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

data class ImportedPlaylistResult(
    val title: String,
    val sourceType: String,
    val sourceUrl: String,
    val coverUrl: String?,
    val tracks: List<Track>
)

data class RemotePlaylistSummary(
    val playlistId: String,
    val title: String,
    val coverUrl: String?,
    val sourceUrl: String
)

data class ResolvedAudioStream(
    val url: String,
    val userAgent: String,
    val mimeType: String = "audio/mp4",
    val contentLength: Long = -1L,
    val bitrate: Int = 128000,
    val itag: Int = 0,
    val qualityLabel: String? = null,
    val height: Int = 0,
    val fps: Int = 30,
    val clientUsed: String = ""
)

data class ResolvedMediaStreams(
    val audio: ResolvedAudioStream,
    val video: ResolvedAudioStream? = null,
    val videoFormats: List<ResolvedAudioStream> = listOfNotNull(video),
    val hasUltraHdFetched: Boolean = false,
    val viewCount: Long = 0L,
    val durationSec: Int = 0,
    val publishedAt: String? = null,
    val publishedTs: Long = 0L
)

private data class DirectStreamClientConfig(
    val name: String,
    val clientName: String,
    val clientId: String,
    val clientVersion: String,
    val deviceMake: String,
    val deviceModel: String,
    val osName: String,
    val osVersion: String,
    val userAgent: String
)

class UnplayableVideoException(
    val videoId: String,
    val playabilityStatus: String,
    val reason: String,
    val isPermanent: Boolean,
    message: String
) : java.io.IOException(message)

class YouTubeInnerTubeClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .retryOnConnectionFailure(true)
        .build()
) {
    // Tighter timeouts dedicated to /player stream resolution so hung sockets never stall playback for 25s+
    private val streamHttp: OkHttpClient = http.newBuilder()
        .connectTimeout(5, TimeUnit.SECONDS)
        .readTimeout(7, TimeUnit.SECONDS)
        .retryOnConnectionFailure(false)
        .build()
    private val jsonMedia = "application/json; charset=utf-8".toMediaType()
    private val streamCache = ConcurrentHashMap<String, Pair<ResolvedMediaStreams, Long>>()
    private val chartsOverviewCache = ConcurrentHashMap<String, Pair<YouTubeChartsOverview, Long>>()
    private val chartsPlaylistCache = ConcurrentHashMap<String, Pair<YouTubeChartPlaylistResult, Long>>()
    @Volatile
    private var cachedVisitorData: String? = null
    @Volatile
    private var visitorDataExpiresAtMs: Long = 0L

    private fun buildContext(clientName: String = "WEB", clientVersion: String = "2.20260301.00.00"): JSONObject =
        JSONObject().apply {
            put("client", JSONObject().apply {
                put("clientName", clientName)
                put("clientVersion", clientVersion)
                put("hl", "vi")
                put("gl", "VN")
            })
        }

    private fun postInnerTube(
        endpoint: String,
        payload: JSONObject,
        headers: Map<String, String> = emptyMap(),
        origin: String = "https://www.youtube.com",
        cookie: String? = null,
        client: OkHttpClient = http
    ): JSONObject {
        val reqBuilder = Request.Builder()
            .url("$origin/youtubei/v1/$endpoint?prettyPrint=false")
            .post(payload.toString().toRequestBody(jsonMedia))
            .header("Content-Type", "application/json")
            .header("Origin", origin)
            .header("Referer", "$origin/")
            .header("User-Agent", "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 Chrome/134.0.0.0 Safari/537.36")

        if (!cookie.isNullOrBlank()) {
            reqBuilder.header("Cookie", cookie)
            reqBuilder.header("X-Goog-AuthUser", "0")
            val auth = YouTubeHistoryTracker.buildAuthHeader(cookie, origin)
            if (auth.isNotBlank()) reqBuilder.header("Authorization", auth)
        }
        for ((k, v) in headers) reqBuilder.header(k, v)

        client.newCall(reqBuilder.build()).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("InnerTube $endpoint failed: HTTP ${res.code}")
            return JSONObject(res.body?.string() ?: "{}")
        }
    }

    fun searchYouTube(query: String, limit: Int = 25): List<Track> {
        val payload = JSONObject().apply {
            put("context", buildContext())
            put("query", query)
            put("params", "EgIQAQ%3D%3D")
        }
        val root = postInnerTube("search", payload)
        val out = mutableListOf<Track>()
        collectVideoRenderers(root, out, limit)
        return out
    }

    /**
     * Fetches official YouTube Music Charts (charts.youtube.com data) for any of the 70 supported countries
     * via YouTube Music's public FEmusic_charts endpoint.
     */
    fun getYouTubeChartsOverview(countryCode: String = "VN", forceRefresh: Boolean = false): YouTubeChartsOverview {
        val code = countryCode.trim().uppercase().ifBlank { "VN" }
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            chartsOverviewCache[code]?.let { (cached, exp) ->
                if (exp > now) return cached
            }
        }

        val gl = if (code == "ZZ") "US" else code
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20260401.01.00")
                    put("hl", "vi")
                    put("gl", gl)
                })
            })
            put("browseId", "FEmusic_charts")
            put("formData", JSONObject().apply {
                put("selectedValues", JSONArray().put(code))
            })
        }

        val root = postInnerTube(
            endpoint = "browse",
            payload = payload,
            origin = "https://music.youtube.com"
        )

        val sections = root.optJSONObject("contents")
            ?.optJSONObject("singleColumnBrowseResultsRenderer")
            ?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents") ?: JSONArray()

        val countries = mutableListOf<ChartCountry>()
        var resolvedCountryName = if (code == "ZZ") "Toàn cầu" else code
        val videoTabs = mutableListOf<ChartTab>()
        val genreTabs = mutableListOf<ChartTab>()
        val topArtists = mutableListOf<ChartArtistItem>()

        for (i in 0 until sections.length()) {
            val sec = sections.optJSONObject(i) ?: continue

            // Section 0: Country picker dropdown
            sec.optJSONObject("musicShelfRenderer")?.let { shelf ->
                val subheaders = shelf.optJSONArray("subheaders")
                val btn = subheaders?.optJSONObject(0)
                    ?.optJSONObject("musicSideAlignedItemRenderer")
                    ?.optJSONArray("startItems")
                    ?.optJSONObject(0)
                    ?.optJSONObject("musicSortFilterButtonRenderer")
                val activeTitle = extractRunsText(btn?.optJSONObject("title"))
                if (activeTitle.isNotBlank()) resolvedCountryName = activeTitle
                val options = btn?.optJSONObject("menu")
                    ?.optJSONObject("musicMultiSelectMenuRenderer")
                    ?.optJSONArray("options")
                if (options != null) {
                    val seenCodes = HashSet<String>()
                    for (j in 0 until options.length()) {
                        val item = options.optJSONObject(j)?.optJSONObject("musicMultiSelectMenuItemRenderer") ?: continue
                        val name = extractRunsText(item.optJSONObject("title"))
                        val rawKey = item.optString("formItemEntityKey", "")
                        val parsedCode = decodeChartCountryCode(rawKey)
                        if (parsedCode != null && name.isNotBlank() && seenCodes.add(parsedCode)) {
                            countries.add(ChartCountry(parsedCode, name))
                        }
                    }
                }
            }

            // Carousel shelves: Video charts, Genres, Top Artists
            sec.optJSONObject("musicCarouselShelfRenderer")?.let { carousel ->
                val shelfTitle = extractRunsText(
                    carousel.optJSONObject("header")
                        ?.optJSONObject("musicCarouselShelfBasicHeaderRenderer")
                        ?.optJSONObject("title")
                )
                val lowerShelf = shelfTitle.lowercase()
                val contents = carousel.optJSONArray("contents") ?: JSONArray()

                if (lowerShelf.contains("nghệ sĩ") || lowerShelf.contains("artist")) {
                    for (j in 0 until contents.length()) {
                        val row = contents.optJSONObject(j)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
                        val idxObj = row.optJSONObject("customIndexColumn")?.optJSONObject("musicCustomIndexColumnRenderer")
                        val rank = extractRunsText(idxObj?.optJSONObject("text")).toIntOrNull() ?: (j + 1)
                        val trend = parseChartTrend(idxObj?.optJSONObject("icon")?.optString("iconType", ""))
                        val cols = row.optJSONArray("flexColumns")
                        val name = extractRunsText(cols?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                        val subs = extractRunsText(cols?.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                        val thumb = pickBestSource(
                            row.optJSONObject("thumbnail")
                                ?.optJSONObject("musicThumbnailRenderer")
                                ?.optJSONObject("thumbnail")
                                ?.optJSONArray("thumbnails")
                        )
                        val browseId = row.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId", "")?.ifBlank { null }
                        if (name.isNotBlank()) {
                            topArtists.add(ChartArtistItem(rank, trend, name, subs, thumb, browseId))
                        }
                    }
                } else if (!lowerShelf.contains("podcast")) {
                    val isGenreShelf = lowerShelf.contains("dòng nhạc") || lowerShelf.contains("genre")
                    for (j in 0 until contents.length()) {
                        val card = contents.optJSONObject(j)?.optJSONObject("musicTwoRowItemRenderer") ?: continue
                        val title = extractRunsText(card.optJSONObject("title"))
                        val browseId = card.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId", "")?.ifBlank { null }
                            ?: continue
                        val thumb = pickBestSource(
                            card.optJSONObject("thumbnailRenderer")
                                ?.optJSONObject("musicThumbnailRenderer")
                                ?.optJSONObject("thumbnail")
                                ?.optJSONArray("thumbnails")
                        )
                        val tab = ChartTab(
                            id = if (isGenreShelf) "genre_$j" else classifyChartTabId(title, j),
                            shortLabel = shortenChartTabLabel(title, isGenreShelf),
                            fullTitle = title,
                            browseId = browseId,
                            coverUrl = thumb,
                            isArtistChart = false
                        )
                        if (isGenreShelf) genreTabs.add(tab) else videoTabs.add(tab)
                    }
                }
            }
        }

        val orderedTabs = mutableListOf<ChartTab>()
        // 1. Official YouTube Charts "Top 100 Songs" tab (signature charts.youtube.com/charts/TopSongs)
        KNOWN_TOP_SONGS_CHARTS[code]?.let { topSongsBrowseId ->
            val fullTitle = if (code == "ZZ") "100 bài hát hàng đầu trên thế giới" else "100 bài hát hàng đầu tại $resolvedCountryName"
            orderedTabs.add(
                ChartTab(
                    id = "top_songs",
                    shortLabel = "Top 100 Bài hát",
                    fullTitle = fullTitle,
                    browseId = topSongsBrowseId,
                    isArtistChart = false
                )
            )
        }
        // 2. Sort video charts intuitively: Trending -> Daily Videos -> Top 100 MV -> Live 100
        val priorityOrder = listOf("trending", "daily_videos", "top_videos", "live_videos")
        videoTabs.sortedBy { t -> priorityOrder.indexOf(t.id).let { if (it < 0) 99 else it } }
            .forEach { orderedTabs.add(it) }
        // 3. Top Artists tab
        if (topArtists.isNotEmpty()) {
            orderedTabs.add(
                ChartTab(
                    id = "top_artists",
                    shortLabel = "Top Nghệ sĩ",
                    fullTitle = "Nghệ sĩ hàng đầu • $resolvedCountryName",
                    browseId = null,
                    isArtistChart = true
                )
            )
        }
        // 4. Genre charts (Pop, Hip Hop, Dance, Rock, ...) when available
        genreTabs.forEach { orderedTabs.add(it) }

        val overview = YouTubeChartsOverview(
            countryCode = code,
            countryName = countries.firstOrNull { it.code == code }?.name ?: resolvedCountryName,
            countries = countries.ifEmpty { DEFAULT_CHART_COUNTRIES },
            tabs = orderedTabs,
            topArtists = topArtists
        )
        chartsOverviewCache[code] = overview to (now + 15 * 60 * 1000L)
        return overview
    }

    /**
     * Fetches the ranked track list for a YouTube Chart playlist browseId (e.g., Top 100 Songs, Trending 20, Top 100 MV).
     */
    fun getYouTubeChartPlaylistTracks(browseId: String, countryCode: String = "VN", forceRefresh: Boolean = false): YouTubeChartPlaylistResult {
        val key = "$countryCode::$browseId"
        val now = System.currentTimeMillis()
        if (!forceRefresh) {
            chartsPlaylistCache[key]?.let { (cached, exp) ->
                if (exp > now) return cached
            }
        }

        val gl = if (countryCode.equals("ZZ", ignoreCase = true)) "US" else countryCode.uppercase().ifBlank { "VN" }
        val payload = JSONObject().apply {
            put("context", JSONObject().apply {
                put("client", JSONObject().apply {
                    put("clientName", "WEB_REMIX")
                    put("clientVersion", "1.20260401.01.00")
                    put("hl", "vi")
                    put("gl", gl)
                })
            })
            put("browseId", if (browseId.startsWith("VL")) browseId else "VL$browseId")
        }

        val root = postInnerTube(
            endpoint = "browse",
            payload = payload,
            origin = "https://music.youtube.com"
        )

        val twoCol = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
        val header = twoCol?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.optJSONObject(0)
            ?.optJSONObject("musicResponsiveHeaderRenderer")

        val title = extractRunsText(header?.optJSONObject("title")).ifBlank { "Bảng xếp hạng YouTube" }
        val subtitle = listOf(
            extractRunsText(header?.optJSONObject("subtitle")),
            extractRunsText(header?.optJSONObject("secondSubtitle"))
        ).filter { it.isNotBlank() }.joinToString(" • ")

        val shelfItems = twoCol?.optJSONObject("secondaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.optJSONObject(0)
            ?.optJSONObject("musicPlaylistShelfRenderer")
            ?.optJSONArray("contents") ?: JSONArray()

        val ranked = mutableListOf<ChartRankedTrack>()
        val seenIds = HashSet<String>()
        for (i in 0 until shelfItems.length()) {
            val row = shelfItems.optJSONObject(i)?.optJSONObject("musicResponsiveListItemRenderer") ?: continue
            val videoId = row.optJSONObject("playlistItemData")?.optString("videoId", "")?.ifBlank { null }
                ?: row.optJSONObject("overlay")
                    ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                    ?.optJSONObject("content")
                    ?.optJSONObject("musicPlayButtonRenderer")
                    ?.optJSONObject("playNavigationEndpoint")
                    ?.optJSONObject("watchEndpoint")
                    ?.optString("videoId", "")
                    ?.ifBlank { null }
                ?: continue
            if (!seenIds.add(videoId)) continue

            val idxObj = row.optJSONObject("customIndexColumn")?.optJSONObject("musicCustomIndexColumnRenderer")
            val rank = extractRunsText(idxObj?.optJSONObject("text")).toIntOrNull() ?: (ranked.size + 1)
            val trend = parseChartTrend(idxObj?.optJSONObject("icon")?.optString("iconType", ""))
            val flexCols = row.optJSONArray("flexColumns")
            val trackTitle = extractRunsText(flexCols?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                .ifBlank { "Video $videoId" }
            val artist = extractRunsText(flexCols?.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                .ifBlank { "YouTube" }
            val fixedCols = row.optJSONArray("fixedColumns")
            val durStr = extractRunsText(fixedCols?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFixedColumnRenderer")?.optJSONObject("text"))
            val thumb = pickBestSource(
                row.optJSONObject("thumbnail")
                    ?.optJSONObject("musicThumbnailRenderer")
                    ?.optJSONObject("thumbnail")
                    ?.optJSONArray("thumbnails")
            ) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"

            ranked.add(
                ChartRankedTrack(
                    rank = rank,
                    trend = trend,
                    track = Track(
                        id = "yt:$videoId",
                        source = "youtube",
                        sourceId = videoId,
                        youtubeVideoId = videoId,
                        title = trackTitle,
                        artist = artist,
                        thumbnailUrl = thumb,
                        durationSec = parseDurationText(durStr)
                    )
                )
            )
        }

        val result = YouTubeChartPlaylistResult(title = title, subtitle = subtitle, tracks = ranked)
        chartsPlaylistCache[key] = result to (now + 15 * 60 * 1000L)
        return result
    }

    fun getVideoDetails(videoId: String): Track {
        val payload = JSONObject().apply {
            put("context", buildContext())
            put("videoId", videoId)
        }
        val root = postInnerTube("player", payload)
        val vd = root.optJSONObject("videoDetails") ?: JSONObject()
        val micro = root.optJSONObject("microformat")?.optJSONObject("playerMicroformatRenderer")
        val pubDate = micro?.optString("publishDate", "")?.takeIf { it.isNotBlank() }
        val pubTs = parseIsoDateToEpochSec(pubDate)
        val thumbs = vd.optJSONObject("thumbnail")?.optJSONArray("thumbnails")
        val thumb = pickThumb(thumbs, videoId)
        return Track(
            id = "yt:$videoId",
            source = "youtube",
            sourceId = videoId,
            youtubeVideoId = videoId,
            title = vd.optString("title", "Video $videoId"),
            artist = vd.optString("author", "YouTube"),
            channelId = vd.optString("channelId", "").ifBlank { null },
            thumbnailUrl = thumb,
            durationSec = vd.optString("lengthSeconds", "0").toIntOrNull() ?: 0,
            viewCount = vd.optString("viewCount", "0").toLongOrNull() ?: 0L,
            publishedAt = pubDate,
            publishedTs = pubTs
        )
    }

    /**
     * Fetches ALL tracks in a YouTube / YouTube Music playlist via InnerTube continuation tokens.
     * Supports modern 2026 lockupViewModel + pageHeaderRenderer AND legacy playlistVideoRenderer,
     * plus authenticated Cookie + SAPISIDHASH for private/unlisted playlists.
     */
    fun getFullPlaylist(
        playlistId: String,
        cookie: String? = null,
        onPage: ((batch: List<Track>, title: String, coverUrl: String?) -> Unit)? = null
    ): ImportedPlaylistResult {
        val cleanId = playlistId.removePrefix("VL").trim()
        val browseId = "VL$cleanId"
        val firstPayload = JSONObject().apply {
            put("context", buildContext())
            put("browseId", browseId)
        }
        var activeCookie = cookie
        var currentJson = try {
            postInnerTube("browse", firstPayload, cookie = activeCookie)
        } catch (e: Exception) {
            if (!activeCookie.isNullOrBlank()) {
                activeCookie = null
                postInnerTube("browse", firstPayload, cookie = null)
            } else throw e
        }

        val title = extractPlaylistTitle(currentJson).ifBlank { "YouTube Playlist $cleanId" }
        val tracks = mutableListOf<Track>()
        val seenIds = HashSet<String>()
        val seenTokens = HashSet<String>()

        var guardPages = 0
        var emptyStreak = 0
        while (guardPages < 500) {
            guardPages++
            val batch = mutableListOf<Track>()
            collectPlaylistItems(currentJson, batch)
            val newTracks = mutableListOf<Track>()
            for (t in batch) {
                if (seenIds.add(t.id)) {
                    tracks.add(t)
                    newTracks.add(t)
                }
            }
            if (newTracks.isNotEmpty()) {
                emptyStreak = 0
                onPage?.invoke(newTracks, title, tracks.firstOrNull()?.thumbnailUrl)
            } else {
                emptyStreak++
            }
            val token = findPlaylistContinuationToken(currentJson, seenTokens) ?: break
            seenTokens.add(token)
            val contPayload = JSONObject().apply {
                put("context", buildContext())
                put("continuation", token)
            }
            currentJson = postInnerTube("browse", contPayload, cookie = activeCookie)
            if (emptyStreak >= 3) break
        }

        return ImportedPlaylistResult(
            title = title,
            sourceType = "youtube",
            sourceUrl = "https://www.youtube.com/playlist?list=$cleanId",
            coverUrl = tracks.firstOrNull()?.thumbnailUrl,
            tracks = tracks
        )
    }

    fun listUserYouTubePlaylists(cookie: String): List<RemotePlaylistSummary> {
        val discovered = linkedMapOf<String, RemotePlaylistSummary>()
        fun register(s: RemotePlaylistSummary) {
            if (!discovered.containsKey(s.playlistId)) discovered[s.playlistId] = s
        }

        // 1. Main YouTube Playlists Aggregation (propagate 401/loggedOut!)
        val seenTokens = HashSet<String>()
        var json = postInnerTube(
            endpoint = "browse",
            payload = JSONObject().apply {
                put("context", buildContext("WEB", "2.20260301.00.00"))
                put("browseId", "FEplaylist_aggregation")
            },
            origin = "https://www.youtube.com",
            cookie = cookie
        )
        val isLoggedOut = json.optJSONObject("responseContext")
            ?.optJSONObject("mainAppWebResponseContext")
            ?.optBoolean("loggedOut", false) == true
        if (isLoggedOut) {
            throw IllegalStateException("Phiên đăng nhập YouTube đã hết hạn — vui lòng đăng nhập lại.")
        }
        extractUserPlaylistsFromBrowseJson(json).forEach(::register)

        var pages = 0
        while (pages < 20) {
            pages++
            val tok = findContinuationToken(json, seenTokens) ?: break
            seenTokens.add(tok)
            json = postInnerTube(
                endpoint = "browse",
                payload = JSONObject().apply {
                    put("context", buildContext("WEB", "2.20260301.00.00"))
                    put("continuation", tok)
                },
                origin = "https://www.youtube.com",
                cookie = cookie
            )
            extractUserPlaylistsFromBrowseJson(json).forEach(::register)
        }

        // 2. YouTube Music Liked / Saved Playlists
        try {
            val ytmJson = postInnerTube(
                endpoint = "browse",
                payload = JSONObject().apply {
                    put("context", buildContext("WEB_REMIX", "1.20260301.01.00"))
                    put("browseId", "FEmusic_liked_playlists")
                },
                origin = "https://music.youtube.com",
                cookie = cookie
            )
            extractUserPlaylistsFromBrowseJson(ytmJson).forEach(::register)
        } catch (_: Exception) {
            // Optional
        }

        // 3. Always include Liked Music (LM) and Liked Videos (LL)
        register(RemotePlaylistSummary("LM", "Nhạc đã thích (YouTube Music)", null, "https://www.youtube.com/playlist?list=LM"))
        register(RemotePlaylistSummary("LL", "Video đã thích (YouTube)", null, "https://www.youtube.com/playlist?list=LL"))

        return discovered.values.toList()
    }

    fun listUserSpotifyPlaylists(accessToken: String): List<RemotePlaylistSummary> {
        val out = mutableListOf<RemotePlaylistSummary>()
        var nextUrl: String? = "https://api.spotify.com/v1/me/playlists?limit=50"
        while (!nextUrl.isNullOrBlank()) {
            val req = Request.Builder().url(nextUrl).header("Authorization", "Bearer $accessToken").build()
            val data = http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) throw IllegalStateException("Spotify API HTTP ${res.code}")
                JSONObject(res.body?.string() ?: "{}")
            }
            val items = data.optJSONArray("items") ?: JSONArray()
            for (i in 0 until items.length()) {
                val item = items.optJSONObject(i) ?: continue
                val id = item.optString("id", "").ifBlank { continue }
                val url = item.optJSONObject("external_urls")?.optString("spotify", "")
                    ?.ifBlank { null } ?: "https://open.spotify.com/playlist/$id"
                out.add(
                    RemotePlaylistSummary(
                        playlistId = id,
                        title = item.optString("name", "Spotify $id"),
                        coverUrl = item.optJSONArray("images")?.optJSONObject(0)?.optString("url")?.ifBlank { null },
                        sourceUrl = url
                    )
                )
            }
            nextUrl = data.optString("next", "").takeIf { it.isNotBlank() && it != "null" }
        }
        return out
    }

    fun importFromUrl(
        rawUrl: String,
        spotifyAccessToken: String? = null,
        youtubeCookie: String? = null,
        onPage: ((batch: List<Track>, title: String, coverUrl: String?) -> Unit)? = null
    ): ImportedPlaylistResult {
        val parsed = MultiPlatformUrlParser.parse(rawUrl)
            ?: throw IllegalArgumentException("Link không hợp lệ. Hỗ trợ YouTube, YT Music, Spotify, Zing MP3, NhacCuaTui.")

        return when (parsed.platform) {
            "youtube" -> {
                if (parsed.kind == "playlist") {
                    getFullPlaylist(parsed.id, cookie = youtubeCookie, onPage = onPage)
                } else {
                    val track = getVideoDetails(parsed.id)
                    ImportedPlaylistResult(track.title, "youtube", rawUrl, track.thumbnailUrl, listOf(track))
                }
            }
            "spotify" -> importSpotify(parsed.kind, parsed.id, rawUrl, spotifyAccessToken)
            else -> importVietnamesePlatform(parsed.platform, parsed.id, rawUrl)
        }
    }

    private fun importSpotify(kind: String, id: String, rawUrl: String, accessToken: String?): ImportedPlaylistResult {
        if (!accessToken.isNullOrBlank()) {
            try {
                return importSpotifyApi(kind, id, rawUrl, accessToken)
            } catch (_: Exception) {
                // Fall back to public embed JSON
            }
        }
        val req = Request.Builder()
            .url("https://open.spotify.com/embed/$kind/$id")
            .header("User-Agent", "Mozilla/5.0")
            .build()
        val html = http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("Spotify HTTP ${res.code}")
            res.body?.string() ?: ""
        }
        val match = Regex("<script id=\"__NEXT_DATA__\" type=\"application/json\">([\\s\\S]*?)</script>").find(html)
            ?: throw IllegalStateException("Không đọc được dữ liệu Spotify. Hãy kết nối tài khoản Spotify.")
        val json = JSONObject(match.groupValues[1])
        val entity = json.optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")
            ?.optJSONObject("data")?.optJSONObject("entity") ?: JSONObject()
        val name = entity.optString("name", entity.optString("title", "Spotify $kind"))
        val cover = entity.optJSONObject("coverArt")?.optJSONArray("sources")?.optJSONObject(0)?.optString("url")

        val out = mutableListOf<Track>()
        if (kind == "track") {
            val raw = Track(
                id = "sp:$id",
                source = "spotify",
                sourceId = id,
                youtubeVideoId = null,
                title = name,
                artist = entity.optString("subtitle", "Spotify"),
                thumbnailUrl = cover,
                durationSec = (entity.optLong("duration", 0L) / 1000L).toInt()
            )
            out.add(resolveTrackToYouTube(raw))
        } else {
            val list = entity.optJSONArray("trackList") ?: JSONArray()
            for (i in 0 until list.length()) {
                val item = list.optJSONObject(i) ?: continue
                val sid = item.optString("uri", "").substringAfterLast(':').ifBlank { "${id}_$i" }
                out.add(
                    Track(
                        id = "sp:$sid",
                        source = "spotify",
                        sourceId = sid,
                        youtubeVideoId = null,
                        title = item.optString("title", "Untitled"),
                        artist = item.optString("subtitle", "Spotify"),
                        thumbnailUrl = cover,
                        durationSec = (item.optLong("duration", 0L) / 1000L).toInt()
                    )
                )
            }
        }
        return ImportedPlaylistResult(name, "spotify", rawUrl, cover, out)
    }

    private fun importSpotifyApi(kind: String, id: String, rawUrl: String, token: String): ImportedPlaylistResult {
        val url = when (kind) {
            "track" -> "https://api.spotify.com/v1/tracks/$id"
            "album" -> "https://api.spotify.com/v1/albums/$id"
            else -> "https://api.spotify.com/v1/playlists/$id"
        }
        val req = Request.Builder().url(url).header("Authorization", "Bearer $token").build()
        val meta = http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("Spotify API ${res.code}")
            JSONObject(res.body?.string() ?: "{}")
        }
        val cover = meta.optJSONArray("images")?.optJSONObject(0)?.optString("url")
        if (kind == "track") {
            val artists = joinSpotifyArtists(meta.optJSONArray("artists"))
            val raw = Track(
                id = "sp:$id",
                source = "spotify",
                sourceId = id,
                youtubeVideoId = null,
                title = meta.optString("name", "Spotify Track"),
                artist = artists,
                thumbnailUrl = meta.optJSONObject("album")?.optJSONArray("images")?.optJSONObject(0)?.optString("url") ?: cover,
                durationSec = (meta.optLong("duration_ms", 0L) / 1000L).toInt()
            )
            return ImportedPlaylistResult(raw.title, "spotify", rawUrl, raw.thumbnailUrl, listOf(resolveTrackToYouTube(raw)))
        }
        val items = meta.optJSONObject("tracks")?.optJSONArray("items") ?: JSONArray()
        val out = mutableListOf<Track>()
        for (i in 0 until items.length()) {
            val entry = items.optJSONObject(i) ?: continue
            val t = entry.optJSONObject("track") ?: entry
            val tid = t.optString("id", "").ifBlank { continue }
            out.add(
                Track(
                    id = "sp:$tid",
                    source = "spotify",
                    sourceId = tid,
                    youtubeVideoId = null,
                    title = t.optString("name", "Untitled"),
                    artist = joinSpotifyArtists(t.optJSONArray("artists")),
                    thumbnailUrl = t.optJSONObject("album")?.optJSONArray("images")?.optJSONObject(0)?.optString("url") ?: cover,
                    durationSec = (t.optLong("duration_ms", 0L) / 1000L).toInt()
                )
            )
        }
        return ImportedPlaylistResult(meta.optString("name", "Spotify"), "spotify", rawUrl, cover, out)
    }

    private fun joinSpotifyArtists(arr: JSONArray?): String {
        if (arr == null || arr.length() == 0) return "Spotify"
        val names = mutableListOf<String>()
        for (i in 0 until arr.length()) {
            arr.optJSONObject(i)?.optString("name")?.takeIf { it.isNotBlank() }?.let { names.add(it) }
        }
        return names.joinToString(", ").ifBlank { "Spotify" }
    }

    private fun importVietnamesePlatform(platform: String, id: String, rawUrl: String): ImportedPlaylistResult {
        val req = Request.Builder().url(rawUrl).header("User-Agent", "Mozilla/5.0").build()
        val html = http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) throw IllegalStateException("$platform HTTP ${res.code}")
            res.body?.string() ?: ""
        }
        val ogTitle = Regex("<meta[^>]+property=\"og:title\"[^>]+content=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: Regex("<title>([^<]+)</title>", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
            ?: "$platform $id"
        val ogImg = Regex("<meta[^>]+property=\"og:image\"[^>]+content=\"([^\"]+)\"", RegexOption.IGNORE_CASE).find(html)?.groupValues?.get(1)
        val cleanTitle = ogTitle.replace(Regex("\\s*[-|]\\s*(Zing MP3|NhacCuaTui).*$", RegexOption.IGNORE_CASE), "").trim()
        val raw = Track(
            id = "$platform:$id",
            source = platform,
            sourceId = id,
            youtubeVideoId = null,
            title = cleanTitle,
            artist = platform.uppercase(),
            thumbnailUrl = ogImg
        )
        return ImportedPlaylistResult(cleanTitle, platform, rawUrl, ogImg, listOf(resolveTrackToYouTube(raw)))
    }

    fun resolveTrackToYouTube(track: Track): Track {
        if (!track.youtubeVideoId.isNullOrBlank()) return track
        return try {
            val found = searchYouTube("${track.title} ${track.artist} audio", 1).firstOrNull()
            if (found != null) {
                track.copy(
                    youtubeVideoId = found.youtubeVideoId,
                    durationSec = if (track.durationSec > 0) track.durationSec else found.durationSec,
                    viewCount = if (track.viewCount > 0) track.viewCount else found.viewCount,
                    publishedAt = track.publishedAt ?: found.publishedAt,
                    publishedTs = if (track.publishedTs > 0) track.publishedTs else found.publishedTs,
                    thumbnailUrl = track.thumbnailUrl ?: found.thumbnailUrl
                )
            } else track
        } catch (_: Exception) {
            track
        }
    }

    private fun getVisitorData(forceRefresh: Boolean = false): String? {
        val now = System.currentTimeMillis()
        val cached = cachedVisitorData
        if (!forceRefresh && !cached.isNullOrBlank() && visitorDataExpiresAtMs > now) {
            return cached
        }
        return try {
            val payload = JSONObject().apply {
                put("context", JSONObject().apply {
                    put("client", JSONObject().apply {
                        put("clientName", "WEB")
                        put("clientVersion", "2.20260708.00.00")
                        put("hl", "en")
                        put("gl", "VN")
                    })
                })
            }
            val root = postInnerTube("visitor_id", payload, client = streamHttp)
            val vd = root.optJSONObject("responseContext")?.optString("visitorData", "")?.ifBlank { null }
            if (!vd.isNullOrBlank()) {
                cachedVisitorData = vd
                visitorDataExpiresAtMs = now + 30L * 60L * 1000L
            }
            vd
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveViaDirectClient(
        videoId: String,
        cfg: DirectStreamClientConfig,
        visitorData: String?,
        cookie: String? = null
    ): ResolvedMediaStreams {
        val clientObj = JSONObject().apply {
            put("clientName", cfg.clientName)
            put("clientVersion", cfg.clientVersion)
            put("deviceMake", cfg.deviceMake)
            put("deviceModel", cfg.deviceModel)
            put("osName", cfg.osName)
            put("osVersion", cfg.osVersion)
            put("hl", "en")
            put("gl", "VN")
            if (!visitorData.isNullOrBlank()) {
                put("visitorData", visitorData)
            }
        }
        val payload = JSONObject().apply {
            put("videoId", videoId)
            put("context", JSONObject().apply { put("client", clientObj) })
            put("contentCheckOk", true)
            put("racyCheckOk", true)
        }
        val headers = linkedMapOf(
            "User-Agent" to cfg.userAgent,
            "X-YouTube-Client-Name" to cfg.clientId,
            "X-YouTube-Client-Version" to cfg.clientVersion
        )
        if (!visitorData.isNullOrBlank()) {
            headers["X-Goog-Visitor-Id"] = visitorData
        }

        val root = postInnerTube("player", payload, headers, cookie = cookie, client = streamHttp)
        val playability = root.optJSONObject("playabilityStatus")
        val status = playability?.optString("status", "").orEmpty()
        val reason = playability?.optString("reason", "")?.ifBlank { null }
            ?: playability?.optJSONObject("errorScreen")
                ?.optJSONObject("playerErrorMessageRenderer")
                ?.optJSONObject("subreason")
                ?.let { extractRunsText(it) }
                ?.ifBlank { null }
            ?: status.ifBlank { "NO_STREAMING_DATA" }

        val streamingData = root.optJSONObject("streamingData")
            ?: throw UnplayableVideoException(
                videoId = videoId,
                playabilityStatus = status.ifBlank { "NO_STREAMING_DATA" },
                reason = reason,
                isPermanent = isPermanentPlayabilityError(status, reason),
                message = "${cfg.name}: $reason"
            )

        val adaptive = streamingData.optJSONArray("adaptiveFormats")
        val formats = streamingData.optJSONArray("formats")
        val audio = selectBestAudioFormat(
            adaptiveFormats = adaptive,
            fallbackFormats = formats,
            userAgent = cfg.userAgent,
            clientUsed = cfg.name
        ) ?: throw UnplayableVideoException(
            videoId = videoId,
            playabilityStatus = status.ifBlank { "NO_DIRECT_AUDIO" },
            reason = "Không có luồng audio trực tiếp",
            isPermanent = false,
            message = "${cfg.name}: Không có luồng audio trực tiếp."
        )

        val videoFormats = extractAllVideoFormats(
            adaptiveFormats = adaptive,
            fallbackFormats = formats,
            userAgent = cfg.userAgent,
            clientUsed = cfg.name
        )
        val video = videoFormats.firstOrNull()

        val vd = root.optJSONObject("videoDetails")
        val micro = root.optJSONObject("microformat")?.optJSONObject("playerMicroformatRenderer")
        val viewCount = vd?.optString("viewCount", "0")?.toLongOrNull() ?: 0L
        val durationSec = vd?.optString("lengthSeconds", "0")?.toIntOrNull() ?: 0
        val pubDate = micro?.optString("publishDate", "")?.ifBlank { null }
            ?: micro?.optString("uploadDate", "")?.ifBlank { null }
        val pubTs = parseIsoDateToEpochSec(pubDate)

        return ResolvedMediaStreams(
            audio = audio,
            video = video,
            videoFormats = videoFormats,
            hasUltraHdFetched = cfg.name == "VISIONOS",
            viewCount = viewCount,
            durationSec = durationSec,
            publishedAt = pubDate?.take(10),
            publishedTs = pubTs
        )
    }

    fun invalidateStreamCache(videoId: String) {
        streamCache.remove(videoId)
    }

    fun resolveMediaStreams(
        videoId: String,
        backendBaseUrl: String = "",
        forceRefresh: Boolean = false,
        skipClient: String? = null,
        cookie: String? = null
    ): ResolvedMediaStreams {
        val now = System.currentTimeMillis()
        if (!forceRefresh && skipClient.isNullOrBlank()) {
            val cached = streamCache[videoId]
            if (cached != null && cached.second > now) {
                return cached.first
            }
        }

        val hadCachedVisitor = !forceRefresh && !cachedVisitorData.isNullOrBlank() && visitorDataExpiresAtMs > now
        var visitorData = getVisitorData(forceRefresh)
        val orderedClients = if (!skipClient.isNullOrBlank()) {
            DIRECT_STREAM_CLIENTS.filter { it.name != skipClient } + DIRECT_STREAM_CLIENTS.filter { it.name == skipClient }
        } else {
            DIRECT_STREAM_CLIENTS
        }

        var lastError: Exception? = null
        var lastPermanentError: UnplayableVideoException? = null
        var permanentClientFailures = 0
        var loginRequiredFailures = 0

        for (cfg in orderedClients) {
            try {
                val resolved = resolveViaDirectClient(videoId, cfg, visitorData, cookie = null)
                streamCache[videoId] = resolved to (System.currentTimeMillis() + 45L * 60L * 1000L)
                return resolved
            } catch (e: UnplayableVideoException) {
                lastError = e
                if (e.playabilityStatus.equals("LOGIN_REQUIRED", ignoreCase = true)) {
                    loginRequiredFailures++
                }
                if (e.isPermanent) {
                    permanentClientFailures++
                    lastPermanentError = e
                }
            } catch (e: Exception) {
                lastError = e
            }
        }

        // If unauthenticated clients reported LOGIN_REQUIRED (e.g. age-restricted or user's private video)
        // and user is signed in to YouTube, retry once with authenticated Cookie + SAPISIDHASH.
        if (loginRequiredFailures > 0 && !cookie.isNullOrBlank()) {
            val authCandidates = orderedClients.filter { it.name == "VISIONOS" || it.name == "ANDROID_VR" }
                .ifEmpty { orderedClients.take(2) }
            for (cfg in authCandidates) {
                try {
                    val resolved = resolveViaDirectClient(videoId, cfg, visitorData, cookie = cookie)
                    streamCache[videoId] = resolved to (System.currentTimeMillis() + 45L * 60L * 1000L)
                    return resolved
                } catch (e: UnplayableVideoException) {
                    lastError = e
                    if (e.isPermanent) lastPermanentError = e
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }

        val allClientsPermanentlyUnplayable =
            permanentClientFailures == orderedClients.size && lastPermanentError != null

        // Only refresh visitorData and run a second pass for non-permanent/transient failures
        if (hadCachedVisitor && !allClientsPermanentlyUnplayable) {
            visitorData = getVisitorData(forceRefresh = true)
            for (cfg in orderedClients) {
                try {
                    val resolved = resolveViaDirectClient(videoId, cfg, visitorData, cookie = null)
                    streamCache[videoId] = resolved to (System.currentTimeMillis() + 45L * 60L * 1000L)
                    return resolved
                } catch (e: UnplayableVideoException) {
                    lastError = e
                    if (e.isPermanent) lastPermanentError = e
                } catch (e: Exception) {
                    lastError = e
                }
            }
        }

        if (backendBaseUrl.isNotBlank()) {
            val base = backendBaseUrl.trimEnd('/')
            val backendVid = ResolvedAudioStream(
                url = "$base/api/stream/$videoId?type=video&quality=max",
                userAgent = DIRECT_STREAM_CLIENTS.first().userAgent,
                mimeType = "video/mp4",
                qualityLabel = "Tối đa",
                height = 1080,
                clientUsed = "backend"
            )
            return ResolvedMediaStreams(
                audio = ResolvedAudioStream(
                    url = "$base/api/stream/$videoId",
                    userAgent = DIRECT_STREAM_CLIENTS.first().userAgent,
                    mimeType = "audio/mp4",
                    clientUsed = "backend"
                ),
                video = backendVid,
                videoFormats = listOf(backendVid),
                hasUltraHdFetched = true
            )
        }

        val detail = lastPermanentError?.reason ?: lastError?.message ?: "No stream formats"
        val finalStatus = lastPermanentError?.playabilityStatus
            ?: (lastError as? UnplayableVideoException)?.playabilityStatus
            ?: "STREAM_RESOLVE_FAILED"
        throw UnplayableVideoException(
            videoId = videoId,
            playabilityStatus = finalStatus,
            reason = detail,
            isPermanent = allClientsPermanentlyUnplayable || lastPermanentError != null,
            message = "Không thể lấy luồng âm thanh trực tiếp cho video $videoId ($detail)."
        )
    }

    /**
     * Fetches VISIONOS formats (which expose 1440p 2K and 2160p 4K in addition to 1080p..144p)
     * and merges them with the currently cached streams so MV mode always supports maximum resolution.
     */
    fun enrichStreamsWithMaxVideoResolutions(
        videoId: String,
        current: ResolvedMediaStreams
    ): ResolvedMediaStreams {
        if (current.hasUltraHdFetched) return current
        val visionCfg = DIRECT_STREAM_CLIENTS.firstOrNull { it.name == "VISIONOS" } ?: return current
        return try {
            val visitorData = getVisitorData(false)
            val visionStreams = resolveViaDirectClient(videoId, visionCfg, visitorData)
            val mergedFormats = mergeVideoFormatLists(current.videoFormats, visionStreams.videoFormats)
            val enriched = current.copy(
                video = mergedFormats.firstOrNull() ?: current.video,
                videoFormats = mergedFormats,
                hasUltraHdFetched = true
            )
            streamCache[videoId] = enriched to (System.currentTimeMillis() + 45L * 60L * 1000L)
            enriched
        } catch (_: Exception) {
            current.copy(hasUltraHdFetched = true)
        }
    }

    fun resolveAudioStream(
        videoId: String,
        backendBaseUrl: String = "",
        forceRefresh: Boolean = false,
        skipClient: String? = null
    ): ResolvedAudioStream = resolveMediaStreams(videoId, backendBaseUrl, forceRefresh, skipClient).audio

    fun resolveAudioStreamUrl(videoId: String, backendBaseUrl: String = ""): String =
        resolveAudioStream(videoId, backendBaseUrl).url

    private fun extractPlaylistTitle(root: JSONObject): String {
        val header = root.optJSONObject("header") ?: return ""
        val pageTitle = header.optJSONObject("pageHeaderRenderer")?.optString("pageTitle", "")
        if (!pageTitle.isNullOrBlank()) return pageTitle
        val vmTitle = header.optJSONObject("pageHeaderRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("pageHeaderViewModel")
            ?.optJSONObject("title")
            ?.optJSONObject("dynamicTextViewModel")
            ?.optJSONObject("text")
            ?.optString("content", "")
        if (!vmTitle.isNullOrBlank()) return vmTitle
        return extractRunsText(header.optJSONObject("playlistHeaderRenderer")?.optJSONObject("title"))
    }

    private fun collectVideoRenderers(node: Any?, out: MutableList<Track>, limit: Int) {
        if (node == null || out.size >= limit) return
        when (node) {
            is JSONObject -> {
                val vr = node.optJSONObject("videoRenderer")
                if (vr != null) {
                    val vid = vr.optString("videoId", "")
                    if (vid.isNotBlank()) {
                        out.add(
                            Track(
                                id = "yt:$vid",
                                source = "youtube",
                                sourceId = vid,
                                youtubeVideoId = vid,
                                title = extractRunsText(vr.optJSONObject("title")).ifBlank { "Untitled" },
                                artist = extractRunsText(vr.optJSONObject("ownerText") ?: vr.optJSONObject("longBylineText")).ifBlank { "YouTube" },
                                thumbnailUrl = pickThumb(vr.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), vid),
                                durationSec = parseDurationText(extractRunsText(vr.optJSONObject("lengthText"))),
                                viewCount = parseViewCountText(extractRunsText(vr.optJSONObject("viewCountText"))),
                                publishedAt = extractRunsText(vr.optJSONObject("publishedTimeText")).ifBlank { null },
                                publishedTs = parseRelativeDateToEpochSec(extractRunsText(vr.optJSONObject("publishedTimeText")))
                            )
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext() && out.size < limit) {
                    collectVideoRenderers(node.opt(keys.next()), out, limit)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    if (out.size >= limit) break
                    collectVideoRenderers(node.opt(i), out, limit)
                }
            }
        }
    }

    private fun collectPlaylistItems(node: Any?, out: MutableList<Track>) {
        if (node == null) return
        when (node) {
            is JSONObject -> {
                node.optJSONObject("lockupViewModel")?.let { lvm ->
                    parseLockupViewModelTrack(lvm)?.let { out.add(it) }
                }
                node.optJSONObject("playlistVideoRenderer")?.let { pvr ->
                    val vid = pvr.optString("videoId", "")
                    if (vid.isNotBlank()) {
                        val meta = parseVideoInfoRuns(pvr.optJSONObject("videoInfo"))
                        out.add(
                            Track(
                                id = "yt:$vid",
                                source = "youtube",
                                sourceId = vid,
                                youtubeVideoId = vid,
                                title = extractRunsText(pvr.optJSONObject("title")).ifBlank { "Untitled" },
                                artist = extractRunsText(pvr.optJSONObject("shortBylineText")).ifBlank { "YouTube" },
                                thumbnailUrl = pickThumb(pvr.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), vid),
                                durationSec = pvr.optString("lengthSeconds", "0").toIntOrNull()
                                    ?: parseDurationText(extractRunsText(pvr.optJSONObject("lengthText"))),
                                viewCount = meta.first,
                                publishedAt = meta.second,
                                publishedTs = meta.third
                            )
                        )
                    }
                }
                node.optJSONObject("musicResponsiveListItemRenderer")?.let { mr ->
                    val vid = mr.optJSONObject("playlistItemData")?.optString("videoId", "")?.ifBlank { null }
                        ?: mr.optJSONObject("overlay")
                            ?.optJSONObject("musicItemThumbnailOverlayRenderer")
                            ?.optJSONObject("content")
                            ?.optJSONObject("musicPlayButtonRenderer")
                            ?.optJSONObject("playNavigationEndpoint")
                            ?.optJSONObject("watchEndpoint")
                            ?.optString("videoId", "")
                    if (!vid.isNullOrBlank()) {
                        val cols = mr.optJSONArray("flexColumns")
                        val title = extractRunsText(cols?.optJSONObject(0)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                        val artist = extractRunsText(cols?.optJSONObject(1)?.optJSONObject("musicResponsiveListItemFlexColumnRenderer")?.optJSONObject("text"))
                        out.add(
                            Track(
                                id = "yt:$vid",
                                source = "youtube_music",
                                sourceId = vid,
                                youtubeVideoId = vid,
                                title = title.ifBlank { "Untitled" },
                                artist = artist.ifBlank { "YouTube Music" },
                                thumbnailUrl = pickThumb(mr.optJSONObject("thumbnail")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"), vid)
                            )
                        )
                    }
                }
                val keys = node.keys()
                while (keys.hasNext()) {
                    collectPlaylistItems(node.opt(keys.next()), out)
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) collectPlaylistItems(node.opt(i), out)
            }
        }
    }

    /**
     * Scoped continuation token extractor for YouTube playlists.
     * ONLY extracts pagination tokens from the actual playlist track list (playlistVideoListRenderer,
     * itemSectionRenderer[0], musicPlaylistShelfRenderer, or appendContinuationItemsAction),
     * avoiding sort-filter menu tokens (sortFilterSubMenuRenderer) and recommended video shelves
     * (sectionListRenderer.contents[1]) that previously truncated >100-track synced playlists!
     */
    internal fun findPlaylistContinuationToken(root: JSONObject, seenTokens: Set<String>): String? {
        fun extractItemToken(item: JSONObject?): String? {
            if (item == null) return null
            val ciTok = item.optJSONObject("continuationItemRenderer")
                ?.optJSONObject("continuationEndpoint")
                ?.optJSONObject("continuationCommand")
                ?.optString("token", "")
            if (!ciTok.isNullOrBlank() && !seenTokens.contains(ciTok)) return ciTok

            val vmCmd = item.optJSONObject("continuationItemViewModel")?.optJSONObject("continuationCommand")
            val vmTok = vmCmd?.optJSONObject("innertubeCommand")
                ?.optJSONObject("continuationCommand")
                ?.optString("token", "")
                ?.ifBlank { null }
                ?: vmCmd?.optString("token", "")?.ifBlank { null }
            if (!vmTok.isNullOrBlank() && !seenTokens.contains(vmTok)) return vmTok

            val nextTok = item.optJSONObject("nextContinuationData")?.optString("continuation", "")
            if (!nextTok.isNullOrBlank() && !seenTokens.contains(nextTok)) return nextTok
            return null
        }

        fun scanItemArray(arr: JSONArray?): String? {
            if (arr == null) return null
            // Check from the end first because pagination continuation item sits at the tail of playlist items
            for (i in arr.length() - 1 downTo 0) {
                extractItemToken(arr.optJSONObject(i))?.let { return it }
            }
            return null
        }

        // 1. Continuation page responses: onResponseReceivedActions[].appendContinuationItemsAction.continuationItems
        val actions = root.optJSONArray("onResponseReceivedActions")
        if (actions != null) {
            for (i in 0 until actions.length()) {
                val items = actions.optJSONObject(i)
                    ?.optJSONObject("appendContinuationItemsAction")
                    ?.optJSONArray("continuationItems")
                scanItemArray(items)?.let { return it }
            }
            // If this is a continuation response and appendContinuationItemsAction had no next token, playlist has ended!
            return null
        }

        // 2. Continuation page for YouTube Music playlists: continuationContents.musicPlaylistShelfContinuation
        root.optJSONObject("continuationContents")?.let { cc ->
            cc.optJSONObject("playlistVideoListContinuation")?.let { plc ->
                scanItemArray(plc.optJSONArray("continuations"))?.let { return it }
                scanItemArray(plc.optJSONArray("contents"))?.let { return it }
            }
            cc.optJSONObject("musicPlaylistShelfContinuation")?.let { msc ->
                scanItemArray(msc.optJSONArray("continuations"))?.let { return it }
                scanItemArray(msc.optJSONArray("contents"))?.let { return it }
            }
            return null
        }

        // 3. Initial browse page: ONLY inspect the primary playlist section (sectionListRenderer.contents[0]),
        // skipping sortFilterSubMenuRenderer AND skipping sectionListRenderer.contents[1] (recommended videos)!
        val twoCol = root.optJSONObject("contents")?.optJSONObject("twoColumnBrowseResultsRenderer")
        val primarySectionList = twoCol?.optJSONArray("tabs")
            ?.optJSONObject(0)
            ?.optJSONObject("tabRenderer")
            ?.optJSONObject("content")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
        if (primarySectionList != null && primarySectionList.length() > 0) {
            val firstSec = primarySectionList.optJSONObject(0)?.optJSONObject("itemSectionRenderer")
            val itemSecContents = firstSec?.optJSONArray("contents")
            if (itemSecContents != null) {
                // Modern 2026 lockupViewModel layout: continuationItemViewModel sits directly inside itemSectionRenderer.contents
                scanItemArray(itemSecContents)?.let { return it }
                // Classic layout: playlistVideoListRenderer sits inside itemSectionRenderer.contents[0]
                for (i in 0 until itemSecContents.length()) {
                    val pvl = itemSecContents.optJSONObject(i)?.optJSONObject("playlistVideoListRenderer") ?: continue
                    scanItemArray(pvl.optJSONArray("contents"))?.let { return it }
                    scanItemArray(pvl.optJSONArray("continuations"))?.let { return it }
                }
            }
            // Primary section had no continuation -> playlist fits in page 1 (do NOT follow contents[1] recommended shelf!)
            return null
        }

        // 4. YouTube Music secondaryContents playlist shelf
        val ytmShelf = twoCol?.optJSONObject("secondaryContents")
            ?.optJSONObject("sectionListRenderer")
            ?.optJSONArray("contents")
            ?.optJSONObject(0)
            ?.optJSONObject("musicPlaylistShelfRenderer")
        if (ytmShelf != null) {
            scanItemArray(ytmShelf.optJSONArray("contents"))?.let { return it }
            scanItemArray(ytmShelf.optJSONArray("continuations"))?.let { return it }
            return null
        }

        return findContinuationToken(root, seenTokens)
    }

    private fun findContinuationToken(node: Any?, seenTokens: Set<String>): String? {
        when (node) {
            is JSONObject -> {
                // Never pick tokens inside sort/filter dropdown menus
                if (node.has("sortFilterSubMenuRenderer")) return null

                val ciTok = node.optJSONObject("continuationItemRenderer")
                    ?.optJSONObject("continuationEndpoint")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token", "")
                if (!ciTok.isNullOrBlank() && !seenTokens.contains(ciTok)) return ciTok

                val vmCmd = node.optJSONObject("continuationItemViewModel")?.optJSONObject("continuationCommand")
                val vmTok = vmCmd?.optJSONObject("innertubeCommand")
                    ?.optJSONObject("continuationCommand")
                    ?.optString("token", "")
                    ?.ifBlank { null }
                    ?: vmCmd?.optString("token", "")?.ifBlank { null }
                if (!vmTok.isNullOrBlank() && !seenTokens.contains(vmTok)) return vmTok

                val nextTok = node.optJSONObject("nextContinuationData")?.optString("continuation", "")
                if (!nextTok.isNullOrBlank() && !seenTokens.contains(nextTok)) return nextTok

                val keys = node.keys()
                while (keys.hasNext()) {
                    val k = keys.next()
                    if (k == "sortFilterSubMenuRenderer" || k == "header") continue
                    val found = findContinuationToken(node.opt(k), seenTokens)
                    if (found != null) return found
                }
            }
            is JSONArray -> {
                for (i in 0 until node.length()) {
                    val found = findContinuationToken(node.opt(i), seenTokens)
                    if (found != null) return found
                }
            }
        }
        return null
    }

    companion object {
        private val DIRECT_STREAM_CLIENTS = listOf(
            DirectStreamClientConfig(
                name = "IOS_PRODUCER",
                clientName = "IOS_PRODUCER",
                clientId = "92",
                clientVersion = "0.147.945",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                userAgent = "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
            ),
            DirectStreamClientConfig(
                name = "VISIONOS",
                clientName = "VISIONOS",
                clientId = "101",
                clientVersion = "1.02",
                deviceMake = "Apple",
                deviceModel = "RealityDevice17,1",
                osName = "visionOS",
                osVersion = "26.5.23O471",
                userAgent = "Mozilla/5.0 (Macintosh; Intel Mac OS X 15_7_3) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/26.0 Safari/605.1.15"
            ),
            DirectStreamClientConfig(
                name = "ANDROID_VR",
                clientName = "ANDROID_VR",
                clientId = "28",
                clientVersion = "1.65.10",
                deviceMake = "Oculus",
                deviceModel = "Quest 3",
                osName = "Android",
                osVersion = "12L",
                userAgent = "com.google.android.apps.youtube.vr.oculus/1.65.10 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip"
            ),
            DirectStreamClientConfig(
                name = "IOS",
                clientName = "IOS",
                clientId = "5",
                clientVersion = "20.10.4",
                deviceMake = "Apple",
                deviceModel = "iPhone16,2",
                osName = "iPhone",
                osVersion = "18.3.2.22D82",
                userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"
            )
        )

        /**
         * Classifies InnerTube playabilityStatus responses into permanent video errors
         * (private, deleted, unavailable, copyright/region blocked, offline live, age/login wall)
         * vs transient / anti-bot / network failures that may succeed on retry or another client.
         */
        fun isPermanentPlayabilityError(status: String?, reason: String?): Boolean {
            val st = status?.trim()?.uppercase().orEmpty()
            val rs = reason?.trim()?.lowercase().orEmpty()
            if (rs.contains("not a bot") || rs.contains("confirm you're not a bot") || rs.contains("confirm you’re not a bot")) {
                return false
            }
            if (st == "ERROR" || st == "UNPLAYABLE" || st == "LIVE_STREAM_OFFLINE" ||
                st == "CONTENT_CHECK_REQUIRED" || st == "AGE_CHECK_REQUIRED"
            ) {
                return true
            }
            if (st == "LOGIN_REQUIRED") {
                return true
            }
            return rs.contains("private") ||
                rs.contains("unavailable") ||
                rs.contains("removed") ||
                rs.contains("deleted") ||
                rs.contains("terminated") ||
                rs.contains("copyright") ||
                rs.contains("blocked") ||
                rs.contains("no longer available") ||
                rs.contains("members-only") ||
                rs.contains("riêng tư") ||
                rs.contains("không có sẵn") ||
                rs.contains("bị xóa")
        }

        fun selectBestAudioFormat(
            adaptiveFormats: JSONArray?,
            fallbackFormats: JSONArray? = null,
            userAgent: String = DIRECT_STREAM_CLIENTS.first().userAgent,
            clientUsed: String = "IOS_PRODUCER"
        ): ResolvedAudioStream? {
            data class ScoredFormat(val stream: ResolvedAudioStream, val score: Int)
            val candidates = mutableListOf<ScoredFormat>()

            fun collect(arr: JSONArray?, isProgressive: Boolean) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val fmt = arr.optJSONObject(i) ?: continue
                    val url = fmt.optString("url", "")
                    if (!url.startsWith("http")) continue
                    val rawMime = fmt.optString("mimeType", "")
                    val cleanMime = rawMime.substringBefore(';').trim().lowercase()
                    if (!isProgressive && !cleanMime.startsWith("audio/")) continue
                    if (isProgressive && !cleanMime.startsWith("video/mp4") && !cleanMime.startsWith("audio/")) continue

                    val itag = fmt.optInt("itag", 0)
                    val bitrate = fmt.optInt("bitrate", fmt.optInt("averageBitrate", 128000))
                    val contentLength = fmt.optString("contentLength", "-1").toLongOrNull() ?: -1L
                    val isSurround = Regex("ec-3|ac-3|eac3", RegexOption.IGNORE_CASE).containsMatchIn(rawMime)
                    val audioTrack = fmt.optJSONObject("audioTrack")

                    var score = when {
                        isProgressive -> 200
                        isSurround -> 100
                        itag == 140 -> 1000
                        cleanMime == "audio/mp4" && rawMime.contains("mp4a", ignoreCase = true) ->
                            if (itag == 139) 820 else 900
                        cleanMime == "audio/mp4" -> 860
                        itag == 251 -> 780
                        cleanMime == "audio/webm" -> 720
                        else -> 500
                    }

                    if (audioTrack == null || audioTrack.optBoolean("audioIsDefault", true)) {
                        score += 50
                    } else {
                        score -= 100
                    }

                    candidates.add(
                        ScoredFormat(
                            stream = ResolvedAudioStream(
                                url = url,
                                userAgent = userAgent,
                                mimeType = cleanMime.ifBlank { "audio/mp4" },
                                contentLength = contentLength,
                                bitrate = bitrate,
                                itag = itag,
                                clientUsed = clientUsed
                            ),
                            score = score
                        )
                    )
                }
            }

            collect(adaptiveFormats, isProgressive = false)
            if (candidates.isEmpty()) {
                collect(fallbackFormats, isProgressive = true)
            }
            return candidates
                .sortedWith(compareByDescending<ScoredFormat> { it.score }.thenByDescending { it.stream.bitrate })
                .firstOrNull()
                ?.stream
        }

        /**
         * Extracts all available ad-free MV video resolutions (from max 2160p 4K / 1440p 2K / 1080p down to 144p),
         * picking the most hardware-friendly codec per height (avc1 mp4 for <=1080p, vp9 webm for 1440p/2160p).
         */
        fun extractAllVideoFormats(
            adaptiveFormats: JSONArray?,
            fallbackFormats: JSONArray? = null,
            userAgent: String = DIRECT_STREAM_CLIENTS.first().userAgent,
            clientUsed: String = "IOS_PRODUCER"
        ): List<ResolvedAudioStream> {
            data class ScoredCodec(val stream: ResolvedAudioStream, val codecScore: Int)
            val byHeight = linkedMapOf<Int, ScoredCodec>()

            fun collect(arr: JSONArray?, isMuxed: Boolean) {
                if (arr == null) return
                for (i in 0 until arr.length()) {
                    val fmt = arr.optJSONObject(i) ?: continue
                    val url = fmt.optString("url", "")
                    if (!url.startsWith("http")) continue
                    val rawMime = fmt.optString("mimeType", "")
                    val cleanMime = rawMime.substringBefore(';').trim().lowercase()
                    if (!cleanMime.startsWith("video/")) continue

                    val itag = fmt.optInt("itag", 0)
                    val height = fmt.optInt("height", 0)
                    if (height <= 0) continue
                    val fps = fmt.optInt("fps", 30).coerceAtLeast(1)
                    val bitrate = fmt.optInt("bitrate", 0)
                    val rawLabel = fmt.optString("qualityLabel", "").ifBlank { "${height}p" }
                    val cleanLabel = when {
                        height >= 2160 -> "${height}p (4K)"
                        height >= 1440 -> "${height}p (2K)"
                        rawLabel.contains("60") -> "${height}p60"
                        else -> "${height}p"
                    }
                    val contentLength = fmt.optString("contentLength", "-1").toLongOrNull() ?: -1L
                    val isAvc = rawMime.contains("avc1", ignoreCase = true)
                    val isVp9 = rawMime.contains("vp9", ignoreCase = true) || rawMime.contains("vp09", ignoreCase = true)
                    val isAv1 = rawMime.contains("av01", ignoreCase = true)

                    // For <= 1080p prefer AVC1 (H.264) for fast universal hardware decoding;
                    // for 1440p/2160p prefer VP9 (widely hardware-decoded on Android 8+) over AV1.
                    var codecScore = when {
                        height <= 1080 && isAvc -> 1000
                        height <= 1080 && isVp9 -> 850
                        height <= 1080 && isAv1 -> 700
                        height > 1080 && isVp9 -> 1000
                        height > 1080 && isAvc -> 950
                        height > 1080 && isAv1 -> 800
                        isMuxed -> 600
                        else -> 500
                    }
                    if (fps >= 50) codecScore += 40
                    if (isMuxed) codecScore -= 80

                    val candidate = ResolvedAudioStream(
                        url = url,
                        userAgent = userAgent,
                        mimeType = cleanMime.ifBlank { "video/mp4" },
                        contentLength = contentLength,
                        bitrate = bitrate,
                        itag = itag,
                        qualityLabel = cleanLabel,
                        height = height,
                        fps = fps,
                        clientUsed = clientUsed
                    )
                    val existing = byHeight[height]
                    if (existing == null || codecScore > existing.codecScore ||
                        (codecScore == existing.codecScore && bitrate > existing.stream.bitrate)
                    ) {
                        byHeight[height] = ScoredCodec(candidate, codecScore)
                    }
                }
            }

            collect(adaptiveFormats, isMuxed = false)
            if (byHeight.isEmpty()) {
                collect(fallbackFormats, isMuxed = true)
            }
            return byHeight.values
                .map { it.stream }
                .sortedWith(compareByDescending<ResolvedAudioStream> { it.height }.thenByDescending { it.fps }.thenByDescending { it.bitrate })
        }

        fun mergeVideoFormatLists(
            primary: List<ResolvedAudioStream>,
            extra: List<ResolvedAudioStream>
        ): List<ResolvedAudioStream> {
            val byHeight = linkedMapOf<Int, ResolvedAudioStream>()
            for (f in primary) {
                if (f.height > 0) byHeight[f.height] = f
            }
            for (f in extra) {
                if (f.height <= 0) continue
                val existing = byHeight[f.height]
                // Prefer existing IOS_PRODUCER avc1 for <=1080p, add/upgrade higher resolutions (1440p/2160p) from VISIONOS
                if (existing == null || f.height > 1080) {
                    byHeight[f.height] = f
                }
            }
            return byHeight.values.sortedWith(compareByDescending<ResolvedAudioStream> { it.height }.thenByDescending { it.fps })
        }

        fun chooseVideoFormat(
            formats: List<ResolvedAudioStream>,
            qualityPref: String = "max"
        ): ResolvedAudioStream? {
            if (formats.isEmpty()) return null
            val sorted = formats.sortedByDescending { it.height }
            val pref = qualityPref.trim().lowercase()
            if (pref.isBlank() || pref == "max" || pref == "auto") {
                return sorted.first()
            }
            val targetHeight = Regex("(\\d+)").find(pref)?.groupValues?.get(1)?.toIntOrNull()
                ?: return sorted.first()
            sorted.firstOrNull { it.height == targetHeight }?.let { return it }
            return sorted.firstOrNull { it.height <= targetHeight } ?: sorted.last()
        }

        /**
         * Selects the highest-resolution ad-free MV video stream available (up to 4K 2160p / 1440p / 1080p).
         */
        fun selectBestVideoFormat(
            adaptiveFormats: JSONArray?,
            fallbackFormats: JSONArray? = null,
            userAgent: String = DIRECT_STREAM_CLIENTS.first().userAgent,
            clientUsed: String = "IOS_PRODUCER"
        ): ResolvedAudioStream? = extractAllVideoFormats(adaptiveFormats, fallbackFormats, userAgent, clientUsed).firstOrNull()

        private fun parseVideoInfoRuns(videoInfo: JSONObject?): Triple<Long, String?, Long> {
            if (videoInfo == null) return Triple(0L, null, 0L)
            var viewCount = 0L
            var pubText: String? = null
            var pubTs = 0L
            val runs = videoInfo.optJSONArray("runs")
            if (runs != null) {
                for (i in 0 until runs.length()) {
                    val txt = runs.optJSONObject(i)?.optString("text", "")
                        ?.replace('\u00a0', ' ')?.trim().orEmpty()
                    if (txt.isBlank() || txt == "•" || txt == "·") continue
                    if (isDateMetadataText(txt)) {
                        if (pubTs == 0L) {
                            pubText = txt
                            pubTs = parseRelativeDateToEpochSec(txt)
                        }
                    } else if (isViewCountMetadataText(txt)) {
                        val vc = parseViewCountText(txt)
                        if (vc > 0 && viewCount == 0L) viewCount = vc
                    }
                }
            } else {
                val simple = extractRunsText(videoInfo)
                if (simple.isNotBlank()) {
                    for (part in simple.split("•", "·")) {
                        val txt = part.replace('\u00a0', ' ').trim()
                        if (isDateMetadataText(txt) && pubTs == 0L) {
                            pubText = txt
                            pubTs = parseRelativeDateToEpochSec(txt)
                        } else if (isViewCountMetadataText(txt) && viewCount == 0L) {
                            viewCount = parseViewCountText(txt)
                        }
                    }
                }
            }
            return Triple(viewCount, pubText, pubTs)
        }

        private fun isDateMetadataText(txt: String): Boolean =
            Regex("ago|trước|yesterday|hôm qua|\\d{4}-\\d{2}-\\d{2}", RegexOption.IGNORE_CASE).containsMatchIn(txt)

        private fun isViewCountMetadataText(txt: String): Boolean =
            Regex("\\d").containsMatchIn(txt) && (
                Regex("view|lượt|tỷ|triệu|\\b[\\d.,]+\\s*[nktrmb]\\b", RegexOption.IGNORE_CASE).containsMatchIn(txt) ||
                    Regex("^[\\d.,\\s]+$").matches(txt)
                )

        fun parseLockupViewModelTrack(lvm: JSONObject): Track? {
            val contentType = lvm.optString("contentType", "")
            if (contentType.isNotBlank() && contentType != "LOCKUP_CONTENT_TYPE_VIDEO") return null
            val vid = lvm.optString("contentId", "").trim()
            if (vid.length < 6) return null

            val lmv = lvm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel") ?: JSONObject()
            val title = lmv.optJSONObject("title")?.optString("content", "")?.ifBlank { null } ?: "Untitled"

            var artist = ""
            var viewCount = 0L
            var pubText: String? = null
            var pubTs = 0L

            val rows = lmv.optJSONObject("metadata")?.optJSONObject("contentMetadataViewModel")?.optJSONArray("metadataRows")
            if (rows != null) {
                for (r in 0 until rows.length()) {
                    val parts = rows.optJSONObject(r)?.optJSONArray("metadataParts") ?: continue
                    for (p in 0 until parts.length()) {
                        val txt = parts.optJSONObject(p)?.optJSONObject("text")?.optString("content", "")
                            ?.replace('\u00a0', ' ')?.trim().orEmpty()
                        if (txt.isBlank()) continue
                        if (r == 0 && artist.isBlank()) {
                            artist = txt
                        } else if (isDateMetadataText(txt)) {
                            if (pubTs == 0L) {
                                pubText = txt
                                pubTs = parseRelativeDateToEpochSec(txt)
                            }
                        } else if (isViewCountMetadataText(txt)) {
                            val vc = parseViewCountText(txt)
                            if (vc > 0 && viewCount == 0L) viewCount = vc
                        } else if (artist.isBlank()) {
                            artist = txt
                        }
                    }
                }
            }

            val tvm = lvm.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
            val thumb = pickThumb(tvm?.optJSONObject("image")?.optJSONArray("sources"), vid)
            var durationSec = 0
            val overlays = tvm?.optJSONArray("overlays")
            if (overlays != null) {
                for (i in 0 until overlays.length()) {
                    val badges = overlays.optJSONObject(i)?.optJSONObject("thumbnailBottomOverlayViewModel")?.optJSONArray("badges") ?: continue
                    for (b in 0 until badges.length()) {
                        val bText = badges.optJSONObject(b)?.optJSONObject("thumbnailBadgeViewModel")?.optString("text", "").orEmpty()
                        val d = parseDurationText(bText)
                        if (d > 0) {
                            durationSec = d
                            break
                        }
                    }
                    if (durationSec > 0) break
                }
            }

            return Track(
                id = "yt:$vid",
                source = "youtube",
                sourceId = vid,
                youtubeVideoId = vid,
                title = title,
                artist = artist.ifBlank { "YouTube" },
                thumbnailUrl = thumb,
                durationSec = durationSec,
                viewCount = viewCount,
                publishedAt = pubText,
                publishedTs = pubTs
            )
        }

        fun extractUserPlaylistsFromBrowseJson(root: JSONObject): List<RemotePlaylistSummary> {
            val out = mutableListOf<RemotePlaylistSummary>()
            val seen = HashSet<String>()

            fun addPl(rawId: String?, title: String?, cover: String?) {
                val clean = rawId?.removePrefix("VL")?.trim().orEmpty()
                if (clean.isBlank() || clean.startsWith("UC") || clean.startsWith("FE") || !seen.add(clean)) return
                out.add(
                    RemotePlaylistSummary(
                        playlistId = clean,
                        title = title?.takeIf { it.isNotBlank() } ?: "Playlist $clean",
                        coverUrl = cover?.takeIf { it.isNotBlank() },
                        sourceUrl = "https://www.youtube.com/playlist?list=$clean"
                    )
                )
            }

            fun walk(node: Any?) {
                when (node) {
                    is JSONObject -> {
                        node.optJSONObject("lockupViewModel")?.let { lvm ->
                            val ctype = lvm.optString("contentType", "")
                            val cid = lvm.optString("contentId", "")
                            if (ctype == "LOCKUP_CONTENT_TYPE_PLAYLIST" || Regex("^(PL|LL|WL|LM|FL|OLAK)").containsMatchIn(cid)) {
                                val title = lvm.optJSONObject("metadata")?.optJSONObject("lockupMetadataViewModel")
                                    ?.optJSONObject("title")?.optString("content", "")
                                val cover = pickBestSource(
                                    lvm.optJSONObject("contentImage")?.optJSONObject("collectionThumbnailViewModel")
                                        ?.optJSONObject("primaryThumbnail")?.optJSONObject("thumbnailViewModel")
                                        ?.optJSONObject("image")?.optJSONArray("sources")
                                        ?: lvm.optJSONObject("contentImage")?.optJSONObject("thumbnailViewModel")
                                            ?.optJSONObject("image")?.optJSONArray("sources")
                                )
                                addPl(cid, title, cover)
                            }
                        }
                        node.optJSONObject("gridPlaylistRenderer")?.let { g ->
                            addPl(
                                g.optString("playlistId", ""),
                                extractRunsText(g.optJSONObject("title")),
                                pickBestSource(g.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                            )
                        }
                        node.optJSONObject("playlistRenderer")?.let { p ->
                            addPl(
                                p.optString("playlistId", ""),
                                extractRunsText(p.optJSONObject("title")),
                                pickBestSource(p.optJSONArray("thumbnails")?.optJSONObject(0)?.optJSONArray("thumbnails"))
                            )
                        }
                        node.optJSONObject("musicTwoRowItemRenderer")?.let { m ->
                            val bid = m.optJSONObject("navigationEndpoint")?.optJSONObject("browseEndpoint")?.optString("browseId", "").orEmpty()
                            if (bid.startsWith("VL")) {
                                addPl(
                                    bid.removePrefix("VL"),
                                    extractRunsText(m.optJSONObject("title")),
                                    pickBestSource(m.optJSONObject("thumbnailRenderer")?.optJSONObject("musicThumbnailRenderer")?.optJSONObject("thumbnail")?.optJSONArray("thumbnails"))
                                )
                            }
                        }
                        val keys = node.keys()
                        while (keys.hasNext()) walk(node.opt(keys.next()))
                    }
                    is JSONArray -> {
                        for (i in 0 until node.length()) walk(node.opt(i))
                    }
                }
            }
            walk(root)
            return out
        }

        private fun extractRunsText(obj: JSONObject?): String {
            if (obj == null) return ""
            val simple = obj.optString("simpleText", "")
            if (simple.isNotBlank()) return simple
            val content = obj.optString("content", "")
            if (content.isNotBlank()) return content
            val runs = obj.optJSONArray("runs") ?: return ""
            val sb = StringBuilder()
            for (i in 0 until runs.length()) {
                sb.append(runs.optJSONObject(i)?.optString("text", "") ?: "")
            }
            return sb.toString().trim()
        }

        private fun pickBestSource(arr: JSONArray?): String? {
            if (arr == null || arr.length() == 0) return null
            var bestUrl: String? = null
            var bestWidth = -1
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val u = o.optString("url", "")
                val w = o.optInt("width", 0)
                if (u.isNotBlank() && w >= bestWidth) {
                    bestWidth = w
                    bestUrl = u
                }
            }
            return bestUrl
        }

        private fun pickThumb(arr: JSONArray?, videoId: String): String {
            return pickBestSource(arr) ?: "https://i.ytimg.com/vi/$videoId/hqdefault.jpg"
        }

        fun parseDurationText(str: String): Int {
            if (str.isBlank()) return 0
            val parts = str.trim().split(':').mapNotNull { it.toIntOrNull() }
            return when (parts.size) {
                3 -> parts[0] * 3600 + parts[1] * 60 + parts[2]
                2 -> parts[0] * 60 + parts[1]
                1 -> parts[0]
                else -> 0
            }
        }

        fun parseViewCountText(str: String): Long {
            if (str.isBlank()) return 0L
            val raw = str.replace('\u00a0', ' ').lowercase().trim()
            if (isDateMetadataText(raw)) return 0L
            val m = Regex("([\\d.,]+)").find(raw) ?: return 0L
            val numStr = m.groupValues[1]

            fun parseScaled(mult: Double): Long {
                val normalized = when {
                    numStr.contains(',') && !numStr.contains('.') -> numStr.replace(',', '.')
                    numStr.contains('.') && numStr.contains(',') -> numStr.replace(".", "").replace(',', '.')
                    else -> numStr
                }
                val d = normalized.toDoubleOrNull() ?: return 0L
                return (d * mult).toLong()
            }

            return when {
                raw.contains("tỷ") || Regex("\\b[\\d.,]+\\s*(?:t|b|billion)\\b").containsMatchIn(raw) -> parseScaled(1_000_000_000.0)
                raw.contains("triệu") || Regex("\\b[\\d.,]+\\s*(?:tr|m|million)\\b").containsMatchIn(raw) -> parseScaled(1_000_000.0)
                raw.contains("nghìn") || Regex("\\b[\\d.,]+\\s*(?:n|k|thousand)\\b").containsMatchIn(raw) -> parseScaled(1_000.0)
                else -> numStr.replace(Regex("[^\\d]"), "").toLongOrNull() ?: 0L
            }
        }

        private fun parseIsoDateToEpochSec(dateStr: String?): Long {
            if (dateStr.isNullOrBlank()) return 0L
            return try {
                java.time.LocalDate.parse(dateStr.take(10))
                    .atStartOfDay(java.time.ZoneOffset.UTC).toEpochSecond()
            } catch (_: Exception) {
                0L
            }
        }

        private val KNOWN_TOP_SONGS_CHARTS: Map<String, String> = mapOf(
            "VN" to "VLPL4fGSI1pDJn4bRKr6tjRWaGlqRg_zY_is",
            "ZZ" to "VLPL4fGSI1pDJn6puJdseH2Rt9sMvt9E2M4i",
            "US" to "VLPL4fGSI1pDJn6O1LS0XSdF3RyO0Rq_LDeI",
            "KR" to "VLPL4fGSI1pDJn6jXS_Tv_N9B8Z0HTRVJE0m",
            "GB" to "VLPL4fGSI1pDJn6_f5P3MnzXg9l3GDfnSlXa",
            "TW" to "VLPL4fGSI1pDJn68Qgd3kW_hKrqMhxAHz62W",
            "FR" to "VLPL4fGSI1pDJn7bK3y1Hx-qpHBqfr6cesNs",
            "DE" to "VLPL4fGSI1pDJn6KpOXlp0MH8qA9tngXaUJ-",
            "AU" to "VLPL4fGSI1pDJn7xvYy-bP6UFeG5tITQgScd",
            "CA" to "VLPL4fGSI1pDJn57Q7WbODbmXjyjgXi0BTyD",
            "IN" to "VLPL4fGSI1pDJn4pTWyM3t61lOyZ6_4jcNOw"
        )

        private val DEFAULT_CHART_COUNTRIES: List<ChartCountry> = listOf(
            ChartCountry("VN", "Việt Nam"),
            ChartCountry("ZZ", "Toàn cầu"),
            ChartCountry("US", "Hoa Kỳ"),
            ChartCountry("KR", "Hàn Quốc"),
            ChartCountry("JP", "Nhật Bản"),
            ChartCountry("GB", "Vương quốc Anh"),
            ChartCountry("TW", "Đài Loan"),
            ChartCountry("TH", "Thái Lan"),
            ChartCountry("ID", "Indonesia"),
            ChartCountry("FR", "Pháp"),
            ChartCountry("DE", "Đức"),
            ChartCountry("AU", "Úc"),
            ChartCountry("CA", "Canada"),
            ChartCountry("IN", "Ấn Độ")
        )

        fun decodeChartCountryCode(rawKey: String): String? {
            if (rawKey.isBlank()) return null
            return try {
                val urlDecoded = URLDecoder.decode(rawKey, "UTF-8")
                val bytes = Base64.getDecoder().decode(urlDecoded)
                val decoded = String(bytes, Charsets.UTF_8)
                Regex("menu_\\d+([A-Z]{2})").find(decoded)?.groupValues?.get(1)
            } catch (_: Exception) {
                null
            }
        }

        private fun parseChartTrend(iconType: String?): ChartTrend = when (iconType) {
            "ARROW_DROP_UP" -> ChartTrend.UP
            "ARROW_DROP_DOWN" -> ChartTrend.DOWN
            else -> ChartTrend.NEUTRAL
        }

        private fun classifyChartTabId(title: String, index: Int): String {
            val l = title.lowercase()
            return when {
                l.contains("thịnh hành") || l.contains("trending") -> "trending"
                l.contains("trong ngày") || l.contains("daily") -> "daily_videos"
                l.contains("trực tiếp") || l.contains("live") -> "live_videos"
                l.contains("100 video") || l.contains("top 100 music videos") -> "top_videos"
                else -> "chart_$index"
            }
        }

        private fun shortenChartTabLabel(title: String, isGenre: Boolean): String {
            val l = title.lowercase()
            if (!isGenre) {
                return when {
                    l.contains("thịnh hành") || l.contains("trending") -> "Thịnh hành 20"
                    l.contains("trong ngày") || l.contains("daily") -> "MV trong ngày"
                    l.contains("trực tiếp") || l.contains("live") -> "Live 100"
                    l.contains("100 video") || l.contains("top 100 music videos") -> "Top 100 MV"
                    else -> title.take(20)
                }
            }
            // Extract concise genre name from "50 video nhạc Pop hàng đầu tại Hoa Kỳ"
            val mVi = Regex("nhạc\\s+(.+?)\\s+hàng đầu", RegexOption.IGNORE_CASE).find(title)
            if (mVi != null) return mVi.groupValues[1].trim()
            val mEn = Regex("Top\\s+\\d+\\s+(.+?)\\s+Music Videos", RegexOption.IGNORE_CASE).find(title)
            if (mEn != null) return mEn.groupValues[1].trim()
            return title.take(20)
        }

        fun parseRelativeDateToEpochSec(str: String): Long {
            if (str.isBlank()) return 0L
            val iso = parseIsoDateToEpochSec(str)
            if (iso > 0L) return iso
            val lower = str.lowercase()
            if (lower.contains("yesterday") || lower.contains("hôm qua")) {
                return (System.currentTimeMillis() / 1000L - 86400L).coerceAtLeast(0L)
            }
            val m = Regex("(\\d+)\\s*(year|năm|month|tháng|week|tuần|day|ngày|hour|giờ|minute|phút|second|giây)", RegexOption.IGNORE_CASE).find(str)
                ?: return 0L
            val v = m.groupValues[1].toLongOrNull() ?: return 0L
            val mult = when (m.groupValues[2].lowercase()) {
                "year", "năm" -> 31536000L
                "month", "tháng" -> 2592000L
                "week", "tuần" -> 604800L
                "day", "ngày" -> 86400L
                "hour", "giờ" -> 3600L
                "minute", "phút" -> 60L
                "second", "giây" -> 1L
                else -> 0L
            }
            return (System.currentTimeMillis() / 1000L - v * mult).coerceAtLeast(0L)
        }
    }
}
