package com.museek.app.controller

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Bundle
import android.util.Log
import android.view.TextureView
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.museek.app.BuildConfig
import com.museek.app.model.*
import com.museek.app.service.AppUpdateService
import com.museek.app.service.BackendSyncService
import com.museek.app.service.MuseekPlaybackService
import com.museek.app.service.ResolvedMediaStreams
import com.museek.app.service.StreamHeaderRegistry
import com.museek.app.service.TrackingSession
import com.museek.app.service.UnplayableVideoException
import com.museek.app.service.YouTubeHistoryTracker
import com.museek.app.service.YouTubeInnerTubeClient
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Future
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

class MuseekController(context: Context) {

    private val appContext = context.applicationContext
    val db = MuseekDatabase(appContext)
    private val ytClient = YouTubeInnerTubeClient()
    private val tracker = YouTubeHistoryTracker()
    private val syncService = BackendSyncService()
    private val updateService = AppUpdateService()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var mediaControllerFuture: Future<MediaController>? = null
    private var mediaController: MediaController? = null
    private var playerListenerAttached = false
    private var progressJob: Job? = null
    private var playJob: Job? = null
    private var enrichJob: Job? = null
    private var sleepTimerJob: Job? = null
    private var chartsJob: Job? = null
    private var retryJob: Job? = null
    private var playbackWatchdogJob: Job? = null
    private var historySessionJob: Job? = null
    private var playbackRequestSeq = 0L
    private var watchdogSeq = 0L
    private var currentTrackRetryCount = 0
    private var lastResolvedClient: String? = null
    private var activeResolvedStreams: ResolvedMediaStreams? = null
    private var attachedTextureView: TextureView? = null
    private var lastHandledEndedMediaId: String? = null
    private var lastHandledEndedAtMs: Long = 0L
    private var lastTransitionKey: String? = null
    private var lastTransitionAtMs: Long = 0L
    private var lastHandledErrorAtMs: Long = 0L
    private var lastAutoSkipKey: String? = null
    private var lastAutoSkipAtMs: Long = 0L
    private var pendingAutoResumeTrackId: String? = null
    private var pendingAutoResumePositionMs: Long = 0L
    private var highResEnrichJob: Job? = null
    private var preShuffleJob: Job? = null
    @Volatile private var pendingPreShuffledSystem: List<Track>? = null
    @Volatile private var preShuffledForLastUserQueueId: Long? = null
    private var preShuffleGeneration: Long = 0L

    private val autoSkipTracker = PlaybackAutoSkipTracker()
    private val _playbackErrorLogs = MutableStateFlow<List<PlaybackErrorLogEntry>>(emptyList())
    val playbackErrorLogs: StateFlow<List<PlaybackErrorLogEntry>> = _playbackErrorLogs.asStateFlow()

    private val resolvedStreamsByTrackId = ConcurrentHashMap<String, ResolvedMediaStreams>()
    private val forceRefreshOnceTrackIds = ConcurrentHashMap.newKeySet<String>()
    private val skipClientByTrackId = ConcurrentHashMap<String, String>()

    companion object {
        private const val TAG_PLAYBACK = "MuseekPlayback"
        private const val EXO_LOOKAHEAD_COUNT = 30
        private const val MAX_AUTO_RETRIES = 3
    }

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

    private val _userQueue = MutableStateFlow<List<QueueItem>>(emptyList())
    val userQueue: StateFlow<List<QueueItem>> = _userQueue.asStateFlow()

    private val _systemQueue = MutableStateFlow<List<QueueItem>>(emptyList())
    val systemQueue: StateFlow<List<QueueItem>> = _systemQueue.asStateFlow()

    private val _userQueueRepeat = MutableStateFlow(false)
    val userQueueRepeat: StateFlow<Boolean> = _userQueueRepeat.asStateFlow()

    private val _systemQueuePlaylistName = MutableStateFlow<String?>(null)
    val systemQueuePlaylistName: StateFlow<String?> = _systemQueuePlaylistName.asStateFlow()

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

    private val _isAutoSyncing = MutableStateFlow(false)
    val isAutoSyncing: StateFlow<Boolean> = _isAutoSyncing.asStateFlow()

    private val autoSyncRunning = AtomicBoolean(false)
    private var autoSyncJob: Job? = null
    private var updateCheckJob: Job? = null
    private var updateDownloadJob: Job? = null
    private var downloadedUpdateApk: Pair<String, java.io.File>? = null

