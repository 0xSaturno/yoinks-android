package dev.yoinks.android.core

import android.content.Context
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.util.UUID

@Serializable
data class YtDlpRawVideoInfo(
    val title: String? = null,
    val uploader: String? = null,
    val channel: String? = null,
    val duration: Double? = null,
    val thumbnail: String? = null,
    @SerialName("webpage_url") val webpageUrl: String? = null,
    @SerialName("extractor_key") val extractorKey: String? = null,
    val formats: List<YtDlpRawFormat>? = null,
)

@Serializable
data class YtDlpRawFormat(
    @SerialName("format_id") val formatId: String = "",
    val url: String? = null,
    val ext: String? = null,
    val vcodec: String? = null,
    val acodec: String? = null,
    val height: Int? = null,
    val width: Int? = null,
    val abr: Double? = null,
    val tbr: Double? = null,
    val filesize: Long? = null,
    @SerialName("filesize_approx") val filesizeApprox: Long? = null,
)

data class YtDlpProbeResult(
    val rawInfo: YtDlpRawVideoInfo,
    val infoJsonPath: String,
    val choices: List<DownloadChoice>,
)

/**
 * On-device yt-dlp + FFmpeg engine ported faithfully from pablostanley/yoinks `src/lib/ytdlp.ts`.
 */
