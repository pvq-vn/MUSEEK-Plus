package com.museek.app.model

enum class SortField(val sqlColumn: String, val labelVi: String, val defaultDir: SortDirection = SortDirection.ASC, val zerosLast: Boolean = false) {
    POSITION("pt.position", "Thứ tự gốc", SortDirection.ASC, false),
    USER_PLAY_COUNT("t.user_play_count", "Lượt nghe của bạn", SortDirection.ASC, false),
    VIEW_COUNT("t.view_count", "Lượt xem", SortDirection.DESC, true),
    PUBLISHED_TS("t.published_ts", "Ngày phát hành", SortDirection.DESC, true),
    ADDED_AT("pt.added_at", "Ngày thêm", SortDirection.DESC, false),
    TITLE("t.title COLLATE NOCASE", "Tên A-Z", SortDirection.ASC, false),
    ARTIST("t.artist COLLATE NOCASE", "Nghệ sĩ", SortDirection.ASC, false),
    DURATION_SEC("t.duration_sec", "Thời lượng", SortDirection.DESC, true),
    LAST_PLAYED_AT("t.last_played_at", "Nghe gần nhất", SortDirection.DESC, true)
}

enum class SortDirection(val sqlDir: String, val labelVi: String) {
    ASC("ASC", "Tăng dần"),
    DESC("DESC", "Giảm dần");

    fun toggle(): SortDirection = if (this == ASC) DESC else ASC
}

enum class ShuffleMode(val key: String, val labelVi: String, val subtitleVi: String) {
    LEAST_PLAYED_TIER("least_played_tier", "Ưu tiên nhóm ít nghe nhất", "Phát hết bài 0 lượt rồi mới tới 1, 2..."),
    LEAST_PLAYED_WEIGHTED("least_played_weighted", "Ngẫu nhiên có trọng số", "Bài ít nghe có xác suất xuất hiện cao hơn"),
    PURE_RANDOM("pure_random", "Ngẫu nhiên toàn bộ", "Trộn đều 100% bài trong playlist");

    companion object {
        fun fromKey(key: String?): ShuffleMode =
            entries.firstOrNull { it.key == key } ?: LEAST_PLAYED_TIER
    }
}

enum class ThemeMode(val key: String, val labelVi: String) {
    SYSTEM("system", "Hệ thống"),
    LIGHT("light", "Sáng"),
    DARK("dark", "Tối");

    companion object {
        fun fromKey(key: String?): ThemeMode =
            entries.firstOrNull { it.key == key } ?: SYSTEM
    }
}

enum class RepeatMode {
    NONE, ALL, ONE
}

data class Track(
    val id: String,
    val source: String = "youtube",
    val sourceId: String,
    val youtubeVideoId: String? = sourceId,
    val title: String,
    val artist: String,
    val channelId: String? = null,
    val thumbnailUrl: String? = null,
    val durationSec: Int = 0,
    val viewCount: Long = 0L,
    val publishedAt: String? = null,
    val publishedTs: Long = 0L,
    val userPlayCount: Int = 0,
    val lastPlayedAt: Long = 0L,
    val createdAt: Long = System.currentTimeMillis(),
    val playlistPosition: Int = 0,
    val playlistAddedAt: Long = 0L
)

data class Playlist(
    val id: String,
    val name: String,
    val description: String = "",
    val coverUrl: String? = null,
    val sourceType: String = "custom",
    val sourceUrl: String? = null,
    val createdAt: Long = System.currentTimeMillis(),
    val updatedAt: Long = System.currentTimeMillis(),
    val trackCount: Int = 0,
    val totalDurationSec: Long = 0L,
    val unplayedCount: Int = 0,
    val effectiveCoverUrl: String? = null,
    val mergedSourceCount: Int = 0
)

data class MergedPlaylistSource(
    val sourceUrl: String,
    val sourceTitle: String = "",
    val sourceType: String = "youtube"
)

data class SleepTimerState(
    val active: Boolean = false,
    val remainingSec: Int = 0,
    val endOfTrack: Boolean = false
)

enum class QueueTier(val dbValue: Int) {
    USER(0),
    SYSTEM(1);

