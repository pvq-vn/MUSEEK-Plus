package com.museek.app.model

/**
 * Structured error log entry recorded whenever a track stalls or fails playback.
 */
data class PlaybackErrorLogEntry(
    val timestampMs: Long,
    val trackId: String,
    val videoId: String?,
    val trackTitle: String,
    val reason: String,
    val clientUsed: String?,
    val isPermanent: Boolean,
    val actionTaken: String
)

/**
 * Decision emitted by [PlaybackAutoSkipTracker] when a track fails or exceeds the 5-second startup stall timeout.
 */
sealed class AutoSkipDecision {
    data class SkipToNext(
        val consecutiveCount: Int,
        val maxAllowed: Int
    ) : AutoSkipDecision()

    data class StopPlayback(
        val consecutiveCount: Int,
        val userMessage: String
    ) : AutoSkipDecision()

    data class Ignore(
        val reason: String
    ) : AutoSkipDecision()
}

/**
 * Pure, thread-safe playback stall & consecutive auto-skip state machine enforcing all safety constraints:
 * - Only arms the 5-second timeout while desired state is playing and audio has not yet started.
 * - Never auto-skips if the user explicitly paused playback.
 * - Immediately cancels/resets consecutive failure tracking once audio starts playing or user changes tracks.
 * - Halts auto-skipping after [maxConsecutiveAutoSkips] consecutive failed tracks to prevent infinite loops offline.
 * - Maintains a bounded ring buffer of structured error logs (video ID + reason + action taken).
 */
class PlaybackAutoSkipTracker(
    val maxConsecutiveAutoSkips: Int = MAX_CONSECUTIVE_AUTO_SKIPS,
    private val maxLogEntries: Int = MAX_LOG_ENTRIES
) {
    companion object {
        const val PLAYBACK_STALL_TIMEOUT_MS = 5_000L
        const val MAX_CONSECUTIVE_AUTO_SKIPS = 4
        const val MAX_LOG_ENTRIES = 100
    }

    private val lock = Any()
    private val logs = ArrayDeque<PlaybackErrorLogEntry>()

    @Volatile
    var desiredPlaying: Boolean = false
        private set

    @Volatile
    var hasStartedAudioForCurrentTrack: Boolean = false
        private set

    @Volatile
    var consecutiveAutoSkipCount: Int = 0
        private set

    fun getRecentLogs(): List<PlaybackErrorLogEntry> = synchronized(lock) { logs.toList() }

    /**
     * Called when playback of a track is requested.
     * - Manual play/next/prev resets [consecutiveAutoSkipCount] to 0.
     * - Auto-skip preserves [consecutiveAutoSkipCount] so repeated failures hit the safety cap.
     */
    fun onPlaybackRequested(isAutoSkip: Boolean) = synchronized(lock) {
        desiredPlaying = true
        hasStartedAudioForCurrentTrack = false
        if (!isAutoSkip) {
            consecutiveAutoSkipCount = 0
        }
    }

    /**
     * Called as soon as ExoPlayer actually begins playing audio for the active track.
     */
    fun onAudioPlaybackStarted() = synchronized(lock) {
        hasStartedAudioForCurrentTrack = true
        consecutiveAutoSkipCount = 0
    }

    /**
     * Called whenever playback is paused by the user (UI, lockscreen, Bluetooth, sleep timer, etc.).
     */
    fun onUserPaused() = synchronized(lock) {
        desiredPlaying = false
    }

    /**
     * Called when playback stops completely or the user clears the queue / selects a different track manually.
     */
    fun onUserManualReset(keepDesiredPlaying: Boolean = false) = synchronized(lock) {
        desiredPlaying = keepDesiredPlaying
        hasStartedAudioForCurrentTrack = false
        consecutiveAutoSkipCount = 0
    }

    /**
     * True if and only if the 5-second startup stall watchdog is allowed to fire.
     */
    fun shouldRunStallWatchdog(): Boolean = synchronized(lock) {
        desiredPlaying && !hasStartedAudioForCurrentTrack
    }

    /**
     * Evaluates a startup stall (5s elapsed without audio) or playback error and records an error log entry.
     */
    fun evaluateFailure(
        trackId: String,
        videoId: String?,
        trackTitle: String,
        reason: String,
        clientUsed: String? = null,
        isPermanent: Boolean = false,
        hasDistinctNextTrack: Boolean,
        isNetworkAvailable: Boolean = true,
        nowMs: Long = System.currentTimeMillis()
    ): AutoSkipDecision = synchronized(lock) {
        if (!desiredPlaying) {
            return@synchronized AutoSkipDecision.Ignore("paused_by_user")
        }

        if (!hasDistinctNextTrack) {
            recordLogLocked(
                PlaybackErrorLogEntry(
                    timestampMs = nowMs,
                    trackId = trackId,
                    videoId = videoId,
                    trackTitle = trackTitle,
                    reason = reason,
                    clientUsed = clientUsed,
                    isPermanent = isPermanent,
                    actionTaken = "STOP_NO_NEXT_TRACK"
                )
            )
            desiredPlaying = false
            return@synchronized AutoSkipDecision.StopPlayback(
                consecutiveCount = consecutiveAutoSkipCount,
                userMessage = "Không thể phát bài hát này"
            )
        }

        consecutiveAutoSkipCount += 1
        if (consecutiveAutoSkipCount > maxConsecutiveAutoSkips) {
            val count = consecutiveAutoSkipCount
            recordLogLocked(
                PlaybackErrorLogEntry(
                    timestampMs = nowMs,
                    trackId = trackId,
                    videoId = videoId,
                    trackTitle = trackTitle,
                    reason = reason,
                    clientUsed = clientUsed,
                    isPermanent = isPermanent,
                    actionTaken = "STOP_MAX_CONSECUTIVE_SKIPS($count/$maxConsecutiveAutoSkips)"
                )
            )
            desiredPlaying = false
            val msg = if (!isNetworkAvailable) {
                "Mất kết nối mạng — đã tạm dừng phát"
            } else {
                "Đã dừng phát: quá $maxConsecutiveAutoSkips bài lỗi liên tiếp"
            }
            return@synchronized AutoSkipDecision.StopPlayback(
                consecutiveCount = count,
                userMessage = msg
            )
        }

        val count = consecutiveAutoSkipCount
        recordLogLocked(
            PlaybackErrorLogEntry(
                timestampMs = nowMs,
                trackId = trackId,
                videoId = videoId,
                trackTitle = trackTitle,
                reason = reason,
                clientUsed = clientUsed,
                isPermanent = isPermanent,
                actionTaken = "AUTO_SKIP($count/$maxConsecutiveAutoSkips)"
            )
        )
        return@synchronized AutoSkipDecision.SkipToNext(
            consecutiveCount = count,
            maxAllowed = maxConsecutiveAutoSkips
        )
    }

    private fun recordLogLocked(entry: PlaybackErrorLogEntry) {
        logs.addFirst(entry)
        while (logs.size > maxLogEntries) {
            logs.removeLast()
        }
    }
}
