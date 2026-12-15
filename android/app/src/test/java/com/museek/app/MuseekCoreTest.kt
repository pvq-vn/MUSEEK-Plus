package com.museek.app

import com.museek.app.model.*
import com.museek.app.service.AppUpdateService
import com.museek.app.service.StreamHeaderRegistry
import com.museek.app.service.YouTubeHistoryTracker
import com.museek.app.service.YouTubeInnerTubeClient
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.security.MessageDigest
import kotlin.random.Random

class MuseekCoreTest {

    @Test
    fun shuffleLeastPlayedTierHandles10000TracksWithNo100Cap() {
        val tracks = (0 until 10000).map { i ->
            Track(
                id = "yt:v_$i",
                sourceId = "v_$i",
                title = "Track $i",
                artist = "Artist",
                userPlayCount = i % 4
            )
        }

        val shuffled = ShuffleEngine.shuffleLeastPlayedTier(tracks, random = Random(42))
        assertEquals(10000, shuffled.size)

        var maxCount = 0
        for (t in shuffled) {
            assertTrue(t.userPlayCount >= maxCount)
            maxCount = t.userPlayCount
        }

        val first100 = shuffled.take(100)
        val deepTracks = first100.count { it.sourceId.removePrefix("v_").toInt() > 5000 }
        assertTrue("Expected deep playlist tracks in first 100, got $deepTracks", deepTracks > 15)
    }

    @Test
    fun youtubeSapisidHashAndFullRedBarCompletionParamsMatchSpec() {
        val ts = 1700000000L
        val sapisid = "ANDROID_SAPISID"
        val origin = "https://www.youtube.com"
        val digest = MessageDigest.getInstance("SHA-1")
            .digest("$ts $sapisid $origin".toByteArray(Charsets.UTF_8))
            .joinToString("") { "%02x".format(it) }

        assertEquals("${ts}_$digest", YouTubeHistoryTracker.computeSapisidHash(sapisid, origin, ts))
        assertTrue(YouTubeHistoryTracker.shouldTriggerFullRedBar(181.0, 200.0, 0.90, false))
        assertFalse(YouTubeHistoryTracker.shouldTriggerFullRedBar(100.0, 200.0, 0.90, false))

        val url = YouTubeHistoryTracker.buildWatchtimePingUrl(
            baseUrl = "https://s.youtube.com/api/stats/watchtime?ns=yt",
            videoId = "dQw4w9WgXcQ",
            cpn = "CPN_TEST_ANDROID",
            st = 150.0,
            et = 200.0,
            cmt = 200.0,
            durationSec = 200.0,
            state = "ended",
            isFinal = true
        ).toHttpUrl()

        assertEquals("200.000", url.queryParameter("et"))
        assertEquals("200.000", url.queryParameter("cmt"))
        assertEquals("ended", url.queryParameter("state"))
        assertEquals("1", url.queryParameter("final"))
    }

    @Test
    fun multiPlatformUrlParserDetectsAllSupportedPlatforms() {
        assertEquals("youtube", MultiPlatformUrlParser.parse("https://music.youtube.com/playlist?list=PL_MEGA")?.platform)
        assertEquals("playlist", MultiPlatformUrlParser.parse("https://music.youtube.com/playlist?list=PL_MEGA")?.kind)
        assertEquals("video", MultiPlatformUrlParser.parse("https://youtu.be/dQw4w9WgXcQ")?.kind)
        assertEquals("spotify", MultiPlatformUrlParser.parse("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")?.platform)
        assertEquals("zingmp3", MultiPlatformUrlParser.parse("https://zingmp3.vn/bai-hat/Lac-Troi/ZW78E99A.html")?.platform)
        assertEquals("nct", MultiPlatformUrlParser.parse("https://www.nhaccuatui.com/playlist/top100.abc123.html")?.platform)
    }

