package com.museek.app.service

import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.net.Uri
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.DefaultLoadErrorHandlingPolicy
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.museek.app.MainActivity
import com.museek.app.MuseekApp
import okhttp3.OkHttpClient
import java.io.IOException
import java.net.URLDecoder
import java.net.URLEncoder
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Thread-safe registry mapping resolved stream URLs to the exact InnerTube client User-Agent
 * that generated them, plus virtual URI helpers for ExoPlayer's lazy ResolvingDataSource.
 */
object StreamHeaderRegistry {
    const val DEFAULT_STREAM_USER_AGENT =
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    const val DEFERRED_SCHEME = "museek"
    const val DEFERRED_HOST = "resolve"
    const val QUERY_TRACK_ID = "trackId"

    const val EXTRA_MV_MODE = "museek_mv_mode"
    const val EXTRA_VIDEO_URL = "museek_video_url"
    const val EXTRA_VIDEO_MIME = "museek_video_mime"
    const val EXTRA_QUEUE_ID = "museek_queue_id"
    const val EXTRA_QUEUE_TIER = "museek_queue_tier"

    const val MEDIA_TIER_USER = 0
    const val MEDIA_TIER_SYSTEM = 1
    const val MEDIA_TIER_PRESHUFFLED_SYSTEM = 2

    private val urlToUserAgent = ConcurrentHashMap<String, String>()
    private val audioToVideoUrl = ConcurrentHashMap<String, Pair<String, String>>()

    fun buildDeferredAudioUriString(trackId: String): String {
        val encoded = URLEncoder.encode(trackId, "UTF-8")
        return "$DEFERRED_SCHEME://$DEFERRED_HOST/audio?$QUERY_TRACK_ID=$encoded"
    }

    fun parseDeferredTrackId(uriString: String?): String? {
        if (uriString.isNullOrBlank()) return null
        if (!uriString.startsWith("$DEFERRED_SCHEME://$DEFERRED_HOST/")) return null
        val query = uriString.substringAfter('?', "")
        if (query.isBlank()) return null
        for (pair in query.split('&')) {
            val idx = pair.indexOf('=')
            if (idx > 0 && pair.substring(0, idx) == QUERY_TRACK_ID) {
                return URLDecoder.decode(pair.substring(idx + 1), "UTF-8").ifBlank { null }
            }
        }
        return null
    }

    fun register(url: String, userAgent: String) {
        if (url.isBlank() || userAgent.isBlank()) return
        if (urlToUserAgent.size > 256) {
            urlToUserAgent.clear()
        }
        urlToUserAgent[url] = userAgent
    }

    fun registerVideoForAudio(audioUrl: String, videoUrl: String?, videoMime: String = "video/mp4") {
        if (audioUrl.isBlank()) return
        if (videoUrl.isNullOrBlank()) {
            audioToVideoUrl.remove(audioUrl)
        } else {
            if (audioToVideoUrl.size > 128) audioToVideoUrl.clear()
            audioToVideoUrl[audioUrl] = videoUrl to videoMime
        }
    }

    fun resolveVideoForAudio(audioUrl: String): Pair<String, String>? = audioToVideoUrl[audioUrl]

    fun resolveUserAgent(url: String): String {
        urlToUserAgent[url]?.let { return it }
        val baseUrl = url.substringBefore('?')
        for ((k, v) in urlToUserAgent) {
            if (k.substringBefore('?') == baseUrl) return v
        }
        return DEFAULT_STREAM_USER_AGENT
    }

    fun clear() {
        urlToUserAgent.clear()
        audioToVideoUrl.clear()
    }
}

/**
 * MediaSource.Factory that plays pure audio via lazy ResolvingDataSource (gapless, low-bandwidth,
 * screen-off safe) and merges direct video + audio via MergingMediaSource ONLY when MV mode is explicitly active.
 */
