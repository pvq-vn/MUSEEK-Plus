package com.museek.app.model

import com.museek.app.service.StreamHeaderRegistry
import kotlin.random.Random

/**
 * Pure, deterministic planner for the 2-tier priority queue architecture:
 * - Tier 0 (QueueTier.USER): High-priority queue created when user adds tracks via
 *   "Phát ngay sau bài đang phát" or "Thêm vào cuối hàng đợi". Plays completely before
 *   System Queue, supports independent Shuffle/Repeat/Save, and auto-clears once finished.
 * - Tier 1 (QueueTier.SYSTEM): Default system/playlist queue. Automatically pre-shuffled
 *   once using the existing ShuffleEngine priority algorithm as soon as the LAST track
 *   of User Queue begins playing; invalidated and re-triggered if user appends more tracks.
 */
data class PlannedUpcomingEntry(
    val track: Track,
    val queueId: Long,
    val mediaTier: Int
)

object TwoTierQueuePlanner {

    /**
     * Returns the last item of [userQueue] if and only if we should start background pre-shuffling
     * [systemQueue] right now (i.e. playback just entered the last track of User Queue, User Queue
     * Repeat is OFF, and System Queue has tracks waiting).
     */
    fun shouldPreShuffleSystemQueue(
        userQueue: List<QueueItem>,
        systemQueue: List<QueueItem>,
        userQueueRepeat: Boolean
    ): QueueItem? {
        if (userQueueRepeat || userQueue.isEmpty() || systemQueue.isEmpty()) return null
        val last = userQueue.last()
        return if (last.isCurrent) last else null
    }

    /**
     * Pre-shuffles [systemTracks] using the exact existing [ShuffleEngine.shuffleTracks] algorithm.
     * Reflects the upcoming +1 play count of [activeLastUserTrackId] (currently playing last User Queue
     * track whose DB counter may not have ticked at t=0s yet) so it naturally moves down in priority
     * and avoids immediate back-to-back repetition when transitioning into System Queue.
     */
    fun computePreShuffledSystemTracks(
        systemTracks: List<Track>,
        activeLastUserTrackId: String?,
        mode: ShuffleMode,
        random: Random = Random.Default
    ): List<Track> {
        if (systemTracks.size <= 1) return systemTracks

        val originalById = HashMap<String, Track>(systemTracks.size)
        val adjusted = ArrayList<Track>(systemTracks.size)
        for (t in systemTracks) {
            originalById[t.id] = t
            if (activeLastUserTrackId != null && t.id == activeLastUserTrackId) {
                adjusted.add(t.copy(userPlayCount = t.userPlayCount + 1))
            } else {
                adjusted.add(t)
            }
        }

        val prevIds = systemTracks.map { it.id }
        var shuffled = ShuffleEngine.shuffleTracks(
            tracks = adjusted,
            mode = mode,
            excludeTrackId = null,
            random = random
        )
        if (systemTracks.size >= 3) {
            var attempts = 0
            while (shuffled.map { it.id } == prevIds && attempts < 3) {
                attempts++
                shuffled = ShuffleEngine.shuffleTracks(
                    tracks = adjusted,
                    mode = mode,
                    excludeTrackId = null,
                    random = Random(random.nextLong() xor (attempts.toLong() * 9973L))
                )
            }
        }

        // Restore original Track objects (never persist synthetic playCount bump)
        val restored = shuffled.mapTo(ArrayList(shuffled.size)) { originalById[it.id] ?: it }

        // Under PURE_RANDOM or identical-tier ties, ensure activeLastUserTrackId never lands right at index 0
        if (activeLastUserTrackId != null && restored.size > 1 && restored[0].id == activeLastUserTrackId) {
            val swapIdx = restored.indexOfFirst { it.id != activeLastUserTrackId }
            if (swapIdx > 0) {
                val tmp = restored[0]
                restored[0] = restored[swapIdx]
                restored[swapIdx] = tmp
            }
        }
        return restored
    }

