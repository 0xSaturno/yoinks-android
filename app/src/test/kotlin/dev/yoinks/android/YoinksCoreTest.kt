package dev.yoinks.android

import dev.yoinks.android.core.DownloadChoice
import dev.yoinks.android.core.ExtractedImage
import dev.yoinks.android.core.ImageExtractor
import dev.yoinks.android.core.InstagramWebExtractor
import dev.yoinks.android.core.MediaProbeCoordinator
import dev.yoinks.android.core.YtDlpEngine
import dev.yoinks.android.core.YtDlpRawFormat
import dev.yoinks.android.core.YtDlpRawVideoInfo
import dev.yoinks.android.core.detectPlatform
import dev.yoinks.android.core.extractFirstUrl
import dev.yoinks.android.core.formatBytes
import dev.yoinks.android.core.formatDuration
import dev.yoinks.android.core.formatSpeed
import dev.yoinks.android.core.isProbablyUrl
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YoinksCoreTest {

    @Test
    fun detectPlatformAndExtractSharedUrls() {
        assertEquals("YouTube", detectPlatform("https://youtu.be/dQw4w9WgXcQ").label)
        assertEquals("Instagram", detectPlatform("https://www.instagram.com/p/C9abc123/").label)
        assertEquals("X / Twitter", detectPlatform("https://x.com/user/status/123456").label)
        assertEquals("TikTok", detectPlatform("https://vm.tiktok.com/ZM12345/").label)
        assertEquals("Reddit", detectPlatform("https://www.reddit.com/r/pics/comments/abc/title/").label)

        assertTrue(isProbablyUrl("https://instagram.com/p/abc123/"))
        assertFalse(isProbablyUrl("not a url"))
        assertFalse(isProbablyUrl("ftp://example.com/file"))

        assertEquals(
            "https://www.instagram.com/p/C9abc123/",
            extractFirstUrl("Check out this post! https://www.instagram.com/p/C9abc123/."),
        )
    }

    @Test
    fun formattingMatchesYoinksCli() {
        assertEquals("512 B", formatBytes(512))
        assertEquals("3.3 MB", formatBytes((3.3 * 1024 * 1024).toLong()))
        assertEquals("80 MB", formatBytes(80L * 1024 * 1024))
        assertEquals("3:33", formatDuration(213.0))
        assertEquals("1:05:09", formatDuration(3909.0))
        assertEquals("4.2 MB/s", formatSpeed(4.2 * 1024 * 1024))
    }

    @Test
    fun ytDlpBuildChoicesDeduplicatesAndAddsAudioAndThumbnail() {
        val raw = YtDlpRawVideoInfo(
            title = "Test Video",
            thumbnail = "https://i.ytimg.com/vi/abc/maxresdefault.jpg",
            formats = listOf(
                YtDlpRawFormat(formatId = "137", ext = "mp4", vcodec = "avc1", acodec = "none", height = 1080, tbr = 4000.0, filesize = 40_000_000),
                YtDlpRawFormat(formatId = "248", ext = "webm", vcodec = "vp9", acodec = "none", height = 1080, tbr = 4500.0, filesize = 35_000_000),
                YtDlpRawFormat(formatId = "22", ext = "mp4", vcodec = "avc1", acodec = "mp4a", height = 720, tbr = 1500.0, filesize = 15_000_000),
                YtDlpRawFormat(formatId = "140", ext = "m4a", vcodec = "none", acodec = "mp4a", abr = 128.0, filesize = 3_000_000),
            ),
        )

        val choices = YtDlpEngine.buildChoices(raw)
        assertEquals(4, choices.size)
        assertTrue(choices[0] is DownloadChoice.YtDlpVideo)
        assertTrue(choices[0].label.startsWith("1080p · mp4"))
        assertTrue(choices[1] is DownloadChoice.YtDlpVideo)
        assertTrue(choices[1].label.startsWith("720p · mp4"))
        assertTrue(choices[2] is DownloadChoice.YtDlpAudio)
        assertTrue(choices[2].label.startsWith("audio only · mp3"))
        assertTrue(choices[3] is DownloadChoice.SingleImage)
        assertEquals("thumbnail · jpg", choices[3].label)
    }

    @Test
    fun instagramCarouselGraphQlParsingExtractsAllSlides() {
        val sampleJson = """
            {
              "data": {
                "xdt_shortcode_media": {
                  "owner": { "username": "pablostanley" },
                  "edge_media_to_caption": {
                    "edges": [{ "node": { "text": "Carousel test caption\nsecond line" } }]
                  },
                  "edge_sidecar_to_children": {
                    "edges": [
                      {
                        "node": {
                          "is_video": false,
                          "display_resources": [
                            { "src": "https://cdn.example.com/slide1_small.jpg", "config_width": 640, "config_height": 640 },
                            { "src": "https://cdn.example.com/slide1_full.jpg", "config_width": 1080, "config_height": 1350 }
                          ]
                        }
                      },
                      {
                        "node": {
                          "is_video": false,
                          "display_url": "https://cdn.example.com/slide2_full.jpg",
                          "dimensions": { "width": 1080, "height": 1080 }
                        }
                      }
                    ]
                  }
                }
              }
            }
        """.trimIndent()

        val extractor = ImageExtractor()
        val parsed = extractor.parseInstagramMediaTree(Json.parseToJsonElement(sampleJson), "https://www.instagram.com/p/ABC/")
        assertNotNull(parsed)
        assertEquals("Carousel test caption", parsed!!.title)
        assertEquals("@pablostanley", parsed.uploader)
        assertEquals(2, parsed.images.size)
        assertEquals("https://cdn.example.com/slide1_full.jpg", parsed.images[0].url)
        assertEquals("1080×1350", parsed.images[0].dimensionsLabel)
        assertEquals("https://cdn.example.com/slide2_full.jpg", parsed.images[1].url)

        val choices = MediaProbeCoordinator.buildImageChoices(parsed.images)
        assertEquals(3, choices.size)
        assertTrue(choices[0] is DownloadChoice.AllImages)
        assertEquals("all images (2) · jpg", choices[0].label)
        assertEquals("image 1/2 · jpg · 1080×1350", choices[1].label)
        assertEquals("image 2/2 · jpg · 1080×1080", choices[2].label)
    }

    @Test
    fun openGraphFallbackExtractsImage() {
        val html = """
            <html><head>
              <meta property="og:title" content="Cool Photo" />
              <meta property="og:image" content="https://example.com/photo.png?w=1200&amp;q=90" />
            </head></html>
        """.trimIndent()

        val result = ImageExtractor().parseOpenGraphHtml(html, "https://example.com/post")
        assertEquals("Cool Photo", result.title)
        assertEquals(1, result.images.size)
        assertEquals("https://example.com/photo.png?w=1200&q=90", result.images[0].url)
        assertEquals("png", result.images[0].ext)
    }

    @Test
    fun instagramShortcodeExtractionHandlesPaths() {
        val extractor = ImageExtractor()
        assertEquals("C9abc_123", extractor.extractInstagramShortcode("https://www.instagram.com/p/C9abc_123/?igsh=xyz"))
        assertEquals("DRel456", extractor.extractInstagramShortcode("https://instagram.com/username/reel/DRel456/"))
    }

    @Test
    fun instagramEmbedHtmlExtractsSinglePhotoAnonymously() {
        val html = """
            <div class="Embed" data-media-type="GraphImage">
              <span class="UsernameText">world_record_egg</span>
              <img class="EmbeddedMediaImage" alt="Instagram post" src="https://instagram.fna.fbcdn.net/v/t51/photo.jpg?a=1&amp;b=2" />
              <div class="Caption"><a class="CaptionUsername">world_record_egg</a>Hello world&#x2019;s egg</div>
            </div>
        """.trimIndent()

        val result = ImageExtractor().parseInstagramEmbedHtml(html, "BsOGulcndj-", "https://www.instagram.com/p/BsOGulcndj-/embed/captioned/")
        assertNotNull(result)
        assertEquals("@world_record_egg", result!!.uploader)
        assertEquals("Hello world’s egg", result.title)
        assertEquals(1, result.images.size)
        assertEquals("https://instagram.fna.fbcdn.net/v/t51/photo.jpg?a=1&b=2", result.images[0].url)
    }

    @Test
    fun twitterGifSmartDetectionFromFxTwitterAndSyndication() {
        val fxJson = """
            {
              "code": 200,
              "tweet": {
                "text": "Reaction gif",
                "author": { "screen_name": "yoinksdev" },
                "media": {
                  "videos": [
                    {
                      "type": "gif",
                      "url": "https://video.twimg.com/tweet_video/abc123.mp4",
                      "thumbnail_url": "https://pbs.twimg.com/tweet_video_thumb/abc123.jpg",
                      "width": 480,
                      "height": 270
                    }
                  ]
                }
              }
            }
        """.trimIndent()

        val extractor = ImageExtractor()
        val fxParsed = extractor.parseFxTwitterJson(fxJson)
        assertNotNull(fxParsed)
        assertEquals(1, fxParsed!!.gifs.size)
        assertEquals("https://video.twimg.com/tweet_video/abc123.mp4", fxParsed.gifs[0].mp4Url)
        assertEquals("480×270", fxParsed.gifs[0].dimensionsLabel)

        val choices = MediaProbeCoordinator.buildGifChoices(fxParsed.gifs)
        assertEquals(2, choices.size)
        assertTrue(choices[0] is DownloadChoice.AnimatedGif)
        assertEquals("animated gif · gif · 480×270 · lossy 20", choices[0].label)
        assertTrue(choices[1] is DownloadChoice.DirectVideo)
        assertEquals("original video · mp4 · 480×270", choices[1].label)

        val syndicationJson = """
            {
              "text": "Syndication gif",
              "user": { "screen_name": "yoinksdev" },
              "mediaDetails": [
                {
                  "type": "animated_gif",
                  "media_url_https": "https://pbs.twimg.com/tweet_video_thumb/xyz.jpg",
                  "original_info": { "width": 320, "height": 240 },
                  "video_info": {
                    "variants": [
                      { "bitrate": 0, "content_type": "video/mp4", "url": "https://video.twimg.com/tweet_video/xyz.mp4" }
                    ]
                  }
                }
              ]
            }
        """.trimIndent()

        val synParsed = extractor.parseTwitterSyndicationJson(syndicationJson)
        assertNotNull(synParsed)
        assertEquals(1, synParsed!!.gifs.size)
        assertEquals("https://video.twimg.com/tweet_video/xyz.mp4", synParsed.gifs[0].mp4Url)
        assertEquals("320×240", synParsed.gifs[0].dimensionsLabel)
    }

    @Test
    fun instagramStoryParsingAndVideoAndImageExtraction() {
        val extractor = ImageExtractor()
        val ref1 = extractor.extractInstagramStoryRef(
            "https://www.instagram.com/stories/control_garage/4045048566873055087?utm_source=ig_story_item_share",
        )
        assertNotNull(ref1)
        assertEquals("control_garage", ref1!!.username)
        assertEquals("4045048566873055087", ref1.storyId)

        assertEquals(4043566588222972029L, extractor.shortcodeToMediaId("DgdomNkqyB9"))
        assertTrue(extractor.isInstagramReelUrl("https://www.instagram.com/reel/DgdomNkqyB9/?jplx=xyz"))

        // Reels must NEVER fall back to an EmbeddedMediaImage poster thumbnail
        val videoEmbedHtml = """
            <div data-media-type="GraphVideo">
              <img class="EmbeddedMediaImage" src="https://cdn.example.com/thumb.jpg" />
            </div>
        """.trimIndent()
        assertEquals(
            null,
            extractor.parseInstagramEmbedHtml(videoEmbedHtml, "DgdomNkqyB9", "https://www.instagram.com/p/DgdomNkqyB9/embed/captioned/", expectVideo = true),
        )

        // Story v1 JSON with both video story and image story, filtered by storyId
        val storiesJson = """
            {
              "reels_media": [
                {
                  "items": [
                    {
                      "pk": "4045048566873055087",
                      "user": { "username": "control_garage" },
                      "video_versions": [
                        { "width": 720, "height": 1280, "url": "https://cdn.example.com/story_vid.mp4" }
                      ],
                      "image_versions2": {
                        "candidates": [
                          { "width": 720, "height": 1280, "url": "https://cdn.example.com/story_vid_cover.jpg" }
                        ]
                      }
                    },
                    {
                      "pk": "4045328611392561762",
                      "user": { "username": "control_garage" },
                      "image_versions2": {
                        "candidates": [
                          { "width": 1080, "height": 1920, "url": "https://cdn.example.com/story_img.jpg" }
                        ]
                      }
                    }
                  ]
                }
              ]
            }
        """.trimIndent()

        val vidStory = extractor.parseInstagramV1ItemsJson(storiesJson, isStory = true, filterStoryId = "4045048566873055087")
        assertNotNull(vidStory)
        assertEquals("@control_garage", vidStory!!.uploader)
        assertEquals(1, vidStory.directVideos.size)
        assertEquals("https://cdn.example.com/story_vid.mp4", vidStory.directVideos[0].url)
        assertEquals("story video · mp4 · 720×1280", vidStory.directVideos[0].label)

        val imgStory = extractor.parseInstagramV1ItemsJson(storiesJson, isStory = true, filterStoryId = "4045328611392561762")
        assertNotNull(imgStory)
        assertEquals(0, imgStory!!.directVideos.size)
        assertEquals(1, imgStory.images.size)
        assertEquals("https://cdn.example.com/story_img.jpg", imgStory.images[0].url)
        assertEquals("1080×1920", imgStory.images[0].dimensionsLabel)

        assertEquals(
            "https://scontent.cdninstagram.com/v/video.mp4?foo=1",
            InstagramWebExtractor.stripByteRangeParams("https://scontent.cdninstagram.com/v/video.mp4?foo=1&bytestart=0&byteend=65535"),
        )
    }
}