class YtDlpEngine(private val context: Context) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile
    private var activeProcessId: String? = null

    fun version(): String? = try {
        YoutubeDL.getInstance().version(context)
    } catch (_: Exception) {
        null
    }

    suspend fun updateEngine(): YoutubeDL.UpdateStatus? = withContext(Dispatchers.IO) {
        YoutubeDL.getInstance().updateYoutubeDL(context, YoutubeDL.UpdateChannel._STABLE)
    }

    fun cancelActive() {
        val pid = activeProcessId ?: return
        activeProcessId = null
        try {
            YoutubeDL.getInstance().destroyProcessById(pid)
        } catch (_: Exception) {
        }
    }

    suspend fun probe(url: String, cookieFile: File? = null): YtDlpProbeResult = withContext(Dispatchers.IO) {
        val processId = "yoink-probe-${UUID.randomUUID()}"
        activeProcessId = processId
        try {
            val request = YoutubeDLRequest(url).apply {
                addOption("-J")
                addOption("--no-playlist")
                addOption("--no-warnings")
                if (cookieFile != null && cookieFile.exists()) {
                    addOption("--cookies", cookieFile.absolutePath)
                }
            }
            val response = YoutubeDL.getInstance().execute(request, processId, null)
            val stdout = response.out.trim()
            if (stdout.isEmpty()) {
                throw IllegalStateException(cleanYtDlpError(response.err).ifBlank { "No video metadata returned." })
            }
            val rawInfo = try {
                json.decodeFromString<YtDlpRawVideoInfo>(stdout)
            } catch (e: Exception) {
                throw IllegalStateException("Could not parse video info from yt-dlp.", e)
            }

            val infoFile = File(context.cacheDir, "yoinks-info-${System.currentTimeMillis()}.json")
            infoFile.writeText(stdout)

            YtDlpProbeResult(
                rawInfo = rawInfo,
                infoJsonPath = infoFile.absolutePath,
                choices = buildChoices(rawInfo),
            )
        } catch (e: Exception) {
            throw IllegalStateException(cleanYtDlpError(e.message.orEmpty()).ifBlank { e.message ?: "Probe failed." }, e)
        } finally {
            if (activeProcessId == processId) activeProcessId = null
        }
    }

    suspend fun download(
        url: String,
        infoJsonPath: String?,
        choiceArgs: List<String>,
        workDir: File,
        cookieFile: File? = null,
        onProgress: (DownloadProgress) -> Unit,
        onProcessing: () -> Unit,
    ): File = withContext(Dispatchers.IO) {
        workDir.mkdirs()
        val processId = "yoink-dl-${UUID.randomUUID()}"
        activeProcessId = processId

        val request = if (!infoJsonPath.isNullOrBlank() && File(infoJsonPath).exists()) {
            YoutubeDLRequest(emptyList()).apply {
                addOption("--load-info-json", infoJsonPath)
            }
        } else {
            YoutubeDLRequest(url)
        }

        // Apply choice args pairs/flags
        var i = 0
        while (i < choiceArgs.size) {
            val arg = choiceArgs[i]
            val next = choiceArgs.getOrNull(i + 1)
            if (arg.startsWith("-") && next != null && !next.startsWith("-")) {
                request.addOption(arg, next)
                i += 2
            } else {
                request.addOption(arg)
                i += 1
            }
        }

        request.apply {
            addOption("--no-playlist")
            addOption("--no-warnings")
            addOption("--newline")
            addOption("--no-quiet")
            addOption("--progress")
            addOption("--progress-template", "download:$PROGRESS_TEMPLATE")
            addOption("--print", "after_move:filepath")
            addOption("--no-simulate")
            addOption("-o", File(workDir, "%(title).60s.%(ext)s").absolutePath)
            if (cookieFile != null && cookieFile.exists()) {
                addOption("--cookies", cookieFile.absolutePath)
            }
        }

        var filepath = ""
        var part = 0
        var totalParts = 1
        var lastDownloaded = 0L

        try {
            val response = YoutubeDL.getInstance().execute(request, processId) { progressPct, etaSec, rawLine ->
                val line = rawLine.trim()
                if (line.startsWith(PROGRESS_PREFIX)) {
                    val parts = line.removePrefix(PROGRESS_PREFIX).split("|")
                    val downloaded = parseDoubleOrNull(parts.getOrNull(0))?.toLong() ?: 0L
                    val total = parseDoubleOrNull(parts.getOrNull(1))?.toLong()
                        ?: parseDoubleOrNull(parts.getOrNull(2))?.toLong()
                    val speed = parseDoubleOrNull(parts.getOrNull(3))
                    val eta = parseDoubleOrNull(parts.getOrNull(4))?.toLong()
                        ?: etaSec.takeIf { it > 0L }

                    if (downloaded < lastDownloaded) part++
                    lastDownloaded = downloaded

                    onProgress(
                        DownloadProgress(
                            downloadedBytes = downloaded,
                            totalBytes = total,
                            speedBytesPerSec = speed,
                            etaSec = eta,
                            part = part,
                            totalParts = totalParts,
                            percentOverride = if (total == null && progressPct >= 0f) progressPct / 100f else null,
                        ),
                    )
                } else if (line.contains("Downloading 1 format(s):")) {
                    val fmtPart = line.substringAfter("format(s):", "").trim()
                    if (fmtPart.isNotEmpty()) {
                        totalParts = fmtPart.split("+").size.coerceAtLeast(1)
                    }
                } else if (line.contains("[Merger]") || line.contains("[ExtractAudio]")) {
                    onProcessing()
                } else if (line.startsWith("/") && File(line).exists()) {
                    filepath = line
                } else if (progressPct >= 0f) {
                    onProgress(
                        DownloadProgress(
                            percentOverride = progressPct / 100f,
                            etaSec = etaSec.takeIf { it > 0L },
                            part = part,
                            totalParts = totalParts,
                        ),
                    )
                }
            }

            // Parse printed filepath from stdout if callback missed the final line
            if (filepath.isBlank()) {
                filepath = response.out
                    .lineSequence()
                    .map { it.trim() }
                    .lastOrNull { it.startsWith("/") && File(it).exists() }
                    .orEmpty()
            }

            // Fallback: pick the newest non-part file in workDir
            val resultFile = filepath.takeIf { it.isNotBlank() }?.let(::File)
                ?: workDir.listFiles()
                    ?.filter { it.isFile && !it.name.endsWith(".part") && !it.name.endsWith(".ytdl") }
                    ?.maxByOrNull { it.lastModified() }
                ?: throw IllegalStateException(
                    cleanYtDlpError(response.err).ifBlank { "Download completed, but output file was not found." },
                )

            resultFile
        } catch (e: Exception) {
            // Clean up any partial files on cancel or failure
            workDir.listFiles()?.forEach { f ->
                if (f.name.endsWith(".part") || f.name.endsWith(".ytdl")) f.delete()
            }
            throw IllegalStateException(cleanYtDlpError(e.message.orEmpty()).ifBlank { e.message ?: "Download failed." }, e)
        } finally {
            if (activeProcessId == processId) activeProcessId = null
        }
    }

    companion object {
        private const val MAX_VIDEO_CHOICES = 8
        private const val PROGRESS_PREFIX = "YOINK|"
        private const val PROGRESS_TEMPLATE =
            "${PROGRESS_PREFIX}%(progress.downloaded_bytes)s|%(progress.total_bytes)s|%(progress.total_bytes_estimate)s|%(progress.speed)s|%(progress.eta)s"

        /**
         * Faithful Kotlin port of `buildChoices` from `pablostanley/yoinks/src/lib/ytdlp.ts`,
         * plus a `▣ thumbnail · jpg` image choice when a cover thumbnail is available.
         */
        fun buildChoices(info: YtDlpRawVideoInfo): List<DownloadChoice> {
            val formats = info.formats.orEmpty()
            val choices = mutableListOf<DownloadChoice>()

            val audioOnly = formats.filter {
                !it.acodec.isNullOrBlank() && it.acodec != "none" &&
                    (it.vcodec.isNullOrBlank() || it.vcodec == "none")
            }
            val bestAudio = audioOnly.maxByOrNull { it.abr ?: it.tbr ?: 0.0 }
            val audioSize = bestAudio?.filesize ?: bestAudio?.filesizeApprox

            val videos = formats.filter {
                !it.vcodec.isNullOrBlank() && it.vcodec != "none" && (it.height ?: 0) > 0
            }
            val heights = videos.mapNotNull { it.height }.distinct().sortedDescending()

            for (height in heights.take(MAX_VIDEO_CHOICES)) {
                val candidates = videos.filter { it.height == height }
                val best = candidates.maxByOrNull(::scoreVideo) ?: continue
                val muxed = !best.acodec.isNullOrBlank() && best.acodec != "none"
                val videoBytes = best.filesize ?: best.filesizeApprox ?: 0L
                val totalSize = videoBytes + if (muxed) 0L else (audioSize ?: 0L)
                val sizeLabel = if (totalSize > 0L) " · ~${formatBytes(totalSize)}" else ""
                choices.add(
                    DownloadChoice.YtDlpVideo(
                        label = "${height}p · mp4$sizeLabel",
                        height = height,
                        ytDlpArgs = listOf(
                            "-f",
                            "bv*[height=$height]+ba/b[height=$height]/bv*[height<=$height]+ba/b",
                            "--merge-output-format",
                            "mp4",
                        ),
                    ),
                )
            }

            if (choices.isEmpty()) {
                choices.add(
                    DownloadChoice.YtDlpVideo(
                        label = "best available · mp4",
                        height = null,
                        ytDlpArgs = listOf("-f", "bv*+ba/b", "--merge-output-format", "mp4"),
                    ),
                )
            }

            val audioSizeLabel = if (audioSize != null && audioSize > 0L) " · ~${formatBytes(audioSize)}" else ""
            choices.add(
                DownloadChoice.YtDlpAudio(
                    label = "audio only · mp3$audioSizeLabel",
                    ytDlpArgs = listOf("-f", "ba/b", "-x", "--audio-format", "mp3", "--audio-quality", "0"),
                ),
            )

            // Bonus: allow yoinking the high-res thumbnail as an image too
            val thumb = info.thumbnail?.takeIf { it.startsWith("http") }
            if (thumb != null) {
                choices.add(
                    DownloadChoice.SingleImage(
                        label = "thumbnail · ${ImageExtractor.guessExtFromUrl(thumb)}",
                        image = ExtractedImage(
                            url = thumb,
                            ext = ImageExtractor.guessExtFromUrl(thumb),
                            index = 1,
                        ),
                    ),
                )
            }

            return choices
        }

        private fun scoreVideo(f: YtDlpRawFormat): Double {
            var score = f.tbr ?: 0.0
            if (f.ext == "mp4") score += 10_000.0
            if (f.vcodec?.startsWith("avc") == true) score += 5_000.0
            return score
        }

        internal fun cleanYtDlpError(stderr: String): String {
            val errorLine = stderr.lineSequence()
                .map { it.trim() }
                .filter { it.startsWith("ERROR:") }
                .lastOrNull()
                ?: return ""
            return errorLine.replace(Regex("""^ERROR:\s*(\[[^\]]+]\s*)?"""), "").trim()
        }

        private fun parseDoubleOrNull(raw: String?): Double? {
            if (raw.isNullOrBlank() || raw == "NA" || raw == "None") return null
            return raw.toDoubleOrNull()?.takeIf { it.isFinite() }
        }
    }
}