    @Test
    fun lockupViewModelTrackAndUserPlaylistsParseCorrectly() {
        val trackJson = JSONObject(
            """
            {
              "contentId": "kPa7bsKwL-c",
              "contentType": "LOCKUP_CONTENT_TYPE_VIDEO",
              "contentImage": {
                "thumbnailViewModel": {
                  "image": { "sources": [{ "url": "https://i.ytimg.com/vi/kPa7bsKwL-c/hqdefault.jpg", "width": 336 }] },
                  "overlays": [{ "thumbnailBottomOverlayViewModel": { "badges": [{ "thumbnailBadgeViewModel": { "text": "4:13" } }] } }]
                }
              },
              "metadata": {
                "lockupMetadataViewModel": {
                  "title": { "content": "Die With A Smile" },
                  "metadata": {
                    "contentMetadataViewModel": {
                      "metadataRows": [
                        { "metadataParts": [{ "text": { "content": "Lady Gaga" } }] },
                        { "metadataParts": [{ "text": { "content": "1,9 T" } }, { "text": { "content": "2 năm trước" } }] }
                      ]
                    }
                  }
                }
              }
            }
            """.trimIndent()
        )
        val track = YouTubeInnerTubeClient.parseLockupViewModelTrack(trackJson)
        assertNotNull(track)
        assertEquals("yt:kPa7bsKwL-c", track!!.id)
        assertEquals("Die With A Smile", track.title)
        assertEquals("Lady Gaga", track.artist)
        assertEquals(253, track.durationSec)
        assertEquals(1_900_000_000L, track.viewCount)

        val browseJson = JSONObject(
            """
            {
              "contents": [
                {
                  "lockupViewModel": {
                    "contentId": "PL_MY_99",
                    "contentType": "LOCKUP_CONTENT_TYPE_PLAYLIST",
                    "metadata": { "lockupMetadataViewModel": { "title": { "content": "My Saved Mix" } } }
                  }
                }
              ]
            }
            """.trimIndent()
        )
        val pls = YouTubeInnerTubeClient.extractUserPlaylistsFromBrowseJson(browseJson)
        assertEquals(1, pls.size)
        assertEquals("PL_MY_99", pls[0].playlistId)
        assertEquals("My Saved Mix", pls[0].title)
    }

