package com.animo.app.youtube

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Cover the InnerTube response shapes the YouTube layer parses. Fixtures are trimmed copies of real
 * WEB / WEB_REMIX / ANDROID_VR answers (kept small on purpose; the fields asserted are the ones the
 * parsers read).
 */
class YoutubeParsingTest {

    private fun obj(text: String): JsonObject = Json.parseToJsonElement(text).jsonObject

    // ------------------------------------------------------------- search

    @Test
    fun `video search parses id title channel thumbnail and duration`() {
        val root = obj(
            """
            {"contents":{"twoColumnSearchResultsRenderer":{"primaryContents":{"sectionListRenderer":{"contents":[
              {"itemSectionRenderer":{"contents":[
                {"videoRenderer":{
                  "videoId":"rFZHOHl-L8A",
                  "title":{"runs":[{"text":"lofi hip hop radio"},{"text":" 📚 beats to relax/study to"}]},
                  "ownerText":{"runs":[{"text":"Lofi Girl","navigationEndpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow"}}}]},
                  "lengthText":{"simpleText":"1:05:48"},
                  "viewCountText":{"runs":[{"text":"10,278"},{"text":" watching"}]},
                  "publishedTimeText":{"simpleText":"Streamed 2 weeks ago"},
                  "thumbnail":{"thumbnails":[
                    {"url":"https://i.ytimg.com/vi/rFZHOHl-L8A/hqdefault.jpg","width":360,"height":202},
                    {"url":"https://i.ytimg.com/vi/rFZHOHl-L8A/hq720.jpg","width":720,"height":404}
                  ]}
                }},
                {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"abc"}}}}
              ]}}
            ]}}}}}
            """.trimIndent(),
        )

        val videos = YoutubeParsers.parseSearchVideos(root)

        assertEquals(1, videos.size)
        val video = videos.single()
        assertEquals("rFZHOHl-L8A", video.id)
        assertEquals("lofi hip hop radio 📚 beats to relax/study to", video.title)
        assertEquals("Lofi Girl", video.channelName)
        assertEquals("UCSJ4gkVC6NrvII8umztf0Ow", video.channelId)
        assertEquals("1:05:48", video.durationText)
        assertEquals(3948, video.durationSeconds)
        assertEquals("10,278 watching", video.viewsText)
        assertEquals("Streamed 2 weeks ago", video.publishedText)
        assertEquals("https://i.ytimg.com/vi/rFZHOHl-L8A/hq720.jpg", video.thumbnailUrl)
    }

    @Test
    fun `music search keeps song rows and skips playlist rows`() {
        val root = obj(
            """
            {"contents":{"singleColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              {"musicShelfRenderer":{"contents":[
                {"musicResponsiveListItemRenderer":{
                  "flexColumns":[
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Tum Hi Ho"}]}}},
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Song"},{"text":" • "},{"text":"Arijit Singh"},{"text":" • "},{"text":"172M plays"}]}}}
                  ],
                  "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
                    {"url":"https://yt3.googleusercontent.com/art=s120","width":120,"height":120},
                    {"url":"https://yt3.googleusercontent.com/art=s544","width":544,"height":544}
                  ]}}},
                  "playlistItemData":{"videoId":"i7rwetV17n8"}
                }},
                {"musicResponsiveListItemRenderer":{
                  "flexColumns":[
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Tum Hi Ho - Live"}]}}},
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Unofficial Viral Videos • 3.5M views • 5:07"}]}}}
                  ],
                  "thumbnail":{"musicThumbnailRenderer":{"thumbnail":{"thumbnails":[
                    {"url":"https://i.ytimg.com/vi/r9NPYwy8zTs/hqdefault.jpg","width":400,"height":225}
                  ]}}},
                  "playlistItemData":{"videoId":"r9NPYwy8zTs"}
                }},
                {"musicResponsiveListItemRenderer":{
                  "flexColumns":[
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Arijit Singh Revisited"}]}}},
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Playlist"}]}}}
                  ],
                  "navigationEndpoint":{"browseEndpoint":{"browseId":"VLPL123"}}
                }},
                {"musicResponsiveListItemRenderer":{
                  "flexColumns":[
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Duplicate"}]}}},
                    {"musicResponsiveListItemFlexColumnRenderer":{"text":{"runs":[{"text":"Artist • 1M views"}]}}}
                  ],
                  "playlistItemData":{"videoId":"r9NPYwy8zTs"}
                }}
              ]}}
            ]}}}}]}}}
            """.trimIndent(),
        )

        val songs = YoutubeParsers.parseMusicSearch(root)

        assertEquals(2, songs.size)
        val first = songs[0]
        assertEquals("i7rwetV17n8", first.id)
        assertEquals("Tum Hi Ho", first.title)
        assertEquals("Arijit Singh", first.channelName)
        assertEquals("172M plays", first.viewsText)
        assertNull(first.durationText)
        assertEquals("https://yt3.googleusercontent.com/art=s544", first.thumbnailUrl)

        val second = songs[1]
        assertEquals("r9NPYwy8zTs", second.id)
        assertEquals("Unofficial Viral Videos", second.channelName)
        assertEquals("3.5M views", second.viewsText)
        assertEquals("5:07", second.durationText)
        assertEquals(307, second.durationSeconds)
    }

