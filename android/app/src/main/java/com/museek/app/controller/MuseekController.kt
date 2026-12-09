package com.museek.app.controller

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.view.TextureView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.museek.app.model.*
import com.museek.app.service.BackendSyncService
import com.museek.app.service.MuseekPlaybackService
import com.museek.app.service.ResolvedMediaStreams
import com.museek.app.service.StreamHeaderRegistry
import com.museek.app.service.TrackingSession
import com.museek.app.service.YouTubeHistoryTracker
import com.museek.app.service.YouTubeInnerTubeClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit

class MuseekController(context: Context) {

    private val appContext = context.applicationContext
    val db = MuseekDatabase(appContext)
    private val ytClient = YouTubeInnerTubeClient()
    private val tracker = YouTubeHistoryTracker()
    private val syncService = BackendSyncService()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaControllerFuture: Future<MediaController>? = null
    private var mediaController: MediaController? = null
    private var playerListenerAttached = false
    private var progressJob: Job? = null
    private var playJob: Job? = null
    private var enrichJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var chartsJob: Job? = null
    private var playbackRequestSeq = 0L
    private var currentTrackRetryCount = 0
    private var lastResolvedClient: String? = null
    private var activeResolvedStreams: ResolvedMediaStreams? = null
    private var attachedTextureView: TextureView? = null
    private var prefetchedForTrackId: String? = null
    private var lastHandledEndedMediaId: String? = null
    private var lastHandledEndedAtMs: Long = 0L
    private var highResEnrichJob: Job? = null

    private var activeTrackingSession: TrackingSession? = null
    private var activeHistoryId: Long = -1L
    private var countedCurrentTrack = false
    private var lastHeartbeatMs = 0L

    private val _playlists = MutableStateFlow<List<Playlist>>(emptyList())
    val playlists: StateFlow<List<Playlist>> = _playlists.asStateFlow()

    private val _selectedPlaylist = MutableStateFlow<Playlist?>(null)
    val selectedPlaylist: StateFlow<Playlist?> = _selectedPlaylist.asStateFlow()

    private val _playlistTracks = MutableStateFlow<List<Track>>(emptyList())
    val playlistTracks: StateFlow<List<Track>> = _playlistTracks.asStateFlow()

    private val _sortField = MutableStateFlow(SortField.POSITION)
    val sortField: StateFlow<SortField> = _sortField.asStateFlow()

    private val _sortDir = MutableStateFlow(SortDirection.ASC)
    val sortDir: StateFlow<SortDirection> = _sortDir.asStateFlow()

    private val _playlistFilter = MutableStateFlow("")
    val playlistFilter: StateFlow<String> = _playlistFilter.asStateFlow()

    private val _searchResults = MutableStateFlow<List<Track>>(emptyList())
    val searchResults: StateFlow<List<Track>> = _searchResults.asStateFlow()

    private val _isBusy = MutableStateFlow(false)
    val isBusy: StateFlow<Boolean> = _isBusy.asStateFlow()

    private val _queue = MutableStateFlow<List<QueueItem>>(emptyList())
    val queue: StateFlow<List<QueueItem>> = _queue.asStateFlow()

    private val _accounts = MutableStateFlow<List<AccountSession>>(emptyList())
    val accounts: StateFlow<List<AccountSession>> = _accounts.asStateFlow()

    private val _history = MutableStateFlow<List<PlayHistoryEntry>>(emptyList())
    val history: StateFlow<List<PlayHistoryEntry>> = _history.asStateFlow()

    private val _themeMode = MutableStateFlow(ThemeMode.fromKey(db.getSetting("theme", "system")))
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _shuffleMode = MutableStateFlow(ShuffleMode.fromKey(db.getSetting("shuffle_mode", "least_played_tier")))
    val shuffleMode: StateFlow<ShuffleMode> = _shuffleMode.asStateFlow()

    private val _ytThreshold = MutableStateFlow(db.getSetting("yt_completion_threshold", "0.90").toFloatOrNull() ?: 0.90f)
    val ytThreshold: StateFlow<Float> = _ytThreshold.asStateFlow()

    private val _playCountSec = MutableStateFlow(db.getSetting("play_count_threshold_sec", "5").toIntOrNull() ?: 5)
    val playCountSec: StateFlow<Int> = _playCountSec.asStateFlow()

    private val _backendUrl = MutableStateFlow(db.getSetting("backend_url", ""))
    val backendUrl: StateFlow<String> = _backendUrl.asStateFlow()

    private val _mvQualityPref = MutableStateFlow(db.getSetting("mv_quality_pref", "max").ifBlank { "max" })
    val mvQualityPref: StateFlow<String> = _mvQualityPref.asStateFlow()

    private val _playbackSpeed = MutableStateFlow(
        (db.getSetting("playback_speed", "1.0").toFloatOrNull() ?: 1.0f).coerceIn(0.25f, 3.0f)
    )
    val playbackSpeed: StateFlow<Float> = _playbackSpeed.asStateFlow()

    private val _playback = MutableStateFlow(
        PlaybackUiState(
            playbackSpeed = _playbackSpeed.value,
            selectedVideoQualityPref = _mvQualityPref.value
        )
    )
    val playback: StateFlow<PlaybackUiState> = _playback.asStateFlow()

    // YouTube Music Charts (charts.youtube.com data)
    private val _chartCountryCode = MutableStateFlow(db.getSetting("chart_country", "VN").ifBlank { "VN" })
    val chartCountryCode: StateFlow<String> = _chartCountryCode.asStateFlow()

    private val _chartsOverview = MutableStateFlow<YouTubeChartsOverview?>(null)
    val chartsOverview: StateFlow<YouTubeChartsOverview?> = _chartsOverview.asStateFlow()

    private val _activeChartTabId = MutableStateFlow<String?>(null)
    val activeChartTabId: StateFlow<String?> = _activeChartTabId.asStateFlow()

    private val _chartTracks = MutableStateFlow<List<ChartRankedTrack>>(emptyList())
    val chartTracks: StateFlow<List<ChartRankedTrack>> = _chartTracks.asStateFlow()

    private val _chartTitle = MutableStateFlow("")
    val chartTitle: StateFlow<String> = _chartTitle.asStateFlow()

    private val _chartSubtitle = MutableStateFlow("")
    val chartSubtitle: StateFlow<String> = _chartSubtitle.asStateFlow()

    private val _isLoadingCharts = MutableStateFlow(false)
    val isLoadingCharts: StateFlow<Boolean> = _isLoadingCharts.asStateFlow()

    private val _chartsError = MutableStateFlow<String?>(null)
    val chartsError: StateFlow<String?> = _chartsError.asStateFlow()

    private val _dbStats = MutableStateFlow(DatabaseStats())
    val dbStats: StateFlow<DatabaseStats> = _dbStats.asStateFlow()

    private val _isEnrichingMetadata = MutableStateFlow(false)
    val isEnrichingMetadata: StateFlow<Boolean> = _isEnrichingMetadata.asStateFlow()

    private val _sleepTimer = MutableStateFlow(SleepTimerState())
    val sleepTimer: StateFlow<SleepTimerState> = _sleepTimer.asStateFlow()

    private val _toastMessage = MutableStateFlow<String?>(null)
    val toastMessage: StateFlow<String?> = _toastMessage.asStateFlow()

    data class AccountSyncProgress(
        val isRunning: Boolean = false,
        val platform: String = "",
        val totalPlaylists: Int = 0,
        val completedPlaylists: Int = 0,
        val totalTracks: Int = 0,
        val currentName: String = ""
    )

    private val _syncProgress = MutableStateFlow(AccountSyncProgress())
    val syncProgress: StateFlow<AccountSyncProgress> = _syncProgress.asStateFlow()

    init {
        refreshAll()
        connectMediaService()
    }