    @Test
    fun selectBestAudioFormatPrefersDefaultItag140AndHeaderRegistryMatchesUrl() {
        val adaptive = JSONArray(
            """
            [
              {
                "itag": 328,
                "mimeType": "audio/mp4; codecs=\"ec-3\"",
                "bitrate": 384000,
                "url": "https://rr1.googlevideo.com/videoplayback?itag=328"
              },
              {
                "itag": 140,
                "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                "bitrate": 130000,
                "audioTrack": { "audioIsDefault": false },
                "url": "https://rr1.googlevideo.com/videoplayback?itag=140&dub=1"
              },
              {
                "itag": 140,
                "mimeType": "audio/mp4; codecs=\"mp4a.40.2\"",
                "bitrate": 129500,
                "contentLength": "3854113",
                "audioTrack": { "audioIsDefault": true },
                "url": "https://rr1.googlevideo.com/videoplayback?itag=140&orig=1"
              },
              {
                "itag": 251,
                "mimeType": "audio/webm; codecs=\"opus\"",
                "bitrate": 160000,
                "url": "https://rr1.googlevideo.com/videoplayback?itag=251"
              }
            ]
            """.trimIndent()
        )

        val picked = YouTubeInnerTubeClient.selectBestAudioFormat(
            adaptiveFormats = adaptive,
            userAgent = StreamHeaderRegistry.DEFAULT_STREAM_USER_AGENT,
            clientUsed = "IOS_PRODUCER"
        )
        assertNotNull(picked)
        assertEquals(140, picked!!.itag)
        assertEquals("audio/mp4", picked.mimeType)
        assertEquals(3854113L, picked.contentLength)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140&orig=1", picked.url)

        StreamHeaderRegistry.clear()
        StreamHeaderRegistry.register(picked.url, "CustomVisionUA/1.0")
        assertEquals("CustomVisionUA/1.0", StreamHeaderRegistry.resolveUserAgent(picked.url))
        assertEquals(
            StreamHeaderRegistry.DEFAULT_STREAM_USER_AGENT,
            StreamHeaderRegistry.resolveUserAgent("https://rr9.googlevideo.com/unregistered")
        )

        val videoFormats = JSONArray(
            """
            [
              { "itag": 134, "mimeType": "video/mp4; codecs=\"avc1.4D401E\"", "height": 360, "qualityLabel": "360p", "bitrate": 450000, "url": "https://rr1.googlevideo.com/v?itag=134" },
              { "itag": 136, "mimeType": "video/mp4; codecs=\"avc1.4D401F\"", "height": 720, "qualityLabel": "720p", "bitrate": 1600000, "url": "https://rr1.googlevideo.com/v?itag=136" },
              { "itag": 137, "mimeType": "video/mp4; codecs=\"avc1.640028\"", "height": 1080, "qualityLabel": "1080p", "bitrate": 3200000, "url": "https://rr1.googlevideo.com/v?itag=137" },
              { "itag": 313, "mimeType": "video/webm; codecs=\"vp9\"", "height": 2160, "qualityLabel": "2160p", "bitrate": 12000000, "url": "https://rr1.googlevideo.com/v?itag=313" }
            ]
            """.trimIndent()
        )
        val allVideos = YouTubeInnerTubeClient.extractAllVideoFormats(videoFormats)
        assertEquals(4, allVideos.size)
        assertEquals(313, allVideos[0].itag)
        assertEquals("2160p (4K)", allVideos[0].qualityLabel)
        assertEquals(313, YouTubeInnerTubeClient.chooseVideoFormat(allVideos, "max")?.itag)
        assertEquals(137, YouTubeInnerTubeClient.chooseVideoFormat(allVideos, "1080p")?.itag)
        assertEquals(136, YouTubeInnerTubeClient.chooseVideoFormat(allVideos, "720p")?.itag)
        assertEquals(137, YouTubeInnerTubeClient.chooseVideoFormat(allVideos, "1440p")?.itag)

        val pickedVideo = YouTubeInnerTubeClient.selectBestVideoFormat(videoFormats)
        assertNotNull(pickedVideo)
        assertEquals(313, pickedVideo!!.itag)
        assertEquals("2160p (4K)", pickedVideo.qualityLabel)

        StreamHeaderRegistry.registerVideoForAudio(picked.url, pickedVideo.url, "video/mp4")
        assertEquals(pickedVideo.url, StreamHeaderRegistry.resolveVideoForAudio(picked.url)?.first)
        StreamHeaderRegistry.registerVideoForAudio(picked.url, null)
        assertNull(StreamHeaderRegistry.resolveVideoForAudio(picked.url))

        // View count & date parsing accuracy (Vietnamese & English, multi-separator integers, date non-collision)
        assertEquals(1_234_567L, YouTubeInnerTubeClient.parseViewCountText("1.234.567 lượt xem"))
        assertEquals(1_234_567L, YouTubeInnerTubeClient.parseViewCountText("1,234,567 views"))
        assertEquals(2_000_000L, YouTubeInnerTubeClient.parseViewCountText("2\u00a0Tr lượt xem"))
        assertEquals(662_000L, YouTubeInnerTubeClient.parseViewCountText("662\u00a0N lượt xem"))
        assertEquals(0L, YouTubeInnerTubeClient.parseViewCountText("1 tháng trước"))
        assertTrue(YouTubeInnerTubeClient.parseRelativeDateToEpochSec("2024-08-15") > 1_700_000_000L)
        assertTrue(YouTubeInnerTubeClient.parseRelativeDateToEpochSec("5 phút trước") > 0L)
        assertTrue(YouTubeInnerTubeClient.parseRelativeDateToEpochSec("hôm qua") > 0L)

        // YouTube Charts country code decoder from FEmusic_charts formItemEntityKey
        assertEquals("VN", YouTubeInnerTubeClient.decodeChartCountryCode("EidleHBsb3JlX2NoYXJ0c19jb3VudHJ5X21lbnVfMzE2NzY2NTY3Vk4gkQEoAQ%3D%3D"))
        assertEquals("ZZ", YouTubeInnerTubeClient.decodeChartCountryCode("EidleHBsb3JlX2NoYXJ0c19jb3VudHJ5X21lbnVfMzE2NzY2NTY3WlogkQEoAQ%3D%3D"))
        assertNull(YouTubeInnerTubeClient.decodeChartCountryCode(""))

        // Deferred ExoPlayer ResolvingDataSource URI roundtrip (used for gapless screen-off native queue)
        val deferredUri = StreamHeaderRegistry.buildDeferredAudioUriString("yt:kPa7bsKwL-c")
        assertTrue(deferredUri.startsWith("museek://resolve/audio?trackId="))
        assertEquals("yt:kPa7bsKwL-c", StreamHeaderRegistry.parseDeferredTrackId(deferredUri))
        assertNull(StreamHeaderRegistry.parseDeferredTrackId("https://rr1.googlevideo.com/videoplayback"))
    }

