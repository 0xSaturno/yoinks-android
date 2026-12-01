package dev.yoinks.android.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import coil3.compose.AsyncImage
import dev.yoinks.android.core.DownloadChoice
import dev.yoinks.android.core.DownloadProgress
import dev.yoinks.android.core.ExtractedImage
import dev.yoinks.android.core.SavedMedia
import dev.yoinks.android.core.formatBytes
import dev.yoinks.android.core.formatDuration
import dev.yoinks.android.core.formatEta
import dev.yoinks.android.core.formatSpeed
import dev.yoinks.android.core.truncate
import dev.yoinks.android.ui.components.BrailleSpinner
import dev.yoinks.android.ui.components.EngineDialog
import dev.yoinks.android.ui.components.HistoryDialog
import dev.yoinks.android.ui.components.InstagramLoginDialog
import dev.yoinks.android.ui.components.ShortcutHint
import dev.yoinks.android.ui.components.TuiBorderButton
import dev.yoinks.android.ui.components.TuiFramedInput
import dev.yoinks.android.ui.components.TuiPanel
import dev.yoinks.android.ui.components.TuiProgressBar
import dev.yoinks.android.ui.components.TuiShortcuts
import dev.yoinks.android.ui.components.YoinksLogo
import dev.yoinks.android.ui.theme.LocalYoinksPalette
import dev.yoinks.android.ui.theme.YoinksMonoFamily

private const val TAGLINE = "yoink any video or image. paste. yoink. done."
private const val PLATFORMS_LINE = "youtube · x · instagram · threads · tiktok · +1800 more"

@Composable
fun YoinksScreen(
    state: YoinksUiState,
    onUrlChange: (String) -> Unit,
    onSubmitUrl: () -> Unit,
    onAcceptClipboard: () -> Unit,
    onPickChoice: (Int) -> Unit,
    onCancelRun: () -> Unit,
    onResetToInput: () -> Unit,
    onLogoTap: () -> Unit,
    onCycleTheme: () -> Unit,
    onOpenHistory: () -> Unit,
    onCloseHistory: () -> Unit,
    onSelectHistory: (String) -> Unit,
    onClearHistory: () -> Unit,
    onOpenEngine: () -> Unit,
    onCloseEngine: () -> Unit,
    onUpdateYtDlp: () -> Unit,
    onOpenInstagramLogin: () -> Unit,
    onCloseInstagramLogin: () -> Unit,
    onSaveInstagramCookies: (String) -> Unit,
    onClearInstagramCookies: () -> Unit,
    onOpenSavedMedia: (SavedMedia) -> Unit,
    onShareSavedMedia: (SavedMedia) -> Unit,
) {
    val palette = LocalYoinksPalette.current

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .systemBarsPadding()
            .imePadding(),
        contentAlignment = Alignment.Center,
    ) {
        BoxWithConstraints(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 28.dp),
            contentAlignment = Alignment.Center,
        ) {
            val isWide = maxWidth >= 640.dp
            val maxContentWidth = if (isWide) 680.dp else 520.dp

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = maxContentWidth),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Center,
            ) {
                // 1. Animated pixel/block-art logo (tap to go home)
                YoinksLogo(
                    onClick = onLogoTap,
                    cellWidth = if (isWide) 10.dp else 8.5.dp,
                    cellHeight = if (isWide) 20.dp else 17.dp,
                )

                Spacer(Modifier.height(16.dp))

                // 2. Tagline + platforms line
                Text(
                    text = TAGLINE,
                    color = palette.primary,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 13.sp,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(4.dp))
                Text(
                    text = PLATFORMS_LINE,
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 11.sp,
                    textAlign = TextAlign.Center,
                )

                Spacer(Modifier.height(24.dp))

                // 3. Active phase body
                when (val phase = state.phase) {
                    is YoinksPhase.Input -> InputSection(
                        urlInput = state.urlInput,
                        warning = phase.warning,
                        clipboardUrl = state.clipboardUrl,
                        onUrlChange = onUrlChange,
                        onSubmit = onSubmitUrl,
                        onAcceptClipboard = onAcceptClipboard,
                    )

                    is YoinksPhase.Probing -> ProbingSection(
                        url = state.url,
                        platformLabel = phase.platform.label,
                    )

                    is YoinksPhase.Picking -> PickingSection(
                        phase = phase,
                        isWide = isWide,
                        onPickChoice = onPickChoice,
                    )

                    is YoinksPhase.Downloading -> DownloadingSection(
                        phase = phase,
                    )

                    is YoinksPhase.Done -> DoneSection(
                        saved = phase.saved,
                        onYoinkAnother = onResetToInput,
                        onOpen = { onOpenSavedMedia(phase.saved) },
                        onShare = { onShareSavedMedia(phase.saved) },
                    )

                    is YoinksPhase.Error -> ErrorSection(
                        message = phase.message,
                        showIgAuthAction = phase.showIgAuthAction,
                        onRetry = onResetToInput,
                        onOpenIgLogin = onOpenInstagramLogin,
                    )
                }

                Spacer(Modifier.height(28.dp))

                // 4. Footer shortcut hints (faithful to Yoinks TUI & tappable)
                val leadingStatus = (state.phase as? YoinksPhase.Probing)?.status
                val hints = buildFooterHints(
                    state = state,
                    onSubmitUrl = onSubmitUrl,
                    onOpenHistory = onOpenHistory,
                    onCancelRun = onCancelRun,
                    onResetToInput = onResetToInput,
                    onOpenEngine = onOpenEngine,
                    onCycleTheme = onCycleTheme,
                )
                TuiShortcuts(
                    items = hints,
                    leadingStatus = leadingStatus,
                )
            }
        }
    }

    // Overlays
    if (state.showHistory) {
        HistoryDialog(
            history = state.history,
            onSelect = onSelectHistory,
            onClear = onClearHistory,
            onDismiss = onCloseHistory,
        )
    }

    if (state.showEngine) {
        EngineDialog(
            ytDlpVersion = state.ytDlpVersion,
            isUpdating = state.isUpdatingEngine,
            updateStatus = state.engineUpdateStatus,
            hasInstagramSession = state.hasInstagramSession,
            onUpdateYtDlp = onUpdateYtDlp,
            onOpenInstagramLogin = onOpenInstagramLogin,
            onClearInstagramSession = onClearInstagramCookies,
            onDismiss = onCloseEngine,
        )
    }

    if (state.showInstagramLogin) {
        InstagramLoginDialog(
            onCookiesCaptured = onSaveInstagramCookies,
            onDismiss = onCloseInstagramLogin,
        )
    }
}