    @Test
    fun `channel search parses handle subscribers and video count`() {
        val root = obj(
            """
            {"contents":{"sectionListRenderer":{"contents":[{"itemSectionRenderer":{"contents":[
              {"channelRenderer":{
                "channelId":"UCSJ4gkVC6NrvII8umztf0Ow",
                "title":{"simpleText":"Lofi Girl"},
                "navigationEndpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow","canonicalBaseUrl":"/@LofiGirl"}},
                "thumbnail":{"thumbnails":[{"url":"https://yt3.ggpht.com/a=s176","width":176,"height":176}]},
                "subscriberCountText":{"simpleText":"15.8M subscribers"},
                "videoCountText":{"simpleText":"503 videos"},
                "descriptionSnippet":{"runs":[{"text":"Lofi House is now available!"}]}
              }}
            ]}}]}}}
            """.trimIndent(),
        )

        val channels = YoutubeParsers.parseSearchChannels(root)

        assertEquals(1, channels.size)
        val channel = channels.single()
        assertEquals("UCSJ4gkVC6NrvII8umztf0Ow", channel.id)
        assertEquals("Lofi Girl", channel.title)
        assertEquals("@LofiGirl", channel.handle)
        assertEquals("15.8M subscribers", channel.subscribersText)
        assertEquals("503 videos", channel.videoCountText)
        assertEquals("Lofi House is now available!", channel.description)
    }

    // ------------------------------------------------------------- channel

    @Test
    fun `resolved channel id is read from the endpoint`() {
        val root = obj(
            """
            {"responseContext":{},"endpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow","canonicalBaseUrl":null}}}
            """.trimIndent(),
        )
        assertEquals("UCSJ4gkVC6NrvII8umztf0Ow", YoutubeParsers.parseResolvedChannelId(root))
    }

    @Test
    fun `channel browse parses metadata from channelMetadataRenderer and header`() {
        val root = obj(
            """
            {"metadata":{"channelMetadataRenderer":{
               "title":"Lofi Girl",
               "externalId":"UCSJ4gkVC6NrvII8umztf0Ow",
               "channelUrl":"https://www.youtube.com/channel/UCSJ4gkVC6NrvII8umztf0Ow",
               "vanityChannelUrl":"http://www.youtube.com/@LofiGirl",
               "description":"Lofi House is now available!",
               "avatar":{"thumbnails":[
                 {"url":"https://yt3.googleusercontent.com/a=s900","width":900,"height":900}
               ]}
            }},
            "header":{"pageHeaderViewModel":{
               "metadata":{"contentMetadataViewModel":{"metadataRows":[
                 {"metadataParts":[{"text":{"content":"@LofiGirl"}}]},
                 {"metadataParts":[{"text":{"content":"15.8M subscribers"}},{"text":{"content":"503 videos"}}]}
               ]}}
            }}}
            """.trimIndent(),
        )

        val channel = YoutubeParsers.parseChannel(root)

        assertNotNull(channel)
        channel!!
        assertEquals("UCSJ4gkVC6NrvII8umztf0Ow", channel.id)
        assertEquals("Lofi Girl", channel.title)
        assertEquals("@LofiGirl", channel.handle)
        assertEquals("15.8M subscribers", channel.subscribersText)
        assertEquals("503 videos", channel.videoCountText)
        assertEquals("Lofi House is now available!", channel.description)
        assertEquals("https://yt3.googleusercontent.com/a=s900", channel.thumbnailUrl)
    }

    @Test
    fun `channel videos parses lockups and the continuation token`() {
        val root = obj(
            """
            {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"richGridRenderer":{"contents":[
              {"richItemRenderer":{"content":{"lockupViewModel":{
                "contentId":"inmtIsvuLQ0",
                "contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                "contentImage":{"thumbnailViewModel":{
                  "image":{"sources":[
                    {"url":"https://i.ytimg.com/vi/inmtIsvuLQ0/hq720.jpg","width":360,"height":202},
                    {"url":"https://i.ytimg.com/vi/inmtIsvuLQ0/hq720b.jpg","width":720,"height":404}
                  ]},
                  "overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[
                    {"thumbnailBadgeViewModel":{"text":"1:05:48"}}
                  ]}}]
                }},
                "metadata":{"lockupMetadataViewModel":{
                  "title":{"content":"cozy winter music"},
                  "metadata":{"contentMetadataViewModel":{"metadataRows":[
                    {"metadataParts":[{"text":{"content":"581K views"}},{"text":{"content":"7 days ago"}}]}
                  ]}}
                }}
              }}}},
              {"richItemRenderer":{"content":{"lockupViewModel":{
                "contentId":"short1",
                "contentType":"LOCKUP_CONTENT_TYPE_SHORT",
                "metadata":{"lockupMetadataViewModel":{"title":{"content":"a short"}}}
              }}}},
              {"continuationItemRenderer":{"trigger":"CONTINUATION_TRIGGER_ON_ITEM_SHOWN",
                "continuationEndpoint":{"continuationCommand":{"token":"NEXT_TOKEN"}}}}
            ]}}}}]}}}
            """.trimIndent(),
        )

        val page = YoutubeParsers.parseChannelVideos(root)

        assertEquals(1, page.items.size)
        val video = page.items.single()
        assertEquals("inmtIsvuLQ0", video.id)
        assertEquals("cozy winter music", video.title)
        assertEquals("1:05:48", video.durationText)
        assertEquals(3948, video.durationSeconds)
        assertEquals("581K views", video.viewsText)
        assertEquals("7 days ago", video.publishedText)
        assertEquals("https://i.ytimg.com/vi/inmtIsvuLQ0/hq720b.jpg", video.thumbnailUrl)
        assertEquals("NEXT_TOKEN", page.nextToken)
    }