    @Test
    fun canonicalizeSourceUrlNormalizesYouTubeVariantsAndPreservesOtherUrls() {
        assertEquals(
            "https://www.youtube.com/playlist?list=PL_TEST_123",
            MuseekDatabase.canonicalizeSourceUrl("https://music.youtube.com/playlist?list=VLPL_TEST_123&si=abcXYZ")
        )
        assertEquals(
            "https://www.youtube.com/playlist?list=PL_TEST_123",
            MuseekDatabase.canonicalizeSourceUrl("https://youtube.com/playlist?list=PL_TEST_123")
        )
        assertEquals(
            "https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M",
            MuseekDatabase.canonicalizeSourceUrl("https://open.spotify.com/playlist/37i9dQZF1DXcBWIGoYBM5M")
        )
    }

    @Test
    fun findPlaylistContinuationTokenIgnoresSortMenuAndRecommendedShelf() {
        val client = YouTubeInnerTubeClient()
        val initialPage = JSONObject(
            """
            {
              "contents": {
                "twoColumnBrowseResultsRenderer": {
                  "tabs": [{
                    "tabRenderer": {
                      "content": {
                        "sectionListRenderer": {
                          "contents": [
                            {
                              "itemSectionRenderer": {
                                "header": {
                                  "sortFilterSubMenuRenderer": {
                                    "subMenuItems": [{
                                      "serviceEndpoint": {
                                        "continuationCommand": { "token": "BAD_SORT_TOKEN" }
                                      }
                                    }]
                                  }
                                },
                                "contents": [
                                  { "lockupViewModel": { "contentId": "v1" } },
                                  {
                                    "continuationItemViewModel": {
                                      "continuationCommand": {
                                        "innertubeCommand": {
                                          "continuationCommand": { "token": "REAL_PAGE_2" }
                                        }
                                      }
                                    }
                                  }
                                ]
                              }
                            },
                            {
                              "continuationItemViewModel": {
                                "continuationCommand": {
                                  "innertubeCommand": {
                                    "continuationCommand": { "token": "BAD_RECOMMENDED_SHELF" }
                                  }
                                }
                              }
                            }
                          ]
                        }
                      }
                    }
                  }]
                }
              }
            }
            """.trimIndent()
        )

        assertEquals("REAL_PAGE_2", client.findPlaylistContinuationToken(initialPage, emptySet()))
        assertNull(client.findPlaylistContinuationToken(initialPage, setOf("REAL_PAGE_2")))

        val contPage = JSONObject(
            """
            {
              "onResponseReceivedActions": [{
                "appendContinuationItemsAction": {
                  "continuationItems": [
                    { "lockupViewModel": { "contentId": "v101" } },
                    {
                      "continuationItemRenderer": {
                        "continuationEndpoint": {
                          "continuationCommand": { "token": "REAL_PAGE_3" }
                        }
                      }
                    }
                  ]
                }
              }]
            }
            """.trimIndent()
        )
        assertEquals("REAL_PAGE_3", client.findPlaylistContinuationToken(contPage, setOf("REAL_PAGE_2")))
        assertNull(client.findPlaylistContinuationToken(contPage, setOf("REAL_PAGE_2", "REAL_PAGE_3")))
    }