@Composable
private fun InputSection(
    urlInput: String,
    warning: String?,
    clipboardUrl: String?,
    onUrlChange: (String) -> Unit,
    onSubmit: () -> Unit,
    onAcceptClipboard: () -> Unit,
) {
    val palette = LocalYoinksPalette.current
    val clipboardOffered = !clipboardUrl.isNullOrBlank() && urlInput.isEmpty()
    val clipboardAccepted = !clipboardUrl.isNullOrBlank() && urlInput == clipboardUrl

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        TuiFramedInput(
            title = "Paste a link",
            value = urlInput,
            onValueChange = onUrlChange,
            onSubmit = onSubmit,
            placeholder = "https://youtube.com/watch?v=…",
            buttonLabel = "yoink",
        )

        Spacer(Modifier.height(10.dp))

        when {
            warning != null -> {
                Text(
                    text = "✗ $warning",
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
            clipboardOffered -> {
                Text(
                    text = "link in your clipboard — tap to paste it",
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .clip(RoundedCornerShape(4.dp))
                        .clickable(onClick = onAcceptClipboard)
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
            clipboardAccepted -> {
                Text(
                    text = "from your clipboard — tap yoink",
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

@Composable
private fun ProbingSection(
    url: String,
    platformLabel: String,
) {
    TuiFramedInput(
        title = platformLabel,
        value = url,
        onValueChange = {},
        onSubmit = {},
        buttonLabel = "yoink",
        buttonDim = true,
        readOnly = true,
    )
}

@Composable
private fun PickingSection(
    phase: YoinksPhase.Picking,
    isWide: Boolean,
    onPickChoice: (Int) -> Unit,
) {
    val onTapImage: (ExtractedImage) -> Unit = { img ->
        val idx = phase.choices.indexOfFirst {
            (it is DownloadChoice.SingleImage && it.image.url == img.url) ||
                (it is DownloadChoice.AnimatedGif && it.gif.thumbnailUrl == img.url)
        }
        if (idx >= 0) onPickChoice(idx)
    }

    if (isWide) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(20.dp),
            verticalAlignment = Alignment.Top,
        ) {
            MediaMetaColumn(
                phase = phase,
                onTapImage = onTapImage,
                modifier = Modifier
                    .weight(1f)
                    .padding(top = 8.dp),
            )
            DownloadChoicesPanel(
                choices = phase.choices,
                selectedIndex = phase.selectedIndex,
                onPickChoice = onPickChoice,
                modifier = Modifier.weight(1.1f),
            )
        }
    } else {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            MediaMetaColumn(
                phase = phase,
                onTapImage = onTapImage,
            )
            DownloadChoicesPanel(
                choices = phase.choices,
                selectedIndex = phase.selectedIndex,
                onPickChoice = onPickChoice,
            )
        }
    }
}

@Composable
private fun MediaMetaColumn(
    phase: YoinksPhase.Picking,
    onTapImage: (ExtractedImage) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    val info = phase.mediaInfo
    val metaLine = buildString {
        append("▸ ")
        append(info.platform.label)
        val dur = formatDuration(info.durationSec)
        if (dur.isNotEmpty()) append(" · $dur")
        if (!info.uploader.isNullOrBlank()) append(" · ${info.uploader}")
        if (info.images.size > 1) append(" · ${info.images.size} images")
    }

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = info.title,
            color = palette.primary,
            fontFamily = YoinksMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 14.sp,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = metaLine,
            color = palette.gray,
            fontFamily = YoinksMonoFamily,
            fontSize = 12.sp,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        // Compact TUI-framed preview strip for SnapInsta-style photo / carousel posts
        if (info.images.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            ImagePreviewStrip(
                images = info.images,
                onTapImage = onTapImage,
            )
        }
    }
}

@Composable
private fun ImagePreviewStrip(
    images: List<ExtractedImage>,
    onTapImage: (ExtractedImage) -> Unit,
) {
    val palette = LocalYoinksPalette.current
    LazyRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        itemsIndexed(images) { idx, img ->
            Box(
                modifier = Modifier
                    .size(72.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .border(1.dp, palette.border, RoundedCornerShape(4.dp))
                    .background(palette.surface)
                    .clickable { onTapImage(img) },
            ) {
                AsyncImage(
                    model = img.url,
                    contentDescription = "Image ${idx + 1}",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
                if (images.size > 1) {
                    Text(
                        text = "${idx + 1}",
                        color = palette.onButton,
                        fontFamily = YoinksMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 10.sp,
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .background(palette.primary.copy(alpha = 0.85f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    )
                }
            }
        }
    }
}

@Composable
private fun DownloadChoicesPanel(
    choices: List<DownloadChoice>,
    selectedIndex: Int,
    onPickChoice: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    TuiPanel(title = "Download", modifier = modifier) {
        choices.forEachIndexed { index, choice ->
            val isHighlighted = index == selectedIndex
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(4.dp))
                    .clickable { onPickChoice(index) }
                    .padding(vertical = 7.dp, horizontal = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (isHighlighted) "❯" else " ",
                    color = if (isHighlighted) palette.selectionAccent else palette.primary,
                    fontFamily = YoinksMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 13.sp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = choice.formattedLabel(),
                    color = if (isHighlighted) palette.selectionAccent else palette.primary,
                    fontFamily = YoinksMonoFamily,
                    fontWeight = if (isHighlighted) FontWeight.Bold else FontWeight.Normal,
                    fontSize = 13.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun DownloadingSection(
    phase: YoinksPhase.Downloading,
) {
    val palette = LocalYoinksPalette.current
    val header = buildString {
        val t = phase.mediaInfo.title
        if (t.isNotBlank()) append("${truncate(t, 36)} · ")
        append(phase.choice.label)
    }

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = header,
            color = palette.gray,
            fontFamily = YoinksMonoFamily,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(16.dp))

        val progress = phase.progress
        val fraction = progress?.fraction

        when {
            phase.processing -> {
                TuiProgressBar(percent = 1f)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrailleSpinner()
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "processing…",
                        color = palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 12.sp,
                    )
                }
            }

            fraction != null -> {
                TuiProgressBar(percent = fraction)
                Spacer(Modifier.height(12.dp))
                Text(
                    text = formatDownloadMeta(progress),
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }

            progress != null -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrailleSpinner()
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = "downloading…",
                        color = palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 12.sp,
                    )
                }
                Spacer(Modifier.height(12.dp))
                Text(
                    text = formatIndeterminateMeta(progress),
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                    textAlign = TextAlign.Center,
                )
            }

            else -> {
                TuiProgressBar(percent = 0f)
                Spacer(Modifier.height(12.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    BrailleSpinner()
                    Spacer(Modifier.width(6.dp))
                    Text(
                        text = if (phase.refreshing) {
                            "link expired — grabbing a fresh one…"
                        } else {
                            "starting download…"
                        },
                        color = palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 12.sp,
                    )
                }
            }
        }
    }
}

@Composable
private fun DoneSection(
    saved: SavedMedia,
    onYoinkAnother: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
) {
    val palette = LocalYoinksPalette.current
    val leadText = if (saved.count > 1) "✓ yoinked ${saved.count} images! " else "✓ yoinked! "
    val suffixText = if (saved.count > 1) "find your files in:" else "find your file in:"

    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = buildAnnotatedString {
                withStyle(SpanStyle(color = palette.primary, fontWeight = FontWeight.Bold)) {
                    append(leadText)
                }
                withStyle(SpanStyle(color = palette.primary)) {
                    append(suffixText)
                }
            },
            fontFamily = YoinksMonoFamily,
            fontSize = 14.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = saved.displayPath,
            color = palette.gray,
            fontFamily = YoinksMonoFamily,
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )

        Spacer(Modifier.height(18.dp))

        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TuiBorderButton(
                label = "↵ yoink another",
                onClick = onYoinkAnother,
            )
            if (saved.contentUri != null) {
                TuiBorderButton(
                    label = "↗ open",
                    emphasized = false,
                    onClick = onOpen,
                )
                TuiBorderButton(
                    label = "↗ share",
                    emphasized = false,
                    onClick = onShare,
                )
            }
        }
    }
}

@Composable
private fun ErrorSection(
    message: String,
    showIgAuthAction: Boolean,
    onRetry: () -> Unit,
    onOpenIgLogin: () -> Unit,
) {
    val palette = LocalYoinksPalette.current
    Column(
        modifier = Modifier.fillMaxWidth(),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(
            text = "✗ $message",
            color = palette.primary,
            fontFamily = YoinksMonoFamily,
            fontWeight = FontWeight.Bold,
            fontSize = 13.sp,
            textAlign = TextAlign.Center,
        )
        Spacer(Modifier.height(16.dp))
        Row(
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            TuiBorderButton(
                label = "↵ try again",
                onClick = onRetry,
            )
            if (showIgAuthAction) {
                TuiBorderButton(
                    label = "▸ sign in ig",
                    emphasized = false,
                    onClick = onOpenIgLogin,
                )
            }
        }
    }
}

private fun formatDownloadMeta(progress: DownloadProgress): String {
    val part = when {
        progress.itemIndex != null && progress.totalItems != null && progress.totalItems > 1 ->
            "image ${progress.itemIndex}/${progress.totalItems}  "
        progress.totalParts > 1 ->
            "part ${progress.part + 1}/${progress.totalParts}  "
        else -> ""
    }
    val speed = formatSpeed(progress.speedBytesPerSec)
    val eta = formatEta(progress.etaSec).takeIf { it.isNotEmpty() }?.let { "$it left" }.orEmpty()
    val info = listOf(speed, eta).filter { it.isNotEmpty() }.joinToString("  ")
    return "$part$info".trim().ifEmpty { "downloading…" }
}

private fun formatIndeterminateMeta(progress: DownloadProgress): String {
    val part = if (progress.totalParts > 1) "part ${progress.part + 1}/${progress.totalParts}  " else ""
    val bytes = formatBytes(progress.downloadedBytes)
    val speed = formatSpeed(progress.speedBytesPerSec)
    return "$part${listOf(bytes, speed).filter { it.isNotEmpty() }.joinToString("  ")}".trim()
}

private fun buildFooterHints(
    state: YoinksUiState,
    onSubmitUrl: () -> Unit,
    onOpenHistory: () -> Unit,
    onCancelRun: () -> Unit,
    onResetToInput: () -> Unit,
    onOpenEngine: () -> Unit,
    onCycleTheme: () -> Unit,
): List<ShortcutHint> {
    val list = mutableListOf<ShortcutHint>()
    when (state.phase) {
        is YoinksPhase.Input -> {
            list.add(ShortcutHint("↵", "yoink", onSubmitUrl))
            if (state.history.isNotEmpty()) {
                list.add(ShortcutHint("↑", "history", onOpenHistory))
            }
            list.add(ShortcutHint("⟳", "engine", onOpenEngine))
        }
        is YoinksPhase.Probing -> {
            list.add(ShortcutHint("esc", "cancel", onCancelRun))
        }
        is YoinksPhase.Picking -> {
            list.add(ShortcutHint("esc", "back", onResetToInput))
        }
        is YoinksPhase.Downloading -> {
            list.add(ShortcutHint("esc", "cancel", onCancelRun))
        }
        is YoinksPhase.Done -> {
            list.add(ShortcutHint("↵", "another", onResetToInput))
        }
        is YoinksPhase.Error -> {
            list.add(ShortcutHint("↵", "try again", onResetToInput))
            list.add(ShortcutHint("⟳", "engine", onOpenEngine))
        }
    }
    list.add(ShortcutHint("^t", "theme:${state.themeMode.label}", onCycleTheme))
    return list
}
