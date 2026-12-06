package dev.yoinks.android.core

import android.content.Context
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.coroutineContext

data class UnifiedProbeResult(
    val mediaInfo: MediaInfo,
    val choices: List<DownloadChoice>,
)

/**
 * Coordinates both the on-device `yt-dlp` video/audio engine and the SnapInsta-style
 * `ImageExtractor` so a user can paste ANY link (YouTube video, Instagram Reel, Instagram
 * photo/carousel, X photo tweet, Reddit gallery, Threads post, or direct image URL).
 */
class MediaProbeCoordinator(
    private val context: Context,
    private val ytDlpEngine: YtDlpEngine,
    private val imageExtractor: ImageExtractor,
    private val instagramWebExtractor: InstagramWebExtractor,
    private val gifConverter: GifConverter,
    private val historyStore: HistoryStore,
    private val mediaStorage: MediaStorage,
) {

    fun cancelActive() {
        ytDlpEngine.cancelActive()
        imageExtractor.cancelActive()
        instagramWebExtractor.cancelActive()
        gifConverter.cancelActive()
    }

    suspend fun probe(
        url: String,
        onStatus: (String) -> Unit,
    ): UnifiedProbeResult = withContext(Dispatchers.IO) {
        val platform = detectPlatform(url)
        val igCookie = if (platform.key == "instagram") historyStore.loadInstagramCookieHeader() else null
        val igCookieFile = if (platform.key == "instagram") historyStore.getInstagramCookieFile() else null

        // Fast path: direct image URL (no yt-dlp needed)
        if (ImageExtractor.directImageExtension(url) != null) {
            onStatus("inspecting image…")
            val extracted = imageExtractor.probeImages(url, platform, igCookie)
            val choices = buildImageChoices(extracted.images)
            return@withContext UnifiedProbeResult(
                mediaInfo = MediaInfo(
                    sourceUrl = url,
                    title = extracted.title ?: "Image",
                    platform = platform,
                    images = extracted.images,
                ),
                choices = choices,
            )
        }

        // Image-heavy platforms (Instagram, X, Reddit, Threads):
        // Try our SnapInsta-style image/carousel extractor AND yt-dlp (for reels/videos)
        val isPhotoPlatform = platform.key in setOf("instagram", "x", "reddit", "threads")
        var imageResult: ImageExtractionResult? = null
        var ytResult: YtDlpProbeResult? = null
        var ytError: Exception? = null

        if (isPhotoPlatform) {
            onStatus("checking photos & video…")
            imageResult = try {
                imageExtractor.probeImages(url, platform, igCookie)
            } catch (_: Exception) {
                null
            }
        }

        coroutineContext.ensureActive()

        val isInstagramStory = platform.key == "instagram" &&
            imageExtractor.extractInstagramStoryRef(url) != null
        val isInstagramReel = platform.key == "instagram" &&
            imageExtractor.isInstagramReelUrl(url)

        // Decide whether to probe with yt-dlp:
        // - Always for non-photo platforms (YouTube, TikTok, Vimeo, Twitch, etc.)
        // - For Instagram: skip yt-dlp if we ALREADY got a clean photo-only post/carousel
        //   or a Story with video/images via the v1 API (fast!), or a Reel that already found directVideos.
        val isExplicitInstagramPhotoPost = platform.key == "instagram" &&
            !isInstagramReel &&
            !isInstagramStory &&
            imageResult != null &&
            imageResult.images.isNotEmpty() &&
            imageResult.directVideos.isEmpty()

        val hasStoryMedia = isInstagramStory &&
            imageResult != null &&
            (imageResult.directVideos.isNotEmpty() || imageResult.images.isNotEmpty())

        val hasReelDirectVideo = isInstagramReel &&
            imageResult?.directVideos?.isNotEmpty() == true

        val shouldRunYtDlp = !isExplicitInstagramPhotoPost &&
            !hasStoryMedia &&
            !hasReelDirectVideo &&
            !(isInstagramStory && igCookieFile == null) &&
            !(platform.key == "reddit" && imageResult?.images?.isNotEmpty() == true) &&
            !(platform.key == "x" && (imageResult?.images?.isNotEmpty() == true || imageResult?.gifs?.isNotEmpty() == true))

        if (shouldRunYtDlp) {
            onStatus("fetching media info…")
            try {
                ytResult = ytDlpEngine.probe(url, igCookieFile)
            } catch (e: Exception) {
                // If an expired/challenged Instagram cookie caused yt-dlp to fail (e.g. redirect loop),
                // retry cleanly without cookies before giving up.
                if (igCookieFile != null) {
                    try {
                        ytResult = ytDlpEngine.probe(url, cookieFile = null)
                    } catch (anonErr: Exception) {
                        ytError = anonErr
                    }
                } else {
                    ytError = e
                }
            }
        }

        coroutineContext.ensureActive()

        // Headless Chromium WebView fallback for Instagram Reels (and logged-in Stories)
        // when embed & yt-dlp couldn't extract the video URL directly.
        if ((isInstagramReel || (isInstagramStory && !igCookie.isNullOrBlank())) &&
            ytResult == null &&
            imageResult?.directVideos.isNullOrEmpty()
        ) {
            onStatus(if (isInstagramStory) "loading story media…" else "loading reel video…")
            val webResult = try {
                // For public Reels, run cookieless first so a stale session never triggers ERR_TOO_MANY_REDIRECTS
                val webCookie = if (isInstagramStory) igCookie else null
                instagramWebExtractor.extractReelOrStory(url, cookieHeader = webCookie)
                    ?: if (isInstagramReel && !igCookie.isNullOrBlank()) {
                        instagramWebExtractor.extractReelOrStory(url, cookieHeader = igCookie)
                    } else {
                        null
                    }
            } catch (_: Exception) {
                null
            }
            if (webResult != null && (webResult.directVideos.isNotEmpty() || webResult.images.isNotEmpty())) {
                imageResult = webResult.copy(
                    title = webResult.title ?: imageResult?.title,
                    uploader = webResult.uploader ?: imageResult?.uploader,
                )
            }
        }

        coroutineContext.ensureActive()

        // Generic fallback: if yt-dlp failed on a non-photo site, try extracting og:image / page images
        if (ytResult == null && imageResult == null) {
            onStatus("checking for images…")
            imageResult = try {
                imageExtractor.probeImages(url, platform, igCookie)
            } catch (_: Exception) {
                null
            }
        }

        // Backup Twitter GIF detection if yt-dlp probed a /tweet_video/ URL directly
        val ytDetectedGifs = if (platform.key == "x" && imageResult?.gifs.isNullOrEmpty() && ytResult != null) {
            val tweetVideoFmt = ytResult.rawInfo.formats.orEmpty()
                .firstOrNull { it.url?.contains("/tweet_video/", ignoreCase = true) == true }
            if (tweetVideoFmt?.url != null) {
                listOf(
                    ExtractedGif(
                        mp4Url = tweetVideoFmt.url,
                        thumbnailUrl = ytResult.rawInfo.thumbnail,
                        width = tweetVideoFmt.width,
                        height = tweetVideoFmt.height,
                        index = 1,
                    ),
                )
            } else {
                emptyList()
            }
        } else {
            emptyList()
        }

        // Merge choices cleanly
        val mergedChoices = mutableListOf<DownloadChoice>()
        val ytChoices = ytResult?.choices.orEmpty()
        val extractedImages = imageResult?.images.orEmpty()
        val extractedGifs = imageResult?.gifs.orEmpty().ifEmpty { ytDetectedGifs }
        val directVideos = imageResult?.directVideos.orEmpty()

        // Smart Twitter GIF choices come FIRST so 1 tap downloads an actual animated `.gif`!
        if (extractedGifs.isNotEmpty()) {
            mergedChoices.addAll(buildGifChoices(extractedGifs))
        }

        if (ytChoices.isNotEmpty()) {
            mergedChoices.addAll(ytChoices)
            // If we also extracted carousel images (e.g. mixed Instagram post), add them too
            if (extractedImages.size > 1) {
                mergedChoices.addAll(buildImageChoices(extractedImages))
            }
        } else {
            if (directVideos.isNotEmpty()) {
                mergedChoices.addAll(directVideos)
            }
            // For a Reel with no video found, never pretend a bare thumbnail is the video download!
            val allowImages = !isInstagramReel || directVideos.isNotEmpty()
            if (allowImages && extractedImages.isNotEmpty()) {
                if (directVideos.isNotEmpty() && extractedImages.size == 1) {
                    val cover = extractedImages.first()
                    mergedChoices.add(
                        DownloadChoice.SingleImage(
                            label = "cover image · ${cover.ext}",
                            image = cover,
                        ),
                    )
                } else {
                    mergedChoices.addAll(buildImageChoices(extractedImages))
                }
            }
        }

        if (mergedChoices.isEmpty()) {
            val hint = imageResult?.authHint
            val message = when {
                !hint.isNullOrBlank() -> hint
                isInstagramReel && igCookie.isNullOrBlank() ->
                    "could not extract reel video anonymously — tap ▸ sign in ig to connect a local session"
                ytError != null -> ytError.message ?: "Could not extract media from this link."
                else -> "No downloadable video or image found at that link."
            }
            throw IllegalStateException(message)
        }

        val title = ytResult?.rawInfo?.title?.takeIf { it.isNotBlank() }
            ?: imageResult?.title?.takeIf { it.isNotBlank() }
            ?: "${platform.label} media"

        val uploader = ytResult?.rawInfo?.uploader?.takeIf { it.isNotBlank() }
            ?: ytResult?.rawInfo?.channel?.takeIf { it.isNotBlank() }
            ?: imageResult?.uploader

        val previewImages = when {
            extractedImages.isNotEmpty() -> extractedImages
            extractedGifs.any { !it.thumbnailUrl.isNullOrBlank() } -> extractedGifs.mapNotNull { gif ->
                gif.thumbnailUrl?.let { thumb ->
                    ExtractedImage(
                        url = thumb,
                        width = gif.width,
                        height = gif.height,
                        ext = "jpg",
                        index = gif.index,
                    )
                }
            }
            else -> emptyList()
        }

        val mediaInfo = MediaInfo(
            sourceUrl = url,
            title = title,
            platform = platform,
            uploader = uploader,
            durationSec = ytResult?.rawInfo?.duration,
            thumbnailUrl = ytResult?.rawInfo?.thumbnail
                ?: extractedImages.firstOrNull()?.url
                ?: extractedGifs.firstOrNull()?.thumbnailUrl,
            infoJsonPath = ytResult?.infoJsonPath,
            images = previewImages,
            authHint = imageResult?.authHint,
        )

        UnifiedProbeResult(mediaInfo = mediaInfo, choices = mergedChoices)
    }

    suspend fun download(
        mediaInfo: MediaInfo,
        choice: DownloadChoice,
        onProgress: (DownloadProgress) -> Unit,
        onProcessing: () -> Unit,
        onRefreshing: () -> Unit,
    ): SavedMedia = withContext(Dispatchers.IO) {
        val workDir = File(context.cacheDir, "yoink-work-${System.currentTimeMillis()}").apply { mkdirs() }
        val igCookie = if (mediaInfo.platform.key == "instagram") historyStore.loadInstagramCookieHeader() else null
        val igCookieFile = if (mediaInfo.platform.key == "instagram") historyStore.getInstagramCookieFile() else null

        try {
            when (choice) {
                is DownloadChoice.YtDlpVideo -> {
                    val downloadedFile = downloadWithYtDlpRetry(
                        url = mediaInfo.sourceUrl,
                        infoJsonPath = mediaInfo.infoJsonPath,
                        args = choice.ytDlpArgs,
                        workDir = workDir,
                        cookieFile = igCookieFile,
                        onProgress = onProgress,
                        onProcessing = onProcessing,
                        onRefreshing = onRefreshing,
                    )
                    mediaStorage.saveFile(downloadedFile, downloadedFile.name, isImage = false)
                }

                is DownloadChoice.YtDlpAudio -> {
                    val downloadedFile = downloadWithYtDlpRetry(
                        url = mediaInfo.sourceUrl,
                        infoJsonPath = mediaInfo.infoJsonPath,
                        args = choice.ytDlpArgs,
                        workDir = workDir,
                        cookieFile = igCookieFile,
                        onProgress = onProgress,
                        onProcessing = onProcessing,
                        onRefreshing = onRefreshing,
                    )
                    mediaStorage.saveFile(downloadedFile, downloadedFile.name, isImage = false)
                }

                is DownloadChoice.DirectVideo -> {
                    val base = sanitizeFileName(mediaInfo.title)
                    val tempFile = File(workDir, "$base.${choice.ext}")
                    imageExtractor.downloadDirectFile(
                        url = choice.url,
                        destFile = tempFile,
                        referer = choice.referer,
                        cookie = igCookie,
                        onProgress = onProgress,
                    )
                    mediaStorage.saveFile(tempFile, tempFile.name, isImage = false)
                }

                is DownloadChoice.SingleImage -> {
                    val base = sanitizeFileName(mediaInfo.title)
                    val suffix = if (mediaInfo.images.size > 1) "_${choice.image.index}" else ""
                    val tempFile = File(workDir, "$base$suffix.${choice.image.ext}")
                    imageExtractor.downloadDirectFile(
                        url = choice.image.url,
                        destFile = tempFile,
                        referer = choice.image.referer,
                        cookie = igCookie,
                        onProgress = onProgress,
                    )
                    mediaStorage.saveFile(tempFile, tempFile.name, isImage = true)
                }

                is DownloadChoice.AllImages -> {
                    val base = sanitizeFileName(mediaInfo.title)
                    val total = choice.images.size
                    var lastSaved: SavedMedia? = null
                    choice.images.forEachIndexed { idx, img ->
                        coroutineContext.ensureActive()
                        val tempFile = File(workDir, "${base}_${idx + 1}.${img.ext}")
                        imageExtractor.downloadDirectFile(
                            url = img.url,
                            destFile = tempFile,
                            referer = img.referer,
                            cookie = igCookie,
                            itemIndex = idx + 1,
                            totalItems = total,
                            onProgress = onProgress,
                        )
                        lastSaved = mediaStorage.saveFile(tempFile, tempFile.name, isImage = true)
                    }
                    val saved = lastSaved ?: throw IllegalStateException("No images were saved.")
                    saved.copy(
                        displayPath = "Pictures/Yoinks/ ($total images)",
                        count = total,
                    )
                }

                is DownloadChoice.AnimatedGif -> {
                    val base = sanitizeFileName(mediaInfo.title)
                    val suffix = if (choice.gif.index > 1) "_${choice.gif.index}" else ""
                    val tempMp4 = File(workDir, "$base$suffix.mp4")
                    val tempGif = File(workDir, "$base$suffix.gif")

                    imageExtractor.downloadDirectFile(
                        url = choice.gif.mp4Url,
                        destFile = tempMp4,
                        referer = choice.gif.referer,
                        onProgress = onProgress,
                    )

                    coroutineContext.ensureActive()
                    onProcessing()
                    gifConverter.convertMp4ToGif(inputMp4 = tempMp4, outputGif = tempGif)
                    mediaStorage.saveFile(tempGif, tempGif.name, isImage = true)
                }
            }
        } finally {
            workDir.deleteRecursively()
        }
    }

    private suspend fun downloadWithYtDlpRetry(
        url: String,
        infoJsonPath: String?,
        args: List<String>,
        workDir: File,
        cookieFile: File?,
        onProgress: (DownloadProgress) -> Unit,
        onProcessing: () -> Unit,
        onRefreshing: () -> Unit,
    ): File {
        return try {
            ytDlpEngine.download(
                url = url,
                infoJsonPath = infoJsonPath,
                choiceArgs = args,
                workDir = workDir,
                cookieFile = cookieFile,
                onProgress = onProgress,
                onProcessing = onProcessing,
            )
        } catch (firstError: Exception) {
            coroutineContext.ensureActive()
            if (infoJsonPath.isNullOrBlank()) throw firstError
            // Media URLs inside cached info.json can expire — retry with fresh extraction
            onRefreshing()
            ytDlpEngine.download(
                url = url,
                infoJsonPath = null,
                choiceArgs = args,
                workDir = workDir,
                cookieFile = cookieFile,
                onProgress = onProgress,
                onProcessing = onProcessing,
            )
        }
    }

    companion object {
        fun buildGifChoices(gifs: List<ExtractedGif>): List<DownloadChoice> {
            if (gifs.isEmpty()) return emptyList()
            val choices = mutableListOf<DownloadChoice>()
            gifs.forEachIndexed { idx, gif ->
                val dimPart = gif.dimensionsLabel.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                val title = if (gifs.size > 1) "animated gif ${idx + 1}/${gifs.size}" else "animated gif"
                choices.add(
                    DownloadChoice.AnimatedGif(
                        label = "$title · gif$dimPart · lossy ${GifConverter.DEFAULT_LOSSY_LEVEL}",
                        gif = gif,
                    ),
                )
            }
            // Also offer the original Twitter MP4 right below in case the user wants it
            gifs.forEachIndexed { idx, gif ->
                val dimPart = gif.dimensionsLabel.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                val title = if (gifs.size > 1) "original video ${idx + 1}/${gifs.size}" else "original video"
                choices.add(
                    DownloadChoice.DirectVideo(
                        label = "$title · mp4$dimPart",
                        url = gif.mp4Url,
                        ext = "mp4",
                        referer = gif.referer,
                    ),
                )
            }
            return choices
        }

        fun buildImageChoices(images: List<ExtractedImage>): List<DownloadChoice> {
            if (images.isEmpty()) return emptyList()
            val choices = mutableListOf<DownloadChoice>()
            if (images.size > 1) {
                choices.add(
                    DownloadChoice.AllImages(
                        label = "all images (${images.size}) · ${images.first().ext}",
                        images = images,
                    ),
                )
            }
            images.forEachIndexed { idx, img ->
                val dimPart = img.dimensionsLabel.takeIf { it.isNotEmpty() }?.let { " · $it" }.orEmpty()
                val title = if (images.size > 1) "image ${idx + 1}/${images.size}" else "original image"
                choices.add(
                    DownloadChoice.SingleImage(
                        label = "$title · ${img.ext}$dimPart",
                        image = img,
                    ),
                )
            }
            return choices
        }
    }
}
