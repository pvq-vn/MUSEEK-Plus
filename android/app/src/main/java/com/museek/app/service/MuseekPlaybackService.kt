package com.museek.app.service

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.PowerManager
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.okhttp.OkHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.drm.DrmSessionManagerProvider
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.exoplayer.source.MediaSource
import androidx.media3.exoplayer.source.MergingMediaSource
import androidx.media3.exoplayer.upstream.LoadErrorHandlingPolicy
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import com.museek.app.MainActivity
import com.museek.app.MuseekApp
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit

/**
 * Thread-safe registry mapping resolved stream URLs to the exact InnerTube client User-Agent
 * that generated them, so ExoPlayer's OkHttpDataSource always sends matching headers.
 */
object StreamHeaderRegistry {
    const val DEFAULT_STREAM_USER_AGENT =
        "com.google.ios.youtubeproducer/0.147.945 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)"

    const val EXTRA_MV_MODE = "museek_mv_mode"
    const val EXTRA_VIDEO_URL = "museek_video_url"
    const val EXTRA_VIDEO_MIME = "museek_video_mime"

    private val urlToUserAgent = ConcurrentHashMap<String, String>()
    private val audioToVideoUrl = ConcurrentHashMap<String, Pair<String, String>>()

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
 * MediaSource.Factory that plays pure audio by default (low bandwidth, background-friendly)
 * and seamlessly merges direct H.264 video + AAC audio via MergingMediaSource when MV mode is enabled.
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
        val registryVideo = StreamHeaderRegistry.resolveVideoForAudio(audioUriStr)

        val videoUrl = if (extraMvMode) {
            extras?.getString(StreamHeaderRegistry.EXTRA_VIDEO_URL)?.ifBlank { null } ?: registryVideo?.first.orEmpty()
        } else {
            registryVideo?.first.orEmpty()
        }
        val videoMime = extras?.getString(StreamHeaderRegistry.EXTRA_VIDEO_MIME)?.ifBlank { null }
            ?: registryVideo?.second
            ?: "video/mp4"

        val audioSource = delegate.createMediaSource(mediaItem)
        if (videoUrl.isBlank()) {
            return audioSource
        }

        val videoItem = MediaItem.Builder()
            .setUri(videoUrl)
            .setMimeType(videoMime)
            .build()
        val videoSource = delegate.createMediaSource(videoItem)
        return MergingMediaSource(true, videoSource, audioSource)
    }
}

/**
 * Foreground MediaSessionService using Media3 ExoPlayer.
 * Enables lock-screen controls, notification playback, ad-free MV video merging,
 * and uninterrupted screen-off / background audio on Android 8.0+ (API 26+).
 */
class MuseekPlaybackService : MediaSessionService() {

    private var mediaSession: MediaSession? = null
    private lateinit var player: ExoPlayer
    private var transitionWakeLock: PowerManager.WakeLock? = null

    companion object {
        @Volatile
        var instance: MuseekPlaybackService? = null
    }

    fun acquireTransitionWakeLock(timeoutMs: Long = 25_000L) {
        try {
            val wl = transitionWakeLock ?: run {
                val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
                pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MuseekPlus::TrackTransition").apply {
                    setReferenceCounted(false)
                    transitionWakeLock = this
                }
            }
            wl.acquire(timeoutMs)
        } catch (_: Exception) {
            // Non-fatal
        }
    }

    fun releaseTransitionWakeLock() {
        try {
            val wl = transitionWakeLock
            if (wl != null && wl.isHeld) {
                wl.release()
            }
        } catch (_: Exception) {
            // Non-fatal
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
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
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

        val dataSourceFactory = OkHttpDataSource.Factory(httpClient)
            .setUserAgent(StreamHeaderRegistry.DEFAULT_STREAM_USER_AGENT)
        val mediaSourceFactory = MuseekMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))

        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        player = ExoPlayer.Builder(this)
            .setMediaSourceFactory(mediaSourceFactory)
            .setAudioAttributes(audioAttributes, true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_NETWORK)
            .build()

        player.repeatMode = Player.REPEAT_MODE_OFF

        // Authoritative service-level listener ensures screen-off track transitions keep CPU awake
        // and immediately advance the queue even when Activity UI is suspended/locked.
        player.addListener(object : Player.Listener {
            override fun onPlaybackStateChanged(playbackState: Int) {
                when (playbackState) {
                    Player.STATE_ENDED -> {
                        acquireTransitionWakeLock(25_000L)
                        (application as? MuseekApp)?.controller?.onServiceTrackEnded(player.currentMediaItem?.mediaId)
                    }
                    Player.STATE_READY -> {
                        releaseTransitionWakeLock()
                    }
                }
            }

            override fun onPlayerError(error: PlaybackException) {
                releaseTransitionWakeLock()
            }
        })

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
        releaseTransitionWakeLock()
        instance = null
        mediaSession?.run {
            player.release()
            release()
            mediaSession = null
        }
        super.onDestroy()
    }
}