    // ------------------------------------------------------------- player

    @Test
    fun `player response parses formats metadata and live flag`() {
        val root = obj(
            """
            {"playabilityStatus":{"status":"OK"},
             "videoDetails":{
               "videoId":"dQw4w9WgXcQ",
               "title":"Rick Astley - Never Gonna Give You Up",
               "author":"Rick Astley",
               "channelId":"UCuAXFkgsw1L7xaCfnd5JJOw",
               "lengthSeconds":"213",
               "isLiveContent":false,
               "thumbnail":{"thumbnails":[
                 {"url":"https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg?sqp=1","width":480,"height":360}
               ]}
             },
             "streamingData":{
               "formats":[
                 {"itag":18,"url":"https://rr1.googlevideo.com/videoplayback?itag=18","mimeType":"video/mp4; codecs=\"avc1.42001E, mp4a.40.2\"","qualityLabel":"360p","width":640,"height":360,"fps":25,"bitrate":500000,"averageBitrate":420000}
               ],
               "adaptiveFormats":[
                 {"itag":137,"url":"https://rr1.googlevideo.com/videoplayback?itag=137","mimeType":"video/mp4; codecs=\"avc1.640028\"","qualityLabel":"1080p","width":1920,"height":1080,"fps":25,"averageBitrate":3038377},
                 {"itag":248,"url":"https://rr1.googlevideo.com/videoplayback?itag=248","mimeType":"video/webm; codecs=\"vp9\"","qualityLabel":"1080p","width":1920,"height":1080,"fps":25,"averageBitrate":1158339},
                 {"itag":136,"url":"https://rr1.googlevideo.com/videoplayback?itag=136","mimeType":"video/mp4; codecs=\"avc1.4D401F\"","qualityLabel":"720p","width":1280,"height":720,"fps":25,"averageBitrate":993461},
                 {"itag":140,"url":"https://rr1.googlevideo.com/videoplayback?itag=140","mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","averageBitrate":129502},
                 {"itag":251,"url":"https://rr1.googlevideo.com/videoplayback?itag=251","mimeType":"audio/webm; codecs=\"opus\"","averageBitrate":128930},
                 {"itag":999,"mimeType":"video/mp4","qualityLabel":"144p","height":144}
               ]
             }}
            """.trimIndent(),
        )

        val info = YoutubeParsers.parsePlayer(root, "fallback")

        assertEquals("dQw4w9WgXcQ", info.videoId)
        assertEquals("Rick Astley - Never Gonna Give You Up", info.title)
        assertEquals("Rick Astley", info.author)
        assertEquals("UCuAXFkgsw1L7xaCfnd5JJOw", info.channelId)
        assertEquals(213, info.lengthSeconds)
        assertFalse(info.isLive)
        assertEquals(6, info.formats.size)
        assertTrue(info.formats.none { it.itag == 999 })
        assertEquals(1, info.progressiveFormats.size)
        assertEquals(3, info.videoOnlyFormats.size)
        assertEquals(2, info.audioFormats.size)
    }

    @Test
    fun `watch page player response is extracted and ciphered formats keep their metadata`() {
        val html = """
            <html><head><script>var ytInitialPlayerResponse = {"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"lTRiuFIWV54","title":"1 A.M Study Session","author":"Lofi Girl","lengthSeconds":"3674"},"streamingData":{"adaptiveFormats":[{"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\"","qualityLabel":"1080p","height":1080,"width":1920,"signatureCipher":"s=abc&sp=sig&url=https%3A%2F%2Frr1.googlevideo.com%2Fvideoplayback%3Fitag%3D137"},{"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","signatureCipher":"s=def&sp=sig&url=https%3A%2F%2Frr1.googlevideo.com%2Fvideoplayback%3Fitag%3D140"}]}};</script></head></html>
        """.trimIndent()
        val root = YoutubeParsers.extractPlayerResponse(html)
        assertNotNull(root)
        val info = YoutubeParsers.parsePlayer(root!!, "lTRiuFIWV54", allowCiphered = true)
        assertEquals("1 A.M Study Session", info.title)
        assertEquals(3674, info.lengthSeconds)
        assertEquals(2, info.formats.size)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=137", info.formats[0].url)
        assertTrue(info.formats[0].videoOnly)
        assertEquals(1080, info.formats[0].height)
    }