    @Test
    fun twoTierQueuePlannerPrioritizesUserQueuePreShufflesOnLastTrackAndHandlesEdgeCases() {
        val sysTracks = (0 until 5118).map { i ->
            Track(
                id = "yt:s_$i",
                sourceId = "s_$i",
                title = "System Song $i",
                artist = "Artist",
                userPlayCount = if (i < 50) 2 else if (i < 150) 1 else 0
            )
        }
        val sysQueue = sysTracks.mapIndexed { idx, t ->
            QueueItem(
                queueId = 1000L + idx,
                queuePosition = idx,
                sourcePlaylistId = "pl_merged",
                isCurrent = idx == 0,
                track = t,
                tier = QueueTier.SYSTEM
            )
        }

        val u1 = QueueItem(1L, 0, null, isCurrent = false, track = Track(id = "yt:u1", sourceId = "u1", title = "User 1", artist = "U"), tier = QueueTier.USER)
        val u2 = QueueItem(2L, 1, null, isCurrent = false, track = sysTracks[500], tier = QueueTier.USER) // also exists in systemQueue!
        val userQueue = listOf(u1, u2)

        // 1. Playing in SYSTEM while USER queue exists -> lookahead prioritizes USER [u1, u2] first!
        val lookaheadFromSystem = TwoTierQueuePlanner.buildExoLookaheadEntries(
            userQueue = userQueue,
            systemQueue = sysQueue,
            userQueueRepeat = false,
            preShuffledSystem = null,
            limit = 5
        )
        assertEquals(5, lookaheadFromSystem.size)
        assertEquals("yt:u1", lookaheadFromSystem[0].track.id)
        assertEquals(StreamHeaderRegistry.MEDIA_TIER_USER, lookaheadFromSystem[0].mediaTier)
        assertEquals("yt:s_500", lookaheadFromSystem[1].track.id)
        assertEquals(StreamHeaderRegistry.MEDIA_TIER_USER, lookaheadFromSystem[1].mediaTier)
        assertEquals(StreamHeaderRegistry.MEDIA_TIER_SYSTEM, lookaheadFromSystem[2].mediaTier)

        // 2. Playing u1 (NOT last track of USER) -> shouldPreShuffleSystemQueue MUST be null
        val userAtFirst = listOf(u1.copy(isCurrent = true), u2.copy(isCurrent = false))
        val sysNoCurrent = sysQueue.map { it.copy(isCurrent = false) }
        assertNull(TwoTierQueuePlanner.shouldPreShuffleSystemQueue(userAtFirst, sysNoCurrent, userQueueRepeat = false))

        // 3. Playing u2 (LAST track of USER) -> shouldPreShuffleSystemQueue triggers with u2!
        val userAtLast = listOf(u1.copy(isCurrent = false), u2.copy(isCurrent = true))
        val trigger = TwoTierQueuePlanner.shouldPreShuffleSystemQueue(userAtLast, sysNoCurrent, userQueueRepeat = false)
        assertNotNull(trigger)
        assertEquals(u2.queueId, trigger!!.queueId)

        // 4. Repeat ON on User Queue -> shouldPreShuffleSystemQueue is null AND lookahead loops USER [u1, u2, ...]
        assertNull(TwoTierQueuePlanner.shouldPreShuffleSystemQueue(userAtLast, sysNoCurrent, userQueueRepeat = true))
        val repeatLookahead = TwoTierQueuePlanner.buildExoLookaheadEntries(
            userQueue = userAtLast,
            systemQueue = sysNoCurrent,
            userQueueRepeat = true,
            preShuffledSystem = null,
            limit = 4
        )
        assertEquals(listOf("yt:u1", "yt:s_500", "yt:u1", "yt:s_500"), repeatLookahead.map { it.track.id })
        assertTrue(repeatLookahead.all { it.mediaTier == StreamHeaderRegistry.MEDIA_TIER_USER })

        // 5. Edge case: while u2 is playing, user appends u3 -> u2 is NO LONGER last track, trigger becomes null!
        val u3 = QueueItem(3L, 2, null, isCurrent = false, track = Track(id = "yt:u3", sourceId = "u3", title = "User 3", artist = "U"), tier = QueueTier.USER)
        val userAppended = listOf(u1.copy(isCurrent = false), u2.copy(isCurrent = true), u3)
        assertNull(TwoTierQueuePlanner.shouldPreShuffleSystemQueue(userAppended, sysNoCurrent, userQueueRepeat = false))

        // Once playback advances to u3 (new last track), pre-shuffle triggers again for u3!
        val userAtNewLast = listOf(u1.copy(isCurrent = false), u2.copy(isCurrent = false), u3.copy(isCurrent = true))
        assertEquals(u3.queueId, TwoTierQueuePlanner.shouldPreShuffleSystemQueue(userAtNewLast, sysNoCurrent, userQueueRepeat = false)?.queueId)

        // 6. Pre-shuffle reuses ShuffleEngine across ALL 5,118 tracks, respects least-played priority, and avoids repeating active last user track at index 0
        val preShuffled = TwoTierQueuePlanner.computePreShuffledSystemTracks(
            systemTracks = sysTracks,
            activeLastUserTrackId = u2.track.id,
            mode = ShuffleMode.LEAST_PLAYED_TIER,
            random = Random(12345L)
        )
        assertEquals(5118, preShuffled.size)
        assertNotEquals(u2.track.id, preShuffled.first().id)
        assertEquals(0, preShuffled.first().userPlayCount) // 0-play tier strictly first
        assertEquals(0, preShuffled.first { it.id == u2.track.id }.userPlayCount) // Original DB playCount preserved (not mutated)

        // 7. When preShuffled is ready on last USER track -> ExoPlayer lookahead emits MEDIA_TIER_PRESHUFFLED_SYSTEM seamlessly!
        val stagedLookahead = TwoTierQueuePlanner.buildExoLookaheadEntries(
            userQueue = userAtLast,
            systemQueue = sysNoCurrent,
            userQueueRepeat = false,
            preShuffledSystem = preShuffled,
            limit = 10
        )
        assertEquals(10, stagedLookahead.size)
        assertTrue(stagedLookahead.all { it.mediaTier == StreamHeaderRegistry.MEDIA_TIER_PRESHUFFLED_SYSTEM })
        assertEquals(preShuffled.take(10).map { it.id }, stagedLookahead.map { it.track.id })
    }