    private fun attachMediaController(controller: MediaController) {
        mediaController = controller
        controller.setPlaybackSpeed(_playbackSpeed.value)
        attachedTextureView?.let { controller.setVideoTextureView(it) }
        if (playerListenerAttached) return
        playerListenerAttached = true
        controller.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playback.value = _playback.value.copy(isPlaying = isPlaying)
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        _playback.value = _playback.value.copy(isBuffering = true)
                    }
                    Player.STATE_READY -> {
                        currentTrackRetryCount = 0
                        MuseekPlaybackService.instance?.releaseTransitionWakeLock()
                        _playback.value = _playback.value.copy(isBuffering = false, statusMessage = null)
                    }
                    Player.STATE_ENDED -> {
                        _playback.value = _playback.value.copy(isBuffering = false)
                        onServiceTrackEnded(controller.currentMediaItem?.mediaId)
                    }
                    else -> {
                        _playback.value = _playback.value.copy(isBuffering = false)
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                val curTrack = _playback.value.currentTrack
                if (curTrack != null && currentTrackRetryCount < 1) {
                    currentTrackRetryCount += 1
                    _playback.value = _playback.value.copy(
                        isPlaying = false,
                        statusMessage = "Đang thử lại luồng âm thanh dự phòng..."
                    )
                    playTrackInternal(
                        track = curTrack,
                        forceRefresh = true,
                        skipClient = lastResolvedClient,
                        isRetry = true
                    )
                } else {
                    val errDetail = error.cause?.localizedMessage ?: error.errorCodeName
                    _playback.value = _playback.value.copy(
                        isPlaying = false,
                        statusMessage = "Lỗi phát nhạc: $errDetail"
                    )
                    notifyUser("Không phát được bài này ($errDetail)")
                }
            }
        })
        startProgressLoop()
    }

    private fun connectMediaService() {
        val token = SessionToken(appContext, ComponentName(appContext, MuseekPlaybackService::class.java))
        val future = MediaController.Builder(appContext, token).buildAsync()
        mediaControllerFuture = future
        future.addListener({
            try {
                attachMediaController(future.get())
            } catch (_: Exception) {
                // Retry or ignore if service unavailable during unit tests
            }
        }, ContextCompat.getMainExecutor(appContext))
    }

    private suspend fun awaitMediaController(): MediaController? {
        mediaController?.let { return it }
        if (mediaControllerFuture == null) {
            withContext(Dispatchers.Main) { connectMediaService() }
        }
        val future = mediaControllerFuture ?: return null
        return withContext(Dispatchers.IO) {
            try {
                val ctrl = future.get(6, TimeUnit.SECONDS)
                withContext(Dispatchers.Main) {
                    attachMediaController(ctrl)
                }
                ctrl
            } catch (_: Exception) {
                null
            }
        }
    }

    fun attachVideoTextureView(view: TextureView) {
        attachedTextureView = view
        mediaController?.setVideoTextureView(view)
    }

    fun detachVideoTextureView(view: TextureView) {
        if (attachedTextureView === view) {
            attachedTextureView = null
        }
        mediaController?.clearVideoTextureView(view)
    }

    private fun startProgressLoop() {
        progressJob?.cancel()
        progressJob = scope.launch {
            while (isActive) {
                val ctrl = mediaController
                val curTrack = _playback.value.currentTrack
                if (ctrl != null && curTrack != null) {
                    val activeMediaId = ctrl.currentMediaItem?.mediaId
                    // Only read progress when ExoPlayer has actually loaded this exact track
                    if (activeMediaId == curTrack.id) {
                        val posMs = ctrl.currentPosition.coerceAtLeast(0L)
                        val durMs = ctrl.duration.takeIf { it > 0L } ?: (curTrack.durationSec * 1000L)
                        _playback.value = _playback.value.copy(
                            positionMs = posMs,
                            durationMs = durMs,
                            isPlaying = ctrl.isPlaying
                        )
                        handlePlaybackTelemetry(curTrack, posMs / 1000.0, durMs / 1000.0)
                        // Pre-resolve the next track ~25s before current ends while WakeLock & network are active,
                        // making screen-off auto-next instantaneous (0ms network wait).
                        if (ctrl.isPlaying && durMs > 15_000L && (durMs - posMs) <= 25_000L && prefetchedForTrackId != curTrack.id) {
                            prefetchedForTrackId = curTrack.id
                            prefetchUpcomingTrack()
                        }
                    }
                }
                delay(1000L)
            }
        }
    }

    private fun prefetchUpcomingTrack() {
        val q = _queue.value
        if (q.isEmpty()) return
        val curIdx = q.indexOfFirst { it.isCurrent }
        val upcoming: Track = when {
            _playback.value.repeatMode == RepeatMode.ONE -> _playback.value.currentTrack
            curIdx in 0 until q.lastIndex -> q[curIdx + 1].track
            else -> null
        } ?: return

        scope.launch(Dispatchers.IO) {
            try {
                val resolved = ytClient.resolveTrackToYouTube(upcoming)
                val vid = resolved.youtubeVideoId ?: return@launch
                ytClient.resolveMediaStreams(vid, _backendUrl.value, forceRefresh = false)
            } catch (_: Exception) {
                // Best-effort prefetch
            }
        }
    }

    /**
     * Authoritative entry point called directly by MuseekPlaybackService (foreground service)
     * AND deduplicated if also observed by MediaController. Runs reliably even when screen is off.
     */
    fun onServiceTrackEnded(endedMediaId: String?) {
        scope.launch(Dispatchers.Main.immediate) {
            val now = System.currentTimeMillis()
            val curId = endedMediaId ?: _playback.value.currentTrack?.id
            if (curId != null && curId == lastHandledEndedMediaId && (now - lastHandledEndedAtMs) < 2500L) {
                return@launch
            }
            lastHandledEndedMediaId = curId
            lastHandledEndedAtMs = now
            onTrackEnded()
        }
    }

    private fun ensureCountPlay(track: Track) {
        if (countedCurrentTrack) return
        countedCurrentTrack = true
        scope.launch(Dispatchers.IO) {
            db.upsertTrack(track)
            val updated = db.incrementUserPlayCount(track.id)
            val hist = db.getRecentHistory()
            val stats = db.getDatabaseStats()
            withContext(Dispatchers.Main) {
                _history.value = hist
                _dbStats.value = stats
                if (updated != null && _playback.value.currentTrack?.id == track.id) {
                    _playback.value = _playback.value.copy(currentTrack = updated)
                }
                refreshPlaylistsAndDetail()
            }
        }
    }

    private fun handlePlaybackTelemetry(track: Track, currentSec: Double, durationSec: Double) {
        if (!countedCurrentTrack && currentSec >= _playCountSec.value.coerceAtLeast(1)) {
            ensureCountPlay(track)
        }

        val session = activeTrackingSession ?: return
        val thr = _ytThreshold.value.toDouble().coerceIn(0.5, 0.99)
        val reachedFull = YouTubeHistoryTracker.shouldTriggerFullRedBar(currentSec, durationSec, thr, false)
        val now = System.currentTimeMillis()
        if ((reachedFull && !session.completionSent) || (now - lastHeartbeatMs >= 25_000L && currentSec > 1.0)) {
            lastHeartbeatMs = now
            scope.launch(Dispatchers.IO) {
                val ok = tracker.reportProgress(session, currentSec, durationSec, thr, reachedFull)
                if (activeHistoryId > 0) {
                    db.updateHistorySync(
                        historyId = activeHistoryId,
                        watchedSec = currentSec.toInt(),
                        durationSec = durationSec.toInt(),
                        completed = session.completionSent,
                        ytSynced = session.synced || ok,
                        detail = if (session.completionSent) "full_red_bar_100%" else "heartbeat"
                    )
                }
                val hist = db.getRecentHistory()
                withContext(Dispatchers.Main) {
                    _history.value = hist
                    _playback.value = _playback.value.copy(
                        ytSynced = session.synced || ok,
                        completedFullBar = session.completionSent
                    )
                }
            }
        }
    }

    private fun onTrackEnded() {
        val curTrack = _playback.value.currentTrack
        // Guarantee user play count increments even if song ended with screen off or user scrubbed near end
        if (curTrack != null && !countedCurrentTrack) {
            ensureCountPlay(curTrack)
        }
        val session = activeTrackingSession
        if (curTrack != null) {
            val dur = (_playback.value.durationMs / 1000.0).coerceAtLeast(curTrack.durationSec.toDouble())
            scope.launch(Dispatchers.IO) {
                if (session != null && !session.completionSent) {
                    tracker.reportProgress(session, dur, dur, _ytThreshold.value.toDouble(), true)
                }
                if (activeHistoryId > 0) {
                    db.updateHistorySync(
                        activeHistoryId,
                        dur.toInt(),
                        dur.toInt(),
                        true,
                        session?.synced == true,
                        if (session?.synced == true) "full_red_bar_ended" else "local_completed"
                    )
                }
                val hist = db.getRecentHistory()
                withContext(Dispatchers.Main) { _history.value = hist }
            }
        }

        // Check "End of current track" sleep timer BEFORE repeating or advancing
        if (_sleepTimer.value.active && _sleepTimer.value.endOfTrack) {
            sleepTimerJob?.cancel()
            _sleepTimer.value = SleepTimerState()
            mediaController?.pause()
            _playback.value = _playback.value.copy(isPlaying = false)
            notifyUser("Đã dừng phát sau khi hết bài (Hẹn giờ tắt)")
            return
        }

        if (_playback.value.repeatMode == RepeatMode.ONE) {
            curTrack?.let { playTrackInternal(it) }
        } else {
            nextTrack(wrap = false)
        }
    }

    // --- Sleep Timer ---

    fun setSleepTimerMinutes(minutes: Int) {
        val safeMin = minutes.coerceIn(1, 720)
        sleepTimerJob?.cancel()
        val totalSec = safeMin * 60
        _sleepTimer.value = SleepTimerState(active = true, remainingSec = totalSec, endOfTrack = false)
        notifyUser("Đã bật hẹn giờ tắt sau $safeMin phút")
        sleepTimerJob = scope.launch {
            var remaining = totalSec
            while (isActive && remaining > 0) {
                delay(1000L)
                remaining -= 1
                _sleepTimer.value = SleepTimerState(active = remaining > 0, remainingSec = remaining, endOfTrack = false)
            }
            if (isActive && remaining <= 0) {
                _sleepTimer.value = SleepTimerState()
                mediaController?.pause()
                _playback.value = _playback.value.copy(isPlaying = false)
                notifyUser("Đã tự động tắt nhạc theo hẹn giờ")
            }
        }
    }

    fun setSleepTimerEndOfTrack() {
        sleepTimerJob?.cancel()
        _sleepTimer.value = SleepTimerState(active = true, remainingSec = 0, endOfTrack = true)
        notifyUser("Sẽ tự động tắt nhạc sau khi hết bài hiện tại")
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _sleepTimer.value = SleepTimerState()
        notifyUser("Đã hủy hẹn giờ tắt")
    }

    fun clearToast() {
        _toastMessage.value = null
    }

    private fun notifyUser(msg: String) {
        _toastMessage.value = msg
    }

    fun refreshAll() {
        scope.launch(Dispatchers.IO) {
            val pls = db.listPlaylists()
            val q = db.getQueue()
            val acc = db.listAccounts()
            val hist = db.getRecentHistory()
            val stats = db.getDatabaseStats()
            val curQ = q.firstOrNull { it.isCurrent }?.track
            val selId = _selectedPlaylist.value?.id
            val detailTracks = selId?.let { db.getPlaylistTracks(it, _sortField.value, _sortDir.value, _playlistFilter.value) }
            withContext(Dispatchers.Main) {
                _playlists.value = pls
                _queue.value = q
                _accounts.value = acc
                _history.value = hist
                _dbStats.value = stats
                if (_playback.value.currentTrack == null && curQ != null) {
                    _playback.value = _playback.value.copy(currentTrack = curQ)
                }
                if (selId != null) {
                    _selectedPlaylist.value = pls.firstOrNull { it.id == selId }
                    if (_selectedPlaylist.value != null && detailTracks != null) {
                        _playlistTracks.value = detailTracks
                    }
                }
            }
        }
    }

    private fun refreshPlaylistsAndDetail() {
        scope.launch(Dispatchers.IO) {
            val pls = db.listPlaylists()
            val selId = _selectedPlaylist.value?.id
            val detail = selId?.let { db.getPlaylistTracks(it, _sortField.value, _sortDir.value, _playlistFilter.value) }
            val q = db.getQueue()
            val stats = db.getDatabaseStats()
            withContext(Dispatchers.Main) {
                _playlists.value = pls
                _queue.value = q
                _dbStats.value = stats
                if (selId != null) {
                    _selectedPlaylist.value = pls.firstOrNull { it.id == selId }
                    if (detail != null) _playlistTracks.value = detail
                }
            }
        }
    }

    fun createPlaylist(name: String, description: String = "") {
        scope.launch(Dispatchers.IO) {
            val pl = db.createPlaylist(name, description)
            refreshAll()
            withContext(Dispatchers.Main) {
                _selectedPlaylist.value = pl
                _playlistTracks.value = emptyList()
                notifyUser("Đã tạo playlist \"${pl.name}\"")
            }
        }
    }

    fun openPlaylist(playlist: Playlist?) {
        _selectedPlaylist.value = playlist
        if (playlist == null) {
            _playlistTracks.value = emptyList()
            return
        }
        scope.launch(Dispatchers.IO) {
            val tracks = db.getPlaylistTracks(playlist.id, _sortField.value, _sortDir.value, _playlistFilter.value)
            withContext(Dispatchers.Main) { _playlistTracks.value = tracks }
        }
    }

    fun deletePlaylist(playlistId: String) {
        scope.launch(Dispatchers.IO) {
            db.deletePlaylist(playlistId)
            withContext(Dispatchers.Main) {
                if (_selectedPlaylist.value?.id == playlistId) {
                    _selectedPlaylist.value = null
                    _playlistTracks.value = emptyList()
                }
                refreshAll()
                notifyUser("Đã xóa playlist")
            }
        }
    }

    fun deletePlaylists(playlistIds: List<String>) {
        val ids = playlistIds.distinct().filter { it.isNotBlank() }
        if (ids.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            for (id in ids) {
                db.deletePlaylist(id)
            }
            withContext(Dispatchers.Main) {
                if (_selectedPlaylist.value?.id in ids) {
                    _selectedPlaylist.value = null
                    _playlistTracks.value = emptyList()
                }
                refreshAll()
                notifyUser("Đã xóa ${ids.size} playlist")
            }
        }
    }

    fun selectSortField(field: SortField) {
        if (_sortField.value == field) {
            _sortDir.value = _sortDir.value.toggle()
        } else {
            _sortField.value = field
            _sortDir.value = field.defaultDir
        }
        val sel = _selectedPlaylist.value ?: return
        openPlaylist(sel)
        if (field == SortField.VIEW_COUNT || field == SortField.PUBLISHED_TS) {
            enrichPlaylistMetadata(sel.id, quiet = true)
        }
    }

    fun updateSort(field: SortField, dir: SortDirection = _sortDir.value) {
        _sortField.value = field
        _sortDir.value = dir
        _selectedPlaylist.value?.let { openPlaylist(it) }
    }

    fun toggleSortDirection() {
        _sortDir.value = _sortDir.value.toggle()
        _selectedPlaylist.value?.let { openPlaylist(it) }
    }

    fun enrichPlaylistMetadata(playlistId: String, quiet: Boolean = false) {
        if (_isEnrichingMetadata.value) return
        enrichJob?.cancel()
        enrichJob = scope.launch(Dispatchers.IO) {
            val missing = db.getTracksMissingMetadata(playlistId, limit = 60)
            if (missing.isEmpty()) {
                if (!quiet) {
                    withContext(Dispatchers.Main) { notifyUser("Tất cả bài hát trong playlist đã có đủ lượt xem & ngày phát hành.") }
                }
                return@launch
            }
            _isEnrichingMetadata.value = true
            var updatedCount = 0
            try {
                for (chunk in missing.chunked(4)) {
                    coroutineScope {
                        chunk.map { track ->
                            async {
                                val vid = track.youtubeVideoId ?: return@async
                                try {
                                    val details = ytClient.getVideoDetails(vid)
                                    if (details.viewCount > 0 || details.publishedTs > 0 || details.durationSec > 0) {
                                        db.updateTrackMetadata(
                                            trackId = track.id,
                                            viewCount = details.viewCount,
                                            publishedAt = details.publishedAt,
                                            publishedTs = details.publishedTs,
                                            durationSec = details.durationSec
                                        )
                                        updatedCount++
                                    }
                                } catch (_: Exception) {
                                    // Skip failed item
                                }
                            }
                        }.awaitAll()
                    }
                    if (_selectedPlaylist.value?.id == playlistId) {
                        val refreshed = db.getPlaylistTracks(playlistId, _sortField.value, _sortDir.value, _playlistFilter.value)
                        withContext(Dispatchers.Main) { _playlistTracks.value = refreshed }
                    }
                }
                if (!quiet && updatedCount > 0) {
                    withContext(Dispatchers.Main) { notifyUser("Đã cập nhật lượt xem & ngày phát hành cho $updatedCount bài hát.") }
                }
            } finally {
                _isEnrichingMetadata.value = false
            }
        }
    }

    fun updatePlaylistFilter(query: String) {
        _playlistFilter.value = query
        _selectedPlaylist.value?.let { openPlaylist(it) }
    }

    fun importUrl(url: String, targetPlaylistId: String? = null, customName: String? = null) {
        _isBusy.value = true
        scope.launch(Dispatchers.IO) {
            try {
                val spToken = db.getAccount("spotify")?.accessToken
                val ytCookie = db.getAccount("youtube")?.cookie
                val parsed = MultiPlatformUrlParser.parse(url)
                var destPlaylist: Playlist? = if (!targetPlaylistId.isNullOrBlank()) {
                    db.listPlaylists().firstOrNull { it.id == targetPlaylistId }
                } else if (parsed?.platform == "youtube" && parsed.kind == "playlist") {
                    db.findPlaylistByYouTubeListId(parsed.id)
                } else {
                    db.findPlaylistBySourceUrl(url)
                }

                var totalImported = 0
                val imported = ytClient.importFromUrl(url, spToken, ytCookie) { batch, title, cover ->
                    if (destPlaylist == null) {
                        destPlaylist = db.createPlaylist(
                            name = customName?.takeIf { it.isNotBlank() } ?: title,
                            coverUrl = cover,
                            sourceType = parsed?.platform ?: "youtube",
                            sourceUrl = url
                        )
                    }
                    db.addTracksToPlaylist(destPlaylist!!.id, batch)
                    totalImported += batch.size
                    val updatedPl = db.listPlaylists().firstOrNull { it.id == destPlaylist!!.id }
                    val tracks = db.getPlaylistTracks(destPlaylist!!.id, _sortField.value, _sortDir.value, _playlistFilter.value)
                    scope.launch(Dispatchers.Main) {
                        if (updatedPl != null) _selectedPlaylist.value = updatedPl
                        _playlistTracks.value = tracks
                    }
                }

                if (imported.tracks.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        _isBusy.value = false
                        notifyUser("Không tìm thấy bài hát nào trong link này (playlist trống hoặc đang riêng tư — hãy đăng nhập YouTube ở mục Tài khoản).")
                    }
                    return@launch
                }

                // Handle non-paginated single video / Spotify / ZingMP3 / NCT results where onPage wasn't invoked
                if (destPlaylist == null || totalImported == 0) {
                    val dest = destPlaylist ?: db.createPlaylist(
                        name = customName?.takeIf { it.isNotBlank() } ?: imported.title,
                        coverUrl = imported.coverUrl,
                        sourceType = imported.sourceType,
                        sourceUrl = imported.sourceUrl
                    )
                    db.addTracksToPlaylist(dest.id, imported.tracks)
                    destPlaylist = dest
                    totalImported = imported.tracks.size
                }

                val finalPl = db.listPlaylists().first { it.id == destPlaylist!!.id }
                val tracks = db.getPlaylistTracks(finalPl.id, _sortField.value, _sortDir.value, _playlistFilter.value)
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    _selectedPlaylist.value = finalPl
                    _playlistTracks.value = tracks
                    refreshAll()
                    notifyUser("Đã nhập $totalImported bài vào \"${finalPl.name}\" (0 lượt nghe)")
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    notifyUser("Lỗi nhập link: ${e.message}")
                }
            }
        }
    }

    fun resyncPlaylist(playlist: Playlist) {
        _isBusy.value = true
        scope.launch(Dispatchers.IO) {
            try {
                val sources = db.getAllSyncSources(playlist.id)
                if (sources.isEmpty()) {
                    withContext(Dispatchers.Main) {
                        _isBusy.value = false
                        notifyUser("Playlist này được tạo thủ công và chưa gộp từ link nguồn nào để đồng bộ.")
                    }
                    return@launch
                }

                val spToken = db.getAccount("spotify")?.accessToken
                val ytCookie = db.getAccount("youtube")?.cookie
                var totalAdded = 0
                var syncedSources = 0

                for (src in sources) {
                    try {
                        var sourceStreamed = false
                        val imported = ytClient.importFromUrl(src.sourceUrl, spToken, ytCookie) { batch, _, _ ->
                            sourceStreamed = true
                            val added = db.addTracksToPlaylist(playlist.id, batch, respectExclusions = true)
                            totalAdded += added
                            val updatedPl = db.listPlaylists().firstOrNull { it.id == playlist.id }
                            val refreshedTracks = db.getPlaylistTracks(playlist.id, _sortField.value, _sortDir.value, _playlistFilter.value)
                            scope.launch(Dispatchers.Main) {
                                if (updatedPl != null && _selectedPlaylist.value?.id == playlist.id) {
                                    _selectedPlaylist.value = updatedPl
                                    _playlistTracks.value = refreshedTracks
                                }
                            }
                        }
                        if (!sourceStreamed && imported.tracks.isNotEmpty()) {
                            totalAdded += db.addTracksToPlaylist(playlist.id, imported.tracks, respectExclusions = true)
                        }
                        syncedSources++
                    } catch (_: Exception) {
                        // Continue syncing other merged sources even if one fails
                    }
                }

                val finalPl = db.listPlaylists().firstOrNull { it.id == playlist.id }
                val finalTracks = db.getPlaylistTracks(playlist.id, _sortField.value, _sortDir.value, _playlistFilter.value)
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    if (finalPl != null && _selectedPlaylist.value?.id == playlist.id) {
                        _selectedPlaylist.value = finalPl
                        _playlistTracks.value = finalTracks
                    }
                    refreshAll()
                    val msg = if (sources.size > 1) {
                        "Đã đồng bộ $syncedSources/${sources.size} nguồn gộp vào \"${playlist.name}\" (+$totalAdded bài mới, không trùng lặp)"
                    } else {
                        "Đã đồng bộ \"${playlist.name}\" (+$totalAdded bài mới)"
                    }
                    notifyUser(msg)
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    notifyUser("Lỗi đồng bộ nguồn: ${e.message}")
                }
            }
        }
    }

    fun mergePlaylists(
        sourceIds: List<String>,
        newName: String,
        deduplicate: Boolean,
        targetPlaylistId: String? = null
    ) {
        if (targetPlaylistId.isNullOrBlank() && sourceIds.size < 2) {
            notifyUser("Hãy chọn ít nhất 2 playlist để nối thành playlist mới.")
            return
        }
        if (!targetPlaylistId.isNullOrBlank() && sourceIds.none { it != targetPlaylistId }) {
            notifyUser("Hãy chọn ít nhất 1 playlist khác để nối vào.")
            return
        }
        scope.launch(Dispatchers.IO) {
            val merged = db.mergePlaylists(sourceIds, newName, deduplicate, targetPlaylistId)
            val tracks = db.getPlaylistTracks(merged.id, _sortField.value, _sortDir.value)
            withContext(Dispatchers.Main) {
                _selectedPlaylist.value = merged
                _playlistTracks.value = tracks
                refreshAll()
                notifyUser("Đã nối thành công: ${merged.name} (${merged.trackCount} bài)")
            }
        }
    }

    fun playPlaylist(playlistId: String, smartShuffle: Boolean) {
        scope.launch(Dispatchers.IO) {
            val allTracks = if (smartShuffle) {
                val raw = db.getPlaylistTracks(playlistId, SortField.POSITION, SortDirection.ASC)
                ShuffleEngine.shuffleTracks(raw, _shuffleMode.value)
            } else {
                db.getPlaylistTracks(playlistId, _sortField.value, _sortDir.value)
            }
            if (allTracks.isEmpty()) {
                withContext(Dispatchers.Main) { notifyUser("Playlist đang trống") }
                return@launch
            }
            db.replaceQueue(allTracks, 0, playlistId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                _playback.value = _playback.value.copy(smartShuffleEnabled = smartShuffle)
                playTrackInternal(allTracks.first())
                notifyUser(if (smartShuffle) "Smart Shuffle toàn bộ ${allTracks.size} bài (ưu tiên ít nghe)" else "Phát ${allTracks.size} bài theo thứ tự")
            }
        }
    }

    fun search(query: String, localOnly: Boolean = false) {
        val q = query.trim()
        if (q.isBlank()) {
            _searchResults.value = emptyList()
            return
        }
        _isBusy.value = true
        scope.launch(Dispatchers.IO) {
            try {
                val parsed = MultiPlatformUrlParser.parse(q)
                val results = if (parsed != null) {
                    ytClient.importFromUrl(q, db.getAccount("spotify")?.accessToken).tracks
                } else if (localOnly) {
                    db.searchLocalTracks(q, 50)
                } else {
                    ytClient.searchYouTube(q, 25).map { yt ->
                        db.getTrackById(yt.id) ?: yt
                    }
                }
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    _searchResults.value = results
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    notifyUser("Lỗi tìm kiếm: ${e.message}")
                }
            }
        }
    }

    fun clearSearchResults() {
        _searchResults.value = emptyList()
    }

    // --- YouTube Music Charts (charts.youtube.com) ---

    fun ensureChartsLoaded() {
        if (_chartsOverview.value == null && !_isLoadingCharts.value) {
            loadCharts(_chartCountryCode.value)
        }
    }

    fun selectChartCountry(countryCode: String) {
        val code = countryCode.trim().uppercase().ifBlank { "VN" }
        _chartCountryCode.value = code
        db.setSetting("chart_country", code)
        loadCharts(code, preferredTabId = _activeChartTabId.value, forceRefresh = false)
    }

    fun loadCharts(
        countryCode: String = _chartCountryCode.value,
        preferredTabId: String? = _activeChartTabId.value,
        forceRefresh: Boolean = false
    ) {
        val code = countryCode.trim().uppercase().ifBlank { "VN" }
        chartsJob?.cancel()
        _isLoadingCharts.value = true
        _chartsError.value = null
        chartsJob = scope.launch(Dispatchers.IO) {
            try {
                val overview = ytClient.getYouTubeChartsOverview(code, forceRefresh = forceRefresh)
                val activeTab = overview.tabs.firstOrNull { !preferredTabId.isNullOrBlank() && it.id == preferredTabId }
                    ?: overview.tabs.firstOrNull()

                var rankedTracks: List<ChartRankedTrack> = emptyList()
                var title = activeTab?.fullTitle ?: "Bảng xếp hạng • ${overview.countryName}"
                var subtitle = ""

                if (activeTab != null && !activeTab.isArtistChart && !activeTab.browseId.isNullOrBlank()) {
                    val pl = ytClient.getYouTubeChartPlaylistTracks(activeTab.browseId, code, forceRefresh = forceRefresh)
                    title = pl.title.ifBlank { title }
                    subtitle = pl.subtitle
                    rankedTracks = pl.tracks.map { entry ->
                        val local = db.getTrackById(entry.track.id)
                        if (local != null) entry.copy(track = entry.track.copy(userPlayCount = local.userPlayCount)) else entry
                    }
                }

                withContext(Dispatchers.Main) {
                    _chartsOverview.value = overview
                    _activeChartTabId.value = activeTab?.id
                    _chartTracks.value = rankedTracks
                    _chartTitle.value = title
                    _chartSubtitle.value = subtitle
                    _isLoadingCharts.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isLoadingCharts.value = false
                    _chartsError.value = e.message ?: "Không thể tải bảng xếp hạng YouTube"
                }
            }
        }
    }

    fun selectChartTab(tab: ChartTab) {
        _activeChartTabId.value = tab.id
        _chartTitle.value = tab.fullTitle
        _chartSubtitle.value = ""
        if (tab.isArtistChart || tab.browseId.isNullOrBlank()) {
            chartsJob?.cancel()
            _isLoadingCharts.value = false
            _chartTracks.value = emptyList()
            return
        }
        val code = _chartCountryCode.value
        chartsJob?.cancel()
        _isLoadingCharts.value = true
        _chartsError.value = null
        chartsJob = scope.launch(Dispatchers.IO) {
            try {
                val pl = ytClient.getYouTubeChartPlaylistTracks(tab.browseId, code, forceRefresh = false)
                val merged = pl.tracks.map { entry ->
                    val local = db.getTrackById(entry.track.id)
                    if (local != null) entry.copy(track = entry.track.copy(userPlayCount = local.userPlayCount)) else entry
                }
                withContext(Dispatchers.Main) {
                    _chartTitle.value = pl.title.ifBlank { tab.fullTitle }
                    _chartSubtitle.value = pl.subtitle
                    _chartTracks.value = merged
                    _isLoadingCharts.value = false
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isLoadingCharts.value = false
                    _chartsError.value = e.message ?: "Không tải được danh sách BXH"
                }
            }
        }
    }

    fun playCurrentChart(smartShuffle: Boolean = false) {
        val raw = _chartTracks.value.map { it.track }
        if (raw.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val fresh = raw.map { db.getTrackById(it.id) ?: it }
            val ordered = if (smartShuffle) ShuffleEngine.shuffleTracks(fresh, _shuffleMode.value) else fresh
            db.replaceQueue(ordered, 0, null)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                _playback.value = _playback.value.copy(smartShuffleEnabled = smartShuffle)
                playTrackInternal(ordered.first())
                notifyUser(if (smartShuffle) "Đang phát trộn ${ordered.size} bài từ BXH" else "Đang phát ${ordered.size} bài từ BXH")
            }
        }
    }

    fun saveCurrentChartAsPlaylist() {
        val raw = _chartTracks.value.map { it.track }
        if (raw.isEmpty()) return
        val overview = _chartsOverview.value
        val activeTab = overview?.tabs?.firstOrNull { it.id == _activeChartTabId.value }
        val plName = _chartTitle.value.ifBlank { activeTab?.fullTitle ?: "Bảng xếp hạng YouTube" }
        val sourceUrl = activeTab?.browseId?.removePrefix("VL")?.let { "https://www.youtube.com/playlist?list=$it" }
        scope.launch(Dispatchers.IO) {
            val dest = db.createPlaylist(
                name = plName,
                description = "Lưu từ YouTube Charts (${overview?.countryName ?: _chartCountryCode.value})",
                coverUrl = raw.firstOrNull()?.thumbnailUrl,
                sourceType = "youtube",
                sourceUrl = sourceUrl
            )
            db.addTracksToPlaylist(dest.id, raw)
            refreshAll()
            withContext(Dispatchers.Main) {
                notifyUser("Đã lưu BXH \"$plName\" (${raw.size} bài) vào Thư viện")
            }
        }
    }

    fun playNow(track: Track, sourcePlaylistId: String? = null) {
        scope.launch(Dispatchers.IO) {
            db.playNow(track, sourcePlaylistId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                playTrackInternal(track)
            }
        }
    }

    fun playNext(track: Track, sourcePlaylistId: String? = null) {
        scope.launch(Dispatchers.IO) {
            db.playNext(track, sourcePlaylistId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                notifyUser("Đã thêm \"${track.title}\" ngay sau bài đang phát")
            }
        }
    }

    fun addToEnd(track: Track, sourcePlaylistId: String? = null) {
        scope.launch(Dispatchers.IO) {
            db.addToEnd(track, sourcePlaylistId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                notifyUser("Đã thêm \"${track.title}\" vào cuối hàng đợi")
            }
        }
    }

    fun addTrackToSavedPlaylist(playlistId: String, track: Track) {
        scope.launch(Dispatchers.IO) {
            db.addTracksToPlaylist(playlistId, listOf(track))
            refreshAll()
            withContext(Dispatchers.Main) { notifyUser("Đã lưu \"${track.title}\" vào playlist") }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        scope.launch(Dispatchers.IO) {
            db.removeTrackFromPlaylist(playlistId, trackId)
            refreshPlaylistsAndDetail()
        }
    }

    fun selectQueueItem(item: QueueItem) {
        scope.launch(Dispatchers.IO) {
            db.setCurrentQueueId(item.queueId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                playTrackInternal(item.track)
            }
        }
    }

    fun removeQueueItem(queueId: Long) {
        scope.launch(Dispatchers.IO) {
            db.removeQueueItem(queueId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) { _queue.value = q }
        }
    }

    fun moveQueueItem(fromIdx: Int, toIdx: Int) {
        scope.launch(Dispatchers.IO) {
            db.moveQueueItem(fromIdx, toIdx)
            val q = db.getQueue()
            withContext(Dispatchers.Main) { _queue.value = q }
        }
    }

    fun shuffleQueue() {
        val currentQueue = _queue.value
        if (currentQueue.size <= 1) {
            notifyUser("Hàng đợi cần ít nhất 2 bài để xáo trộn.")
            return
        }
        val curTrackId = _playback.value.currentTrack?.id
        val prevOrderIds = currentQueue.map { it.track.id }
        val mode = _shuffleMode.value
        scope.launch(Dispatchers.IO) {
            // Re-read fresh tracks from DB so latest userPlayCount is respected by priority shuffle
            val freshTracks = currentQueue.map { db.getTrackById(it.track.id) ?: it.track }
            var shuffled = ShuffleEngine.shuffleTracks(
                tracks = freshTracks,
                mode = mode,
                excludeTrackId = curTrackId,
                random = kotlin.random.Random(System.nanoTime())
            )
            // Guarantee a fresh distinct permutation when possible (>= 3 tracks)
            if (freshTracks.size >= 3) {
                var attempts = 0
                while (shuffled.map { it.id } == prevOrderIds && attempts < 5) {
                    attempts++
                    shuffled = ShuffleEngine.shuffleTracks(
                        tracks = freshTracks,
                        mode = mode,
                        excludeTrackId = curTrackId,
                        random = kotlin.random.Random(System.nanoTime() + attempts * 9973L)
                    )
                }
            }
            db.replaceQueue(shuffled, 0, currentQueue.firstOrNull()?.sourcePlaylistId)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                _playback.value = _playback.value.copy(
                    smartShuffleEnabled = true,
                    shuffleGeneration = _playback.value.shuffleGeneration + 1
                )
                notifyUser("Đã tạo bản xáo trộn mới (${mode.labelVi})")
            }
        }
    }

    fun clearQueue() {
        mediaController?.stop()
        scope.launch(Dispatchers.IO) {
            db.clearQueue()
            withContext(Dispatchers.Main) {
                _queue.value = emptyList()
                _playback.value = PlaybackUiState()
            }
        }
    }

    fun saveQueueAsPlaylist(name: String) {
        val items = _queue.value
        if (items.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val pl = db.createPlaylist(name.ifBlank { "Hàng đợi đã lưu" })
            db.addTracksToPlaylist(pl.id, items.map { it.track })
            refreshAll()
            withContext(Dispatchers.Main) { notifyUser("Đã lưu hàng đợi thành playlist \"${pl.name}\"") }
        }
    }

    fun playHistoryEntry(entry: PlayHistoryEntry) {
        scope.launch(Dispatchers.IO) {
            val track = db.getTrackById(entry.trackId) ?: Track(
                id = entry.trackId,
                source = "youtube",
                sourceId = entry.youtubeVideoId ?: entry.trackId.removePrefix("yt:"),
                youtubeVideoId = entry.youtubeVideoId,
                title = entry.title,
                artist = entry.artist,
                thumbnailUrl = entry.thumbnailUrl,
                durationSec = entry.durationSec,
                userPlayCount = entry.userPlayCount
            )
            db.playNow(track)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                _queue.value = q
                playTrackInternal(track)
            }
        }
    }

    private fun toQualityOptions(streams: ResolvedMediaStreams): List<VideoQualityOption> =
        streams.videoFormats.map { vf ->
            VideoQualityOption(
                itag = vf.itag,
                label = vf.qualityLabel ?: "${vf.height}p",
                height = vf.height,
                fps = vf.fps,
                mimeType = vf.mimeType
            )
        }

    private fun buildMediaItem(
        track: Track,
        streams: ResolvedMediaStreams,
        mvMode: Boolean,
        qualityPref: String = _mvQualityPref.value
    ): Pair<MediaItem, com.museek.app.service.ResolvedAudioStream?> {
        val chosenVideo = if (mvMode) YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, qualityPref) else null
        val useMv = mvMode && chosenVideo != null
        StreamHeaderRegistry.register(streams.audio.url, streams.audio.userAgent)
        if (useMv && chosenVideo != null) {
            StreamHeaderRegistry.register(chosenVideo.url, chosenVideo.userAgent)
            StreamHeaderRegistry.registerVideoForAudio(streams.audio.url, chosenVideo.url, chosenVideo.mimeType)
        } else {
            StreamHeaderRegistry.registerVideoForAudio(streams.audio.url, null)
        }

        val extras = Bundle().apply {
            putBoolean(StreamHeaderRegistry.EXTRA_MV_MODE, useMv)
            if (useMv && chosenVideo != null) {
                putString(StreamHeaderRegistry.EXTRA_VIDEO_URL, chosenVideo.url)
                putString(StreamHeaderRegistry.EXTRA_VIDEO_MIME, chosenVideo.mimeType)
            }
        }
        val item = MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(streams.audio.url)
            .setMimeType(streams.audio.mimeType)
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setArtworkUri(track.thumbnailUrl?.let { Uri.parse(it) })
                    .setExtras(extras)
                    .build()
            )
            .build()
        return item to chosenVideo
    }

    private fun enrichActiveMvResolutions(videoId: String, trackId: String, currentStreams: ResolvedMediaStreams) {
        if (currentStreams.hasUltraHdFetched) return
        highResEnrichJob?.cancel()
        highResEnrichJob = scope.launch(Dispatchers.IO) {
            val enriched = ytClient.enrichStreamsWithMaxVideoResolutions(videoId, currentStreams)
            withContext(Dispatchers.Main) {
                if (_playback.value.currentTrack?.id != trackId) return@withContext
                val prevChosen = YouTubeInnerTubeClient.chooseVideoFormat(currentStreams.videoFormats, _mvQualityPref.value)
                val newChosen = YouTubeInnerTubeClient.chooseVideoFormat(enriched.videoFormats, _mvQualityPref.value)
                activeResolvedStreams = enriched
                _playback.value = _playback.value.copy(
                    availableVideoQualities = toQualityOptions(enriched),
                    hasVideoStream = enriched.videoFormats.isNotEmpty(),
                    videoQualityLabel = newChosen?.qualityLabel ?: _playback.value.videoQualityLabel
                )
                // If user is watching MV and a higher/matching resolution (e.g. 4K 2160p / 2K 1440p) became available, upgrade seamlessly
                if (_playback.value.isVideoMode && newChosen != null && newChosen.url != prevChosen?.url) {
                    val ctrl = mediaController ?: return@withContext
                    val savedPos = ctrl.currentPosition.coerceAtLeast(0L)
                    val wasPlaying = ctrl.isPlaying || ctrl.playWhenReady
                    val (mediaItem, _) = buildMediaItem(_playback.value.currentTrack!!, enriched, true, _mvQualityPref.value)
                    ctrl.setMediaItem(mediaItem, savedPos)
                    ctrl.prepare()
                    ctrl.setPlaybackSpeed(_playbackSpeed.value)
                    if (wasPlaying) ctrl.play()
                    attachedTextureView?.let { ctrl.setVideoTextureView(it) }
                }
            }
        }
    }

    fun selectVideoQuality(pref: String) {
        val cleanPref = pref.trim().ifBlank { "max" }
        _mvQualityPref.value = cleanPref
        db.setSetting("mv_quality_pref", cleanPref)

        val curTrack = _playback.value.currentTrack
        val streams = activeResolvedStreams
        if (curTrack == null || streams == null) {
            _playback.value = _playback.value.copy(selectedVideoQualityPref = cleanPref)
            return
        }

        val chosen = YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, cleanPref)
        _playback.value = _playback.value.copy(
            selectedVideoQualityPref = cleanPref,
            videoQualityLabel = chosen?.qualityLabel ?: _playback.value.videoQualityLabel
        )

        if (_playback.value.isVideoMode && chosen != null) {
            val ctrl = mediaController ?: return
            val savedPos = ctrl.currentPosition.coerceAtLeast(0L)
            val wasPlaying = ctrl.isPlaying || ctrl.playWhenReady
            val (mediaItem, _) = buildMediaItem(curTrack, streams, true, cleanPref)
            ctrl.setMediaItem(mediaItem, savedPos)
            ctrl.prepare()
            ctrl.setPlaybackSpeed(_playbackSpeed.value)
            if (wasPlaying) ctrl.play()
            attachedTextureView?.let { ctrl.setVideoTextureView(it) }
            val label = if (cleanPref == "max") "Tối đa (${chosen.qualityLabel})" else (chosen.qualityLabel ?: cleanPref)
            notifyUser("Đã chuyển chất lượng MV sang $label")
        } else {
            notifyUser(if (cleanPref == "max") "Đã đặt chất lượng MV: Tối đa" else "Đã đặt chất lượng MV: $cleanPref")
        }
    }

    fun setVideoMode(enabled: Boolean) {
        val curTrack = _playback.value.currentTrack ?: return
        val streams = activeResolvedStreams
        if (enabled && streams?.videoFormats.isNullOrEmpty()) {
            notifyUser("Bài hát này chưa có luồng MV khả dụng.")
            return
        }
        if (_playback.value.isVideoMode == enabled) return
        val chosen = if (enabled && streams != null) {
            YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, _mvQualityPref.value)
        } else null
        _playback.value = _playback.value.copy(
            isVideoMode = enabled,
            videoQualityLabel = chosen?.qualityLabel ?: _playback.value.videoQualityLabel
        )

        val ctrl = mediaController ?: return
        if (streams == null) return
        val savedPos = ctrl.currentPosition.coerceAtLeast(0L)
        val wasPlaying = ctrl.isPlaying || ctrl.playWhenReady
        val (mediaItem, _) = buildMediaItem(curTrack, streams, enabled, _mvQualityPref.value)
        ctrl.setMediaItem(mediaItem, savedPos)
        ctrl.prepare()
        ctrl.setPlaybackSpeed(_playbackSpeed.value)
        if (wasPlaying) ctrl.play()
        attachedTextureView?.let { ctrl.setVideoTextureView(it) }

        // Unlock 2K 1440p / 4K 2160p resolutions from VISIONOS when MV mode turns on
        if (enabled && !streams.hasUltraHdFetched) {
            curTrack.youtubeVideoId?.let { vid ->
                enrichActiveMvResolutions(vid, curTrack.id, streams)
            }
        }
    }

    private fun playTrackInternal(
        track: Track,
        forceRefresh: Boolean = false,
        skipClient: String? = null,
        isRetry: Boolean = false
    ) {
        val reqId = ++playbackRequestSeq
        playJob?.cancel()
        highResEnrichJob?.cancel()
        // Hold partial CPU WakeLock through screen-off track transitions so CPU never sleeps before next track starts
        MuseekPlaybackService.instance?.acquireTransitionWakeLock(25_000L)
        if (!isRetry) {
            currentTrackRetryCount = 0
            countedCurrentTrack = false
            lastHeartbeatMs = 0L
            prefetchedForTrackId = null
            // Clear stale previous MediaItem immediately so unlocking + pressing Play can NEVER replay the old track
            mediaController?.let { ctrl ->
                if (ctrl.currentMediaItem?.mediaId != track.id) {
                    ctrl.stop()
                    ctrl.clearMediaItems()
                }
            }
        }
        val keepMvMode = _playback.value.isVideoMode
        _playback.value = _playback.value.copy(
            currentTrack = track,
            positionMs = if (isRetry) _playback.value.positionMs else 0L,
            durationMs = track.durationSec * 1000L,
            ytSynced = if (isRetry) _playback.value.ytSynced else false,
            completedFullBar = if (isRetry) _playback.value.completedFullBar else false,
            hasVideoStream = false,
            videoQualityLabel = null,
            availableVideoQualities = emptyList(),
            selectedVideoQualityPref = _mvQualityPref.value,
            statusMessage = if (isRetry) "Đang thử lại luồng âm thanh..." else "Đang tải luồng phát..."
        )

        playJob = scope.launch(Dispatchers.IO) {
            try {
                val resolved = ytClient.resolveTrackToYouTube(track)
                val ytVideoId = resolved.youtubeVideoId ?: throw IllegalStateException("Không tìm thấy video YouTube tương ứng.")
                var streams = try {
                    ytClient.resolveMediaStreams(
                        videoId = ytVideoId,
                        backendBaseUrl = _backendUrl.value,
                        forceRefresh = forceRefresh,
                        skipClient = skipClient
                    )
                } catch (firstErr: Exception) {
                    // One automatic retry after brief delay handles transient network wakeups when screen is off
                    if (reqId != playbackRequestSeq) return@launch
                    delay(1200L)
                    ytClient.resolveMediaStreams(
                        videoId = ytVideoId,
                        backendBaseUrl = _backendUrl.value,
                        forceRefresh = true,
                        skipClient = skipClient
                    )
                }
                if (reqId != playbackRequestSeq) return@launch

                // If user is already in MV mode and prefers max / ultra-HD, enrich 4K/2K formats immediately if cached or async
                db.upsertTrack(resolved)
                if (streams.viewCount > 0 || streams.publishedTs > 0 || streams.durationSec > 0) {
                    db.updateTrackMetadata(
                        trackId = resolved.id,
                        viewCount = streams.viewCount,
                        publishedAt = streams.publishedAt,
                        publishedTs = streams.publishedTs,
                        durationSec = streams.durationSec
                    )
                }
                val freshTrack = db.getTrackById(resolved.id) ?: resolved

                lastResolvedClient = streams.audio.clientUsed
                activeResolvedStreams = streams

                var ytSyncedNow = _playback.value.ytSynced
                if (!isRetry) {
                    val ytCookie = db.getAccount("youtube")?.cookie
                    val session = tracker.startSession(ytVideoId, ytCookie)
                    activeTrackingSession = session
                    val histId = db.logPlayStart(freshTrack.id, freshTrack.durationSec)
                    activeHistoryId = histId
                    if (session.synced) {
                        db.updateHistorySync(histId, 0, freshTrack.durationSec, false, true, "playback_init")
                    }
                    ytSyncedNow = session.synced
                }
                val latestHistory = db.getRecentHistory()

                val ctrl = awaitMediaController()
                    ?: throw IllegalStateException("Dịch vụ phát nhạc chưa sẵn sàng, hãy thử bấm lại.")
                if (reqId != playbackRequestSeq) return@launch

                val effectiveMvMode = keepMvMode && streams.videoFormats.isNotEmpty()
                val (mediaItem, chosenVideo) = buildMediaItem(freshTrack, streams, effectiveMvMode, _mvQualityPref.value)
                val initialQualityLabel = (chosenVideo ?: YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, _mvQualityPref.value))?.qualityLabel

                withContext(Dispatchers.Main) {
                    if (reqId != playbackRequestSeq) return@withContext
                    _history.value = latestHistory
                    ctrl.setMediaItem(mediaItem)
                    ctrl.prepare()
                    ctrl.setPlaybackSpeed(_playbackSpeed.value)
                    ctrl.play()
                    if (effectiveMvMode) {
                        attachedTextureView?.let { ctrl.setVideoTextureView(it) }
                    }
                    _playback.value = _playback.value.copy(
                        currentTrack = freshTrack,
                        isPlaying = true,
                        ytSynced = ytSyncedNow,
                        isVideoMode = effectiveMvMode,
                        hasVideoStream = streams.videoFormats.isNotEmpty(),
                        videoQualityLabel = initialQualityLabel,
                        availableVideoQualities = toQualityOptions(streams),
                        selectedVideoQualityPref = _mvQualityPref.value,
                        statusMessage = null
                    )
                    if (effectiveMvMode && !streams.hasUltraHdFetched) {
                        enrichActiveMvResolutions(ytVideoId, freshTrack.id, streams)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                MuseekPlaybackService.instance?.releaseTransitionWakeLock()
                if (reqId != playbackRequestSeq) return@launch
                withContext(Dispatchers.Main) {
                    _playback.value = _playback.value.copy(isPlaying = false, statusMessage = e.message)
                    notifyUser("Lỗi phát nhạc: ${e.message}")
                }
            }
        }
    }

    fun togglePlayPause() {
        val ctrl = mediaController
        val expectedTrack = _playback.value.currentTrack ?: _queue.value.firstOrNull { it.isCurrent }?.track
        if (ctrl == null) {
            expectedTrack?.let { playTrackInternal(it) }
            return
        }
        val loadedMediaId = ctrl.currentMediaItem?.mediaId
        if (ctrl.isPlaying || (ctrl.playWhenReady && ctrl.playbackState == Player.STATE_BUFFERING && loadedMediaId == expectedTrack?.id)) {
            ctrl.pause()
        } else if (
            expectedTrack != null && (
                ctrl.mediaItemCount == 0 ||
                    loadedMediaId != expectedTrack.id ||
                    ctrl.playbackState == Player.STATE_IDLE ||
                    ctrl.playbackState == Player.STATE_ENDED
                )
        ) {
            // Always load & play the exact track shown on UI (never replay a stale finished track)
            playTrackInternal(expectedTrack)
        } else {
            ctrl.play()
        }
    }

    fun seekTo(positionMs: Long) {
        mediaController?.seekTo(positionMs.coerceAtLeast(0L))
    }

    fun setPlaybackSpeed(speed: Float) {
        val clamped = ((speed.coerceIn(0.25f, 3.0f) * 20f).toInt() / 20f).coerceIn(0.25f, 3.0f)
        _playbackSpeed.value = clamped
        db.setSetting("playback_speed", clamped.toString())
        _playback.value = _playback.value.copy(playbackSpeed = clamped)
        mediaController?.setPlaybackSpeed(clamped)
        val lbl = if (clamped == clamped.toInt().toFloat()) "${clamped.toInt()}x" else "${"%.2f".format(java.util.Locale.US, clamped).trimEnd('0').trimEnd('.')}x"
        notifyUser("Tốc độ phát: $lbl")
    }

    fun nextTrack(wrap: Boolean = true) {
        val q = _queue.value
        if (q.isEmpty()) return
        val curIdx = q.indexOfFirst { it.isCurrent }
        val nextIdx = curIdx + 1
        if (nextIdx >= q.size) {
            if (!wrap) return
            selectQueueItem(q.first())
        } else {
            selectQueueItem(q[nextIdx])
        }
    }

    fun prevTrack() {
        val q = _queue.value
        if (q.isEmpty()) return
        val curIdx = q.indexOfFirst { it.isCurrent }
        val prevIdx = if (curIdx <= 0) q.size - 1 else curIdx - 1
        selectQueueItem(q[prevIdx])
    }

    fun cycleRepeatMode() {
        val next = if (_playback.value.repeatMode == RepeatMode.ONE) RepeatMode.NONE else RepeatMode.ONE
        _playback.value = _playback.value.copy(repeatMode = next)
        notifyUser(if (next == RepeatMode.ONE) "Đã bật lặp lại bài hiện tại" else "Đã tắt lặp lại")
    }

    fun saveAccount(platform: String, displayName: String, cookie: String?, token: String?) {
        scope.launch(Dispatchers.IO) {
            db.saveAccount(platform, displayName, null, cookie, token)
            refreshAll()
            withContext(Dispatchers.Main) {
                notifyUser("Đã kết nối ${platform.uppercase()}! Đang tự động nhập các playlist có sẵn...")
                if (platform == "youtube" || platform == "spotify") {
                    syncAccountPlaylists(platform)
                }
            }
        }
    }

    fun syncAccountPlaylists(platform: String) {
        if (_syncProgress.value.isRunning) return
        scope.launch(Dispatchers.IO) {
            try {
                val account = db.getAccount(platform) ?: return@launch
                _syncProgress.value = AccountSyncProgress(
                    isRunning = true,
                    platform = platform,
                    currentName = "Đang quét danh sách playlist..."
                )

                // Sync all local playlists & all their recorded merged sources WITHOUT recreating deleted merged playlists
                val allLocalPlaylists = db.listPlaylists()
                val alreadyHandledIds = HashSet<String>()
                var completed = 0
                var totalTracks = 0

                for (localPl in allLocalPlaylists) {
                    val plSources = db.getAllSyncSources(localPl.id).filter {
                        MultiPlatformUrlParser.parse(it.sourceUrl)?.platform == platform
                    }
                    if (plSources.isEmpty()) continue
                    for (src in plSources) {
                        val parsed = MultiPlatformUrlParser.parse(src.sourceUrl)
                        if (parsed != null) alreadyHandledIds.add(parsed.id)
                        _syncProgress.value = _syncProgress.value.copy(
                            currentName = if (plSources.size > 1) "${localPl.name} ← ${src.sourceTitle.ifBlank { parsed?.id ?: "" }}" else localPl.name
                        )
                        try {
                            var streamed = false
                            val imported = ytClient.importFromUrl(src.sourceUrl, account.accessToken, account.cookie) { batch, _, _ ->
                                streamed = true
                                db.addTracksToPlaylist(localPl.id, batch, respectExclusions = true)
                                totalTracks += batch.size
                                _syncProgress.value = _syncProgress.value.copy(totalTracks = totalTracks)
                            }
                            if (!streamed && imported.tracks.isNotEmpty()) {
                                db.addTracksToPlaylist(localPl.id, imported.tracks, respectExclusions = true)
                                totalTracks += imported.tracks.size
                            }
                        } catch (_: Exception) {
                            // Continue syncing remaining sources
                        }
                    }
                    completed++
                    _syncProgress.value = _syncProgress.value.copy(completedPlaylists = completed, totalTracks = totalTracks)
                    refreshAll()
                }

                val summaries = when (platform) {
                    "youtube" -> {
                        val c = account.cookie ?: throw IllegalStateException("Thiếu Cookie YouTube")
                        ytClient.listUserYouTubePlaylists(c)
                    }
                    "spotify" -> {
                        val t = account.accessToken ?: throw IllegalStateException("Thiếu Token Spotify")
                        ytClient.listUserSpotifyPlaylists(t)
                    }
                    else -> emptyList()
                }.filter { !alreadyHandledIds.contains(it.playlistId) }

                _syncProgress.value = _syncProgress.value.copy(totalPlaylists = completed + summaries.size)

                for (summary in summaries) {
                    _syncProgress.value = _syncProgress.value.copy(currentName = summary.title)
                    try {
                        var dest = db.findPlaylistByYouTubeListId(summary.playlistId) ?: db.findPlaylistBySourceUrl(summary.sourceUrl)
                        val imported = when (platform) {
                            "youtube" -> ytClient.getFullPlaylist(summary.playlistId, cookie = account.cookie) { batch, title, cover ->
                                if (dest == null) {
                                    dest = db.createPlaylist(
                                        name = title.takeIf { !it.startsWith("YouTube Playlist ") } ?: summary.title,
                                        description = "Tự động nhập từ ${platform.uppercase()}",
                                        coverUrl = cover ?: summary.coverUrl,
                                        sourceType = "${platform}_account",
                                        sourceUrl = summary.sourceUrl
                                    )
                                }
                                db.addTracksToPlaylist(dest!!.id, batch)
                                totalTracks += batch.size
                                _syncProgress.value = _syncProgress.value.copy(totalTracks = totalTracks)
                            }
                            else -> ytClient.importFromUrl(summary.sourceUrl, spotifyAccessToken = account.accessToken, youtubeCookie = null)
                        }
                        if (platform != "youtube" && imported.tracks.isNotEmpty()) {
                            val d = dest ?: db.createPlaylist(
                                name = imported.title.ifBlank { summary.title },
                                description = "Tự động nhập từ ${platform.uppercase()}",
                                coverUrl = imported.coverUrl ?: summary.coverUrl,
                                sourceType = "${platform}_account",
                                sourceUrl = summary.sourceUrl
                            )
                            db.addTracksToPlaylist(d.id, imported.tracks)
                            totalTracks += imported.tracks.size
                        }
                    } catch (_: Exception) {
                        // Skip inaccessible individual playlist and continue
                    }
                    completed++
                    _syncProgress.value = _syncProgress.value.copy(
                        completedPlaylists = completed,
                        totalTracks = totalTracks
                    )
                    refreshAll()
                }

                _syncProgress.value = AccountSyncProgress(isRunning = false)
                withContext(Dispatchers.Main) {
                    notifyUser("Đã tự động nhập $completed playlist ($totalTracks bài hát) từ ${platform.uppercase()}!")
                }
            } catch (e: Exception) {
                _syncProgress.value = AccountSyncProgress(isRunning = false)
                withContext(Dispatchers.Main) {
                    notifyUser("Lỗi đồng bộ playlist: ${e.message}")
                }
            }
        }
    }

    fun disconnectAccount(platform: String) {
        scope.launch(Dispatchers.IO) {
            db.disconnectAccount(platform)
            refreshAll()
            withContext(Dispatchers.Main) { notifyUser("Đã ngắt kết nối ${platform.uppercase()}") }
        }
    }

    fun setThemeMode(mode: ThemeMode) {
        _themeMode.value = mode
        db.setSetting("theme", mode.key)
    }

    fun setShuffleMode(mode: ShuffleMode) {
        _shuffleMode.value = mode
        db.setSetting("shuffle_mode", mode.key)
    }

    fun setYtThreshold(ratio: Float) {
        val clamped = ratio.coerceIn(0.80f, 0.98f)
        _ytThreshold.value = clamped
        db.setSetting("yt_completion_threshold", clamped.toString())
    }

    fun setPlayCountThreshold(sec: Int) {
        val clamped = sec.coerceIn(1, 120)
        _playCountSec.value = clamped
        db.setSetting("play_count_threshold_sec", clamped.toString())
    }

    fun setBackendUrl(url: String) {
        _backendUrl.value = url.trim()
        db.setSetting("backend_url", url.trim())
    }

    fun syncWithBackend(pull: Boolean) {
        val url = _backendUrl.value
        if (url.isBlank()) {
            notifyUser("Vui lòng nhập URL Server MUSEEK+ (ví dụ http://192.168.1.10:3000)")
            return
        }
        _isBusy.value = true
        scope.launch(Dispatchers.IO) {
            try {
                if (pull) {
                    val count = syncService.pullFromBackend(url, db)
                    refreshAll()
                    withContext(Dispatchers.Main) {
                        _isBusy.value = false
                        notifyUser("Đã đồng bộ $count playlist từ Server!")
                    }
                } else {
                    syncService.pushToBackend(url, db)
                    withContext(Dispatchers.Main) {
                        _isBusy.value = false
                        notifyUser("Đã đẩy dữ liệu lên Server thành công!")
                    }
                }
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    _isBusy.value = false
                    notifyUser("Lỗi đồng bộ: ${e.message}")
                }
            }
        }
    }

    fun release() {
        progressJob?.cancel()
        scope.cancel()
        mediaControllerFuture?.let { MediaController.releaseFuture(it) }
    }
}