    private val _updateState = MutableStateFlow(
        AppUpdateUiState(currentVersion = BuildConfig.VERSION_NAME)
    )
    val updateState: StateFlow<AppUpdateUiState> = _updateState.asStateFlow()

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
        connectMediaService()
        initializeStartup()
        checkForUpdates(manual = false)
    }

    private fun initializeStartup() {
        scope.launch(Dispatchers.IO) {
            val seededDefault = try {
                db.ensureDefaultMergedMusicPlaylistIfNeeded()
            } catch (_: Exception) {
                false
            }
            refreshAll()
            startAutoSyncOnStartup(immediate = seededDefault)
        }
    }

    private fun attachMediaController(controller: MediaController) {
        mediaController = controller
        controller.setPlaybackSpeed(_playbackSpeed.value)
        MuseekPlaybackService.instance?.setRepeatOne(_playback.value.repeatMode == RepeatMode.ONE)
        MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(_sleepTimer.value.active && _sleepTimer.value.endOfTrack)
        attachedTextureView?.let { controller.setVideoTextureView(it) }
        if (playerListenerAttached) return
        playerListenerAttached = true
        controller.addListener(object : Player.Listener {
            override fun onIsPlayingChanged(isPlaying: Boolean) {
                _playback.value = _playback.value.copy(isPlaying = isPlaying)
                if (isPlaying) {
                    val activeId = controller.currentMediaItem?.mediaId
                    if (activeId != null && activeId == _playback.value.currentTrack?.id) {
                        onAudioPlaybackStartedForTrack(activeId)
                    }
                }
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING -> {
                        _playback.value = _playback.value.copy(isBuffering = true)
                    }
                    Player.STATE_READY -> {
                        currentTrackRetryCount = 0
                        pendingAutoResumeTrackId = null
                        _playback.value = _playback.value.copy(isBuffering = false, statusMessage = null)
                        if (controller.isPlaying) {
                            val activeId = controller.currentMediaItem?.mediaId
                            if (activeId != null && activeId == _playback.value.currentTrack?.id) {
                                onAudioPlaybackStartedForTrack(activeId)
                            }
                        }
                    }
                    else -> {
                        _playback.value = _playback.value.copy(isBuffering = false)
                    }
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
                        if (ctrl.isPlaying) {
                            onAudioPlaybackStartedForTrack(activeMediaId)
                        }
                        _playback.value = _playback.value.copy(
                            positionMs = posMs,
                            durationMs = durMs,
                            isPlaying = ctrl.isPlaying
                        )
                        handlePlaybackTelemetry(curTrack, posMs / 1000.0, durMs / 1000.0)
                    }
                }
                delay(1000L)
            }
        }
    }

    /**
     * Called directly on ExoPlayer's background loader thread by MuseekPlaybackService's
     * ResolvingDataSource while the previous song is still playing.
     * Pre-resolves the audio stream URL & registers headers so ExoPlayer can pre-buffer
     * the upcoming track into RAM before the current song finishes — zero pause when screen is off!
     */
    fun resolveDeferredAudioUrlBlocking(trackId: String): String {
        val queuedTrack = _queue.value.firstOrNull { it.track.id == trackId }?.track
            ?: db.getTrackById(trackId)
            ?: if (trackId.startsWith("yt:")) {
                val vid = trackId.removePrefix("yt:")
                Track(id = trackId, source = "youtube", sourceId = vid, youtubeVideoId = vid, title = "Video $vid", artist = "YouTube")
            } else {
                throw IllegalStateException("Không tìm thấy bài hát $trackId")
            }

        val resolved = ytClient.resolveTrackToYouTube(queuedTrack)
        val ytVideoId = resolved.youtubeVideoId
            ?: throw UnplayableVideoException(
                videoId = queuedTrack.sourceId,
                playabilityStatus = "NO_YOUTUBE_ID",
                reason = "Không tìm thấy video YouTube tương ứng cho \"${queuedTrack.title}\"",
                isPermanent = true,
                message = "Không tìm thấy video YouTube tương ứng cho \"${queuedTrack.title}\"."
            )

        val forceRefresh = forceRefreshOnceTrackIds.remove(trackId)
        val skipClient = skipClientByTrackId.remove(trackId)
        val ytCookie = try { db.getAccount("youtube")?.cookie } catch (_: Exception) { null }

        val streams = try {
            ytClient.resolveMediaStreams(
                videoId = ytVideoId,
                backendBaseUrl = _backendUrl.value,
                forceRefresh = forceRefresh,
                skipClient = skipClient,
                cookie = ytCookie
            )
        } catch (e: UnplayableVideoException) {
            // Never stall with sleep/retry when YouTube explicitly reports a permanently unplayable video
            if (e.isPermanent) throw e
            try { Thread.sleep(350L) } catch (_: InterruptedException) {}
            ytClient.resolveMediaStreams(
                videoId = ytVideoId,
                backendBaseUrl = _backendUrl.value,
                forceRefresh = true,
                skipClient = skipClient,
                cookie = ytCookie
            )
        } catch (_: Exception) {
            // Brief backoff retry handles transient socket wakeups while screen is off
            try { Thread.sleep(350L) } catch (_: InterruptedException) {}
            ytClient.resolveMediaStreams(
                videoId = ytVideoId,
                backendBaseUrl = _backendUrl.value,
                forceRefresh = true,
                skipClient = skipClient,
                cookie = ytCookie
            )
        }

        StreamHeaderRegistry.register(streams.audio.url, streams.audio.userAgent)
        resolvedStreamsByTrackId[trackId] = streams

        try {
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
        } catch (_: Exception) {
            // Never fail audio streaming due to metadata DB write
        }

        val chosenLabel = YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, _mvQualityPref.value)?.qualityLabel
        scope.launch(Dispatchers.Main.immediate) {
            if (_playback.value.currentTrack?.id == trackId) {
                activeResolvedStreams = streams
                lastResolvedClient = streams.audio.clientUsed
                val curDur = _playback.value.durationMs
                val updatedDur = if (curDur <= 0L && streams.durationSec > 0) streams.durationSec * 1000L else curDur
                _playback.value = _playback.value.copy(
                    durationMs = updatedDur,
                    hasVideoStream = streams.videoFormats.isNotEmpty(),
                    videoQualityLabel = chosenLabel ?: _playback.value.videoQualityLabel,
                    availableVideoQualities = toQualityOptions(streams)
                )
            }
        }

        return streams.audio.url
    }

    private fun finalizeCompletedTrack(completedTrack: Track?, observedDurationMs: Long) {
        if (completedTrack == null) return
        if (!countedCurrentTrack) {
            ensureCountPlay(completedTrack)
        }
        val session = activeTrackingSession
        val histId = activeHistoryId
        val dur = (observedDurationMs / 1000.0).coerceAtLeast(completedTrack.durationSec.toDouble())
        scope.launch(Dispatchers.IO) {
            try {
                if (session != null && !session.completionSent) {
                    tracker.reportProgress(session, dur, dur, _ytThreshold.value.toDouble(), true)
                }
                if (histId > 0) {
                    db.updateHistorySync(
                        histId,
                        dur.toInt(),
                        dur.toInt(),
                        true,
                        session?.synced == true,
                        if (session?.synced == true) "full_red_bar_ended" else "local_completed"
                    )
                }
                val hist = db.getRecentHistory()
                withContext(Dispatchers.Main) { _history.value = hist }
            } catch (_: Exception) {
                // Non-fatal telemetry
            }
        }
    }

    private fun startHistorySessionAsync(track: Track) {
        historySessionJob?.cancel()
        historySessionJob = scope.launch(Dispatchers.IO) {
            try {
                val resolved = ytClient.resolveTrackToYouTube(track)
                db.upsertTrack(resolved)
                val freshTrack = db.getTrackById(resolved.id) ?: resolved
                val ytVideoId = freshTrack.youtubeVideoId
                val ytCookie = db.getAccount("youtube")?.cookie
                val session = if (!ytVideoId.isNullOrBlank()) {
                    try { tracker.startSession(ytVideoId, ytCookie) } catch (_: Exception) { null }
                } else null
                activeTrackingSession = session
                val histId = db.logPlayStart(freshTrack.id, freshTrack.durationSec)
                activeHistoryId = histId
                if (session?.synced == true) {
                    db.updateHistorySync(histId, 0, freshTrack.durationSec, false, true, "playback_init")
                }
                val latestHistory = db.getRecentHistory()
                withContext(Dispatchers.Main) {
                    _history.value = latestHistory
                    if (_playback.value.currentTrack?.id == freshTrack.id) {
                        _playback.value = _playback.value.copy(
                            currentTrack = freshTrack,
                            ytSynced = session?.synced == true
                        )
                    }
                }
            } catch (_: Exception) {
                // Telemetry must never disrupt playback
            }
        }
    }

    /**
     * Authoritative callback invoked by MuseekPlaybackService whenever ExoPlayer natively
     * transitions between MediaItems (gapless screen-off auto-next, Repeat-1 loop, or direct seek).
     */
    fun onServiceMediaItemTransition(
        newTrackId: String?,
        reason: Int,
        transitionQueueId: Long = -1L,
        transitionQueueTier: Int = -1
    ) {
        if (newTrackId.isNullOrBlank()) return
        scope.launch(Dispatchers.Main.immediate) {
            val isAutoOrRepeat = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO ||
                reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT
            val prevTrack = _playback.value.currentTrack
            val prevUserQ = _userQueue.value
            val prevSysQ = _systemQueue.value
            val prevCurrentUser = prevUserQ.firstOrNull { it.isCurrent }

            // Skip playlist-replacement callbacks already handled by playTrackInternal(),
            // EXCEPT when auto-looping a 1-track User Queue with Repeat ON!
            val isSingleUserRepeatLoop = isAutoOrRepeat &&
                _userQueueRepeat.value &&
                prevUserQ.size == 1 &&
                prevCurrentUser != null &&
                prevCurrentUser.track.id == newTrackId &&
                transitionQueueTier == StreamHeaderRegistry.MEDIA_TIER_USER
            if (!isAutoOrRepeat && newTrackId == prevTrack?.id) return@launch
            if (isAutoOrRepeat && newTrackId == prevTrack?.id && reason != Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT && !isSingleUserRepeatLoop) {
                // Guard against duplicate transition events on same track unless looping
                if (transitionQueueId <= 0L || transitionQueueId == (_queue.value.firstOrNull { it.isCurrent }?.queueId ?: -1L)) {
                    return@launch
                }
            }

            val key = "$newTrackId::$reason::$transitionQueueId::$transitionQueueTier"
            val now = System.currentTimeMillis()
            if (key == lastTransitionKey && (now - lastTransitionAtMs) < 800L) return@launch
            lastTransitionKey = key
            lastTransitionAtMs = now

            if (isAutoOrRepeat && prevTrack != null) {
                finalizeCompletedTrack(prevTrack, _playback.value.durationMs)
            }

            countedCurrentTrack = false
            lastHeartbeatMs = 0L
            currentTrackRetryCount = 0
            pendingAutoResumeTrackId = null

            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT || isSingleUserRepeatLoop) {
                val cur = prevTrack ?: return@launch
                _playback.value = _playback.value.copy(
                    positionMs = 0L,
                    ytSynced = false,
                    completedFullBar = false,
                    statusMessage = null
                )
                startHistorySessionAsync(cur)
                if (isSingleUserRepeatLoop) {
                    syncUpcomingExoPlayerQueue()
                }
                return@launch
            }

            // CASE A: Finished the LAST track of USER queue -> seamlessly commit pre-shuffled SYSTEM queue & wipe USER queue!
            val exitedUserQueueToSystem = isAutoOrRepeat &&
                prevCurrentUser != null &&
                prevUserQ.isNotEmpty() &&
                prevCurrentUser.queueId == prevUserQ.last().queueId &&
                !_userQueueRepeat.value &&
                (transitionQueueTier == StreamHeaderRegistry.MEDIA_TIER_PRESHUFFLED_SYSTEM ||
                    transitionQueueTier == StreamHeaderRegistry.MEDIA_TIER_SYSTEM)

            if (transitionQueueTier == StreamHeaderRegistry.MEDIA_TIER_PRESHUFFLED_SYSTEM || exitedUserQueueToSystem) {
                val staged = pendingPreShuffledSystem
                val targetTrack = staged?.firstOrNull { it.id == newTrackId }
                    ?: staged?.firstOrNull()
                    ?: prevSysQ.firstOrNull { it.track.id == newTrackId }?.track
                    ?: return@launch
                applyTransitionPlaybackUi(targetTrack)
                commitUserQueueFinishedToSystem(
                    stagedTracks = staged,
                    activeTrack = targetTrack,
                    alreadyPlayingInExo = true
                )
                startHistorySessionAsync(targetTrack)
                return@launch
            }

            // CASE B: Normal transition inside USER queue (or entering USER queue from SYSTEM)
            val matchedItem: QueueItem? = when {
                transitionQueueId > 0L -> _queue.value.firstOrNull { it.queueId == transitionQueueId }
                transitionQueueTier == StreamHeaderRegistry.MEDIA_TIER_USER -> prevUserQ.firstOrNull { it.track.id == newTrackId }
                transitionQueueTier == StreamHeaderRegistry.MEDIA_TIER_SYSTEM -> {
                    val oldSysIdx = prevSysQ.indexOfFirst { it.isCurrent }
                    prevSysQ.drop((oldSysIdx + 1).coerceAtLeast(0)).firstOrNull { it.track.id == newTrackId }
                        ?: prevSysQ.firstOrNull { it.track.id == newTrackId }
                }
                else -> {
                    val currentQ = _queue.value
                    val oldIdx = currentQ.indexOfFirst { it.isCurrent }
                    currentQ.drop((oldIdx + 1).coerceAtLeast(0)).firstOrNull { it.track.id == newTrackId }
                        ?: currentQ.firstOrNull { it.track.id == newTrackId }
                }
            }

            val targetTrack = matchedItem?.track ?: return@launch
            val keepMvMode = applyTransitionPlaybackUi(targetTrack)
            val cachedStreams = resolvedStreamsByTrackId[targetTrack.id]

            // Persist active queue item in SQLite, refresh 2-tier state, check pre-shuffle trigger & sync ExoPlayer lookahead
            scope.launch(Dispatchers.IO) {
                db.setCurrentQueueId(matchedItem.queueId)
                val freshQ = db.getQueue()
                val freshTrack = db.getTrackById(targetTrack.id) ?: targetTrack
                val linkedPlId = db.getSystemQueuePlaylistId()
                withContext(Dispatchers.Main) {
                    applyQueueLists(freshQ, linkedPlaylistId = linkedPlId)
                    if (_playback.value.currentTrack?.id == freshTrack.id) {
                        _playback.value = _playback.value.copy(currentTrack = freshTrack)
                    }
                    maybeTriggerPreShuffleForCurrentUserTrack()
                    syncUpcomingExoPlayerQueue()
                    if (keepMvMode && cachedStreams != null) {
                        upgradeActiveTrackToMv(freshTrack, cachedStreams)
                    }
                }
            }

            startHistorySessionAsync(targetTrack)
        }
    }

    private fun isNetworkConnected(): Boolean {
        return try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
            val net = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(net) ?: return false
            caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
        } catch (_: Exception) {
            true
        }
    }

    private fun extractErrorDetails(throwable: Throwable?): Triple<Boolean, String?, String> {
        var cur: Throwable? = throwable
        var depth = 0
        while (cur != null && depth < 10) {
            if (cur is UnplayableVideoException) {
                val detail = if (cur.reason.isNotBlank()) "${cur.playabilityStatus}: ${cur.reason}" else cur.playabilityStatus
                return Triple(cur.isPermanent, cur.videoId, detail)
            }
            cur = cur.cause
            depth++
        }
        val detail = when (throwable) {
            is PlaybackException -> throwable.cause?.localizedMessage ?: throwable.errorCodeName
            else -> throwable?.localizedMessage ?: throwable?.javaClass?.simpleName ?: "Unknown error"
        }
        return Triple(false, null, detail)
    }

    private fun hasDistinctNextTrackInQueue(failedTrackId: String): Boolean {
        val userQ = _userQueue.value
        val sysQ = _systemQueue.value
        val curUserIdx = userQ.indexOfFirst { it.isCurrent }
        if (curUserIdx >= 0) {
            return when {
                curUserIdx < userQ.lastIndex -> true
                _userQueueRepeat.value -> userQ.size > 1
                else -> sysQ.isNotEmpty()
            }
        }
        if (userQ.isNotEmpty()) {
            return true
        }
        return sysQ.size > 1
    }

    private fun cancelPlaybackWatchdog() {
        watchdogSeq++
        playbackWatchdogJob?.cancel()
        playbackWatchdogJob = null
    }

    private fun armPlaybackWatchdog(track: Track, isAutoSkip: Boolean) {
        autoSkipTracker.onPlaybackRequested(isAutoSkip = isAutoSkip)
        val token = ++watchdogSeq
        playbackWatchdogJob?.cancel()
        playbackWatchdogJob = scope.launch(Dispatchers.Main.immediate) {
            delay(PlaybackAutoSkipTracker.PLAYBACK_STALL_TIMEOUT_MS)
            if (token != watchdogSeq) return@launch
            if (!autoSkipTracker.shouldRunStallWatchdog()) return@launch
            val activeTrack = _playback.value.currentTrack
            if (activeTrack?.id != track.id) return@launch

            val ctrl = mediaController
            if (ctrl != null && !ctrl.playWhenReady && ctrl.playbackState != Player.STATE_IDLE && ctrl.playerError == null) {
                autoSkipTracker.onUserPaused()
                return@launch
            }
            if (ctrl != null && ctrl.isPlaying && ctrl.currentMediaItem?.mediaId == track.id) {
                onAudioPlaybackStartedForTrack(track.id)
                return@launch
            }

            // Still unable to produce audio after 5 seconds -> cancel stuck attempt & auto-skip safely
            playJob?.cancel()
            retryJob?.cancel()
            track.youtubeVideoId?.let { ytClient.invalidateStreamCache(it) }
            resolvedStreamsByTrackId.remove(track.id)
            handleTrackFailureAndMaybeSkip(
                track = track,
                reason = "TIMEOUT_5S: Quá 5 giây chưa phát được tiếng (kẹt tải đệm/chuẩn bị)",
                isPermanent = false
            )
        }
    }

    private fun onAudioPlaybackStartedForTrack(mediaId: String?) {
        if (mediaId == null || _playback.value.currentTrack?.id != mediaId) return
        cancelPlaybackWatchdog()
        autoSkipTracker.onAudioPlaybackStarted()
        currentTrackRetryCount = 0
        pendingAutoResumeTrackId = null
    }

    private fun handleTrackFailureAndMaybeSkip(
        track: Track,
        reason: String,
        isPermanent: Boolean
    ) {
        val now = System.currentTimeMillis()
        val curQueueId = _queue.value.firstOrNull { it.isCurrent }?.queueId ?: -1L
        val dedupeKey = "${track.id}::$curQueueId"
        if (dedupeKey == lastAutoSkipKey && (now - lastAutoSkipAtMs) < 800L) {
            return
        }
        lastAutoSkipKey = dedupeKey
        lastAutoSkipAtMs = now

        cancelPlaybackWatchdog()
        retryJob?.cancel()
        playJob?.cancel()

        val videoId = track.youtubeVideoId ?: track.sourceId
        val decision = autoSkipTracker.evaluateFailure(
            trackId = track.id,
            videoId = videoId,
            trackTitle = track.title,
            reason = reason,
            clientUsed = lastResolvedClient,
            isPermanent = isPermanent,
            hasDistinctNextTrack = hasDistinctNextTrackInQueue(track.id),
            isNetworkAvailable = isNetworkConnected(),
            nowMs = now
        )
        _playbackErrorLogs.value = autoSkipTracker.getRecentLogs()

        Log.w(
            TAG_PLAYBACK,
            "Playback failure videoId=$videoId trackId=${track.id} title=\"${track.title}\" " +
                "client=${lastResolvedClient ?: "none"} permanent=$isPermanent reason=$reason decision=$decision"
        )

        when (decision) {
            is AutoSkipDecision.Ignore -> {
                MuseekPlaybackService.instance?.releasePlaybackLocks()
            }
            is AutoSkipDecision.SkipToNext -> {
                MuseekPlaybackService.instance?.acquirePlaybackLocks(60_000L)
                _playback.value = _playback.value.copy(
                    isPlaying = false,
                    isBuffering = true,
                    statusMessage = "Đang chuyển bài do lỗi (${decision.consecutiveCount}/${decision.maxAllowed})..."
                )
                notifyUser("Bỏ qua bài lỗi: ${track.title}")
                nextTrackInternal(wrap = true, isAutoSkip = true)
            }
            is AutoSkipDecision.StopPlayback -> {
                pendingAutoResumeTrackId = null
                mediaController?.pause()
                MuseekPlaybackService.instance?.releasePlaybackLocks()
                _playback.value = _playback.value.copy(
                    isPlaying = false,
                    isBuffering = false,
                    statusMessage = decision.userMessage
                )
                notifyUser(decision.userMessage)
            }
        }
    }

    fun onServiceIsPlayingChanged(
        isPlaying: Boolean,
        playWhenReady: Boolean,
        playbackState: Int,
        activeMediaId: String?
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            if (isPlaying && playbackState == Player.STATE_READY && activeMediaId != null &&
                _playback.value.currentTrack?.id == activeMediaId
            ) {
                onAudioPlaybackStartedForTrack(activeMediaId)
                _playback.value = _playback.value.copy(
                    isPlaying = true,
                    isBuffering = false,
                    statusMessage = null
                )
            }
        }
    }

    fun onServicePlayWhenReadyChanged(
        playWhenReady: Boolean,
        reason: Int,
        playbackState: Int,
        activeMediaId: String?
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            if (!playWhenReady) {
                autoSkipTracker.onUserPaused()
                cancelPlaybackWatchdog()
                retryJob?.cancel()
                pendingAutoResumeTrackId = null
            } else if (playbackState != Player.STATE_READY) {
                val cur = _playback.value.currentTrack
                if (cur != null && (activeMediaId == null || activeMediaId == cur.id) &&
                    !autoSkipTracker.hasStartedAudioForCurrentTrack && playbackWatchdogJob?.isActive != true
                ) {
                    armPlaybackWatchdog(cur, isAutoSkip = false)
                }
            }
        }
    }

    fun onServicePlaybackStateChanged(
        playbackState: Int,
        playWhenReady: Boolean,
        isPlaying: Boolean,
        activeMediaId: String?
    ) {
        scope.launch(Dispatchers.Main.immediate) {
            if (playbackState == Player.STATE_READY && isPlaying && activeMediaId != null &&
                _playback.value.currentTrack?.id == activeMediaId
            ) {
                onAudioPlaybackStartedForTrack(activeMediaId)
            }
        }
    }

    private fun applyTransitionPlaybackUi(targetTrack: Track): Boolean {
        val cachedStreams = resolvedStreamsByTrackId[targetTrack.id]
        activeResolvedStreams = cachedStreams
        if (cachedStreams != null) {
            lastResolvedClient = cachedStreams.audio.clientUsed
        }
        val screenInteractive = MuseekPlaybackService.instance?.isScreenInteractive() != false
        val keepMvMode = _playback.value.isVideoMode && screenInteractive && cachedStreams?.videoFormats?.isNotEmpty() == true
        val chosenLabel = cachedStreams?.let {
            YouTubeInnerTubeClient.chooseVideoFormat(it.videoFormats, _mvQualityPref.value)?.qualityLabel
        }
        val ctrl = mediaController
        val alreadyFlowing = ctrl != null && ctrl.isPlaying && ctrl.playbackState == Player.STATE_READY &&
            ctrl.currentMediaItem?.mediaId == targetTrack.id
        _playback.value = _playback.value.copy(
            currentTrack = targetTrack,
            isPlaying = alreadyFlowing || (ctrl?.playWhenReady != false),
            isBuffering = !alreadyFlowing,
            positionMs = 0L,
            durationMs = (cachedStreams?.durationSec ?: targetTrack.durationSec) * 1000L,
            ytSynced = false,
            completedFullBar = false,
            isVideoMode = keepMvMode,
            hasVideoStream = cachedStreams?.videoFormats?.isNotEmpty() == true,
            videoQualityLabel = chosenLabel,
            availableVideoQualities = cachedStreams?.let { toQualityOptions(it) } ?: emptyList(),
            statusMessage = null
        )
        if (alreadyFlowing) {
            onAudioPlaybackStartedForTrack(targetTrack.id)
        } else if (ctrl == null || ctrl.playWhenReady) {
            armPlaybackWatchdog(targetTrack, isAutoSkip = false)
        }
        return keepMvMode
    }

    /**
     * Fired when ExoPlayer's native pauseAtEndOfMediaItems triggers for "Hết bài hiện tại" Sleep Timer.
     */
    fun onServicePausedAtEndOfTrack() {
        scope.launch(Dispatchers.Main.immediate) {
            if (_sleepTimer.value.active && _sleepTimer.value.endOfTrack) {
                autoSkipTracker.onUserPaused()
                cancelPlaybackWatchdog()
                finalizeCompletedTrack(_playback.value.currentTrack, _playback.value.durationMs)
                sleepTimerJob?.cancel()
                _sleepTimer.value = SleepTimerState()
                MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(false)
                _playback.value = _playback.value.copy(isPlaying = false)
                notifyUser("Đã dừng phát sau khi hết bài (Hẹn giờ tắt)")
            }
        }
    }

    /**
     * Fired only when the very last track in the entire queue finishes playing.
     */
    fun onServiceQueueEnded(endedMediaId: String?) {
        scope.launch(Dispatchers.Main.immediate) {
            val now = System.currentTimeMillis()
            val curId = endedMediaId ?: _playback.value.currentTrack?.id
            if (curId != null && curId == lastHandledEndedMediaId && (now - lastHandledEndedAtMs) < 2500L) {
                return@launch
            }
            lastHandledEndedMediaId = curId
            lastHandledEndedAtMs = now

            finalizeCompletedTrack(_playback.value.currentTrack, _playback.value.durationMs)

            if (_sleepTimer.value.active && _sleepTimer.value.endOfTrack) {
                autoSkipTracker.onUserPaused()
                cancelPlaybackWatchdog()
                sleepTimerJob?.cancel()
                _sleepTimer.value = SleepTimerState()
                MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(false)
                _playback.value = _playback.value.copy(isPlaying = false)
                notifyUser("Đã dừng phát sau khi hết bài (Hẹn giờ tắt)")
                return@launch
            }

            // Safety check for 2-tier queue completion when ExoPlayer reaches STATE_ENDED
            val userQ = _userQueue.value
            val sysQ = _systemQueue.value
            val curUserIdx = userQ.indexOfFirst { it.isCurrent }
            if (curUserIdx >= 0) {
                if (curUserIdx < userQ.lastIndex) {
                    selectQueueItem(userQ[curUserIdx + 1])
                } else if (_userQueueRepeat.value) {
                    selectQueueItem(userQ.first())
                } else if (sysQ.isNotEmpty()) {
                    commitUserQueueFinishedToSystem(
                        stagedTracks = pendingPreShuffledSystem,
                        activeTrack = null,
                        alreadyPlayingInExo = false
                    )
                } else {
                    // User Queue finished with no System Queue behind it -> auto-clear User Queue cleanly
                    invalidatePreShuffle()
                    _userQueueRepeat.value = false
                    autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                    cancelPlaybackWatchdog()
                    scope.launch(Dispatchers.IO) {
                        db.clearUserQueue()
                        val freshQ = db.getQueue()
                        withContext(Dispatchers.Main) {
                            applyQueueLists(freshQ)
                            _playback.value = _playback.value.copy(isPlaying = false)
                        }
                    }
                }
                return@launch
            }

            if (userQ.isNotEmpty()) {
                selectQueueItem(userQ.first())
                return@launch
            }

            val curSysIdx = sysQ.indexOfFirst { it.isCurrent }
            if (curSysIdx in 0 until sysQ.lastIndex) {
                selectQueueItem(sysQ[curSysIdx + 1])
            } else {
                autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                cancelPlaybackWatchdog()
                _playback.value = _playback.value.copy(isPlaying = false)
            }
        }
    }

    /**
     * Authoritative service-level error recovery:
     * - Permanent video errors (private/deleted/unavailable/blocked): log & auto-skip immediately.
     * - Startup transient errors (before audio starts): 1 fast alternate-client retry within the 5s watchdog,
     *   then auto-skip cleanly (respecting pause & consecutive skip safety cap).
     * - Mid-song transient errors (after audio was already playing): refresh URL & resume in-place.
     */
    fun onServicePlayerError(error: PlaybackException, failedMediaId: String?, resumePositionMs: Long) {
        scope.launch(Dispatchers.Main.immediate) {
            val trackId = failedMediaId ?: _playback.value.currentTrack?.id
            val failedTrack = _queue.value.firstOrNull { it.track.id == trackId }?.track ?: _playback.value.currentTrack
            if (trackId == null || failedTrack == null) {
                MuseekPlaybackService.instance?.releasePlaybackLocks()
                return@launch
            }

            val (isPermanent, _, errDetail) = extractErrorDetails(error)
            val now = System.currentTimeMillis()
            if (trackId == _playback.value.currentTrack?.id && !isPermanent && (now - lastHandledErrorAtMs) < 900L) {
                return@launch
            }
            lastHandledErrorAtMs = now

            // Invalidate cached URL so next resolve fetches a fresh URL bound to current network/IP
            failedTrack.youtubeVideoId?.let { ytClient.invalidateStreamCache(it) }
            resolvedStreamsByTrackId.remove(trackId)
            forceRefreshOnceTrackIds.add(trackId)
            lastResolvedClient?.let { skipClientByTrackId[trackId] = it }

            Log.w(
                TAG_PLAYBACK,
                "PlayerError videoId=${failedTrack.youtubeVideoId ?: failedTrack.sourceId} " +
                    "trackId=$trackId started=${autoSkipTracker.hasStartedAudioForCurrentTrack} " +
                    "permanent=$isPermanent retry=$currentTrackRetryCount detail=$errDetail"
            )

            if (!autoSkipTracker.desiredPlaying) {
                cancelPlaybackWatchdog()
                retryJob?.cancel()
                MuseekPlaybackService.instance?.releasePlaybackLocks()
                return@launch
            }

            // 1. Permanently unplayable video -> skip immediately without wasting retry loops
            if (isPermanent) {
                handleTrackFailureAndMaybeSkip(
                    track = failedTrack,
                    reason = errDetail,
                    isPermanent = true
                )
                return@launch
            }

            // 2. Startup error before audio ever played -> 1 fast alternate-client retry inside the 5s budget, else skip!
            if (!autoSkipTracker.hasStartedAudioForCurrentTrack) {
                retryJob?.cancel()
                if (currentTrackRetryCount < 1 && isNetworkConnected()) {
                    currentTrackRetryCount += 1
                    _playback.value = _playback.value.copy(
                        isPlaying = false,
                        isBuffering = true,
                        statusMessage = "Đang thử nguồn phát dự phòng..."
                    )
                    MuseekPlaybackService.instance?.acquirePlaybackLocks(60_000L)
                    retryJob = scope.launch {
                        delay(400L)
                        if (!autoSkipTracker.desiredPlaying) return@launch
                        val ctrl = mediaController ?: awaitMediaController() ?: return@launch
                        val curIdx = ctrl.currentMediaItemIndex
                        if (curIdx in 0 until ctrl.mediaItemCount && ctrl.getMediaItemAt(curIdx).mediaId == trackId && !_playback.value.isVideoMode) {
                            ctrl.seekTo(curIdx, 0L)
                            ctrl.prepare()
                            ctrl.setPlaybackSpeed(_playbackSpeed.value)
                            ctrl.play()
                        } else {
                            playTrackInternal(
                                track = failedTrack,
                                forceRefresh = true,
                                skipClient = lastResolvedClient,
                                isRetry = true,
                                startPositionMs = 0L,
                                resetWatchdog = false
                            )
                        }
                    }
                } else {
                    handleTrackFailureAndMaybeSkip(
                        track = failedTrack,
                        reason = errDetail,
                        isPermanent = false
                    )
                }
                return@launch
            }

            // 3. Mid-song transient drop (audio was already playing) -> preserve in-place resume recovery
            retryJob?.cancel()
            if (currentTrackRetryCount < MAX_AUTO_RETRIES) {
                currentTrackRetryCount += 1
                val attempt = currentTrackRetryCount
                val backoffMs = when (attempt) {
                    1 -> 1200L
                    2 -> 2500L
                    else -> 5000L
                }
                _playback.value = _playback.value.copy(
                    isPlaying = false,
                    isBuffering = true,
                    statusMessage = "Đang kết nối lại luồng phát ($attempt/$MAX_AUTO_RETRIES)..."
                )
                MuseekPlaybackService.instance?.acquirePlaybackLocks(60_000L)
                retryJob = scope.launch {
                    delay(backoffMs)
                    if (!autoSkipTracker.desiredPlaying) return@launch
                    val ctrl = mediaController ?: awaitMediaController() ?: return@launch
                    val curIdx = ctrl.currentMediaItemIndex
                    if (curIdx in 0 until ctrl.mediaItemCount && ctrl.getMediaItemAt(curIdx).mediaId == trackId && !_playback.value.isVideoMode) {
                        ctrl.seekTo(curIdx, resumePositionMs.coerceAtLeast(0L))
                        ctrl.prepare()
                        ctrl.setPlaybackSpeed(_playbackSpeed.value)
                        ctrl.play()
                    } else {
                        playTrackInternal(
                            track = failedTrack,
                            forceRefresh = true,
                            skipClient = lastResolvedClient,
                            isRetry = true,
                            startPositionMs = resumePositionMs.coerceAtLeast(0L),
                            resetWatchdog = false
                        )
                    }
                }
            } else {
                pendingAutoResumeTrackId = trackId
                pendingAutoResumePositionMs = resumePositionMs.coerceAtLeast(0L)
                _playback.value = _playback.value.copy(
                    isPlaying = false,
                    isBuffering = false,
                    statusMessage = "Tạm gián đoạn mạng ($errDetail) — sẽ tự phát lại khi có mạng"
                )
                MuseekPlaybackService.instance?.releasePlaybackLocks()
            }
        }
    }

    /**
     * Triggered by MuseekPlaybackService when ConnectivityManager reports internet restored
     * or when screen turns on after an OEM background network suspension.
     */
    fun onNetworkOrScreenRestored() {
        scope.launch(Dispatchers.Main.immediate) {
            val pendingId = pendingAutoResumeTrackId ?: return@launch
            val resumePos = pendingAutoResumePositionMs
            pendingAutoResumeTrackId = null
            currentTrackRetryCount = 0

            val track = _queue.value.firstOrNull { it.track.id == pendingId }?.track
                ?: _playback.value.currentTrack
                ?: return@launch

            track.youtubeVideoId?.let { ytClient.invalidateStreamCache(it) }
            resolvedStreamsByTrackId.remove(pendingId)
            forceRefreshOnceTrackIds.add(pendingId)
            MuseekPlaybackService.instance?.acquirePlaybackLocks()

            val ctrl = mediaController ?: awaitMediaController() ?: return@launch
            val curIdx = ctrl.currentMediaItemIndex
            if (curIdx in 0 until ctrl.mediaItemCount && ctrl.getMediaItemAt(curIdx).mediaId == pendingId && !_playback.value.isVideoMode) {
                _playback.value = _playback.value.copy(isBuffering = true, statusMessage = "Đang khôi phục phát nhạc...")
                armPlaybackWatchdog(track, isAutoSkip = false)
                ctrl.seekTo(curIdx, resumePos)
                ctrl.prepare()
                ctrl.setPlaybackSpeed(_playbackSpeed.value)
                ctrl.play()
            } else {
                playTrackInternal(
                    track = track,
                    forceRefresh = true,
                    isRetry = true,
                    startPositionMs = resumePos
                )
            }
        }
    }

    private fun upgradeActiveTrackToMv(track: Track, streams: ResolvedMediaStreams) {
        val ctrl = mediaController ?: return
        val chosen = YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, _mvQualityPref.value) ?: return
        val savedPos = ctrl.currentPosition.coerceAtLeast(0L)
        val wasPlaying = ctrl.isPlaying || ctrl.playWhenReady
        val (mvItem, _) = buildMediaItem(track, streams, true, _mvQualityPref.value)
        setExoPlayerWindowForCurrentTrack(ctrl, track, mvItem, savedPos, wasPlaying)
        attachedTextureView?.let { ctrl.setVideoTextureView(it) }
        _playback.value = _playback.value.copy(videoQualityLabel = chosen.qualityLabel)
        if (!streams.hasUltraHdFetched) {
            track.youtubeVideoId?.let { enrichActiveMvResolutions(it, track.id, streams) }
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

    // --- Sleep Timer ---

    fun setSleepTimerMinutes(minutes: Int) {
        val safeMin = minutes.coerceIn(1, 720)
        sleepTimerJob?.cancel()
        MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(false)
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
                autoSkipTracker.onUserPaused()
                cancelPlaybackWatchdog()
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
        MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(true)
        notifyUser("Sẽ tự động tắt nhạc sau khi hết bài hiện tại")
    }

    fun cancelSleepTimer() {
        sleepTimerJob?.cancel()
        _sleepTimer.value = SleepTimerState()
        MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(false)
        notifyUser("Đã hủy hẹn giờ tắt")
    }

    fun clearToast(expected: String? = null) {
        if (expected == null || _toastMessage.value == expected) {
            _toastMessage.value = null
        }
    }

    private fun notifyUser(msg: String) {
        _toastMessage.value = msg
    }

    private fun applyQueueLists(
        allItems: List<QueueItem>,
        playlistsSnapshot: List<Playlist>? = null,
        linkedPlaylistId: String? = null
    ) {
        val userList = ArrayList<QueueItem>()
        val sysList = ArrayList<QueueItem>()
        for (item in allItems) {
            if (item.tier == QueueTier.USER) userList.add(item) else sysList.add(item)
        }
        _userQueue.value = userList
        _systemQueue.value = sysList
        _queue.value = userList + sysList

        val pls = playlistsSnapshot ?: _playlists.value
        val pid = linkedPlaylistId ?: sysList.firstOrNull { !it.sourcePlaylistId.isNullOrBlank() }?.sourcePlaylistId
        _systemQueuePlaylistName.value = if (!pid.isNullOrBlank()) {
            pls.firstOrNull { it.id == pid }?.name
        } else null
    }

    private fun invalidatePreShuffle() {
        preShuffleJob?.cancel()
        preShuffleJob = null
        preShuffleGeneration++
        pendingPreShuffledSystem = null
        preShuffledForLastUserQueueId = null
    }

    /**
     * Triggers background pre-shuffle of System Queue using the exact existing ShuffleEngine
     * priority algorithm the instant playback enters the LAST track of User Queue.
     * If user adds more tracks to User Queue before finishing, invalidatePreShuffle() discards
     * the old result and waits until playback reaches the NEW last track of User Queue.
     */
    private fun maybeTriggerPreShuffleForCurrentUserTrack() {
        val lastUserItem = TwoTierQueuePlanner.shouldPreShuffleSystemQueue(
            userQueue = _userQueue.value,
            systemQueue = _systemQueue.value,
            userQueueRepeat = _userQueueRepeat.value
        )
        if (lastUserItem == null) {
            if (pendingPreShuffledSystem != null || preShuffleJob?.isActive == true) {
                invalidatePreShuffle()
            }
            return
        }
        if (preShuffledForLastUserQueueId == lastUserItem.queueId &&
            (pendingPreShuffledSystem != null || preShuffleJob?.isActive == true)
        ) {
            return
        }

        invalidatePreShuffle()
        val gen = preShuffleGeneration
        val targetLastQueueId = lastUserItem.queueId
        val activeLastTrackId = lastUserItem.track.id
        val mode = _shuffleMode.value
        preShuffledForLastUserQueueId = targetLastQueueId

        preShuffleJob = scope.launch(Dispatchers.IO) {
            try {
                // Keep System Queue synced with its linked playlist before pre-shuffling
                db.getSystemQueuePlaylistId()?.let { plId ->
                    db.reconcileSystemQueueWithSourcePlaylist(plId)
                }
                val sysItems = db.getQueueByTier(QueueTier.SYSTEM)
                if (sysItems.isEmpty()) return@launch
                val freshTracks = sysItems.map { db.getTrackById(it.track.id) ?: it.track }
                val shuffled = TwoTierQueuePlanner.computePreShuffledSystemTracks(
                    systemTracks = freshTracks,
                    activeLastUserTrackId = activeLastTrackId,
                    mode = mode,
                    random = kotlin.random.Random(System.nanoTime())
                )
                withContext(Dispatchers.Main) {
                    val stillValid = gen == preShuffleGeneration &&
                        !_userQueueRepeat.value &&
                        _userQueue.value.lastOrNull()?.queueId == targetLastQueueId &&
                        _userQueue.value.lastOrNull()?.isCurrent == true
                    if (stillValid) {
                        pendingPreShuffledSystem = shuffled
                        syncUpcomingExoPlayerQueue()
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException()
            } catch (_: Exception) {
                // Non-fatal; fallback shuffle will run synchronously on transition if needed
            }
        }
    }

    /**
     * Atomically clears the finished User Queue and commits the pre-shuffled System Queue.
     * When [alreadyPlayingInExo] is true, ExoPlayer has already seamlessly entered the pre-buffered
     * first track of the pre-shuffled System Queue (zero pause / zero reload, even screen-off!).
     */
    private fun commitUserQueueFinishedToSystem(
        stagedTracks: List<Track>?,
        activeTrack: Track?,
        alreadyPlayingInExo: Boolean,
        isAutoSkip: Boolean = false
    ) {
        val prevLastUserTrackId = _userQueue.value.lastOrNull()?.track?.id
        val mode = _shuffleMode.value
        invalidatePreShuffle()
        _userQueueRepeat.value = false

        scope.launch(Dispatchers.IO) {
            val linkedPlId = db.getSystemQueuePlaylistId()
            if (linkedPlId != null) {
                db.reconcileSystemQueueWithSourcePlaylist(linkedPlId)
            }
            val finalOrder: List<Track> = if (!stagedTracks.isNullOrEmpty()) {
                // If activeTrack wasn't index 0 (e.g. ExoPlayer jumped directly), rotate activeTrack to index 0
                if (activeTrack != null && stagedTracks.first().id != activeTrack.id) {
                    val idx = stagedTracks.indexOfFirst { it.id == activeTrack.id }
                    if (idx > 0) {
                        ArrayList<Track>(stagedTracks.size).apply {
                            add(stagedTracks[idx])
                            addAll(stagedTracks.subList(0, idx))
                            addAll(stagedTracks.subList(idx + 1, stagedTracks.size))
                        }
                    } else stagedTracks
                } else stagedTracks
            } else {
                val sysItems = db.getQueueByTier(QueueTier.SYSTEM)
                val freshTracks = sysItems.map { db.getTrackById(it.track.id) ?: it.track }
                TwoTierQueuePlanner.computePreShuffledSystemTracks(
                    systemTracks = freshTracks,
                    activeLastUserTrackId = prevLastUserTrackId,
                    mode = mode,
                    random = kotlin.random.Random(System.nanoTime())
                )
            }

            if (finalOrder.isEmpty()) {
                db.clearUserQueue()
                val freshQ = db.getQueue()
                withContext(Dispatchers.Main) {
                    applyQueueLists(freshQ, linkedPlaylistId = linkedPlId)
                    if (!alreadyPlayingInExo) {
                        autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                        cancelPlaybackWatchdog()
                        _playback.value = _playback.value.copy(isPlaying = false)
                    }
                }
                return@launch
            }

            db.commitPreShuffledSystemAndClearUser(finalOrder, linkedPlId)
            val freshQ = db.getQueue()
            val freshActive = db.getTrackById(finalOrder.first().id) ?: finalOrder.first()
            withContext(Dispatchers.Main) {
                applyQueueLists(freshQ, linkedPlaylistId = linkedPlId)
                _playback.value = _playback.value.copy(
                    smartShuffleEnabled = true,
                    shuffleGeneration = _playback.value.shuffleGeneration + 1
                )
                if (alreadyPlayingInExo) {
                    if (_playback.value.currentTrack?.id == freshActive.id) {
                        _playback.value = _playback.value.copy(currentTrack = freshActive)
                    }
                    syncUpcomingExoPlayerQueue()
                    val keepMvMode = _playback.value.isVideoMode && (MuseekPlaybackService.instance?.isScreenInteractive() != false)
                    val cachedStreams = resolvedStreamsByTrackId[freshActive.id]
                    if (keepMvMode && cachedStreams != null) {
                        upgradeActiveTrackToMv(freshActive, cachedStreams)
                    }
                } else {
                    playTrackInternal(freshActive, isAutoSkip = isAutoSkip)
                }
            }
        }
    }

    fun refreshAll() {
        scope.launch(Dispatchers.IO) {
            val linkedPlId = db.getSystemQueuePlaylistId()
            if (linkedPlId != null) {
                db.reconcileSystemQueueWithSourcePlaylist(linkedPlId)
            }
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
                applyQueueLists(q, playlistsSnapshot = pls, linkedPlaylistId = linkedPlId)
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
                syncUpcomingExoPlayerQueue()
            }
        }
    }

    private fun refreshPlaylistsAndDetail() {
        scope.launch(Dispatchers.IO) {
            val linkedPlId = db.getSystemQueuePlaylistId()
            if (linkedPlId != null) {
                db.reconcileSystemQueueWithSourcePlaylist(linkedPlId)
            }
            val pls = db.listPlaylists()
            val selId = _selectedPlaylist.value?.id
            val detail = selId?.let { db.getPlaylistTracks(it, _sortField.value, _sortDir.value, _playlistFilter.value) }
            val q = db.getQueue()
            val stats = db.getDatabaseStats()
            withContext(Dispatchers.Main) {
                _playlists.value = pls
                applyQueueLists(q, playlistsSnapshot = pls, linkedPlaylistId = linkedPlId)
                _dbStats.value = stats
                if (selId != null) {
                    _selectedPlaylist.value = pls.firstOrNull { it.id == selId }
                    if (detail != null) _playlistTracks.value = detail
                }
                syncUpcomingExoPlayerQueue()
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
                var recordedTargetSource = false
                val imported = ytClient.importFromUrl(url, spToken, ytCookie) { batch, title, cover ->
                    if (destPlaylist == null) {
                        destPlaylist = db.createPlaylist(
                            name = customName?.takeIf { it.isNotBlank() } ?: title,
                            coverUrl = cover,
                            sourceType = parsed?.platform ?: "youtube",
                            sourceUrl = url
                        )
                        recordedTargetSource = true
                    } else if (!recordedTargetSource && !targetPlaylistId.isNullOrBlank()) {
                        // Record the imported playlist URL as a merged sync source on the existing destination playlist!
                        db.recordMergedSources(
                            destPlaylist!!.id,
                            listOf(
                                MergedPlaylistSource(
                                    sourceUrl = url,
                                    sourceTitle = title,
                                    sourceType = parsed?.platform ?: "youtube"
                                )
                            )
                        )
                        recordedTargetSource = true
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
                    if (!recordedTargetSource && !targetPlaylistId.isNullOrBlank() && parsed?.kind == "playlist") {
                        db.recordMergedSources(
                            dest.id,
                            listOf(MergedPlaylistSource(imported.sourceUrl, imported.title, imported.sourceType))
                        )
                    }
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

    suspend fun getSyncSourcesForPlaylist(playlistId: String): List<MergedPlaylistSource> =
        withContext(Dispatchers.IO) { db.getAllSyncSources(playlistId) }

    fun addSyncSourceToPlaylist(playlistId: String, rawUrl: String, titleHint: String = "") {
        val cleanUrl = rawUrl.trim()
        if (cleanUrl.isBlank()) return
        val parsed = MultiPlatformUrlParser.parse(cleanUrl)
        if (parsed == null) {
            notifyUser("Link nguồn không hợp lệ. Hỗ trợ YouTube, YT Music, Spotify, Zing MP3, NCT.")
            return
        }
        scope.launch(Dispatchers.IO) {
            db.recordMergedSources(
                playlistId,
                listOf(
                    MergedPlaylistSource(
                        sourceUrl = cleanUrl,
                        sourceTitle = titleHint.ifBlank { parsed.id },
                        sourceType = parsed.platform
                    )
                )
            )
            refreshPlaylistsAndDetail()
            val updated = db.listPlaylists().firstOrNull { it.id == playlistId }
            withContext(Dispatchers.Main) {
                notifyUser("Đã gắn thêm nguồn đồng bộ vào playlist — đang quét bài mới...")
                if (updated != null) resyncPlaylist(updated)
            }
        }
    }

    fun removeSyncSourceFromPlaylist(playlistId: String, sourceUrl: String) {
        scope.launch(Dispatchers.IO) {
            db.removeSyncSource(playlistId, sourceUrl)
            refreshPlaylistsAndDetail()
            withContext(Dispatchers.Main) {
                notifyUser("Đã gỡ nguồn đồng bộ khỏi playlist")
            }
        }
    }

    /**
     * Non-blocking automatic background sync triggered once when opening the app.
     * Scans ALL playlists that have any linked source(s) (including merged sources A, B, C inside A)
     * without blocking UI interactions or setting isBusy.
     */
    fun startAutoSyncOnStartup(immediate: Boolean = false) {
        if (!autoSyncRunning.compareAndSet(false, true)) return
        autoSyncJob?.cancel()
        autoSyncJob = scope.launch(Dispatchers.IO) {
            try {
                // Brief startup delay so initial UI render & playback resume remain instant
                delay(if (immediate) 300L else 2500L)
                val targetPlaylists = db.listPlaylistsWithSourceUrl()
                if (targetPlaylists.isEmpty()) return@launch

                withContext(Dispatchers.Main) { _isAutoSyncing.value = true }
                val spToken = db.getAccount("spotify")?.accessToken
                val ytCookie = db.getAccount("youtube")?.cookie
                var grandTotalAdded = 0

                for (pl in targetPlaylists) {
                    if (!db.playlistExists(pl.id)) continue
                    val sources = db.getAllSyncSources(pl.id)
                    if (sources.isEmpty()) continue
                    var plAdded = 0
                    var lastIncrementalRefreshMs = 0L
                    for (src in sources) {
                        if (!db.playlistExists(pl.id)) break
                        try {
                            var sourceStreamed = false
                            val imported = ytClient.importFromUrl(src.sourceUrl, spToken, ytCookie) { batch, _, _ ->
                                sourceStreamed = true
                                if (!db.playlistExists(pl.id)) return@importFromUrl
                                val added = db.addTracksToPlaylist(pl.id, batch, respectExclusions = true)
                                if (added > 0) {
                                    plAdded += added
                                    grandTotalAdded += added
                                    val now = System.currentTimeMillis()
                                    if (lastIncrementalRefreshMs == 0L || (now - lastIncrementalRefreshMs) >= 2000L) {
                                        lastIncrementalRefreshMs = now
                                        refreshPlaylistsAndDetail()
                                    }
                                }
                            }
                            if (!sourceStreamed && imported.tracks.isNotEmpty() && db.playlistExists(pl.id)) {
                                val added = db.addTracksToPlaylist(pl.id, imported.tracks, respectExclusions = true)
                                if (added > 0) {
                                    plAdded += added
                                    grandTotalAdded += added
                                }
                            }
                        } catch (_: Exception) {
                            // Isolate failures per source so remaining sources still sync silently
                        }
                    }
                    if (plAdded > 0 && db.playlistExists(pl.id)) {
                        refreshPlaylistsAndDetail()
                    }
                }

                if (grandTotalAdded > 0) {
                    refreshAll()
                    withContext(Dispatchers.Main) {
                        notifyUser("Tự động đồng bộ: +$grandTotalAdded bài hát mới")
                    }
                }
            } catch (_: CancellationException) {
                throw CancellationException()
            } catch (_: Exception) {
                // Keep background auto-sync silent on offline startup
            } finally {
                autoSyncRunning.set(false)
                withContext(Dispatchers.Main) { _isAutoSyncing.value = false }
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
                val failedLabels = mutableListOf<String>()

                for (src in sources) {
                    try {
                        var sourceStreamed = false
                        var fetchedAny = false
                        val imported = ytClient.importFromUrl(src.sourceUrl, spToken, ytCookie) { batch, _, _ ->
                            sourceStreamed = true
                            if (batch.isNotEmpty()) fetchedAny = true
                            val added = db.addTracksToPlaylist(playlist.id, batch, respectExclusions = true)
                            totalAdded += added
                            if (added > 0) {
                                val updatedPl = db.listPlaylists().firstOrNull { it.id == playlist.id }
                                val refreshedTracks = db.getPlaylistTracks(playlist.id, _sortField.value, _sortDir.value, _playlistFilter.value)
                                scope.launch(Dispatchers.Main) {
                                    if (updatedPl != null && _selectedPlaylist.value?.id == playlist.id) {
                                        _selectedPlaylist.value = updatedPl
                                        _playlistTracks.value = refreshedTracks
                                    }
                                }
                            }
                        }
                        if (!sourceStreamed && imported.tracks.isNotEmpty()) {
                            fetchedAny = true
                            totalAdded += db.addTracksToPlaylist(playlist.id, imported.tracks, respectExclusions = true)
                        }
                        if (fetchedAny || imported.tracks.isNotEmpty()) {
                            syncedSources++
                        } else {
                            failedLabels.add(src.sourceTitle.ifBlank { src.sourceUrl.substringAfter("list=").take(14) })
                        }
                    } catch (_: Exception) {
                        failedLabels.add(src.sourceTitle.ifBlank { src.sourceUrl.substringAfter("list=").take(14) })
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
                    val failSuffix = if (failedLabels.isNotEmpty()) {
                        " • ${failedLabels.size} nguồn trống/lỗi (kiểm tra đăng nhập YT nếu riêng tư)"
                    } else ""
                    val msg = if (sources.size > 1) {
                        "Đã đồng bộ $syncedSources/${sources.size} nguồn vào \"${playlist.name}\" (+$totalAdded bài mới)$failSuffix"
                    } else {
                        "Đã đồng bộ \"${playlist.name}\" (+$totalAdded bài mới)$failSuffix"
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
            db.replaceSystemQueue(allTracks, 0, playlistId, makeCurrent = true, clearDismissed = true)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                invalidatePreShuffle()
                applyQueueLists(q, linkedPlaylistId = playlistId)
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
            db.replaceSystemQueue(ordered, 0, null, makeCurrent = true, clearDismissed = true)
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                invalidatePreShuffle()
                applyQueueLists(q, linkedPlaylistId = null)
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
            val (_, tier) = db.playNowSmart(track, sourcePlaylistId)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                if (tier == QueueTier.USER) invalidatePreShuffle()
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
                playTrackInternal(track)
            }
        }
    }

    fun playNext(track: Track, sourcePlaylistId: String? = null) {
        invalidatePreShuffle()
        scope.launch(Dispatchers.IO) {
            db.enqueueUserPlayNext(track, sourcePlaylistId)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                // If user was on the last track of User Queue, adding a track after it invalidates pre-shuffle
                // and delays pre-shuffling until the NEW last track starts playing!
                maybeTriggerPreShuffleForCurrentUserTrack()
                syncUpcomingExoPlayerQueue()
                notifyUser("Thêm đầu hàng đợi: ${track.title}")
            }
        }
    }

    fun addToEnd(track: Track, sourcePlaylistId: String? = null) {
        invalidatePreShuffle()
        scope.launch(Dispatchers.IO) {
            db.enqueueUserAddToEnd(track, sourcePlaylistId)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                // Adding to end of User Queue ALWAYS creates a new last track -> never use stale pre-shuffle!
                maybeTriggerPreShuffleForCurrentUserTrack()
                syncUpcomingExoPlayerQueue()
                notifyUser("Thêm cuối hàng đợi: ${track.title}")
            }
        }
    }

    suspend fun getPlaylistIdsContainingTrack(trackId: String): Set<String> =
        withContext(Dispatchers.IO) { db.getPlaylistIdsContainingTrack(trackId) }

    fun addTrackToSavedPlaylist(playlistId: String, track: Track) {
        scope.launch(Dispatchers.IO) {
            val existingIds = db.getPlaylistIdsContainingTrack(track.id)
            if (existingIds.contains(playlistId)) {
                val plName = db.listPlaylists().firstOrNull { it.id == playlistId }?.name ?: "playlist"
                withContext(Dispatchers.Main) { notifyUser("Bài hát đã có sẵn trong \"$plName\"") }
                return@launch
            }
            val added = db.addTracksToPlaylist(playlistId, listOf(track))
            val plName = db.listPlaylists().firstOrNull { it.id == playlistId }?.name ?: "playlist"
            refreshAll()
            withContext(Dispatchers.Main) {
                if (added > 0) {
                    notifyUser("Đã lưu \"${track.title}\" vào \"$plName\"")
                } else {
                    notifyUser("Bài hát đã có sẵn trong \"$plName\"")
                }
            }
        }
    }

    fun removeTrackFromPlaylist(playlistId: String, trackId: String) {
        scope.launch(Dispatchers.IO) {
            db.removeTrackFromPlaylist(playlistId, trackId)
            refreshPlaylistsAndDetail()
        }
    }

    /**
     * Used when user directly taps a track inside QueueView: promotes the tapped track right BEFORE
     * the currently playing track (pushing current track A down to upcoming[0] and preserving relative order),
     * then starts playing immediately with updated ExoPlayer lookahead.
     */
    fun promoteAndPlayQueueItem(item: QueueItem) {
        if (item.isCurrent) {
            selectQueueItem(item)
            return
        }
        scope.launch(Dispatchers.IO) {
            val promoted = db.promoteExistingQueueItemToPlayNow(item.queueId) ?: item
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                if (promoted.tier == QueueTier.USER) invalidatePreShuffle()
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
                playTrackInternal(promoted.track)
            }
        }
    }

    fun selectQueueItem(item: QueueItem, isAutoSkip: Boolean = false) {
        scope.launch(Dispatchers.IO) {
            db.setCurrentQueueId(item.queueId)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
                val ctrl = mediaController
                val mvWanted = _playback.value.isVideoMode && (MuseekPlaybackService.instance?.isScreenInteractive() != false)
                if (ctrl != null && !mvWanted && ctrl.mediaItemCount > 0) {
                    // If ExoPlayer already has this exact queue item pre-buffered, seek directly!
                    var matchedExoIdx = -1
                    val curExo = ctrl.currentMediaItemIndex
                    fun matchesExoItem(idx: Int): Boolean {
                        if (idx !in 0 until ctrl.mediaItemCount) return false
                        val mi = ctrl.getMediaItemAt(idx)
                        if (mi.mediaId != item.track.id) return false
                        val exQid = mi.mediaMetadata.extras?.getLong(StreamHeaderRegistry.EXTRA_QUEUE_ID, -1L) ?: -1L
                        return exQid == item.queueId || exQid <= 0L
                    }
                    if (matchesExoItem(curExo + 1)) {
                        matchedExoIdx = curExo + 1
                    } else if (matchesExoItem(curExo - 1)) {
                        matchedExoIdx = curExo - 1
                    } else {
                        for (i in 0 until ctrl.mediaItemCount) {
                            if (matchesExoItem(i)) {
                                matchedExoIdx = i
                                break
                            }
                        }
                    }
                    if (matchedExoIdx >= 0 && matchedExoIdx != curExo) {
                        retryJob?.cancel()
                        pendingAutoResumeTrackId = null
                        currentTrackRetryCount = 0
                        MuseekPlaybackService.instance?.acquirePlaybackLocks()
                        _playback.value = _playback.value.copy(
                            currentTrack = item.track,
                            positionMs = 0L,
                            durationMs = item.track.durationSec * 1000L,
                            isBuffering = true,
                            statusMessage = null
                        )
                        armPlaybackWatchdog(item.track, isAutoSkip = isAutoSkip)
                        ctrl.seekToDefaultPosition(matchedExoIdx)
                        ctrl.prepare()
                        ctrl.setPlaybackSpeed(_playbackSpeed.value)
                        ctrl.play()
                        syncUpcomingExoPlayerQueue()
                        return@withContext
                    }
                }
                playTrackInternal(item.track, isAutoSkip = isAutoSkip)
            }
        }
    }

    fun removeQueueItem(queueId: Long) {
        scope.launch(Dispatchers.IO) {
            val prevUser = db.getQueueByTier(QueueTier.USER)
            val prevIdxInUser = prevUser.indexOfFirst { it.queueId == queueId }
            val removed = db.removeQueueItem(queueId)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val freshAll = db.getQueue()
            withContext(Dispatchers.Main) {
                if (removed?.tier == QueueTier.USER) {
                    invalidatePreShuffle()
                }
                applyQueueLists(freshAll, linkedPlaylistId = linkedPlId)

                if (removed?.isCurrent == true) {
                    val userQ = _userQueue.value
                    val sysQ = _systemQueue.value
                    if (removed.tier == QueueTier.USER) {
                        if (prevIdxInUser in userQ.indices) {
                            selectQueueItem(userQ[prevIdxInUser])
                        } else if (userQ.isNotEmpty() && _userQueueRepeat.value) {
                            selectQueueItem(userQ.first())
                        } else if (sysQ.isNotEmpty()) {
                            commitUserQueueFinishedToSystem(
                                stagedTracks = null,
                                activeTrack = null,
                                alreadyPlayingInExo = false
                            )
                        } else if (userQ.isNotEmpty()) {
                            selectQueueItem(userQ.last())
                        } else {
                            _userQueueRepeat.value = false
                            autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                            cancelPlaybackWatchdog()
                            mediaController?.pause()
                            _playback.value = _playback.value.copy(isPlaying = false)
                        }
                    } else if (sysQ.isNotEmpty()) {
                        selectQueueItem(sysQ.first())
                    } else if (userQ.isNotEmpty()) {
                        selectQueueItem(userQ.first())
                    } else {
                        autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                        cancelPlaybackWatchdog()
                        mediaController?.pause()
                        _playback.value = _playback.value.copy(isPlaying = false)
                    }
                } else {
                    if (_userQueue.value.isEmpty()) {
                        _userQueueRepeat.value = false
                    }
                    maybeTriggerPreShuffleForCurrentUserTrack()
                    syncUpcomingExoPlayerQueue()
                }
            }
        }
    }

    fun moveQueueItemInTier(tier: QueueTier, fromIdx: Int, toIdx: Int) {
        scope.launch(Dispatchers.IO) {
            db.moveQueueItemInTier(tier, fromIdx, toIdx)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                if (tier == QueueTier.USER) invalidatePreShuffle()
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
                syncUpcomingExoPlayerQueue()
            }
        }
    }

    fun moveQueueItemToTopInTier(tier: QueueTier, queueId: Long) {
        scope.launch(Dispatchers.IO) {
            val moved = db.moveQueueItemToTopInTier(tier, queueId) ?: return@launch
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                if (tier == QueueTier.USER) {
                    invalidatePreShuffle()
                } else if (pendingPreShuffledSystem != null) {
                    pendingPreShuffledSystem = TwoTierQueuePlanner.promoteTrackInPreShuffled(
                        pendingPreShuffledSystem,
                        moved.track.id
                    )
                }
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
                syncUpcomingExoPlayerQueue()
                val prefix = if (tier == QueueTier.USER) "Lên đầu hàng đợi" else "Lên đầu hàng đợi hệ thống"
                notifyUser("$prefix: ${moved.track.title}")
            }
        }
    }

    fun moveQueueItem(fromIdx: Int, toIdx: Int) {
        moveQueueItemInTier(QueueTier.SYSTEM, fromIdx, toIdx)
    }

    fun toggleUserQueueRepeat() {
        val next = !_userQueueRepeat.value
        _userQueueRepeat.value = next
        if (next) {
            invalidatePreShuffle()
        } else {
            maybeTriggerPreShuffleForCurrentUserTrack()
        }
        syncUpcomingExoPlayerQueue()
        notifyUser(if (next) "Đã bật lặp lại Hàng đợi người dùng" else "Đã tắt lặp lại Hàng đợi người dùng")
    }

    fun shuffleUserQueue() {
        val currentUserQ = _userQueue.value
        if (currentUserQ.size <= 1) {
            notifyUser("Hàng đợi người dùng cần ít nhất 2 bài để trộn.")
            return
        }
        val curUserItem = currentUserQ.firstOrNull { it.isCurrent }
        val prevOrderIds = currentUserQ.map { it.track.id }
        val mode = _shuffleMode.value
        invalidatePreShuffle()
        scope.launch(Dispatchers.IO) {
            val freshTracks = currentUserQ.map { db.getTrackById(it.track.id) ?: it.track }
            var shuffled = ShuffleEngine.shuffleTracks(
                tracks = freshTracks,
                mode = mode,
                excludeTrackId = curUserItem?.track?.id,
                random = kotlin.random.Random(System.nanoTime())
            )
            if (freshTracks.size >= 3) {
                var attempts = 0
                while (shuffled.map { it.id } == prevOrderIds && attempts < 5) {
                    attempts++
                    shuffled = ShuffleEngine.shuffleTracks(
                        tracks = freshTracks,
                        mode = mode,
                        excludeTrackId = curUserItem?.track?.id,
                        random = kotlin.random.Random(System.nanoTime() + attempts * 9973L)
                    )
                }
            }
            db.replaceUserQueue(shuffled, currentIndex = if (curUserItem != null) 0 else -1)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
                syncUpcomingExoPlayerQueue()
                notifyUser("Đã trộn Hàng đợi người dùng (${mode.labelVi})")
            }
        }
    }

    fun saveUserQueueAsPlaylist(name: String) {
        val items = _userQueue.value
        if (items.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val pl = db.createPlaylist(name.ifBlank { "Hàng đợi ưu tiên đã lưu" })
            db.addTracksToPlaylist(pl.id, items.map { it.track })
            refreshAll()
            withContext(Dispatchers.Main) {
                notifyUser("Đã lưu ${items.size} bài từ Hàng đợi người dùng thành \"${pl.name}\"")
            }
        }
    }

    fun clearUserQueue() {
        val wasPlayingUser = _userQueue.value.any { it.isCurrent }
        invalidatePreShuffle()
        _userQueueRepeat.value = false
        scope.launch(Dispatchers.IO) {
            db.clearUserQueue()
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                if (wasPlayingUser) {
                    val sysQ = _systemQueue.value
                    if (sysQ.isNotEmpty()) {
                        selectQueueItem(sysQ.first())
                    } else {
                        autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                        cancelPlaybackWatchdog()
                        mediaController?.stop()
                        mediaController?.clearMediaItems()
                        MuseekPlaybackService.instance?.releasePlaybackLocks()
                        _playback.value = PlaybackUiState(
                            playbackSpeed = _playbackSpeed.value,
                            selectedVideoQualityPref = _mvQualityPref.value
                        )
                    }
                } else {
                    syncUpcomingExoPlayerQueue()
                }
                notifyUser("Đã xóa Hàng đợi người dùng")
            }
        }
    }

    fun shuffleSystemQueue() {
        val mode = _shuffleMode.value
        scope.launch(Dispatchers.IO) {
            // Reconcile any newly synced tracks from linked playlist before shuffling!
            val linkedPlId = db.getSystemQueuePlaylistId()
            if (linkedPlId != null) {
                db.reconcileSystemQueueWithSourcePlaylist(linkedPlId)
            }
            val currentSysQ = db.getQueueByTier(QueueTier.SYSTEM)
            if (currentSysQ.size <= 1) {
                withContext(Dispatchers.Main) {
                    notifyUser("Hàng đợi hệ thống cần ít nhất 2 bài để xáo trộn.")
                }
                return@launch
            }
            val curSysItem = currentSysQ.firstOrNull { it.isCurrent }
            val prevOrderIds = currentSysQ.map { it.track.id }
            val freshTracks = currentSysQ.map { db.getTrackById(it.track.id) ?: it.track }
            var shuffled = ShuffleEngine.shuffleTracks(
                tracks = freshTracks,
                mode = mode,
                excludeTrackId = curSysItem?.track?.id,
                random = kotlin.random.Random(System.nanoTime())
            )
            if (freshTracks.size >= 3) {
                var attempts = 0
                while (shuffled.map { it.id } == prevOrderIds && attempts < 5) {
                    attempts++
                    shuffled = ShuffleEngine.shuffleTracks(
                        tracks = freshTracks,
                        mode = mode,
                        excludeTrackId = curSysItem?.track?.id,
                        random = kotlin.random.Random(System.nanoTime() + attempts * 9973L)
                    )
                }
            }
            db.replaceSystemQueue(
                tracks = shuffled,
                startIndex = 0,
                sourcePlaylistId = linkedPlId,
                makeCurrent = curSysItem != null,
                clearDismissed = false
            )
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                syncUpcomingExoPlayerQueue()
                _playback.value = _playback.value.copy(
                    smartShuffleEnabled = true,
                    shuffleGeneration = _playback.value.shuffleGeneration + 1
                )
                notifyUser("Đã tạo bản xáo trộn mới (${shuffled.size} bài • ${mode.labelVi})")
            }
        }
    }

    fun shuffleQueue() {
        if (_userQueue.value.any { it.isCurrent }) {
            shuffleUserQueue()
        } else {
            shuffleSystemQueue()
        }
    }

    fun clearSystemQueue() {
        val wasPlayingSystem = _systemQueue.value.any { it.isCurrent }
        invalidatePreShuffle()
        scope.launch(Dispatchers.IO) {
            db.clearSystemQueue()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(q, linkedPlaylistId = null)
                if (wasPlayingSystem) {
                    val userQ = _userQueue.value
                    if (userQ.isNotEmpty()) {
                        selectQueueItem(userQ.first())
                    } else {
                        autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
                        cancelPlaybackWatchdog()
                        retryJob?.cancel()
                        playJob?.cancel()
                        pendingAutoResumeTrackId = null
                        mediaController?.stop()
                        mediaController?.clearMediaItems()
                        MuseekPlaybackService.instance?.releasePlaybackLocks()
                        _playback.value = PlaybackUiState(
                            playbackSpeed = _playbackSpeed.value,
                            selectedVideoQualityPref = _mvQualityPref.value
                        )
                    }
                } else {
                    syncUpcomingExoPlayerQueue()
                }
            }
        }
    }

    fun clearQueue() {
        autoSkipTracker.onUserManualReset(keepDesiredPlaying = false)
        cancelPlaybackWatchdog()
        retryJob?.cancel()
        playJob?.cancel()
        invalidatePreShuffle()
        _userQueueRepeat.value = false
        pendingAutoResumeTrackId = null
        mediaController?.stop()
        mediaController?.clearMediaItems()
        MuseekPlaybackService.instance?.releasePlaybackLocks()
        scope.launch(Dispatchers.IO) {
            db.clearQueue()
            withContext(Dispatchers.Main) {
                applyQueueLists(emptyList(), linkedPlaylistId = null)
                _playback.value = PlaybackUiState(
                    playbackSpeed = _playbackSpeed.value,
                    selectedVideoQualityPref = _mvQualityPref.value
                )
            }
        }
    }

    fun saveSystemQueueAsPlaylist(name: String) {
        val items = _systemQueue.value
        if (items.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val pl = db.createPlaylist(name.ifBlank { "Hàng đợi hệ thống đã lưu" })
            db.addTracksToPlaylist(pl.id, items.map { it.track })
            refreshAll()
            withContext(Dispatchers.Main) { notifyUser("Đã lưu hàng đợi thành playlist \"${pl.name}\"") }
        }
    }

    fun saveQueueAsPlaylist(name: String) {
        saveSystemQueueAsPlaylist(name)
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
            val (_, tier) = db.playNowSmart(track)
            val linkedPlId = db.getSystemQueuePlaylistId()
            val q = db.getQueue()
            withContext(Dispatchers.Main) {
                if (tier == QueueTier.USER) invalidatePreShuffle()
                applyQueueLists(q, linkedPlaylistId = linkedPlId)
                maybeTriggerPreShuffleForCurrentUserTrack()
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

    private fun buildDeferredAudioMediaItem(
        track: Track,
        queueId: Long = -1L,
        mediaTier: Int = StreamHeaderRegistry.MEDIA_TIER_SYSTEM
    ): MediaItem {
        val extras = Bundle().apply {
            putBoolean(StreamHeaderRegistry.EXTRA_MV_MODE, false)
            putLong(StreamHeaderRegistry.EXTRA_QUEUE_ID, queueId)
            putInt(StreamHeaderRegistry.EXTRA_QUEUE_TIER, mediaTier)
        }
        return MediaItem.Builder()
            .setMediaId(track.id)
            .setUri(StreamHeaderRegistry.buildDeferredAudioUriString(track.id))
            .setMediaMetadata(
                MediaMetadata.Builder()
                    .setTitle(track.title)
                    .setArtist(track.artist)
                    .setArtworkUri(track.thumbnailUrl?.let { Uri.parse(it) })
                    .setExtras(extras)
                    .build()
            )
            .build()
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

        val activeItem = _queue.value.firstOrNull { it.isCurrent && it.track.id == track.id }
        val extras = Bundle().apply {
            putBoolean(StreamHeaderRegistry.EXTRA_MV_MODE, useMv)
            putLong(StreamHeaderRegistry.EXTRA_QUEUE_ID, activeItem?.queueId ?: -1L)
            putInt(StreamHeaderRegistry.EXTRA_QUEUE_TIER, activeItem?.tier?.dbValue ?: StreamHeaderRegistry.MEDIA_TIER_SYSTEM)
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

    /**
     * Atomically replaces ExoPlayer's native playlist with [currentMediaItem] followed by up to
     * 30 upcoming tracks computed by TwoTierQueuePlanner (USER tier prioritized ahead of SYSTEM tier,
     * with pre-shuffled System Queue injected seamlessly after the last User Queue track).
     */
    private fun setExoPlayerWindowForCurrentTrack(
        ctrl: MediaController,
        currentTrack: Track,
        currentMediaItem: MediaItem,
        startPositionMs: Long,
        autoPlay: Boolean
    ) {
        val planned = TwoTierQueuePlanner.buildExoLookaheadEntries(
            userQueue = _userQueue.value,
            systemQueue = _systemQueue.value,
            userQueueRepeat = _userQueueRepeat.value,
            preShuffledSystem = pendingPreShuffledSystem,
            limit = EXO_LOOKAHEAD_COUNT
        )
        val upcoming = planned.map { buildDeferredAudioMediaItem(it.track, it.queueId, it.mediaTier) }
        val windowItems = ArrayList<MediaItem>(1 + upcoming.size).apply {
            add(currentMediaItem)
            addAll(upcoming)
        }
        ctrl.setMediaItems(windowItems, 0, startPositionMs.coerceAtLeast(0L))
        ctrl.prepare()
        ctrl.setPlaybackSpeed(_playbackSpeed.value)
        MuseekPlaybackService.instance?.setRepeatOne(_playback.value.repeatMode == RepeatMode.ONE)
        MuseekPlaybackService.instance?.setPauseAtEndOfMediaItems(_sleepTimer.value.active && _sleepTimer.value.endOfTrack)
        if (autoPlay) ctrl.play()
        maybeTriggerPreShuffleForCurrentUserTrack()
    }

    /**
     * Keeps ExoPlayer's upcoming native playlist in sync with the 2-tier DB queue (after playNext,
     * addToEnd, shuffleUserQueue, shuffleSystemQueue, toggleUserQueueRepeat, pre-shuffle ready,
     * removeQueueItem, moveQueueItemInTier, or auto-transition) WITHOUT interrupting the active track!
     */
    private fun syncUpcomingExoPlayerQueue() {
        val ctrl = mediaController ?: return
        val q = _queue.value
        if (q.isEmpty() || ctrl.mediaItemCount == 0) return
        val curItem = q.firstOrNull { it.isCurrent } ?: return
        val curExoIdx = ctrl.currentMediaItemIndex
        if (curExoIdx !in 0 until ctrl.mediaItemCount) return
        if (ctrl.getMediaItemAt(curExoIdx).mediaId != curItem.track.id) return

        val planned = TwoTierQueuePlanner.buildExoLookaheadEntries(
            userQueue = _userQueue.value,
            systemQueue = _systemQueue.value,
            userQueueRepeat = _userQueueRepeat.value,
            preShuffledSystem = pendingPreShuffledSystem,
            limit = EXO_LOOKAHEAD_COUNT
        )
        val existingSignatures = (curExoIdx + 1 until ctrl.mediaItemCount).map { idx ->
            val mi = ctrl.getMediaItemAt(idx)
            val ex = mi.mediaMetadata.extras
            Triple(
                mi.mediaId,
                ex?.getLong(StreamHeaderRegistry.EXTRA_QUEUE_ID, -1L) ?: -1L,
                ex?.getInt(StreamHeaderRegistry.EXTRA_QUEUE_TIER, -1) ?: -1
            )
        }
        val desiredSignatures = planned.map { Triple(it.track.id, it.queueId, it.mediaTier) }

        if (existingSignatures != desiredSignatures) {
            if (ctrl.mediaItemCount > curExoIdx + 1) {
                ctrl.removeMediaItems(curExoIdx + 1, ctrl.mediaItemCount)
            }
            if (planned.isNotEmpty()) {
                ctrl.addMediaItems(planned.map { buildDeferredAudioMediaItem(it.track, it.queueId, it.mediaTier) })
            }
        }

        // Trim far-behind played items so ExoPlayer timeline stays compact across 10,000+ track playlists
        if (curExoIdx > 5) {
            ctrl.removeMediaItems(0, curExoIdx - 5)
        }
    }

    private fun enrichActiveMvResolutions(videoId: String, trackId: String, currentStreams: ResolvedMediaStreams) {
        if (currentStreams.hasUltraHdFetched) return
        highResEnrichJob?.cancel()
        highResEnrichJob = scope.launch(Dispatchers.IO) {
            val enriched = ytClient.enrichStreamsWithMaxVideoResolutions(videoId, currentStreams)
            resolvedStreamsByTrackId[trackId] = enriched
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
                    val curTrack = _playback.value.currentTrack!!
                    val (mediaItem, _) = buildMediaItem(curTrack, enriched, true, _mvQualityPref.value)
                    setExoPlayerWindowForCurrentTrack(ctrl, curTrack, mediaItem, savedPos, wasPlaying)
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
        val streams = activeResolvedStreams ?: curTrack?.id?.let { resolvedStreamsByTrackId[it] }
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
            setExoPlayerWindowForCurrentTrack(ctrl, curTrack, mediaItem, savedPos, wasPlaying)
            attachedTextureView?.let { ctrl.setVideoTextureView(it) }
            val label = if (cleanPref == "max") "Tối đa (${chosen.qualityLabel})" else (chosen.qualityLabel ?: cleanPref)
            notifyUser("Đã chuyển chất lượng MV sang $label")
        } else {
            notifyUser(if (cleanPref == "max") "Đã đặt chất lượng MV: Tối đa" else "Đã đặt chất lượng MV: $cleanPref")
        }
    }

    fun setVideoMode(enabled: Boolean) {
        val curTrack = _playback.value.currentTrack ?: return
        val streams = activeResolvedStreams ?: resolvedStreamsByTrackId[curTrack.id]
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
        val mediaItem = if (enabled) {
            buildMediaItem(curTrack, streams, true, _mvQualityPref.value).first
        } else {
            val activeItem = _queue.value.firstOrNull { it.isCurrent && it.track.id == curTrack.id }
            buildDeferredAudioMediaItem(
                track = curTrack,
                queueId = activeItem?.queueId ?: -1L,
                mediaTier = activeItem?.tier?.dbValue ?: StreamHeaderRegistry.MEDIA_TIER_SYSTEM
            )
        }
        setExoPlayerWindowForCurrentTrack(ctrl, curTrack, mediaItem, savedPos, wasPlaying)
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
        isRetry: Boolean = false,
        startPositionMs: Long = 0L,
        isAutoSkip: Boolean = false,
        resetWatchdog: Boolean = true
    ) {
        val reqId = ++playbackRequestSeq
        playJob?.cancel()
        retryJob?.cancel()
        highResEnrichJob?.cancel()
        pendingAutoResumeTrackId = null
        // Hold continuous CPU + Wi-Fi locks immediately across track startup & transitions
        MuseekPlaybackService.instance?.acquirePlaybackLocks()
        if (!isRetry) {
            currentTrackRetryCount = 0
            countedCurrentTrack = false
            lastHeartbeatMs = 0L
        }
        if (resetWatchdog) {
            armPlaybackWatchdog(track, isAutoSkip = isAutoSkip)
        }
        if (forceRefresh) {
            track.youtubeVideoId?.let { ytClient.invalidateStreamCache(it) }
            resolvedStreamsByTrackId.remove(track.id)
            forceRefreshOnceTrackIds.add(track.id)
        }
        if (!skipClient.isNullOrBlank()) {
            skipClientByTrackId[track.id] = skipClient
        }

        val screenInteractive = MuseekPlaybackService.instance?.isScreenInteractive() != false
        val keepMvMode = _playback.value.isVideoMode && screenInteractive
        val cachedStreams = if (!forceRefresh) resolvedStreamsByTrackId[track.id] else null
        activeResolvedStreams = cachedStreams

        _playback.value = _playback.value.copy(
            currentTrack = track,
            positionMs = if (isRetry) startPositionMs else 0L,
            durationMs = (cachedStreams?.durationSec ?: track.durationSec) * 1000L,
            ytSynced = if (isRetry) _playback.value.ytSynced else false,
            completedFullBar = if (isRetry) _playback.value.completedFullBar else false,
            isVideoMode = keepMvMode,
            hasVideoStream = cachedStreams?.videoFormats?.isNotEmpty() == true,
            videoQualityLabel = cachedStreams?.let { YouTubeInnerTubeClient.chooseVideoFormat(it.videoFormats, _mvQualityPref.value)?.qualityLabel },
            availableVideoQualities = cachedStreams?.let { toQualityOptions(it) } ?: emptyList(),
            selectedVideoQualityPref = _mvQualityPref.value,
            statusMessage = if (isRetry) "Đang thử lại luồng âm thanh..." else "Đang tải luồng phát..."
        )

        playJob = scope.launch(Dispatchers.Main.immediate) {
            try {
                val ctrl = mediaController ?: awaitMediaController()
                    ?: throw IllegalStateException("Dịch vụ phát nhạc chưa sẵn sàng, hãy thử bấm lại.")
                if (reqId != playbackRequestSeq) return@launch

                if (!keepMvMode) {
                    // FAST NATIVE QUEUE PATH (Audio mode & 100% of screen-off plays):
                    // Hand ExoPlayer the current track + 30 upcoming tracks as lazy ResolvingDataSource items.
                    // Never calls stop()/clearMediaItems(); ExoPlayer resolves & pre-buffers gaplessly!
                    val activeItem = _queue.value.firstOrNull { it.isCurrent && it.track.id == track.id }
                    val primaryItem = buildDeferredAudioMediaItem(
                        track = track,
                        queueId = activeItem?.queueId ?: -1L,
                        mediaTier = activeItem?.tier?.dbValue ?: StreamHeaderRegistry.MEDIA_TIER_SYSTEM
                    )
                    setExoPlayerWindowForCurrentTrack(ctrl, track, primaryItem, startPositionMs, autoPlay = true)
                    _playback.value = _playback.value.copy(
                        isPlaying = true,
                        isBuffering = true,
                        statusMessage = null
                    )
                    if (!isRetry) {
                        startHistorySessionAsync(track)
                    }
                    return@launch
                }

                // MV MODE PATH (only when screen is interactive and user explicitly enabled MV):
                val streamsAndTrack = withContext(Dispatchers.IO) {
                    val resolved = ytClient.resolveTrackToYouTube(track)
                    val ytVideoId = resolved.youtubeVideoId
                        ?: throw UnplayableVideoException(
                            videoId = track.sourceId,
                            playabilityStatus = "NO_YOUTUBE_ID",
                            reason = "Không tìm thấy video YouTube tương ứng.",
                            isPermanent = true,
                            message = "Không tìm thấy video YouTube tương ứng."
                        )
                    val ytCookie = try { db.getAccount("youtube")?.cookie } catch (_: Exception) { null }
                    val streams = ytClient.resolveMediaStreams(
                        videoId = ytVideoId,
                        backendBaseUrl = _backendUrl.value,
                        forceRefresh = forceRefresh,
                        skipClient = skipClient,
                        cookie = ytCookie
                    )
                    resolvedStreamsByTrackId[resolved.id] = streams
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
                    Pair(streams, freshTrack)
                }
                if (reqId != playbackRequestSeq) return@launch

                val (streams, freshTrack) = streamsAndTrack
                lastResolvedClient = streams.audio.clientUsed
                activeResolvedStreams = streams

                val effectiveMvMode = streams.videoFormats.isNotEmpty()
                val (mediaItem, chosenVideo) = if (effectiveMvMode) {
                    buildMediaItem(freshTrack, streams, true, _mvQualityPref.value)
                } else {
                    val activeItem = _queue.value.firstOrNull { it.isCurrent && it.track.id == freshTrack.id }
                    buildDeferredAudioMediaItem(
                        track = freshTrack,
                        queueId = activeItem?.queueId ?: -1L,
                        mediaTier = activeItem?.tier?.dbValue ?: StreamHeaderRegistry.MEDIA_TIER_SYSTEM
                    ) to null
                }
                val initialQualityLabel = (chosenVideo ?: YouTubeInnerTubeClient.chooseVideoFormat(streams.videoFormats, _mvQualityPref.value))?.qualityLabel

                setExoPlayerWindowForCurrentTrack(ctrl, freshTrack, mediaItem, startPositionMs, autoPlay = true)
                if (effectiveMvMode) {
                    attachedTextureView?.let { ctrl.setVideoTextureView(it) }
                }
                _playback.value = _playback.value.copy(
                    currentTrack = freshTrack,
                    isPlaying = true,
                    isVideoMode = effectiveMvMode,
                    hasVideoStream = streams.videoFormats.isNotEmpty(),
                    videoQualityLabel = initialQualityLabel,
                    availableVideoQualities = toQualityOptions(streams),
                    selectedVideoQualityPref = _mvQualityPref.value,
                    statusMessage = null
                )
                if (!isRetry) {
                    startHistorySessionAsync(freshTrack)
                }
                if (effectiveMvMode && !streams.hasUltraHdFetched) {
                    freshTrack.youtubeVideoId?.let { ytVideoId ->
                        enrichActiveMvResolutions(ytVideoId, freshTrack.id, streams)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (reqId != playbackRequestSeq) return@launch
                val (isPermanent, _, detail) = extractErrorDetails(e)
                handleTrackFailureAndMaybeSkip(
                    track = track,
                    reason = detail,
                    isPermanent = isPermanent
                )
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
            autoSkipTracker.onUserPaused()
            cancelPlaybackWatchdog()
            retryJob?.cancel()
            pendingAutoResumeTrackId = null
            ctrl.pause()
        } else if (
            expectedTrack != null && (
                ctrl.mediaItemCount == 0 ||
                    loadedMediaId != expectedTrack.id ||
                    ctrl.playbackState == Player.STATE_IDLE ||
                    ctrl.playbackState == Player.STATE_ENDED ||
                    ctrl.playerError != null ||
                    pendingAutoResumeTrackId != null
                )
        ) {
            // Always load & play the exact track shown on UI (refreshing stream URL if resuming from error)
            val isErrorRecovery = ctrl.playerError != null || pendingAutoResumeTrackId != null
            val resumePos = if (isErrorRecovery) _playback.value.positionMs.coerceAtLeast(0L) else 0L
            playTrackInternal(expectedTrack, forceRefresh = isErrorRecovery, isRetry = isErrorRecovery, startPositionMs = resumePos)
        } else {
            MuseekPlaybackService.instance?.acquirePlaybackLocks()
            if (expectedTrack != null && ctrl.playbackState != Player.STATE_READY) {
                armPlaybackWatchdog(expectedTrack, isAutoSkip = false)
            } else {
                autoSkipTracker.onPlaybackRequested(isAutoSkip = false)
            }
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
        nextTrackInternal(wrap = wrap, isAutoSkip = false)
    }

    private fun nextTrackInternal(wrap: Boolean, isAutoSkip: Boolean) {
        val userQ = _userQueue.value
        val sysQ = _systemQueue.value
        val curUserIdx = userQ.indexOfFirst { it.isCurrent }
        if (curUserIdx >= 0) {
            if (curUserIdx < userQ.lastIndex) {
                selectQueueItem(userQ[curUserIdx + 1], isAutoSkip = isAutoSkip)
            } else if (_userQueueRepeat.value) {
                selectQueueItem(userQ.first(), isAutoSkip = isAutoSkip)
            } else if (sysQ.isNotEmpty()) {
                commitUserQueueFinishedToSystem(
                    stagedTracks = pendingPreShuffledSystem,
                    activeTrack = null,
                    alreadyPlayingInExo = false,
                    isAutoSkip = isAutoSkip
                )
            } else {
                // Last item of User Queue and no System Queue -> finish & clear User Queue
                clearUserQueue()
            }
            return
        }

        // Currently in System Queue: prioritize User Queue if user queued tracks!
        if (userQ.isNotEmpty()) {
            selectQueueItem(userQ.first(), isAutoSkip = isAutoSkip)
            return
        }

        if (sysQ.isEmpty()) return
        val curSysIdx = sysQ.indexOfFirst { it.isCurrent }
        val nextIdx = curSysIdx + 1
        if (nextIdx >= sysQ.size) {
            if (!wrap) return
            selectQueueItem(sysQ.first(), isAutoSkip = isAutoSkip)
        } else {
            selectQueueItem(sysQ[nextIdx], isAutoSkip = isAutoSkip)
        }
    }

    fun prevTrack() {
        val userQ = _userQueue.value
        val sysQ = _systemQueue.value
        val curUserIdx = userQ.indexOfFirst { it.isCurrent }
        if (curUserIdx >= 0) {
            if (curUserIdx > 0) {
                selectQueueItem(userQ[curUserIdx - 1])
            } else if (_userQueueRepeat.value && userQ.size > 1) {
                selectQueueItem(userQ.last())
            } else {
                seekTo(0L)
            }
            return
        }
        if (sysQ.isEmpty()) {
            if (userQ.isNotEmpty()) selectQueueItem(userQ.last())
            return
        }
        val curSysIdx = sysQ.indexOfFirst { it.isCurrent }
        val prevIdx = if (curSysIdx <= 0) sysQ.size - 1 else curSysIdx - 1
        selectQueueItem(sysQ[prevIdx])
    }

    fun cycleRepeatMode() {
        val next = if (_playback.value.repeatMode == RepeatMode.ONE) RepeatMode.NONE else RepeatMode.ONE
        _playback.value = _playback.value.copy(repeatMode = next)
        MuseekPlaybackService.instance?.setRepeatOne(next == RepeatMode.ONE)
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

    // --- App Update Checker & In-App APK Updater ---

    /**
     * Checks GitHub Releases (pvq-vn/MUSEEK-Plus) for a newer Android release.
     * - When [manual] = false (triggered automatically every time the app starts): runs silently in background
     *   and shows the update pop-up automatically if a newer version exists.
     * - When [manual] = true (triggered from Settings -> "Kiểm tra cập nhật"): shows progress and notifies
     *   whether an update is available or the app is already up to date.
     */
    fun checkForUpdates(manual: Boolean = true) {
        if (_updateState.value.isChecking || _updateState.value.isDownloading) return
        updateCheckJob?.cancel()
        val curVer = BuildConfig.VERSION_NAME
        if (manual) {
            _updateState.value = _updateState.value.copy(
                currentVersion = curVer,
                isChecking = true,
                errorMessage = null,
                statusMessage = "Đang kiểm tra phiên bản mới..."
            )
        }
        updateCheckJob = scope.launch(Dispatchers.IO) {
            try {
                if (!manual) {
                    delay(1800L)
                }
                val latest = updateService.checkLatestRelease(curVer)
                val now = System.currentTimeMillis()
                withContext(Dispatchers.Main) {
                    if (latest != null) {
                        _updateState.value = _updateState.value.copy(
                            currentVersion = curVer,
                            isChecking = false,
                            availableUpdate = latest,
                            showUpdateDialog = true,
                            lastCheckedAtMs = now,
                            statusMessage = "Có phiên bản mới v${latest.latestVersion}",
                            errorMessage = null
                        )
                    } else {
                        _updateState.value = _updateState.value.copy(
                            currentVersion = curVer,
                            isChecking = false,
                            availableUpdate = null,
                            showUpdateDialog = false,
                            lastCheckedAtMs = now,
                            statusMessage = "Bạn đang dùng phiên bản mới nhất (v$curVer)",
                            errorMessage = null
                        )
                        if (manual) {
                            notifyUser("Bạn đang dùng phiên bản mới nhất (v$curVer)")
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    if (manual) {
                        val err = e.message ?: "Không thể kết nối GitHub"
                        _updateState.value = _updateState.value.copy(
                            isChecking = false,
                            statusMessage = null,
                            errorMessage = "Lỗi kiểm tra cập nhật: $err"
                        )
                        notifyUser("Không thể kiểm tra cập nhật: $err")
                    } else {
                        _updateState.value = _updateState.value.copy(isChecking = false)
                    }
                }
            }
        }
    }

    fun openUpdateDialog() {
        if (_updateState.value.availableUpdate != null) {
            _updateState.value = _updateState.value.copy(showUpdateDialog = true)
        } else {
            checkForUpdates(manual = true)
        }
    }

    fun dismissUpdateDialog() {
        if (_updateState.value.isDownloading) return
        _updateState.value = _updateState.value.copy(showUpdateDialog = false)
    }

    fun openUpdateReleasePage() {
        val url = _updateState.value.availableUpdate?.releasePageUrl ?: AppUpdateService.RELEASES_PAGE_URL
        try {
            val intent = Intent(Intent.ACTION_VIEW, Uri.parse(url)).apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            appContext.startActivity(intent)
        } catch (_: Exception) {
            notifyUser("Không thể mở trình duyệt.")
        }
    }

    fun startDownloadAndInstallUpdate() {
        val info = _updateState.value.availableUpdate ?: return
        if (_updateState.value.isDownloading) return

        // If no direct APK asset exists, open the GitHub Release page directly
        if (info.apkDownloadUrl.isNullOrBlank()) {
            openUpdateReleasePage()
            return
        }

        // If the exact APK version is already cached from an earlier attempt (e.g. after granting install permission), launch immediately!
        val cached = downloadedUpdateApk
        if (cached != null && cached.first == info.latestVersion && cached.second.exists() && cached.second.length() > 0L) {
            val launched = updateService.launchApkInstaller(appContext, cached.second)
            if (launched) {
                _updateState.value = _updateState.value.copy(showUpdateDialog = false)
            } else {
                notifyUser("Vui lòng bật \"Cho phép cài đặt từ nguồn này\" cho MUSEEK+ rồi bấm Cập nhật ngay lần nữa.")
            }
            return
        }

        updateDownloadJob?.cancel()
        _updateState.value = _updateState.value.copy(
            isDownloading = true,
            downloadProgress = 0f,
            errorMessage = null,
            statusMessage = "Đang tải bản cập nhật v${info.latestVersion}..."
        )
        updateDownloadJob = scope.launch(Dispatchers.IO) {
            try {
                val apkFile = updateService.downloadApk(appContext, info) { progress ->
                    scope.launch(Dispatchers.Main) {
                        _updateState.value = _updateState.value.copy(downloadProgress = progress)
                    }
                }
                downloadedUpdateApk = info.latestVersion to apkFile
                withContext(Dispatchers.Main) {
                    _updateState.value = _updateState.value.copy(
                        isDownloading = false,
                        downloadProgress = 1f,
                        statusMessage = "Đã tải xong v${info.latestVersion}"
                    )
                    val launched = updateService.launchApkInstaller(appContext, apkFile)
                    if (launched) {
                        _updateState.value = _updateState.value.copy(showUpdateDialog = false)
                    } else {
                        notifyUser("Vui lòng bật \"Cho phép cài đặt từ nguồn này\" cho MUSEEK+ rồi bấm Cập nhật ngay để cài đặt.")
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                withContext(Dispatchers.Main) {
                    val err = e.message ?: "Tải bản cập nhật thất bại"
                    _updateState.value = _updateState.value.copy(
                        isDownloading = false,
                        downloadProgress = 0f,
                        errorMessage = err
                    )
                    notifyUser("Lỗi tải cập nhật: $err")
                }
            }
        }
    }

    fun release() {
        cancelPlaybackWatchdog()
        progressJob?.cancel()
        updateCheckJob?.cancel()
        updateDownloadJob?.cancel()
        scope.cancel()
        mediaControllerFuture?.let { MediaController.releaseFuture(it) }
    }
}
