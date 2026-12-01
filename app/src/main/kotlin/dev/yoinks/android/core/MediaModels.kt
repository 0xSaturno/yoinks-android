package dev.yoinks.android.core

import android.net.Uri

data class ExtractedImage(
    val url: String,
    val width: Int? = null,
    val height: Int? = null,
    val ext: String = "jpg",
    val index: Int = 1,
    val referer: String? = null,
) {
    val dimensionsLabel: String
        get() = if (width != null && height != null && width > 0 && height > 0) {
            "${width}×${height}"
        } else {
            ""
        }
}

data class ExtractedGif(
    val mp4Url: String,
    val thumbnailUrl: String? = null,
    val width: Int? = null,
    val height: Int? = null,
    val index: Int = 1,
    val referer: String? = null,
) {
    val dimensionsLabel: String
        get() = if (width != null && height != null && width > 0 && height > 0) {
            "${width}×${height}"
        } else {
            ""
        }
}

data class MediaInfo(
    val sourceUrl: String,
    val title: String,
    val platform: Platform,
    val uploader: String? = null,
    val durationSec: Double? = null,
    val thumbnailUrl: String? = null,
    val infoJsonPath: String? = null,
    val images: List<ExtractedImage> = emptyList(),
    val authHint: String? = null,
)

enum class ChoiceKind(val icon: String) {
    VIDEO("▶"),
    AUDIO("♪"),
    IMAGE("▣"),
}

sealed interface DownloadChoice {
    val label: String
    val kind: ChoiceKind

    data class YtDlpVideo(
        override val label: String,
        val ytDlpArgs: List<String>,
        val height: Int?,
    ) : DownloadChoice {
        override val kind: ChoiceKind = ChoiceKind.VIDEO
    }

    data class YtDlpAudio(
        override val label: String,
        val ytDlpArgs: List<String>,
    ) : DownloadChoice {
        override val kind: ChoiceKind = ChoiceKind.AUDIO
    }

    data class DirectVideo(
        override val label: String,
        val url: String,
        val ext: String = "mp4",
        val referer: String? = null,
    ) : DownloadChoice {
        override val kind: ChoiceKind = ChoiceKind.VIDEO
    }

    data class SingleImage(
        override val label: String,
        val image: ExtractedImage,
    ) : DownloadChoice {
        override val kind: ChoiceKind = ChoiceKind.IMAGE
    }

    data class AllImages(
        override val label: String,
        val images: List<ExtractedImage>,
    ) : DownloadChoice {
        override val kind: ChoiceKind = ChoiceKind.IMAGE
    }

    data class AnimatedGif(
        override val label: String,
        val gif: ExtractedGif,
    ) : DownloadChoice {
        override val kind: ChoiceKind = ChoiceKind.IMAGE
    }

    fun formattedLabel(): String = "${kind.icon} $label"
}

data class DownloadProgress(
    val downloadedBytes: Long = 0L,
    val totalBytes: Long? = null,
    val speedBytesPerSec: Double? = null,
    val etaSec: Long? = null,
    val part: Int = 0,
    val totalParts: Int = 1,
    val itemIndex: Int? = null,
    val totalItems: Int? = null,
    val percentOverride: Float? = null,
) {
    val fraction: Float?
        get() = when {
            percentOverride != null -> percentOverride.coerceIn(0f, 1f)
            totalBytes != null && totalBytes > 0L -> (downloadedBytes.toFloat() / totalBytes.toFloat()).coerceIn(0f, 1f)
            else -> null
        }
}

data class SavedMedia(
    val displayPath: String,
    val contentUri: Uri?,
    val mimeType: String,
    val count: Int = 1,
)