    @Test
    fun appUpdateServiceSemVerAndReleaseAssetParsingWorkAccurately() {
        assertEquals("1.2.0", AppUpdateService.normalizeVersion("v1.2.0"))
        assertEquals("1.10.3", AppUpdateService.normalizeVersion("V1.10.3-beta.1"))

        assertTrue(AppUpdateService.isRemoteVersionNewer("1.1.0", "v1.2.0"))
        assertTrue(AppUpdateService.isRemoteVersionNewer("1.2.0", "1.10.0"))
        assertTrue(AppUpdateService.isRemoteVersionNewer("1.1.0", "2.0"))
        assertFalse(AppUpdateService.isRemoteVersionNewer("1.1.0", "v1.1.0"))
        assertFalse(AppUpdateService.isRemoteVersionNewer("1.2.0", "v1.1.9"))

        val releaseJson = JSONObject(
            """
            {
              "tag_name": "v1.2.0",
              "name": "MUSEEK+ v1.2.0",
              "draft": false,
              "html_url": "https://github.com/pvq-vn/MUSEEK-Plus/releases/tag/v1.2.0",
              "body": "- Sửa lỗi đồng bộ\n- Tối ưu giao diện",
              "published_at": "2026-12-16T10:00:00Z",
              "assets": [
                {
                  "name": "checksums.txt",
                  "browser_download_url": "https://github.com/pvq-vn/MUSEEK-Plus/releases/download/v1.2.0/checksums.txt",
                  "size": 128
                },
                {
                  "name": "MUSEEK-Plus-v1.2.0-android.apk",
                  "browser_download_url": "https://github.com/pvq-vn/MUSEEK-Plus/releases/download/v1.2.0/MUSEEK-Plus-v1.2.0-android.apk",
                  "size": 21500000
                }
              ]
            }
            """.trimIndent()
        )
        val parsedNew = AppUpdateService.parseReleaseIfNewer(releaseJson, "1.1.0")
        assertNotNull(parsedNew)
        assertEquals("1.2.0", parsedNew!!.latestVersion)
        assertEquals("1.1.0", parsedNew.currentVersion)
        assertEquals("MUSEEK-Plus-v1.2.0-android.apk", parsedNew.apkFileName)
        assertEquals("https://github.com/pvq-vn/MUSEEK-Plus/releases/download/v1.2.0/MUSEEK-Plus-v1.2.0-android.apk", parsedNew.apkDownloadUrl)
        assertEquals(21500000L, parsedNew.apkSizeBytes)

        // Same version -> no update
        assertNull(AppUpdateService.parseReleaseIfNewer(releaseJson, "1.2.0"))
        // Draft release -> ignored
        val draftJson = JSONObject(releaseJson.toString()).put("draft", true)
        assertNull(AppUpdateService.parseReleaseIfNewer(draftJson, "1.0.0"))
    }
}