@OptIn(UnstableApi::class)
private class MuseekMediaSourceFactory(
    private val delegate: DefaultMediaSourceFactory
) : MediaSource.Factory {

    override fun setDrmSessionManagerProvider(drmSessionManagerProvider: DrmSessionManagerProvider): MediaSource.Factory {
        delegate.setDrmSessionManagerProvider(drmSessionManagerProvider)
        return this
    }

    override fun setLoadErrorHandlingPolicy(loadErrorHandlingPolicy: LoadErrorHandlingPolicy): MediaSource.Factory {
        delegate.setLoadErrorHandlingPolicy(loadErrorHandlingPolicy)
        return this
    }

    override fun getSupportedTypes(): IntArray = delegate.supportedTypes

    override fun createMediaSource(mediaItem: MediaItem): MediaSource {
        val extras = mediaItem.mediaMetadata.extras
        val audioUriStr = mediaItem.localConfiguration?.uri?.toString().orEmpty()
        val extraMvMode = extras?.getBoolean(StreamHeaderRegistry.EXTRA_MV_MODE, false) == true

        val audioSource = delegate.createMediaSource(mediaItem)
        if (!extraMvMode) {
            return audioSource
        }

        val registryVideo = StreamHeaderRegistry.resolveVideoForAudio(audioUriStr)
        val videoUrl = extras?.getString(StreamHeaderRegistry.EXTRA_VIDEO_URL)?.ifBlank { null }
            ?: registryVideo?.first.orEmpty()
        if (videoUrl.isBlank()) {
            return audioSource
        }

        val videoMime = extras?.getString(StreamHeaderRegistry.EXTRA_VIDEO_MIME)?.ifBlank { null }
            ?: registryVideo?.second
            ?: "video/mp4"

        val videoItem = MediaItem.Builder()
            .setUri(videoUrl)
            .setMimeType(videoMime)
            .build()
        val videoSource = delegate.createMediaSource(videoItem)
        return MergingMediaSource(true, videoSource, audioSource)
    }
}

/**
 * Foreground MediaSessionService using Media3 ExoPlayer with:
 * - Native multi-item ExoPlayer queue + lazy ResolvingDataSource (gapless pre-buffered auto-next even with screen OFF)
 * - Continuous PARTIAL_WAKE_LOCK + WifiLock while playback/buffering/retries are active
 * - Network connectivity & Screen-On auto-recovery if OEM power-save temporarily drops sockets
 * - Lock-screen controls (Prev / Play-Pause / Next + tap-to-open MainActivity)
 */
class MuseekPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private var playbackWakeLock: PowerManager.WakeLock? = null
    private var playbackWifiLock: WifiManager.WifiLock? = null
    private var networkCallback: ConnectivityManager.NetworkCallback? = null
    private var screenOnReceiver: BroadcastReceiver? = null

    companion object {
        @Volatile
        var instance: MuseekPlaybackService? = null
    }

    fun isScreenInteractive(): Boolean {
        return try {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            pm.isInteractive
        } catch (_: Exception) {
            true
        }
    }

    @Suppress("DEPRECATION")
    fun acquirePlaybackLocks(timeoutMs: Long = 60L * 60L * 1000L) {
        try {
            val wl = playbackWakeLock ?: run {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MuseekPlus::PlaybackCpu").apply {
                    setReferenceCounted(false)
                    playbackWakeLock = this
                }
            }
            wl.acquire(timeoutMs)
        } catch (_: Exception) {
            // Non-fatal
        }

        try {
            val wifiLock = playbackWifiLock ?: run {
                val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                wm?.createWifiLock(mode, "MuseekPlus::PlaybackWifi")?.apply {
                    setReferenceCounted(false)
                    playbackWifiLock = this
                }
            }
            if (wifiLock != null && !wifiLock.isHeld) {
                wifiLock.acquire()
            }
        } catch (_: Exception) {
            // Non-fatal
        }
    }

    fun releasePlaybackLocks() {
        try {
            playbackWakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
            // Non-fatal
        }
        try {
            playbackWifiLock?.let { if (it.isHeld) it.release() }
        } catch (_: Exception) {
            // Non-fatal
        }
    }

    fun acquireTransitionWakeLock(timeoutMs: Long = 35_000L) {
        acquirePlaybackLocks(timeoutMs.coerceAtLeast(60L * 60L * 1000L))
    }

    fun releaseTransitionWakeLock() {
        // Keep playback locks held as long as ExoPlayer is actively playing or buffering;
        // only release when playback has genuinely paused/stopped/ended.
        if (::player.isInitialized && (!player.playWhenReady || player.playbackState == Player.STATE_ENDED || player.playbackState == Player.STATE_IDLE)) {
            releasePlaybackLocks()
        }
    }

    @OptIn(UnstableApi::class)
    fun setPauseAtEndOfMediaItems(enabled: Boolean) {
        if (::player.isInitialized) {
            player.pauseAtEndOfMediaItems = enabled
        }
    }

    fun setRepeatOne(enabled: Boolean) {
        if (::player.isInitialized) {
            player.repeatMode = if (enabled) Player.REPEAT_MODE_ONE else Player.REPEAT_MODE_OFF
        }
    }

    /**
     * Exposes Previous & Next commands to Android System Media Notification / Lockscreen / Bluetooth
     * while inheriting ForwardingPlayer's Java addListener/removeListener implementation intact so
     * ALL Player.Listener callbacks (isPlaying, playbackState, timeline, position, metadata) propagate.
     */
    @OptIn(UnstableApi::class)
    private inner class MuseekForwardingPlayer(exoPlayer: ExoPlayer) : ForwardingPlayer(exoPlayer) {

        override fun getAvailableCommands(): Player.Commands =
            super.getAvailableCommands().buildUpon()
                .addAll(
                    Player.COMMAND_SEEK_TO_NEXT,
                    Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
                    Player.COMMAND_SEEK_TO_PREVIOUS,
                    Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM
                )
                .build()

        override fun isCommandAvailable(command: Int): Boolean = when (command) {
            Player.COMMAND_SEEK_TO_NEXT,
            Player.COMMAND_SEEK_TO_NEXT_MEDIA_ITEM,
            Player.COMMAND_SEEK_TO_PREVIOUS,
            Player.COMMAND_SEEK_TO_PREVIOUS_MEDIA_ITEM -> true
            else -> super.isCommandAvailable(command)
        }

        override fun hasNextMediaItem(): Boolean = true
        override fun hasPreviousMediaItem(): Boolean = true

        override fun seekToNext() {
            (application as? MuseekApp)?.controller?.nextTrack(wrap = true)
        }

        override fun seekToNextMediaItem() {
            (application as? MuseekApp)?.controller?.nextTrack(wrap = true)
        }

        override fun seekToPrevious() {
            (application as? MuseekApp)?.controller?.prevTrack()
        }

        override fun seekToPreviousMediaItem() {
            (application as? MuseekApp)?.controller?.prevTrack()
        }
    }

    @OptIn(UnstableApi::class)
    override fun onCreate() {
        super.onCreate()

        val httpClient = OkHttpClient.Builder()
            .connectTimeout(10, TimeUnit.SECONDS)
            .readTimeout(15, TimeUnit.SECONDS)
            .retryOnConnectionFailure(true)
            .followRedirects(true)
            .followSslRedirects(true)
            .addInterceptor { chain ->
                val orig = chain.request()
                val urlStr = orig.url.toString()
                val ua = StreamHeaderRegistry.resolveUserAgent(urlStr)
                val builder = orig.newBuilder().header("User-Agent", ua)
                // Always send a Range header to googlevideo.com so YouTube CDN serves at full unthrottled speed
                if (orig.url.host.contains("googlevideo.com", ignoreCase = true) && orig.header("Range").isNullOrBlank()) {
                    builder.header("Range", "bytes=0-")
                }
                chain.proceed(builder.build())
            }
            .build()

        val okHttpDataSourceFactory = OkHttpDataSource.Factory(httpClient)
            .setUserAgent(StreamHeaderRegistry.DEFAULT_STREAM_USER_AGENT)

        // Lazy URI resolver: resolves museek://resolve/audio?trackId=... right on ExoPlayer's background loader thread
        // while the previous track is STILL playing, enabling gapless pre-buffered screen-off transitions!
        val resolvingDataSourceFactory = ResolvingDataSource.Factory(okHttpDataSourceFactory) { dataSpec ->
            val rawUri = dataSpec.uri.toString()
            val deferredTrackId = StreamHeaderRegistry.parseDeferredTrackId(rawUri)
            if (deferredTrackId != null) {
                val controller = (application as? MuseekApp)?.controller
                    ?: throw IOException("Trình điều khiển phát nhạc chưa sẵn sàng.")
                val resolvedUrl = try {
                    controller.resolveDeferredAudioUrlBlocking(deferredTrackId)
                } catch (e: IOException) {
                    throw e
                } catch (e: Exception) {
                    throw IOException(e.message ?: "Không thể lấy luồng phát cho bài hát.", e)
                }
                dataSpec.buildUpon().setUri(Uri.parse(resolvedUrl)).build()
            } else {
                dataSpec
            }
        }

        // Fast-fail on permanently unplayable videos (private/deleted/unavailable/404/410) instead of
        // wasting 15-40s inside ExoPlayer's default 3x IOException retry loop, and cap transient retries.
        val loadErrorPolicy = object : DefaultLoadErrorHandlingPolicy() {
            override fun getRetryDelayMsFor(loadErrorInfo: LoadErrorHandlingPolicy.LoadErrorInfo): Long {
                var cur: Throwable? = loadErrorInfo.exception
                var depth = 0
                while (cur != null && depth < 8) {
                    if (cur is UnplayableVideoException && cur.isPermanent) {
                        return C.TIME_UNSET
                    }
                    if (cur is HttpDataSource.InvalidResponseCodeException &&
                        (cur.responseCode == 404 || cur.responseCode == 410)
                    ) {
                        return C.TIME_UNSET
                    }
                    cur = cur.cause
                    depth++
                }
                return if (loadErrorInfo.errorCount <= 1) 500L else C.TIME_UNSET
            }

            override fun getMinimumLoadableRetryCount(dataType: Int): Int = 1
        }

        val mediaSourceFactory = MuseekMediaSourceFactory(
            DefaultMediaSourceFactory(resolvingDataSourceFactory)
                .setLoadErrorHandlingPolicy(loadErrorPolicy)
        )

        // Generous buffer allows ExoPlayer to pre-buffer the entire current song + next song in RAM
        // before the screen enters Doze/power-save mode.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMs(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 120_000,
                /* bufferForPlaybackMs = */ 1_500,
                /* bufferForPlaybackAfterRebufferMs = */ 3_000
            )
            .setBackBuffer(/* backBufferDurationMs = */ 10_000, /* retainBackBufferFromKeyframe = */ true)
            .build()

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setLoadControl(loadControl)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.repeatMode = Player.REPEAT_MODE_OFF

        // Authoritative service-level listener handles gapless auto-transitions, Repeat-1,
        // Sleep-Timer End-of-Track pause, Queue end, 5s stall watchdog signals, and screen-off recovery.
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
                if (player.playWhenReady) {
                    acquirePlaybackLocks()
                }
                val extras = mediaItem?.mediaMetadata?.extras
                (application as? MuseekApp)?.controller?.onServiceMediaItemTransition(
                    newTrackId = mediaItem?.mediaId,
                    reason = reason,
                    transitionQueueId = extras?.getLong(StreamHeaderRegistry.EXTRA_QUEUE_ID, -1L) ?: -1L,
                    transitionQueueTier = extras?.getInt(StreamHeaderRegistry.EXTRA_QUEUE_TIER, -1) ?: -1
                )
            }

            override fun onIsPlayingChanged(isPlaying: Boolean) {
                (application as? MuseekApp)?.controller?.onServiceIsPlayingChanged(
                    isPlaying = isPlaying,
                    playWhenReady = player.playWhenReady,
                    playbackState = player.playbackState,
                    activeMediaId = player.currentMediaItem?.mediaId
                )
            }

            override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
                if (playWhenReady && player.playbackState != Player.STATE_ENDED && player.playbackState != Player.STATE_IDLE) {
                    acquirePlaybackLocks()
                } else if (!playWhenReady) {
                    if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM) {
                        (application as? MuseekApp)?.controller?.onServicePausedAtEndOfTrack()
                    }
                    releasePlaybackLocks()
                }
                (application as? MuseekApp)?.controller?.onServicePlayWhenReadyChanged(
                    playWhenReady = playWhenReady,
                    reason = reason,
                    playbackState = player.playbackState,
                    activeMediaId = player.currentMediaItem?.mediaId
                )
            }

            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_BUFFERING, Player.STATE_READY -> {
                        if (player.playWhenReady) acquirePlaybackLocks()
                    }
                    Player.STATE_ENDED -> {
                        (application as? MuseekApp)?.controller?.onServiceQueueEnded(player.currentMediaItem?.mediaId)
                        releasePlaybackLocks()
                    }
                    Player.STATE_IDLE -> {
                        if (!player.playWhenReady) releasePlaybackLocks()
                    }
                }
                (application as? MuseekApp)?.controller?.onServicePlaybackStateChanged(
                    playbackState = playbackState,
                    playWhenReady = player.playWhenReady,
                    isPlaying = player.isPlaying,
                    activeMediaId = player.currentMediaItem?.mediaId
                )
            }

            override fun onPlayerError(error: PlaybackException) {
                // Keep WakeLock held while controller evaluates fast recovery or auto-skip
                acquirePlaybackLocks(60_000L)
                (application as? MuseekApp)?.controller?.onServicePlayerError(
                    error = error,
                    failedMediaId = player.currentMediaItem?.mediaId,
                    resumePositionMs = player.currentPosition.coerceAtLeast(0L)
                )
            }
        })

        registerRecoveryWatchers()

        val launchIntent = Intent(this, MainActivity::class.java).apply {
            action = Intent.ACTION_MAIN
            addCategory(Intent.CATEGORY_LAUNCHER)
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_NEW_TASK
        }
        val sessionActivityIntent = PendingIntent.getActivity(
            this,
            1001,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val forwardingPlayer = MuseekForwardingPlayer(player)
        mediaSession = MediaSession.Builder(this, forwardingPlayer)
            .setSessionActivity(sessionActivityIntent)
            .build()
        instance = this
    }

    private fun registerRecoveryWatchers() {
        try {
            val cm = getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null) {
                val req = NetworkRequest.Builder()
                    .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
                    .build()
                val cb = object : ConnectivityManager.NetworkCallback() {
                    override fun onAvailable(network: Network) {
                        (application as? MuseekApp)?.controller?.onNetworkOrScreenRestored()
                    }
                }
                cm.registerNetworkCallback(req, cb)
                networkCallback = cb
            }
        } catch (_: Exception) {
            // Non-fatal
        }

        try {
            val receiver = object : BroadcastReceiver() {
                override fun onReceive(context: Context?, intent: Intent?) {
                    if (intent?.action == Intent.ACTION_SCREEN_ON) {
                        (application as? MuseekApp)?.controller?.onNetworkOrScreenRestored()
                    }
                }
            }
            val filter = IntentFilter(Intent.ACTION_SCREEN_ON)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                registerReceiver(receiver, filter, Context.RECEIVER_NOT_EXPORTED)
            } else {
                registerReceiver(receiver, filter)
            }
            screenOnReceiver = receiver
        } catch (_: Exception) {
            // Non-fatal
        }
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? {
        return mediaSession
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        val currentPlayer = mediaSession?.player
        if (currentPlayer != null && !currentPlayer.playWhenReady) {
            stopSelf()
        }
    }

    override fun onDestroy() {
        try {
            networkCallback?.let { cb ->
                (getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager)?.unregisterNetworkCallback(cb)
            }
        } catch (_: Exception) {
        }
        networkCallback = null

        try {
            screenOnReceiver?.let { unregisterReceiver(it) }
        } catch (_: Exception) {
        }
        screenOnReceiver = null

        releasePlaybackLocks()
        instance = null
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
