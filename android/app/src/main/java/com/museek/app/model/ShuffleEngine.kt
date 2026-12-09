package com.museek.app.model

import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.random.Random

/**
 * Full-playlist Smart Shuffle Engine.
 * Never caps at 100 songs; operates uniformly across the entire playlist (5,000+ / 50,000+ tracks)
 * and prioritizes tracks with the lowest user play count.
 */
object ShuffleEngine {

    fun <T> fisherYates(items: List<T>, random: Random = Random.Default): List<T> {
        val list = items.toMutableList()
        for (i in list.size - 1 downTo 1) {
            val j = random.nextInt(i + 1)
            val tmp = list[i]
            list[i] = list[j]
            list[j] = tmp
        }
        return list
    }

    fun shuffleTracks(
        tracks: List<Track>,
        mode: ShuffleMode = ShuffleMode.LEAST_PLAYED_TIER,
        excludeTrackId: String? = null,
        random: Random = Random.Default
    ): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        return when (mode) {
            ShuffleMode.LEAST_PLAYED_TIER -> shuffleLeastPlayedTier(tracks, excludeTrackId, random)
            ShuffleMode.LEAST_PLAYED_WEIGHTED -> shuffleLeastPlayedWeighted(tracks, excludeTrackId, 2.0, random)
            ShuffleMode.PURE_RANDOM -> shufflePureRandom(tracks, excludeTrackId, random)
        }
    }

    fun shuffleLeastPlayedTier(
        tracks: List<Track>,
        excludeTrackId: String? = null,
        random: Random = Random.Default
    ): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        var starter: Track? = null
        val buckets = sortedMapOf<Int, MutableList<Track>>()

        for (t in tracks) {
            if (excludeTrackId != null && t.id == excludeTrackId && starter == null) {
                starter = t
                continue
            }
            val count = max(0, t.userPlayCount)
            buckets.getOrPut(count) { mutableListOf() }.add(t)
        }

        val out = ArrayList<Track>(tracks.size)
        if (starter != null) out.add(starter)
        for ((_, bucket) in buckets) {
            out.addAll(fisherYates(bucket, random))
        }
        return out
    }

    fun shuffleLeastPlayedWeighted(
        tracks: List<Track>,
        excludeTrackId: String? = null,
        exponent: Double = 2.0,
        random: Random = Random.Default
    ): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        var starter: Track? = null
        val scored = ArrayList<Pair<Track, Double>>(tracks.size)

        for (t in tracks) {
            if (excludeTrackId != null && t.id == excludeTrackId && starter == null) {
                starter = t
                continue
            }
            val plays = max(0, t.userPlayCount)
            val weight = 1.0 / (1.0 + plays).pow(exponent)
            val u = max(1e-12, min(1.0 - 1e-12, random.nextDouble()))
            val key = u.pow(1.0 / weight)
            scored.add(t to key)
        }

        scored.sortByDescending { it.second }
        val out = ArrayList<Track>(tracks.size)
        if (starter != null) out.add(starter)
        for (pair in scored) out.add(pair.first)
        return out
    }

    fun shufflePureRandom(
        tracks: List<Track>,
        excludeTrackId: String? = null,
        random: Random = Random.Default
    ): List<Track> {
        if (tracks.isEmpty()) return emptyList()
        var starter: Track? = null
        val rest = ArrayList<Track>(tracks.size)
        for (t in tracks) {
            if (excludeTrackId != null && t.id == excludeTrackId && starter == null) {
                starter = t
            } else {
                rest.add(t)
            }
        }
        val out = ArrayList<Track>(tracks.size)
        if (starter != null) out.add(starter)
        out.addAll(fisherYates(rest, random))
        return out
    }
}