    /**
     * Computes the ordered upcoming MediaItems for ExoPlayer's native lookahead window (up to [limit] items)
     * strictly honoring Tier 0 (USER) priority over Tier 1 (SYSTEM), User Queue Repeat, and staged pre-shuffle.
     */
    fun buildExoLookaheadEntries(
        userQueue: List<QueueItem>,
        systemQueue: List<QueueItem>,
        userQueueRepeat: Boolean,
        preShuffledSystem: List<Track>?,
        limit: Int = 30
    ): List<PlannedUpcomingEntry> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<PlannedUpcomingEntry>(limit)

        val curUserIdx = userQueue.indexOfFirst { it.isCurrent }
        if (curUserIdx >= 0) {
            // 1. Remaining items in User Queue after current
            for (i in (curUserIdx + 1) until userQueue.size) {
                if (out.size >= limit) return out
                val item = userQueue[i]
                out.add(PlannedUpcomingEntry(item.track, item.queueId, StreamHeaderRegistry.MEDIA_TIER_USER))
            }

            // 2. After User Queue ends: either repeat User Queue or enter System Queue
            if (userQueueRepeat) {
                var guard = 0
                while (out.size < limit && guard < limit) {
                    for (item in userQueue) {
                        if (out.size >= limit) break
                        out.add(PlannedUpcomingEntry(item.track, item.queueId, StreamHeaderRegistry.MEDIA_TIER_USER))
                        guard++
                    }
                }
            } else {
                appendSystemTail(out, systemQueue, preShuffledSystem, startSystemIdx = 0, limit = limit)
            }
            return out
        }

        val curSysIdx = systemQueue.indexOfFirst { it.isCurrent }
        if (curSysIdx >= 0) {
            // Playing inside System Queue: if User Queue exists, prioritize ALL of User Queue first!
            if (userQueue.isNotEmpty()) {
                for (item in userQueue) {
                    if (out.size >= limit) return out
                    out.add(PlannedUpcomingEntry(item.track, item.queueId, StreamHeaderRegistry.MEDIA_TIER_USER))
                }
                if (userQueueRepeat) {
                    var guard = 0
                    while (out.size < limit && guard < limit) {
                        for (item in userQueue) {
                            if (out.size >= limit) break
                            out.add(PlannedUpcomingEntry(item.track, item.queueId, StreamHeaderRegistry.MEDIA_TIER_USER))
                            guard++
                        }
                    }
                } else {
                    appendSystemTail(out, systemQueue, preShuffledSystem, startSystemIdx = curSysIdx + 1, limit = limit)
                }
            } else {
                for (i in (curSysIdx + 1) until systemQueue.size) {
                    if (out.size >= limit) return out
                    val item = systemQueue[i]
                    out.add(PlannedUpcomingEntry(item.track, item.queueId, StreamHeaderRegistry.MEDIA_TIER_SYSTEM))
                }
            }
        }
        return out
    }

    private fun appendSystemTail(
        out: MutableList<PlannedUpcomingEntry>,
        systemQueue: List<QueueItem>,
        preShuffledSystem: List<Track>?,
        startSystemIdx: Int,
        limit: Int
    ) {
        if (!preShuffledSystem.isNullOrEmpty()) {
            for (t in preShuffledSystem) {
                if (out.size >= limit) return
                out.add(PlannedUpcomingEntry(t, -1L, StreamHeaderRegistry.MEDIA_TIER_PRESHUFFLED_SYSTEM))
            }
        } else {
            for (i in startSystemIdx.coerceAtLeast(0) until systemQueue.size) {
                if (out.size >= limit) return
                val item = systemQueue[i]
                out.add(PlannedUpcomingEntry(item.track, item.queueId, StreamHeaderRegistry.MEDIA_TIER_SYSTEM))
            }
        }
    }
}