    @Test
    fun `captured signed urls replace the ciphered placeholders by itag`() {
        val info = sampleInfo()
        val merged = YoutubeParsers.mergeCapturedUrls(
            info,
            mapOf(
                136 to CapturedUrl("https://rr1.googlevideo.com/videoplayback?itag=136&sig=s", "video/mp4"),
                140 to CapturedUrl("https://rr1.googlevideo.com/videoplayback?itag=140&sig=a", "audio/mp4"),
            ),
        )
        assertEquals(listOf(136, 140), merged.formats.map { it.itag })
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=136&sig=s", merged.formats[0].url)
        val playback = merged.playback(height = 720, audioOnly = false)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=136&sig=s", playback?.videoUrl)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140&sig=a", playback?.audioUrl)
        assertEquals(listOf(720), merged.qualities.map { it.height })
    }

    @Test
    fun `unknown captured itags are synthesized from the known itag table`() {
        val info = YoutubeStreamInfo(videoId = "v", title = "Song", author = "Artist")
        val synthesized = YoutubeParsers.mergeCapturedUrls(
            info,
            mapOf(
                18 to CapturedUrl("https://rr1.googlevideo.com/videoplayback?itag=18&sig=1", "video/mp4"),
            ),
        )
        val format = synthesized.formats.single()
        assertEquals(360, format.height)
        assertFalse(format.videoOnly)
        assertFalse(format.audioOnly)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=18&sig=1", format.url)
    }

    @Test
    fun `unplayable player response throws with the reason`() {
        val root = obj("""{"playabilityStatus":{"status":"ERROR","reason":"This video is unavailable"}}""")
        val error = runCatching { YoutubeParsers.parsePlayer(root, "x") }.exceptionOrNull()
        assertTrue(error is YoutubeException)
        assertEquals("This video is unavailable", error?.message)
    }

    // ------------------------------------------------------------- selection

    private fun sampleInfo(
        audio: Boolean = true,
        includeLength: Boolean = true,
    ): YoutubeStreamInfo {
        val formats = buildList {
            add(format(18, "video/mp4", 360, muxed = true))
            add(format(136, "video/mp4", 720))
            add(format(137, "video/mp4", 1080))
            add(format(248, "video/webm", 1080))
            if (audio) {
                add(format(140, "audio/mp4", null, audio = true, bitrate = 129502))
                add(format(251, "audio/webm", null, audio = true, bitrate = 128930))
            }
        }
        return YoutubeStreamInfo(
            videoId = "v",
            title = "t",
            author = "a",
            lengthSeconds = if (includeLength) 100 else 0,
            formats = formats,
        )
    }

    private fun format(
        itag: Int,
        mime: String,
        height: Int?,
        muxed: Boolean = false,
        audio: Boolean = false,
        bitrate: Int = 1_000_000,
    ) = YoutubeFormat(
        itag = itag,
        url = "https://cdn/$itag",
        mimeType = mime,
        height = height,
        qualityLabel = height?.let { "${it}p" },
        bitrate = bitrate,
        audioOnly = audio,
        videoOnly = !muxed && !audio,
    )

    @Test
    fun `qualities are listed highest first and default caps at 720p`() {
        val info = sampleInfo()
        val qualities = info.qualities
        assertEquals(listOf(1080, 720, 360), qualities.map { it.height })
        assertTrue(qualities.first { it.height == 1080 }.usesMerge)
        assertTrue(qualities.first { it.height == 720 }.usesMerge)
        assertFalse(qualities.first { it.height == 360 }.usesMerge)
        assertEquals(720, info.defaultQuality()?.height)
    }

    @Test
    fun `default playback merges the best avc video with m4a audio`() {
        val info = sampleInfo()
        val playback = info.playback(height = null, audioOnly = false)
        assertNotNull(playback)
        assertEquals("https://cdn/136", playback?.videoUrl)
        assertEquals("https://cdn/140", playback?.audioUrl)
        assertFalse(playback!!.isAudioOnly)
    }

    @Test
    fun `progressive height plays without a merged audio track`() {
        val playback = sampleInfo().playback(height = 360, audioOnly = false)
        assertEquals("https://cdn/18", playback?.videoUrl)
        assertEquals(null, playback?.audioUrl)
    }

    @Test
    fun `music mode uses the best m4a audio track`() {
        val playback = sampleInfo().playback(height = 720, audioOnly = true)
        assertNotNull(playback)
        assertEquals(null, playback?.videoUrl)
        assertEquals("https://cdn/140", playback?.audioUrl)
        assertTrue(playback!!.isAudioOnly)
    }

    @Test
    fun `music mode falls back to video when there is no audio-only format`() {
        val playback = sampleInfo(audio = false).playback(height = null, audioOnly = true)
        assertNotNull(playback)
        assertNotNull(playback?.videoUrl)
        assertFalse(playback!!.isAudioOnly)
    }

    @Test
    fun `live stream prefers its hls manifest over adaptive segments`() {
        val live = sampleInfo().copy(isLive = true, hlsUrl = "https://manifest/live.m3u8")
        assertEquals(YoutubePlayback(hlsUrl = "https://manifest/live.m3u8"), live.playback(720, false))
        assertEquals(YoutubePlayback(hlsUrl = "https://manifest/live.m3u8"), live.playback(null, true))
    }

    @Test
    fun `hls is used when no progressive format is offered`() {
        val info = YoutubeStreamInfo(
            videoId = "live",
            title = "live",
            author = "a",
            isLive = true,
            hlsUrl = "https://manifest/live.m3u8",
            formats = emptyList(),
        )
        val playback = info.playback(height = null, audioOnly = false)
        assertEquals(YoutubePlayback(hlsUrl = "https://manifest/live.m3u8"), playback)
        assertEquals(YoutubePlayback(hlsUrl = "https://manifest/live.m3u8"), info.playback(null, true))
    }

    @Test
    fun `visionos player response with adaptive-only formats merges video and audio`() {
        val root = obj(
            """
            {
              "playabilityStatus":{"status":"OK"},
              "videoDetails":{"videoId":"lTRiuFIWV54","title":"1 A.M Study Session","author":"Lofi Girl","lengthSeconds":"3674"},
              "streamingData":{"adaptiveFormats":[
                {"itag":137,"mimeType":"video/mp4; codecs=\"avc1.640028\"","width":1920,"height":1080,
                 "qualityLabel":"1080p","bitrate":2500000,"url":"https://rr1.googlevideo.com/videoplayback?itag=137&sig=v"},
                {"itag":136,"mimeType":"video/mp4; codecs=\"avc1.4D401F\"","width":1280,"height":720,
                 "qualityLabel":"720p","bitrate":1200000,"url":"https://rr1.googlevideo.com/videoplayback?itag=136&sig=v"},
                {"itag":140,"mimeType":"audio/mp4; codecs=\"mp4a.40.2\"","bitrate":129000,
                 "url":"https://rr1.googlevideo.com/videoplayback?itag=140&sig=a"}
              ]}
            }
            """.trimIndent(),
        )
        val info = YoutubeParsers.parsePlayer(root, "lTRiuFIWV54")
        assertEquals("1 A.M Study Session", info.title)
        assertEquals(3674, info.lengthSeconds)
        assertEquals(listOf(1080, 720), info.qualities.map { it.height })
        assertTrue(info.qualities.all { it.usesMerge })

        val video = info.playback(height = null, audioOnly = false)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=136&sig=v", video?.videoUrl)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140&sig=a", video?.audioUrl)

        val audio = info.playback(height = null, audioOnly = true)
        assertTrue(audio!!.isAudioOnly)
        assertEquals("https://rr1.googlevideo.com/videoplayback?itag=140&sig=a", audio.audioUrl)
    }

    @Test
    fun `visitor id picks the longest value from the watch page`() {
        val html = """<script>var a={"VISITOR_DATA":"short"};var b={"VISITOR_DATA":"CgtFRTVmMlBDdkQ4VSjVwb3ZBjIKCgJCRBIEGgAgKEgB"};</script>"""
        assertEquals(
            "CgtFRTVmMlBDdkQ4VSjVwb3ZBjIKCgJCRBIEGgAgKEgB",
            YoutubeParsers.extractVisitorData(html),
        )
        assertNull(YoutubeParsers.extractVisitorData("<html></html>"))
    }

    // ------------------------------------------------------------- related

    @Test
    fun `next response parses lockup related videos with channel and duration`() {
        val root = obj(
            """
            {"contents":{"twoColumnWatchNextResults":{"secondaryResults":{"secondaryResults":{"results":[
              {"lockupViewModel":{
                "contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                "contentId":"OWwjlasFFAI",
                "contentImage":{"thumbnailViewModel":{"image":{"sources":[
                  {"url":"https://i.ytimg.com/vi/OWwjlasFFAI/hqdefault.jpg","width":336,"height":188}
                ]},"overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[
                  {"thumbnailBadgeViewModel":{"text":"3:58"}}
                ]}}]}},
                "metadata":{"lockupMetadataViewModel":{
                  "title":{"content":"Lofi Hip Hop Radio ~ Relaxing Lofi Beats"},
                  "image":{"decoratedAvatarViewModel":{"avatar":{"avatarViewModel":{"image":{"sources":[
                    {"url":"https://yt3.ggpht.com/avatar=s68","width":68,"height":68}
                  ]}},"rendererContext":{"commandContext":{"onTap":{"innertubeCommand":{"browseEndpoint":{"browseId":"UCvdK6SMXFU90d1k4JsOvUDg"}}}}}}}},
                  "metadata":{"contentMetadataViewModel":{"metadataRows":[
                    {"metadataParts":[{"text":{"content":"Everwarm Lofi Music"}}]},
                    {"metadataParts":[
                      {"text":{"content":"106"},"accessibilityLabel":"106 views"},
                      {"text":{"content":"3w ago"}}
                    ]}
                  ]}}
                }}
              }},
              {"compactVideoRenderer":{
                "videoId":"compact1",
                "title":{"simpleText":"Another related"},
                "shortBylineText":{"runs":[{"text":"Other Channel","navigationEndpoint":{"browseEndpoint":{"browseId":"UCother"}}}]},
                "lengthText":{"simpleText":"1:00:00"},
                "shortViewCountText":{"simpleText":"2.1M views"},
                "publishedTimeText":{"simpleText":"1 month ago"},
                "thumbnail":{"thumbnails":[{"url":"https://i.ytimg.com/vi/compact1/hq720.jpg","width":720,"height":404}]}
              }}
            ]}}}}}
            """.trimIndent(),
        )

        val related = YoutubeParsers.parseRelated(root)

        assertEquals(2, related.size)
        val lockup = related[0]
        assertEquals("OWwjlasFFAI", lockup.id)
        assertEquals("Lofi Hip Hop Radio ~ Relaxing Lofi Beats", lockup.title)
        assertEquals("Everwarm Lofi Music", lockup.channelName)
        assertEquals("UCvdK6SMXFU90d1k4JsOvUDg", lockup.channelId)
        assertEquals("3:58", lockup.durationText)
        assertEquals(238, lockup.durationSeconds)
        assertEquals("106 views", lockup.viewsText)
        assertEquals("3w ago", lockup.publishedText)
        assertEquals("https://i.ytimg.com/vi/OWwjlasFFAI/hqdefault.jpg", lockup.thumbnailUrl)

        val compact = related[1]
        assertEquals("compact1", compact.id)
        assertEquals("Another related", compact.title)
        assertEquals("Other Channel", compact.channelName)
        assertEquals("UCother", compact.channelId)
        assertEquals("1:00:00", compact.durationText)
        assertEquals("2.1M views", compact.viewsText)
    }

    @Test
    fun `watch progress marks resumable and finished entries`() {
        val video = YoutubeVideo(id = "v1", title = "One", channelName = "Ch")
        val resumable = YoutubeWatchProgress(video, positionMs = 60_000L, durationMs = 600_000L)
        assertTrue(resumable.resumable)
        assertFalse(resumable.finished)
        assertEquals(0.1f, resumable.fraction, 0.0001f)

        val early = YoutubeWatchProgress(video, positionMs = 2_000L, durationMs = 600_000L)
        assertFalse(early.resumable)

        val finished = YoutubeWatchProgress(video, positionMs = 598_000L, durationMs = 600_000L)
        assertTrue(finished.finished)
        assertFalse(finished.resumable)

        assertEquals("1:05:48", formatYoutubeDuration(3948))
        assertEquals("2:05", formatYoutubeDuration(125))
    }

    // ------------------------------------------------------------- helpers

    @Test
    fun `duration text parses clock formats only`() {
        assertEquals(307, YoutubeParsers.parseDurationSeconds("5:07"))
        assertEquals(3948, YoutubeParsers.parseDurationSeconds("1:05:48"))
        assertEquals(0, YoutubeParsers.parseDurationSeconds("0:00"))
        assertNull(YoutubeParsers.parseDurationSeconds("LIVE"))
        assertNull(YoutubeParsers.parseDurationSeconds(null))
        assertNull(YoutubeParsers.parseDurationSeconds("12"))
    }

    @Test
    fun `channel input normalisation distinguishes links from search names`() {
        assertEquals(
            "https://www.youtube.com/channel/UCSJ4gkVC6NrvII8umztf0Ow",
            YoutubeClient.channelUrlFrom("UCSJ4gkVC6NrvII8umztf0Ow"),
        )
        assertEquals("https://www.youtube.com/@LofiGirl", YoutubeClient.channelUrlFrom("@LofiGirl"))
        assertEquals(
            "https://youtube.com/@LofiGirl/videos",
            YoutubeClient.channelUrlFrom("youtube.com/@LofiGirl/videos"),
        )
        assertEquals(
            "https://www.youtube.com/channel/UCSJ4gkVC6NrvII8umztf0Ow",
            YoutubeClient.channelUrlFrom("https://www.youtube.com/channel/UCSJ4gkVC6NrvII8umztf0Ow"),
        )
        assertNull(YoutubeClient.channelUrlFrom("lofi girl"))
        assertNull(YoutubeClient.channelUrlFrom("   "))
    }

    // ------------------------------------------------------------- suggestions

    @Test
    fun `suggest response keeps trimmed unique string entries capped at ten`() {
        val body = """
            ["lofi",["lofi girl","lofi hip hop"," lofi girl ","","lofi beats",123,"LOFI MIX"],{}]
        """.trimIndent()
        assertEquals(
            listOf("lofi girl", "lofi hip hop", "lofi beats", "LOFI MIX"),
            YoutubeParsers.parseSuggestions(body),
        )

        val many = (1..12).joinToString(",", prefix = "[\"q\",[", postfix = "],{}]") { "\"s$it\"" }
        val parsed = YoutubeParsers.parseSuggestions(many)
        assertEquals(10, parsed.size)
        assertEquals("s1", parsed.first())
        assertEquals("s10", parsed.last())
    }

    @Test
    fun `suggest parser tolerates malformed bodies`() {
        assertTrue(YoutubeParsers.parseSuggestions("").isEmpty())
        assertTrue(YoutubeParsers.parseSuggestions("not json").isEmpty())
        assertTrue(YoutubeParsers.parseSuggestions("{\"a\":1}").isEmpty())
        assertTrue(YoutubeParsers.parseSuggestions("[\"q\"]").isEmpty())
        assertTrue(YoutubeParsers.parseSuggestions("[\"q\",\"not a list\"]").isEmpty())
    }

    // ------------------------------------------------------------- channel tabs

    @Test
    fun `channel tab params are read from tabRenderer and chip entries`() {
        val root = obj(
            """
            {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[
              {"tabRenderer":{
                "title":{"simpleText":"Home"},
                "endpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow","params":"HOME_PARAMS"}}
              }},
              {"tabRenderer":{
                "title":{"simpleText":"Videos"},
                "endpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow","params":"EgZ2aWRlb3PyBgQKAjoA"}}
              }},
              {"tabRenderer":{
                "title":{"simpleText":"Live"},
                "endpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow","params":"LIVE_PARAMS"}}
              }},
              {"tabRenderer":{"title":{"simpleText":"Shorts"},"endpoint":{"browseEndpoint":{"params":"SHORTS_PARAMS"}}}},
              {"tabRenderer":{
                "title":{"runs":[{"text":"Playlists"}]},
                "endpoint":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow","params":"PLAYLISTS_PARAMS"}}
              }}
            ]}}}
            """.trimIndent(),
        )

        val params = YoutubeParsers.parseChannelTabParams(root)

        assertEquals("HOME_PARAMS", params[YoutubeChannelTab.HOME])
        assertEquals(YoutubeClient.VIDEOS_TAB, params[YoutubeChannelTab.VIDEOS])
        assertEquals("LIVE_PARAMS", params[YoutubeChannelTab.LIVE])
        assertEquals("PLAYLISTS_PARAMS", params[YoutubeChannelTab.PLAYLISTS])

        val chips = obj(
            """
            {"chipCloud":{"chips":[
              {"chipCloudChipRenderer":{
                "text":{"simpleText":"Latest"},
                "navigationEndpoint":{"browseEndpoint":{"params":"LATEST_PARAMS"}}
              }},
              {"chipCloudChipRenderer":{
                "text":{"simpleText":"Live"},
                "navigationEndpoint":{"browseEndpoint":{"params":"CHIP_LIVE"}}
              }}
            ]}}
            """.trimIndent(),
        )
        val chipParams = YoutubeParsers.parseChannelTabParams(chips)
        assertEquals(1, chipParams.size)
        assertEquals("CHIP_LIVE", chipParams[YoutubeChannelTab.LIVE])
    }

    @Test
    fun `playlist lockups parse id title thumbnail count channel and strip VL prefix`() {
        val root = obj(
            """
            {"contents":{"richGridRenderer":{"contents":[
              {"richItemRenderer":{"content":{"lockupViewModel":{
                "contentId":"VLPLabc123",
                "contentType":"LOCKUP_CONTENT_TYPE_PLAYLIST",
                "contentImage":{"thumbnailViewModel":{"image":{"sources":[
                  {"url":"https://i.ytimg.com/vi/x/hqdefault.jpg","width":360,"height":202},
                  {"url":"https://i.ytimg.com/vi/x/hq720.jpg","width":720,"height":404}
                ]}}},
                "metadata":{"lockupMetadataViewModel":{
                  "title":{"content":"Cozy Playlist"},
                  "image":{"decoratedAvatarViewModel":{"rendererContext":{"commandContext":{"onTap":{
                    "innertubeCommand":{"browseEndpoint":{"browseId":"UCSJ4gkVC6NrvII8umztf0Ow"}}
                  }}}}},
                  "metadata":{"contentMetadataViewModel":{"metadataRows":[
                    {"metadataParts":[{"text":{"content":"Lofi Girl"}}]},
                    {"metadataParts":[{"text":{"content":"Playlist"}},{"text":{"content":"24 videos"}}]}
                  ]}}
                }},
                "rendererContext":{"commandContext":{"onTap":{
                  "innertubeCommand":{"browseEndpoint":{"browseId":"VLPLabc123"}}
                }}}
              }}}},
              {"richItemRenderer":{"content":{"lockupViewModel":{
                "contentId":"video1",
                "contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                "metadata":{"lockupMetadataViewModel":{"title":{"content":"Not a playlist"}}}
              }}}}
            ]}}}
            """.trimIndent(),
        )

        val playlists = YoutubeParsers.parsePlaylistLockups(root)

        assertEquals(1, playlists.size)
        val playlist = playlists.single()
        assertEquals("PLabc123", playlist.id)
        assertEquals("Cozy Playlist", playlist.title)
        assertEquals("https://i.ytimg.com/vi/x/hq720.jpg", playlist.thumbnailUrl)
        assertEquals("24 videos", playlist.videoCountText)
        assertEquals("Lofi Girl", playlist.channelName)
        assertEquals("UCSJ4gkVC6NrvII8umztf0Ow", playlist.channelId)
    }

    @Test
    fun `playlist browse parses lockup and playlistVideoRenderer rows plus continuation`() {
        val root = obj(
            """
            {"contents":{"twoColumnBrowseResultsRenderer":{"tabs":[{"tabRenderer":{"content":{"sectionListRenderer":{"contents":[
              {"playlistVideoListRenderer":{"contents":[
                {"playlistVideoRenderer":{
                  "videoId":"v1",
                  "title":{"runs":[{"text":"Song One"}]},
                  "lengthText":{"simpleText":"3:45"},
                  "thumbnail":{"thumbnails":[
                    {"url":"https://i.ytimg.com/vi/v1/hqdefault.jpg","width":360,"height":202}
                  ]},
                  "shortBylineText":{"runs":[{"text":"Artist","navigationEndpoint":{"browseEndpoint":{"browseId":"UCartist"}}}]}
                }},
                {"lockupViewModel":{
                  "contentType":"LOCKUP_CONTENT_TYPE_VIDEO",
                  "contentId":"v2",
                  "contentImage":{"thumbnailViewModel":{"image":{"sources":[
                    {"url":"https://i.ytimg.com/vi/v2/hqdefault.jpg","width":360,"height":202}
                  ]},"overlays":[{"thumbnailBottomOverlayViewModel":{"badges":[
                    {"thumbnailBadgeViewModel":{"text":"2:10"}}
                  ]}}]}},
                  "metadata":{"lockupMetadataViewModel":{
                    "title":{"content":"Song Two"},
                    "metadata":{"contentMetadataViewModel":{"metadataRows":[
                      {"metadataParts":[{"text":{"content":"53 views"}}]}
                    ]}}
                  }}
                }},
                {"continuationItemRenderer":{"continuationEndpoint":{"continuationCommand":{"token":"PLAYLIST_NEXT"}}}}
              ]}}
            ]}}}}]}}}
            """.trimIndent(),
        )

        val page = YoutubeParsers.parsePlaylistVideos(root)

        assertEquals(setOf("v1", "v2"), page.items.map { it.id }.toSet())
        val first = page.items.first { it.id == "v1" }
        assertEquals("Song One", first.title)
        assertEquals("Artist", first.channelName)
        assertEquals("UCartist", first.channelId)
        assertEquals("3:45", first.durationText)
        assertEquals(225, first.durationSeconds)
        val second = page.items.first { it.id == "v2" }
        assertEquals("Song Two", second.title)
        assertEquals("2:10", second.durationText)
        assertEquals(130, second.durationSeconds)
        assertEquals("53 views", second.viewsText)
        assertEquals("PLAYLIST_NEXT", page.nextToken)
    }

    // ------------------------------------------------------------- captions

    @Test
    fun `player response parses caption tracks including asr and runs names`() {
        val root = obj(
            """
            {"playabilityStatus":{"status":"OK"},
             "videoDetails":{"videoId":"abc","title":"Title","author":"Author","lengthSeconds":"60"},
             "captions":{"playerCaptionsTracklistRenderer":{"captionTracks":[
               {"baseUrl":"https://www.youtube.com/api/timedtext?v=abc&lang=en&fmt=srv3",
                "name":{"simpleText":"English"},"vssId":".en","languageCode":"en","kind":"asr"},
               {"baseUrl":"https://www.youtube.com/api/timedtext?v=abc&lang=hi",
                "name":{"runs":[{"text":"Hindi"},{"text":" (auto)"}]},"vssId":"a.hi","languageCode":"hi"},
               {"name":{"simpleText":"No url"},"languageCode":"fr"}
             ]}}}
            """.trimIndent(),
        )

        val info = YoutubeParsers.parsePlayer(root, "abc")

        assertEquals(2, info.captionTracks.size)
        val english = info.captionTracks[0]
        assertEquals("https://www.youtube.com/api/timedtext?v=abc&lang=en&fmt=srv3", english.url)
        assertEquals("English", english.name)
        assertEquals("en", english.languageCode)
        assertTrue(english.autoGenerated)
        assertEquals(".en", english.vssId)

        val hindi = info.captionTracks[1]
        assertEquals("Hindi (auto)", hindi.name)
        assertEquals("hi", hindi.languageCode)
        assertFalse(hindi.autoGenerated)
    }

    @Test
    fun `player without captions has no tracks`() {
        val root = obj(
            """
            {"playabilityStatus":{"status":"OK"},"videoDetails":{"videoId":"abc","title":"T","author":"A"}}
            """.trimIndent(),
        )
        assertTrue(YoutubeParsers.parsePlayer(root, "abc").captionTracks.isEmpty())
    }

    @Test
    fun `json3 captions join segs skip empty events and sort by start`() {
        val body = """
            {"wireMagic":"pb3","events":[
              {"tStartMs":2500,"dDurationMs":3000,"segs":[{"utf8":"world\n"}]},
              {"tStartMs":0,"dDurationMs":2500,"segs":[{"utf8":"hello"}]},
              {"tStartMs":4000,"aAppend":1,"segs":[{"utf8":"\n"}]},
              {"tStartMs":1000},
              {"tStartMs":6000,"dDurationMs":1500,"segs":[{"utf8":"line one"},{"utf8":" two\n"}]},
              {"tStartMs":8000,"segs":[{"utf8":"no duration"}]}
            ]}
        """.trimIndent()

        val cues = YoutubeParsers.parseCaptionJson3(body)

        assertEquals(4, cues.size)
        assertEquals(YoutubeCaptionCue(0, 2500, "hello"), cues[0])
        assertEquals(YoutubeCaptionCue(2500, 5500, "world"), cues[1])
        assertEquals(YoutubeCaptionCue(6000, 7500, "line one two"), cues[2])
        assertEquals(YoutubeCaptionCue(8000, 8000, "no duration"), cues[3])
        assertTrue(YoutubeParsers.parseCaptionJson3("not json").isEmpty())
        assertTrue(YoutubeParsers.parseCaptionJson3("{\"events\":[]}").isEmpty())
    }
}
