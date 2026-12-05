package dev.yoinks.android.core

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.Call
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.net.URI
import java.util.concurrent.TimeUnit
import kotlin.coroutines.coroutineContext

data class ImageExtractionResult(
    val title: String? = null,
    val uploader: String? = null,
    val images: List<ExtractedImage> = emptyList(),
    val gifs: List<ExtractedGif> = emptyList(),
    val directVideos: List<DownloadChoice.DirectVideo> = emptyList(),
    val authHint: String? = null,
)

/**
 * On-device SnapInsta-style image & carousel extractor.
 *
 * Supports:
 * - Instagram posts & carousels (GraphQL -> Embed Captioned -> Page JSON -> og:image)
 * - X / Twitter multi-photo tweets (FxTwitter + Syndication API)
 * - Reddit single images & multi-image galleries (.json)
 * - Threads posts & carousels (embedded JSON + og:image)
 * - Direct image links (.jpg/.png/.webp/.gif/.avif or image MIME Content-Type)
 * - Generic webpages (og:image / twitter:image fallback)
 */
class ImageExtractor(
    private val client: OkHttpClient = defaultClient(),
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile
    private var activeCall: Call? = null

    fun cancelActive() {
        activeCall?.cancel()
        activeCall = null
    }

    suspend fun probeImages(
        url: String,
        platform: Platform,
        instagramCookie: String? = null,
    ): ImageExtractionResult = withContext(Dispatchers.IO) {
        // 1. Direct image link check
        val directExt = directImageExtension(url)
        if (directExt != null) {
            return@withContext ImageExtractionResult(
                title = filenameFromUrl(url) ?: "Image",
                images = listOf(
                    ExtractedImage(
                        url = url,
                        ext = directExt,
                        index = 1,
                    ),
                ),
            )
        }

        // 2. Platform-specific extractors
        val specific = when (platform.key) {
            "instagram" -> extractInstagram(url, instagramCookie)
            "x" -> extractTwitter(url)
            "reddit" -> extractReddit(url)
            "threads" -> extractThreads(url)
            else -> null
        }
        if (specific != null && (specific.images.isNotEmpty() || specific.gifs.isNotEmpty() || specific.directVideos.isNotEmpty() || specific.authHint != null)) {
            return@withContext specific
        }

        // 3. Check if URL itself resolves to an image/* content-type (e.g. CDN URL without extension)
        val contentTypeImage = checkContentTypeImage(url)
        if (contentTypeImage != null) {
            return@withContext contentTypeImage
        }

        // 4. Generic OpenGraph / Twitter card image fallback
        extractOpenGraph(url)
    }

    suspend fun downloadDirectFile(
        url: String,
        destFile: File,
        referer: String? = null,
        cookie: String? = null,
        itemIndex: Int? = null,
        totalItems: Int? = null,
        onProgress: (DownloadProgress) -> Unit,
    ): File = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url(url)
            .header("User-Agent", DESKTOP_UA)
            .header("Accept", "*/*")
        if (!referer.isNullOrBlank()) reqBuilder.header("Referer", referer)
        if (!cookie.isNullOrBlank()) reqBuilder.header("Cookie", cookie)

        val call = client.newCall(reqBuilder.build())
        activeCall = call
        try {
            call.execute().use { resp ->
                if (!resp.isSuccessful) {
                    throw IllegalStateException("HTTP ${resp.code} while downloading media")
                }
                val body = resp.body ?: throw IllegalStateException("Empty response body")
                val total = body.contentLength().takeIf { it > 0L }
                var downloaded = 0L
                val startMs = System.currentTimeMillis()
                var lastEmitMs = 0L
                val buf = ByteArray(16 * 1024)

                body.byteStream().use { input ->
                    FileOutputStream(destFile).use { output ->
                        while (true) {
                            coroutineContext.ensureActive()
                            val read = input.read(buf)
                            if (read == -1) break
                            output.write(buf, 0, read)
                            downloaded += read

                            val now = System.currentTimeMillis()
                            if (now - lastEmitMs >= 80L || (total != null && downloaded >= total)) {
                                lastEmitMs = now
                                val elapsedSec = ((now - startMs).coerceAtLeast(1L)) / 1000.0
                                val speed = downloaded / elapsedSec
                                val eta = if (total != null && speed > 0.0) {
                                    ((total - downloaded).coerceAtLeast(0L) / speed).toLong()
                                } else {
                                    null
                                }
                                onProgress(
                                    DownloadProgress(
                                        downloadedBytes = downloaded,
                                        totalBytes = total,
                                        speedBytesPerSec = speed,
                                        etaSec = eta,
                                        part = (itemIndex ?: 1) - 1,
                                        totalParts = totalItems ?: 1,
                                        itemIndex = itemIndex,
                                        totalItems = totalItems,
                                    ),
                                )
                            }
                        }
                    }
                }
                destFile
            }
        } catch (e: Exception) {
            if (destFile.exists()) destFile.delete()
            throw e
        } finally {
            if (activeCall === call) activeCall = null
        }
    }

    // -------------------------------------------------------------------------
    // Instagram (SnapInsta-style multi-strategy on-device extractor)
    // -------------------------------------------------------------------------

    internal data class InstagramStoryRef(
        val username: String,
        val storyId: String?,
    )

    internal fun extractInstagramStoryRef(url: String): InstagramStoryRef? {
        val regex = Regex(
            """(?:instagram\.com|instagr\.am)/stories/([A-Za-z0-9._]+)(?:/(\d+))?""",
            RegexOption.IGNORE_CASE,
        )
        val match = regex.find(url) ?: return null
        val user = match.groupValues[1]
        if (user.equals("highlights", ignoreCase = true)) return null
        val id = match.groupValues.getOrNull(2)?.takeIf { it.isNotBlank() }
        return InstagramStoryRef(username = user, storyId = id)
    }

    internal fun isInstagramReelUrl(url: String): Boolean =
        Regex("""(?:instagram\.com|instagr\.am)/(?:[^/]+/)?(?:reel|reels|tv)/""", RegexOption.IGNORE_CASE)
            .containsMatchIn(url)

    internal fun extractInstagramShortcode(url: String): String? {
        val regex = Regex("""(?:instagram\.com|instagr\.am)/(?:[^/]+/)?(?:p|reel|reels|tv)/([A-Za-z0-9_-]+)""", RegexOption.IGNORE_CASE)
        return regex.find(url)?.groupValues?.getOrNull(1)
    }

    internal fun shortcodeToMediaId(shortcode: String): Long? {
        val alphabet = "ABCDEFGHIJKLMNOPQRSTUVWXYZabcdefghijklmnopqrstuvwxyz0123456789-_"
        var id = 0L
        for (ch in shortcode) {
            val idx = alphabet.indexOf(ch)
            if (idx < 0) return null
            id = id * 64L + idx
        }
        return id
    }

    private fun extractInstagram(url: String, cookie: String?): ImageExtractionResult {
        // 0. Instagram Stories (`/stories/{username}/{storyId}` or `/stories/{username}/`)
        val storyRef = extractInstagramStoryRef(url)
        if (storyRef != null) {
            return extractInstagramStory(storyRef, cookie)
        }

        // Resolve modern Instagram /share/... short links before extracting the shortcode
        val resolvedUrl = if (extractInstagramShortcode(url) != null) {
            url
        } else {
            resolveFinalUrl(url, userAgent = EMBED_UA)
        }

        // Check if a /share/... link redirected to a story
        extractInstagramStoryRef(resolvedUrl)?.let { return extractInstagramStory(it, cookie) }

        val isReel = isInstagramReelUrl(url) || isInstagramReelUrl(resolvedUrl)
        val shortcode = extractInstagramShortcode(resolvedUrl)
            ?: return if (isReel) {
                ImageExtractionResult()
            } else {
                extractOpenGraph(resolvedUrl, cookie, userAgent = BOT_SSR_UA)
            }

        // Strategy 1: Authenticated v1 media info API (most reliable when user has a local session,
        // returns full-res video_versions for Reels AND full carousels/photos!)
        if (!cookie.isNullOrBlank()) {
            val mediaId = shortcodeToMediaId(shortcode)
            if (mediaId != null) {
                val apiResult = tryInstagramV1MediaInfo(mediaId.toString(), cookie, isStory = false)
                if (apiResult != null && (apiResult.directVideos.isNotEmpty() || (!isReel && apiResult.images.isNotEmpty()))) {
                    return apiResult
                }
            }
        }

        // Strategy 2: Server-rendered Embed Captioned page (works 100% anonymously for
        // single photos, full multi-slide carousels via contextJSON, and video slides!)
        // For Reels: ONLY accept if an actual video URL was found — never return a play-button thumbnail!
        val embedResult = tryInstagramEmbed(shortcode, cookie, expectVideo = isReel)
        if (embedResult != null && (embedResult.directVideos.isNotEmpty() || (!isReel && embedResult.images.isNotEmpty()))) {
            return embedResult
        }

        // Strategy 3: Bot SSR page fetch (returns og:image, og:video, og:title anonymously)
        // For Reels: only accept if an actual video (`directVideos`) was found!
        val ssrResult = tryInstagramSsrPage(shortcode, cookie, expectVideo = isReel)
        if (ssrResult != null && (ssrResult.directVideos.isNotEmpty() || (!isReel && ssrResult.images.isNotEmpty()))) {
            return ssrResult
        }

        // Strategy 4: Authenticated GraphQL fallback
        if (!cookie.isNullOrBlank()) {
            val graphqlResult = tryInstagramGraphQl(shortcode, cookie)
            if (graphqlResult != null && (graphqlResult.directVideos.isNotEmpty() || (!isReel && graphqlResult.images.isNotEmpty()))) {
                return graphqlResult
            }
        }

        // For Reels, return empty without failing yet so MediaProbeCoordinator runs yt-dlp + headless WebView!
        if (isReel) {
            return ImageExtractionResult(
                title = ssrResult?.title ?: embedResult?.title,
                uploader = ssrResult?.uploader ?: embedResult?.uploader,
            )
        }

        val hint = if (cookie.isNullOrBlank()) {
            "could not fetch this instagram post anonymously (it may be private or age-gated) — tap ⟳ engine → sign in ig"
        } else {
            "instagram session may have expired — tap ⟳ engine → refresh ig"
        }
        return ImageExtractionResult(authHint = hint)
    }

    private fun extractInstagramStory(storyRef: InstagramStoryRef, cookie: String?): ImageExtractionResult {
        // 1. Direct media info by storyId (fast, exact single video or image story!)
        if (!storyRef.storyId.isNullOrBlank()) {
            val direct = tryInstagramV1MediaInfo(storyRef.storyId, cookie, isStory = true)
            if (direct != null && (direct.directVideos.isNotEmpty() || direct.images.isNotEmpty())) {
                return direct
            }
        }

        // 2. Fetch user's active stories reel via web_profile_info -> feed/reels_media
        val feedResult = tryInstagramStoriesFeed(storyRef, cookie)
        if (feedResult != null && (feedResult.directVideos.isNotEmpty() || feedResult.images.isNotEmpty())) {
            return feedResult
        }

        val hint = if (cookie.isNullOrBlank()) {
            "instagram stories require a local session — tap ▸ sign in ig"
        } else {
            "could not load story (it may have expired after 24h or session expired) — tap ▸ sign in ig"
        }
        return ImageExtractionResult(authHint = hint)
    }

    private fun tryInstagramV1MediaInfo(
        mediaId: String,
        cookie: String?,
        isStory: Boolean,
    ): ImageExtractionResult? {
        val csrf = extractCookieValue(cookie, "csrftoken")
        val endpoints = listOf(
            "https://www.instagram.com/api/v1/media/$mediaId/info/",
            "https://i.instagram.com/api/v1/media/$mediaId/info/",
        )
        for (ep in endpoints) {
            try {
                val reqBuilder = Request.Builder()
                    .url(ep)
                    .header("User-Agent", DESKTOP_UA)
                    .header("X-IG-App-ID", IG_APP_ID)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Accept", "application/json")
                    .header("Referer", "https://www.instagram.com/")
                if (!csrf.isNullOrBlank()) reqBuilder.header("X-CSRFToken", csrf)
                if (!cookie.isNullOrBlank()) reqBuilder.header("Cookie", cookie)

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank() || !body.trimStart().startsWith("{")) return@use
                    val parsed = parseInstagramV1ItemsJson(body, isStory = isStory)
                    if (parsed != null && (parsed.directVideos.isNotEmpty() || parsed.images.isNotEmpty())) {
                        return parsed
                    }
                }
            } catch (_: Exception) {
            }
        }
        return null
    }

    private fun tryInstagramStoriesFeed(
        storyRef: InstagramStoryRef,
        cookie: String?,
    ): ImageExtractionResult? {
        val csrf = extractCookieValue(cookie, "csrftoken")
        try {
            // Step 1: Resolve username -> numeric userId
            val profileReq = Request.Builder()
                .url("https://www.instagram.com/api/v1/users/web_profile_info/?username=${storyRef.username}")
                .header("User-Agent", DESKTOP_UA)
                .header("X-IG-App-ID", IG_APP_ID)
                .header("Accept", "application/json")
                .header("Referer", "https://www.instagram.com/${storyRef.username}/")
                .apply {
                    if (!csrf.isNullOrBlank()) header("X-CSRFToken", csrf)
                    if (!cookie.isNullOrBlank()) header("Cookie", cookie)
                }
                .build()

            val userId = client.newCall(profileReq).execute().use { resp ->
                if (!resp.isSuccessful) return@use null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return@use null
                val root = json.parseToJsonElement(body).asJsonObjectOrNull()
                root?.get("data")?.asJsonObjectOrNull()
                    ?.get("user")?.asJsonObjectOrNull()
                    ?.get("id")?.asStringOrNull()
            } ?: return null

            // Step 2: Fetch active stories for userId
            val reelReq = Request.Builder()
                .url("https://www.instagram.com/api/v1/feed/reels_media/?reel_ids=$userId")
                .header("User-Agent", DESKTOP_UA)
                .header("X-IG-App-ID", IG_APP_ID)
                .header("Accept", "application/json")
                .header("Referer", "https://www.instagram.com/stories/${storyRef.username}/")
                .apply {
                    if (!csrf.isNullOrBlank()) header("X-CSRFToken", csrf)
                    if (!cookie.isNullOrBlank()) header("Cookie", cookie)
                }
                .build()

            client.newCall(reelReq).execute().use { resp ->
                if (!resp.isSuccessful) return null
                val body = resp.body?.string().orEmpty()
                if (!body.trimStart().startsWith("{")) return null
                return parseInstagramV1ItemsJson(
                    body = body,
                    isStory = true,
                    filterStoryId = storyRef.storyId,
                    fallbackUsername = storyRef.username,
                )
            }
        } catch (_: Exception) {
            return null
        }
    }

    internal fun parseInstagramV1ItemsJson(
        body: String,
        isStory: Boolean,
        filterStoryId: String? = null,
        fallbackUsername: String? = null,
    ): ImageExtractionResult? {
        val root = json.parseToJsonElement(body).asJsonObjectOrNull() ?: return null

        // Support both `/api/v1/media/{id}/info/` (`items[]`) and `/api/v1/feed/reels_media/` (`reels_media[0].items[]` / `reels.<uid>.items[]`)
        val allItems: List<JsonObject> = when {
            root["items"]?.asJsonArrayOrNull() != null ->
                root["items"]!!.asJsonArrayOrNull()!!.mapNotNull { it.asJsonObjectOrNull() }
            root["reels_media"]?.asJsonArrayOrNull() != null ->
                root["reels_media"]!!.asJsonArrayOrNull()!!
                    .flatMap { it.asJsonObjectOrNull()?.get("items")?.asJsonArrayOrNull().orEmpty() }
                    .mapNotNull { it.asJsonObjectOrNull() }
            root["reels"]?.asJsonObjectOrNull() != null ->
                root["reels"]!!.asJsonObjectOrNull()!!.values
                    .flatMap { it.asJsonObjectOrNull()?.get("items")?.asJsonArrayOrNull().orEmpty() }
                    .mapNotNull { it.asJsonObjectOrNull() }
            else -> emptyList()
        }

        if (allItems.isEmpty()) return null

        val targetItems = if (!filterStoryId.isNullOrBlank()) {
            allItems.filter { item ->
                val pk = item["pk"]?.asStringOrNull()
                val id = item["id"]?.asStringOrNull()
                pk == filterStoryId || id == filterStoryId || id?.startsWith("${filterStoryId}_") == true
            }.ifEmpty { allItems }
        } else {
            allItems
        }

        // If a single non-story item is a carousel, delegate to parseInstagramMediaTree
        if (!isStory && targetItems.size == 1 && targetItems[0]["carousel_media"]?.asJsonArrayOrNull()?.isNotEmpty() == true) {
            return parseInstagramMediaTree(targetItems[0], referer = "https://www.instagram.com/")
        }

        val images = mutableListOf<ExtractedImage>()
        val videos = mutableListOf<DownloadChoice.DirectVideo>()
        var username = fallbackUsername
        var caption: String? = null

        targetItems.forEachIndexed { idx, item ->
            val slideNum = idx + 1
            if (username.isNullOrBlank()) {
                username = item["user"]?.asJsonObjectOrNull()?.get("username")?.asStringOrNull()
            }
            if (caption.isNullOrBlank()) {
                caption = item["caption"]?.asJsonObjectOrNull()?.get("text")?.asStringOrNull()
            }

            val bestVid = item["video_versions"]?.asJsonArrayOrNull()
                ?.mapNotNull { it.asJsonObjectOrNull() }
                ?.maxByOrNull { (it["width"]?.asIntOrNull() ?: 0) * (it["height"]?.asIntOrNull() ?: 0) }
            val vidUrl = bestVid?.get("url")?.asStringOrNull()

            if (!vidUrl.isNullOrBlank()) {
                val w = bestVid["width"]?.asIntOrNull()
                val h = bestVid["height"]?.asIntOrNull()
                val dim = if (w != null && h != null && w > 0 && h > 0) " · ${w}×${h}" else ""
                val prefix = when {
                    isStory && targetItems.size > 1 -> "story $slideNum/${targetItems.size} · mp4$dim"
                    isStory -> "story video · mp4$dim"
                    else -> "reel · mp4$dim"
                }
                videos.add(
                    DownloadChoice.DirectVideo(
                        label = prefix,
                        url = vidUrl,
                        ext = "mp4",
                    ),
                )
            }

            val bestImg = extractBestInstagramImage(item)
            if (bestImg != null) {
                // For pure video items (single reel or single video story), still keep cover in images
                // only when it's an image story OR multi-story OR if no video was present
                if (vidUrl.isNullOrBlank() || isStory) {
                    images.add(
                        ExtractedImage(
                            url = bestImg.first,
                            width = bestImg.second,
                            height = bestImg.third,
                            ext = guessExtFromUrl(bestImg.first),
                            index = slideNum,
                        ),
                    )
                }
            }
        }

        if (images.isEmpty() && videos.isEmpty()) return null

        val cleanTitle = caption?.lines()?.firstOrNull { it.isNotBlank() }?.trim()
            ?: if (isStory) {
                username?.let { "Instagram story by @$it" } ?: "Instagram story"
            } else {
                username?.let { "Instagram reel by @$it" } ?: "Instagram reel"
            }

        return ImageExtractionResult(
            title = cleanTitle,
            uploader = username?.let { if (it.startsWith("@")) it else "@$it" },
            images = images,
            directVideos = videos,
        )
    }

    private fun tryInstagramGraphQl(shortcode: String, cookie: String?): ImageExtractionResult? {
        val docIds = listOf("8845758582119845", "10015901848480474")
        val csrf = extractCookieValue(cookie, "csrftoken") ?: "missing"

        for (docId in docIds) {
            try {
                val form = FormBody.Builder()
                    .add("variables", """{"shortcode":"$shortcode","fetch_tagged_user_count":null,"hoisted_comment_id":null,"hoisted_reply_id":null}""")
                    .add("doc_id", docId)
                    .add("lsd", "AVqbxe3J_YA")
                    .build()

                val reqBuilder = Request.Builder()
                    .url("https://www.instagram.com/graphql/query")
                    .post(form)
                    .header("User-Agent", DESKTOP_UA)
                    .header("X-IG-App-ID", IG_APP_ID)
                    .header("X-FB-LSD", "AVqbxe3J_YA")
                    .header("X-CSRFToken", csrf)
                    .header("X-Requested-With", "XMLHttpRequest")
                    .header("Origin", "https://www.instagram.com")
                    .header("Referer", "https://www.instagram.com/p/$shortcode/")
                    .header("Accept", "*/*")
                if (!cookie.isNullOrBlank()) reqBuilder.header("Cookie", cookie)

                client.newCall(reqBuilder.build()).execute().use { resp ->
                    if (!resp.isSuccessful) return@use
                    val body = resp.body?.string().orEmpty()
                    if (body.isBlank() || !body.trimStart().startsWith("{")) return@use
                    val root = json.parseToJsonElement(body)
                    val parsed = parseInstagramMediaTree(root, referer = "https://www.instagram.com/p/$shortcode/")
                    if (parsed != null && (parsed.images.isNotEmpty() || parsed.directVideos.isNotEmpty())) {
                        return parsed
                    }
                }
            } catch (_: Exception) {
                // Try next doc_id or fallback strategy
            }
        }
        return null
    }

    private fun tryInstagramEmbed(
        shortcode: String,
        cookie: String?,
        expectVideo: Boolean = false,
    ): ImageExtractionResult? {
        val embedUrl = "https://www.instagram.com/p/$shortcode/embed/captioned/"
        // Crucial: using a non-browser User-Agent (and NO instagram.com Referer) makes Instagram
        // serve the full server-rendered embed HTML + full carousel contextJSON anonymously!
        val html = fetchText(embedUrl, cookie = cookie, referer = null, userAgent = EMBED_UA)
            ?: fetchText(embedUrl, cookie = cookie, referer = null, userAgent = BOT_SSR_UA)
            ?: return null

        return parseInstagramEmbedHtml(html, shortcode, embedUrl, expectVideo = expectVideo)
    }

    internal fun parseInstagramEmbedHtml(
        html: String,
        shortcode: String,
        embedUrl: String,
        expectVideo: Boolean = false,
    ): ImageExtractionResult? {
        // 1. Embedded JSON payload inside `contextJSON` (contains full multi-slide GraphSidecar
        //    carousels with display_resources + video_url) or `window.__additionalDataLoaded`
        val jsonCandidates = extractInstagramEmbedJson(html)
        for (raw in jsonCandidates) {
            try {
                val root = json.parseToJsonElement(raw)
                val parsed = parseInstagramMediaTree(root, referer = embedUrl)
                if (parsed != null && (parsed.directVideos.isNotEmpty() || (!expectVideo && parsed.images.isNotEmpty()))) {
                    return parsed
                }
            } catch (_: Exception) {
            }
        }

        // Never return a Reel's play-button poster image as if it were the video itself!
        val looksLikeVideoEmbed = expectVideo ||
            html.contains("""data-media-type="GraphVideo"""", ignoreCase = true) ||
            html.contains("WatchOnInstagram", ignoreCase = true)
        if (looksLikeVideoEmbed) {
            return null
        }

        // 2. Server-rendered single photo (`<img class="EmbeddedMediaImage" ... src="...">`)
        val imgRegex = Regex(
            """<img[^>]+class="[^"]*EmbeddedMediaImage[^"]*"[^>]+src="([^"]+)"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val imgAltRegex = Regex(
            """<img[^>]+src="([^"]+)"[^>]+class="[^"]*EmbeddedMediaImage[^"]*"""",
            setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL),
        )
        val imgUrl = (imgRegex.find(html) ?: imgAltRegex.find(html))
            ?.groupValues?.getOrNull(1)
            ?.let(::unescapeHtml)

        if (!imgUrl.isNullOrBlank()) {
            val user = Regex("""class="UsernameText"[^>]*>([^<]+)<""")
                .find(html)?.groupValues?.getOrNull(1)?.let(::unescapeHtml)?.trim()
            val caption = Regex("""class="Caption"[^>]*>(.*?)</div>""", RegexOption.DOT_MATCHES_ALL)
                .find(html)?.groupValues?.getOrNull(1)
                ?.replace(Regex("""<a[^>]*class="CaptionUsername"[^>]*>.*?</a>""", RegexOption.DOT_MATCHES_ALL), "")
                ?.replace(Regex("""<div[^>]*class="CaptionComments"[^>]*>.*""", RegexOption.DOT_MATCHES_ALL), "")
                ?.replace(Regex("<[^>]+>"), " ")
                ?.let(::unescapeHtml)
                ?.replace(Regex("\\s+"), " ")
                ?.trim()
                ?.takeIf { it.isNotEmpty() }
            return ImageExtractionResult(
                title = caption ?: user?.let { "Instagram post by @$it" } ?: "Instagram post $shortcode",
                uploader = user?.let { "@$it" },
                images = listOf(
                    ExtractedImage(
                        url = imgUrl,
                        ext = guessExtFromUrl(imgUrl),
                        index = 1,
                        referer = null,
                    ),
                ),
            )
        }
        return null
    }

    private fun tryInstagramSsrPage(
        shortcode: String,
        cookie: String?,
        expectVideo: Boolean = false,
    ): ImageExtractionResult? {
        val postUrl = if (expectVideo) {
            "https://www.instagram.com/reel/$shortcode/"
        } else {
            "https://www.instagram.com/p/$shortcode/"
        }
        val html = fetchText(postUrl, cookie = cookie, userAgent = BOT_SSR_UA) ?: return null

        val scriptRegex = Regex("""<script[^>]*type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        for (match in scriptRegex.findAll(html)) {
            val raw = match.groupValues[1]
            if (!raw.contains("shortcode_media") && !raw.contains("carousel_media") && !raw.contains("image_versions2") && !raw.contains("video_versions")) {
                continue
            }
            try {
                val root = json.parseToJsonElement(raw)
                val parsed = parseInstagramMediaTree(root, referer = postUrl)
                if (parsed != null && (parsed.directVideos.isNotEmpty() || (!expectVideo && parsed.images.isNotEmpty()))) {
                    return parsed
                }
            } catch (_: Exception) {
            }
        }

        // OpenGraph og:image + og:video fallback from SSR HTML
        val og = parseOpenGraphHtml(html, postUrl)
        val ogVideo = extractMetaContent(html, "og:video:secure_url")
            ?: extractMetaContent(html, "og:video")
        val directVideos = if (!ogVideo.isNullOrBlank()) {
            listOf(DownloadChoice.DirectVideo(label = "reel · mp4", url = ogVideo, ext = "mp4"))
        } else {
            emptyList()
        }
        // For Reels: do NOT return og:image thumbnail when og:video is absent!
        if (expectVideo && directVideos.isEmpty()) {
            return ImageExtractionResult(title = og.title)
        }
        return og.copy(directVideos = directVideos)
            .takeIf { it.images.isNotEmpty() || it.directVideos.isNotEmpty() }
    }

    internal fun extractInstagramEmbedJson(html: String): List<String> {
        val results = mutableListOf<String>()
        // Pattern 1: "gql_data":{...} inside escaped JS string `"contextJSON":"{\"context\":...}"`
        val contextJsonRegex = Regex("\"contextJSON\"\\s*:\\s*\"((?:\\\\.|[^\"\\\\])*)\"")
        contextJsonRegex.find(html)?.groupValues?.getOrNull(1)?.let { escaped ->
            try {
                val unescaped = json.decodeFromString<String>("\"$escaped\"")
                results.add(unescaped)
            } catch (_: Exception) {
            }
        }

        // Pattern 2: window.__additionalDataLoaded('extra', {...});
        val additionalRegex = Regex("""window\.__additionalDataLoaded\([^,]+,\s*(\{.*?\})\s*\);""", RegexOption.DOT_MATCHES_ALL)
        additionalRegex.find(html)?.groupValues?.getOrNull(1)?.let(results::add)

        return results
    }

    internal fun parseInstagramMediaTree(root: JsonElement, referer: String): ImageExtractionResult? {
        val mediaObj = findJsonObjectWithKey(root, "xdt_shortcode_media")
            ?.get("xdt_shortcode_media")?.asJsonObjectOrNull()
            ?: findJsonObjectWithKey(root, "shortcode_media")
                ?.get("shortcode_media")?.asJsonObjectOrNull()
            ?: findJsonObjectWithKey(root, "carousel_media")
            ?: findJsonObjectWithKey(root, "image_versions2")
            ?: return null

        val username = mediaObj["owner"]?.asJsonObjectOrNull()?.get("username")?.asStringOrNull()
            ?: mediaObj["user"]?.asJsonObjectOrNull()?.get("username")?.asStringOrNull()

        val caption = mediaObj["edge_media_to_caption"]?.asJsonObjectOrNull()
            ?.get("edges")?.asJsonArrayOrNull()
            ?.firstOrNull()?.asJsonObjectOrNull()
            ?.get("node")?.asJsonObjectOrNull()
            ?.get("text")?.asStringOrNull()
            ?: mediaObj["caption"]?.asJsonObjectOrNull()?.get("text")?.asStringOrNull()

        val images = mutableListOf<ExtractedImage>()
        val videos = mutableListOf<DownloadChoice.DirectVideo>()

        // Carousel format A: GraphQL `edge_sidecar_to_children.edges[].node`
        val sidecarEdges = mediaObj["edge_sidecar_to_children"]?.asJsonObjectOrNull()
            ?.get("edges")?.asJsonArrayOrNull()
        // Carousel format B: Mobile/Web v2 `carousel_media[]`
        val carouselMedia = mediaObj["carousel_media"]?.asJsonArrayOrNull()

        val slideNodes: List<JsonObject> = when {
            sidecarEdges != null && sidecarEdges.isNotEmpty() ->
                sidecarEdges.mapNotNull { it.asJsonObjectOrNull()?.get("node")?.asJsonObjectOrNull() }
            carouselMedia != null && carouselMedia.isNotEmpty() ->
                carouselMedia.mapNotNull { it.asJsonObjectOrNull() }
            else -> listOf(mediaObj)
        }

        slideNodes.forEachIndexed { idx, node ->
            val slideNum = idx + 1
            val isVideo = node["is_video"]?.asBooleanOrNull() == true ||
                node["video_url"]?.asStringOrNull() != null ||
                node["video_versions"]?.asJsonArrayOrNull()?.isNotEmpty() == true

            // Extract best video URL if this slide is a video
            if (isVideo) {
                val vidUrl = node["video_url"]?.asStringOrNull()
                    ?: node["video_versions"]?.asJsonArrayOrNull()
                        ?.mapNotNull { it.asJsonObjectOrNull() }
                        ?.maxByOrNull { (it["width"]?.asIntOrNull() ?: 0) * (it["height"]?.asIntOrNull() ?: 0) }
                        ?.get("url")?.asStringOrNull()
                if (!vidUrl.isNullOrBlank()) {
                    val label = if (slideNodes.size > 1) {
                        "slide $slideNum/${slideNodes.size} · mp4"
                    } else {
                        "video · mp4"
                    }
                    videos.add(
                        DownloadChoice.DirectVideo(
                            label = label,
                            url = vidUrl,
                            ext = "mp4",
                            referer = referer,
                        ),
                    )
                }
            }

            // Always extract highest-res image / cover for photo slides (and cover for single/carousel)
            val bestImg = extractBestInstagramImage(node)
            if (bestImg != null && (!isVideo || slideNodes.size > 1 || videos.isEmpty())) {
                images.add(
                    ExtractedImage(
                        url = bestImg.first,
                        width = bestImg.second,
                        height = bestImg.third,
                        ext = guessExtFromUrl(bestImg.first),
                        index = slideNum,
                        referer = null,
                    ),
                )
            }
        }

        if (images.isEmpty() && videos.isEmpty()) return null

        val cleanTitle = caption?.lines()?.firstOrNull { it.isNotBlank() }?.trim()
            ?: username?.let { "Instagram post by @$it" }
            ?: "Instagram post"

        return ImageExtractionResult(
            title = cleanTitle,
            uploader = username?.let { "@$it" },
            images = images,
            directVideos = videos,
        )
    }

    private fun extractBestInstagramImage(node: JsonObject): Triple<String, Int?, Int?>? {
        // 1. display_resources[] (GraphQL — highest config_width)
        val displayResources = node["display_resources"]?.asJsonArrayOrNull()
            ?.mapNotNull { it.asJsonObjectOrNull() }
            ?.maxByOrNull { (it["config_width"]?.asIntOrNull() ?: 0) * (it["config_height"]?.asIntOrNull() ?: 0) }
        if (displayResources != null) {
            val src = displayResources["src"]?.asStringOrNull()
            if (!src.isNullOrBlank()) {
                return Triple(
                    src,
                    displayResources["config_width"]?.asIntOrNull(),
                    displayResources["config_height"]?.asIntOrNull(),
                )
            }
        }

        // 2. image_versions2.candidates[] (v2 API — highest width*height)
        val candidates = node["image_versions2"]?.asJsonObjectOrNull()
            ?.get("candidates")?.asJsonArrayOrNull()
            ?.mapNotNull { it.asJsonObjectOrNull() }
            ?.maxByOrNull { (it["width"]?.asIntOrNull() ?: 0) * (it["height"]?.asIntOrNull() ?: 0) }
        if (candidates != null) {
            val url = candidates["url"]?.asStringOrNull()
            if (!url.isNullOrBlank()) {
                return Triple(
                    url,
                    candidates["width"]?.asIntOrNull(),
                    candidates["height"]?.asIntOrNull(),
                )
            }
        }

        // 3. display_url direct field
        val displayUrl = node["display_url"]?.asStringOrNull()
        if (!displayUrl.isNullOrBlank()) {
            val dims = node["dimensions"]?.asJsonObjectOrNull()
            return Triple(
                displayUrl,
                dims?.get("width")?.asIntOrNull(),
                dims?.get("height")?.asIntOrNull(),
            )
        }

        return null
    }

    // -------------------------------------------------------------------------
    // X / Twitter (FxTwitter API + Twitter Syndication API)
    // -------------------------------------------------------------------------

    private fun extractTwitter(url: String): ImageExtractionResult? {
        val tweetId = Regex("""(?:twitter\.com|x\.com)/[^/]+/status/(\d+)""", RegexOption.IGNORE_CASE)
            .find(url)?.groupValues?.getOrNull(1)
            ?: return null

        // Strategy 1: FxTwitter JSON API (clean, public, full-res photos & GIFs)
        try {
            val body = fetchText("https://api.fxtwitter.com/status/$tweetId", userAgent = "YoinksAndroid/1.0")
            if (!body.isNullOrBlank()) {
                val parsed = parseFxTwitterJson(body)
                if (parsed != null && (parsed.images.isNotEmpty() || parsed.gifs.isNotEmpty())) {
                    return parsed
                }
            }
        } catch (_: Exception) {
        }

        // Strategy 2: Twitter CDN Syndication endpoint
        try {
            val body = fetchText("https://cdn.syndication.twimg.com/tweet-result?id=$tweetId&lang=en&token=4a")
            if (!body.isNullOrBlank()) {
                val parsed = parseTwitterSyndicationJson(body)
                if (parsed != null && (parsed.images.isNotEmpty() || parsed.gifs.isNotEmpty())) {
                    return parsed
                }
            }
        } catch (_: Exception) {
        }

        return null
    }

    internal fun parseFxTwitterJson(body: String): ImageExtractionResult? {
        val root = json.parseToJsonElement(body).asJsonObjectOrNull() ?: return null
        val tweet = root["tweet"]?.asJsonObjectOrNull() ?: return null
        val author = tweet["author"]?.asJsonObjectOrNull()?.get("screen_name")?.asStringOrNull()
        val text = tweet["text"]?.asStringOrNull()?.trim()
        val media = tweet["media"]?.asJsonObjectOrNull() ?: return null

        val photos = media["photos"]?.asJsonArrayOrNull().orEmpty()
        val images = photos.mapIndexedNotNull { idx, elem ->
            val obj = elem.asJsonObjectOrNull() ?: return@mapIndexedNotNull null
            val imgUrl = obj["url"]?.asStringOrNull() ?: return@mapIndexedNotNull null
            ExtractedImage(
                url = imgUrl,
                width = obj["width"]?.asIntOrNull(),
                height = obj["height"]?.asIntOrNull(),
                ext = guessExtFromUrl(imgUrl),
                index = idx + 1,
            )
        }

        // Detect Twitter GIFs in `media.videos` or `media.all`
        val videoCandidates = buildList {
            media["videos"]?.asJsonArrayOrNull()?.forEach { add(it) }
            media["all"]?.asJsonArrayOrNull()?.forEach { add(it) }
        }
        val seenGifUrls = linkedSetOf<String>()
        val gifs = mutableListOf<ExtractedGif>()
        for (elem in videoCandidates) {
            val obj = elem.asJsonObjectOrNull() ?: continue
            val mediaType = obj["type"]?.asStringOrNull()?.lowercase().orEmpty()
            val mp4Url = obj["url"]?.asStringOrNull() ?: continue
            val isTwitterGif = mediaType == "gif" ||
                mediaType == "animated_gif" ||
                mp4Url.contains("/tweet_video/", ignoreCase = true)
            if (isTwitterGif && seenGifUrls.add(mp4Url)) {
                gifs.add(
                    ExtractedGif(
                        mp4Url = mp4Url,
                        thumbnailUrl = obj["thumbnail_url"]?.asStringOrNull(),
                        width = obj["width"]?.asIntOrNull(),
                        height = obj["height"]?.asIntOrNull(),
                        index = gifs.size + 1,
                    ),
                )
            }
        }

        if (images.isEmpty() && gifs.isEmpty()) return null
        return ImageExtractionResult(
            title = text?.takeIf { it.isNotEmpty() } ?: "Post by @${author ?: "x"}",
            uploader = author?.let { "@$it" },
            images = images,
            gifs = gifs,
        )
    }

    internal fun parseTwitterSyndicationJson(body: String): ImageExtractionResult? {
        val root = json.parseToJsonElement(body).asJsonObjectOrNull() ?: return null
        val details = root["mediaDetails"]?.asJsonArrayOrNull().orEmpty()
        val images = mutableListOf<ExtractedImage>()
        val gifs = mutableListOf<ExtractedGif>()

        for (elem in details) {
            val obj = elem.asJsonObjectOrNull() ?: continue
            val type = obj["type"]?.asStringOrNull()?.lowercase().orEmpty()
            val origInfo = obj["original_info"]?.asJsonObjectOrNull()
            val width = origInfo?.get("width")?.asIntOrNull()
            val height = origInfo?.get("height")?.asIntOrNull()

            when (type) {
                "photo" -> {
                    val rawUrl = obj["media_url_https"]?.asStringOrNull() ?: continue
                    val origUrl = if (rawUrl.contains("?")) "$rawUrl&name=orig" else "$rawUrl?name=orig"
                    images.add(
                        ExtractedImage(
                            url = origUrl,
                            width = width,
                            height = height,
                            ext = guessExtFromUrl(rawUrl),
                            index = images.size + 1,
                        ),
                    )
                }

                "animated_gif" -> {
                    val variants = obj["video_info"]?.asJsonObjectOrNull()
                        ?.get("variants")?.asJsonArrayOrNull().orEmpty()
                    val mp4Url = variants.mapNotNull { it.asJsonObjectOrNull() }
                        .filter { it["content_type"]?.asStringOrNull()?.contains("mp4", ignoreCase = true) == true }
                        .maxByOrNull { it["bitrate"]?.asIntOrNull() ?: 0 }
                        ?.get("url")?.asStringOrNull()
                        ?: variants.firstNotNullOfOrNull { it.asJsonObjectOrNull()?.get("url")?.asStringOrNull() }
                        ?: continue
                    gifs.add(
                        ExtractedGif(
                            mp4Url = mp4Url,
                            thumbnailUrl = obj["media_url_https"]?.asStringOrNull(),
                            width = width,
                            height = height,
                            index = gifs.size + 1,
                        ),
                    )
                }
            }
        }

        if (images.isEmpty() && gifs.isEmpty()) return null
        val user = root["user"]?.asJsonObjectOrNull()?.get("screen_name")?.asStringOrNull()
        val text = root["text"]?.asStringOrNull()?.trim()
        return ImageExtractionResult(
            title = text?.takeIf { it.isNotEmpty() } ?: "Post by @${user ?: "x"}",
            uploader = user?.let { "@$it" },
            images = images,
            gifs = gifs,
        )
    }

    // -------------------------------------------------------------------------
    // Reddit (single image + multi-image galleries via .json)
    // -------------------------------------------------------------------------

    private fun extractReddit(url: String): ImageExtractionResult? {
        return try {
            val resolved = resolveFinalUrl(url).substringBefore('?').trimEnd('/')
            val jsonUrl = if (resolved.endsWith(".json")) resolved else "$resolved.json"
            val body = fetchText(jsonUrl, userAgent = "YoinksAndroid/1.0") ?: return null
            val arr = json.parseToJsonElement(body).asJsonArrayOrNull() ?: return null
            val postData = arr.firstOrNull()?.asJsonObjectOrNull()
                ?.get("data")?.asJsonObjectOrNull()
                ?.get("children")?.asJsonArrayOrNull()
                ?.firstOrNull()?.asJsonObjectOrNull()
                ?.get("data")?.asJsonObjectOrNull()
                ?: return null

            val title = postData["title"]?.asStringOrNull() ?: "Reddit post"
            val author = postData["author"]?.asStringOrNull()?.let { "u/$it" }
            val images = mutableListOf<ExtractedImage>()

            // Multi-image gallery
            val galleryItems = postData["gallery_data"]?.asJsonObjectOrNull()
                ?.get("items")?.asJsonArrayOrNull()
            val metadata = postData["media_metadata"]?.asJsonObjectOrNull()
            if (galleryItems != null && metadata != null) {
                galleryItems.forEachIndexed { idx, item ->
                    val mediaId = item.asJsonObjectOrNull()?.get("media_id")?.asStringOrNull() ?: return@forEachIndexed
                    val meta = metadata[mediaId]?.asJsonObjectOrNull() ?: return@forEachIndexed
                    val source = meta["s"]?.asJsonObjectOrNull() ?: return@forEachIndexed
                    val imgUrl = (source["u"]?.asStringOrNull() ?: source["gif"]?.asStringOrNull())
                        ?.let(::unescapeHtml) ?: return@forEachIndexed
                    images.add(
                        ExtractedImage(
                            url = imgUrl,
                            width = source["x"]?.asIntOrNull(),
                            height = source["y"]?.asIntOrNull(),
                            ext = guessExtFromUrl(imgUrl),
                            index = idx + 1,
                        ),
                    )
                }
            }

            // Single direct Reddit image
            if (images.isEmpty()) {
                val dest = postData["url_overridden_by_dest"]?.asStringOrNull()
                if (dest != null && directImageExtension(dest) != null) {
                    images.add(
                        ExtractedImage(
                            url = dest,
                            ext = directImageExtension(dest) ?: "jpg",
                            index = 1,
                        ),
                    )
                }
            }

            if (images.isEmpty()) null else ImageExtractionResult(title = title, uploader = author, images = images)
        } catch (_: Exception) {
            null
        }
    }

    // -------------------------------------------------------------------------
    // Threads
    // -------------------------------------------------------------------------

    private fun extractThreads(url: String): ImageExtractionResult? {
        val html = fetchText(url) ?: return null
        val scriptRegex = Regex("""<script[^>]*type="application/json"[^>]*>(.*?)</script>""", RegexOption.DOT_MATCHES_ALL)
        for (match in scriptRegex.findAll(html)) {
            val raw = match.groupValues[1]
            if (!raw.contains("image_versions2") && !raw.contains("carousel_media")) continue
            try {
                val root = json.parseToJsonElement(raw)
                val parsed = parseInstagramMediaTree(root, referer = url)
                if (parsed != null && parsed.images.isNotEmpty()) return parsed
            } catch (_: Exception) {
            }
        }
        return parseOpenGraphHtml(html, url).takeIf { it.images.isNotEmpty() }
    }

    // -------------------------------------------------------------------------
    // Direct image / OpenGraph fallback
    // -------------------------------------------------------------------------

    private fun checkContentTypeImage(url: String): ImageExtractionResult? {
        return try {
            val req = Request.Builder().url(url).head().header("User-Agent", DESKTOP_UA).build()
            client.newCall(req).execute().use { resp ->
                val ct = resp.header("Content-Type")?.lowercase().orEmpty()
                if (!ct.startsWith("image/")) return null
                val ext = when {
                    ct.contains("png") -> "png"
                    ct.contains("webp") -> "webp"
                    ct.contains("gif") -> "gif"
                    ct.contains("avif") -> "avif"
                    else -> "jpg"
                }
                ImageExtractionResult(
                    title = filenameFromUrl(url) ?: "Image",
                    images = listOf(ExtractedImage(url = url, ext = ext, index = 1)),
                )
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun extractOpenGraph(
        url: String,
        cookie: String? = null,
        userAgent: String = DESKTOP_UA,
    ): ImageExtractionResult {
        val html = fetchText(url, cookie = cookie, userAgent = userAgent) ?: return ImageExtractionResult()
        return parseOpenGraphHtml(html, url)
    }

    internal fun parseOpenGraphHtml(html: String, baseUrl: String): ImageExtractionResult {
        val metaTitle = extractMetaContent(html, "og:title")
            ?: extractMetaContent(html, "twitter:title")
            ?: Regex("""<title[^>]*>(.*?)</title>""", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL))
                .find(html)?.groupValues?.getOrNull(1)?.let(::unescapeHtml)?.trim()

        val rawImages = linkedSetOf<String>()
        listOf("og:image:secure_url", "og:image", "twitter:image", "twitter:image:src").forEach { prop ->
            extractMetaContent(html, prop)?.let { rawImages.add(resolveRelativeUrl(baseUrl, it)) }
        }

        val images = rawImages.mapIndexed { idx, imgUrl ->
            ExtractedImage(
                url = imgUrl,
                ext = guessExtFromUrl(imgUrl),
                index = idx + 1,
                referer = baseUrl,
            )
        }
        return ImageExtractionResult(title = metaTitle, images = images)
    }

    private fun extractMetaContent(html: String, key: String): String? {
        val escaped = Regex.escape(key)
        val p1 = Regex(
            """<meta[^>]+(?:property|name)=["']$escaped["'][^>]+content=["']([^"']+)["']""",
            RegexOption.IGNORE_CASE,
        )
        val p2 = Regex(
            """<meta[^>]+content=["']([^"']+)["'][^>]+(?:property|name)=["']$escaped["']""",
            RegexOption.IGNORE_CASE,
        )
        return (p1.find(html) ?: p2.find(html))?.groupValues?.getOrNull(1)?.let(::unescapeHtml)
    }

    // -------------------------------------------------------------------------
    // HTTP + JSON utilities
    // -------------------------------------------------------------------------

    private fun fetchText(
        url: String,
        cookie: String? = null,
        referer: String? = null,
        userAgent: String = DESKTOP_UA,
    ): String? {
        return try {
            val req = Request.Builder()
                .url(url)
                .header("User-Agent", userAgent)
                .header("Accept", "text/html,application/xhtml+xml,application/json;q=0.9,*/*;q=0.8")
                .header("Accept-Language", "en-US,en;q=0.9")
                .apply {
                    if (!cookie.isNullOrBlank()) header("Cookie", cookie)
                    if (!referer.isNullOrBlank()) header("Referer", referer)
                }
                .build()
            client.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) return null
                resp.body?.string()
            }
        } catch (_: Exception) {
            null
        }
    }

    private fun resolveFinalUrl(url: String, userAgent: String = DESKTOP_UA): String {
        return try {
            val req = Request.Builder().url(url).get().header("User-Agent", userAgent).build()
            client.newCall(req).execute().use { resp -> resp.request.url.toString() }
        } catch (_: Exception) {
            url
        }
    }

    private fun findJsonObjectWithKey(element: JsonElement, key: String): JsonObject? {
        return when (element) {
            is JsonObject -> {
                if (element.containsKey(key)) return element
                for (value in element.values) {
                    val found = findJsonObjectWithKey(value, key)
                    if (found != null) return found
                }
                null
            }
            is JsonArray -> {
                for (item in element) {
                    val found = findJsonObjectWithKey(item, key)
                    if (found != null) return found
                }
                null
            }
            else -> null
        }
    }

    companion object {
        private const val IG_APP_ID = "936619743392459"
        private const val EMBED_UA = "curl/8.4.0"
        private const val BOT_SSR_UA = "facebookexternalhit/1.1 (+http://www.facebook.com/externalhit_uatext.php)"
        private const val DESKTOP_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        fun defaultClient(): OkHttpClient = OkHttpClient.Builder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .build()

        fun directImageExtension(url: String): String? {
            val path = try {
                URI(url).path?.lowercase().orEmpty()
            } catch (_: Exception) {
                url.substringBefore('?').lowercase()
            }
            return when {
                path.endsWith(".jpg") || path.endsWith(".jpeg") -> "jpg"
                path.endsWith(".png") -> "png"
                path.endsWith(".webp") -> "webp"
                path.endsWith(".gif") -> "gif"
                path.endsWith(".avif") -> "avif"
                else -> null
            }
        }

        fun guessExtFromUrl(url: String): String {
            directImageExtension(url)?.let { return it }
            val lower = url.lowercase()
            return when {
                lower.contains("format=png") -> "png"
                lower.contains("format=webp") -> "webp"
                lower.contains("format=gif") -> "gif"
                else -> "jpg"
            }
        }

        private fun filenameFromUrl(url: String): String? {
            return try {
                URI(url).path?.substringAfterLast('/')?.substringBeforeLast('.')?.takeIf { it.isNotBlank() }
            } catch (_: Exception) {
                null
            }
        }

        private fun resolveRelativeUrl(baseUrl: String, candidate: String): String {
            return try {
                URI(baseUrl).resolve(candidate).toString()
            } catch (_: Exception) {
                candidate
            }
        }

        private fun extractCookieValue(cookieHeader: String?, name: String): String? {
            if (cookieHeader.isNullOrBlank()) return null
            return cookieHeader.split(";")
                .map { it.trim() }
                .firstOrNull { it.startsWith("$name=") }
                ?.substringAfter('=')
        }

        internal fun unescapeHtml(raw: String): String = raw
            .replace("&amp;", "&")
            .replace("&quot;", "\"")
            .replace("&#39;", "'")
            .replace("&#039;", "'")
            .replace("&#x27;", "'")
            .replace("&#064;", "@")
            .replace("&#x2019;", "’")
            .replace("&lt;", "<")
            .replace("&gt;", ">")
            .replace("\\u0026", "&")
    }
}

private fun JsonElement.asJsonObjectOrNull(): JsonObject? = this as? JsonObject
private fun JsonElement.asJsonArrayOrNull(): JsonArray? = this as? JsonArray
private fun JsonElement.asStringOrNull(): String? = (this as? JsonPrimitive)?.contentOrNull
private fun JsonElement.asIntOrNull(): Int? = (this as? JsonPrimitive)?.intOrNull
private fun JsonElement.asBooleanOrNull(): Boolean? = (this as? JsonPrimitive)?.booleanOrNull