    companion object {
        fun fromDb(value: Int): QueueTier = if (value == 0) USER else SYSTEM
    }
}

data class QueueItem(
    val queueId: Long,
    val queuePosition: Int,
    val sourcePlaylistId: String? = null,
    val isCurrent: Boolean = false,
    val track: Track,
    val tier: QueueTier = QueueTier.SYSTEM
)

data class PlayHistoryEntry(
    val id: Long,
    val trackId: String,
    val title: String,
    val artist: String,
    val thumbnailUrl: String?,
    val youtubeVideoId: String?,
    val userPlayCount: Int,
    val playedAt: Long,
    val watchedSec: Int,
    val durationSec: Int,
    val completed: Boolean,
    val ytSynced: Boolean,
    val ytSyncDetail: String?
)

data class AccountSession(
    val platform: String,
    val displayName: String?,
    val avatarUrl: String?,
    val status: String,
    val connectedAt: Long,
    val cookie: String? = null,
    val accessToken: String? = null
)

data class ParsedMediaUrl(
    val platform: String,
    val kind: String,
    val id: String,
    val url: String
)

data class VideoQualityOption(
    val itag: Int,
    val label: String,
    val height: Int,
    val fps: Int = 30,
    val mimeType: String = "video/mp4"
)

data class PlaybackUiState(
    val currentTrack: Track? = null,
    val isPlaying: Boolean = false,
    val isBuffering: Boolean = false,
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
    val playbackSpeed: Float = 1.0f,
    val ytSynced: Boolean = false,
    val completedFullBar: Boolean = false,
    val smartShuffleEnabled: Boolean = false,
    val shuffleGeneration: Int = 0,
    val repeatMode: RepeatMode = RepeatMode.NONE,
    val isVideoMode: Boolean = false,
    val hasVideoStream: Boolean = false,
    val videoQualityLabel: String? = null,
    val selectedVideoQualityPref: String = "max",
    val availableVideoQualities: List<VideoQualityOption> = emptyList(),
    val statusMessage: String? = null
)

data class ChartCountry(
    val code: String,
    val name: String
)

enum class ChartTrend {
    UP, DOWN, NEUTRAL
}

data class ChartTab(
    val id: String,
    val shortLabel: String,
    val fullTitle: String,
    val browseId: String? = null,
    val coverUrl: String? = null,
    val isArtistChart: Boolean = false
)

data class ChartRankedTrack(
    val rank: Int,
    val trend: ChartTrend = ChartTrend.NEUTRAL,
    val track: Track
)

data class ChartArtistItem(
    val rank: Int,
    val trend: ChartTrend = ChartTrend.NEUTRAL,
    val name: String,
    val subscribers: String = "",
    val thumbnailUrl: String? = null,
    val browseId: String? = null
)

data class YouTubeChartsOverview(
    val countryCode: String,
    val countryName: String,
    val countries: List<ChartCountry>,
    val tabs: List<ChartTab>,
    val topArtists: List<ChartArtistItem>
)

data class YouTubeChartPlaylistResult(
    val title: String,
    val subtitle: String = "",
    val tracks: List<ChartRankedTrack> = emptyList()
)

data class DatabaseStats(
    val playlistCount: Int = 0,
    val trackCount: Int = 0,
    val totalPlays: Long = 0L
)

data class AppUpdateInfo(
    val latestVersion: String,
    val currentVersion: String,
    val releaseName: String,
    val releaseNotes: String,
    val releasePageUrl: String,
    val apkDownloadUrl: String? = null,
    val apkFileName: String? = null,
    val apkSizeBytes: Long = 0L,
    val publishedAt: String? = null
)

data class AppUpdateUiState(
    val currentVersion: String = "1.4.0",
    val isChecking: Boolean = false,
    val isDownloading: Boolean = false,
    val downloadProgress: Float = 0f,
    val availableUpdate: AppUpdateInfo? = null,
    val showUpdateDialog: Boolean = false,
    val lastCheckedAtMs: Long = 0L,
    val statusMessage: String? = null,
    val errorMessage: String? = null
)
