package dev.yoinks.android.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.yoinks.android.ui.theme.LocalYoinksPalette
import dev.yoinks.android.ui.theme.YoinksMonoFamily
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private val BRAILLE_FRAMES = arrayOf("⠋", "⠙", "⠹", "⠸", "⠼", "⠴", "⠦", "⠧", "⠇", "⠏")

/**
 * Braille dots terminal spinner matching `ink-spinner` `type="dots"`.
 */
@Composable
fun BrailleSpinner(
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    var frame by remember { mutableIntStateOf(0) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(80L)
            frame = (frame + 1) % BRAILLE_FRAMES.size
        }
    }
    Text(
        text = BRAILLE_FRAMES[frame],
        color = palette.primary,
        fontFamily = YoinksMonoFamily,
        fontSize = 13.sp,
        modifier = modifier,
    )
}

/**
 * Faithful Compose port of Yoinks `FramedInput`:
 * Rounded thin-border box with the title sitting on the top border (`╭─ Paste a link ───`)
 * and a forged solid inverted `yoink` button fused onto the right edge.
 */
@Composable
fun TuiFramedInput(
    title: String,
    value: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
    placeholder: String = "https://youtube.com/watch?v=…",
    buttonLabel: String = "yoink",
    buttonDim: Boolean = false,
    readOnly: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    val buttonBg = if (buttonDim) palette.gray.copy(alpha = 0.35f) else palette.primary
    val buttonFg = if (buttonDim) palette.gray else palette.onButton

    Box(modifier = modifier.fillMaxWidth()) {
        // Outer rounded TUI frame with forged right-edge button
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .height(IntrinsicSize.Min)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, palette.border, RoundedCornerShape(6.dp)),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Row(
                modifier = Modifier
                    .weight(1f)
                    .padding(horizontal = 12.dp, vertical = 13.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "❯ ",
                    color = palette.primary,
                    fontFamily = YoinksMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )

                if (readOnly) {
                    Text(
                        text = value,
                        color = palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 13.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                } else {
                    Box(modifier = Modifier.weight(1f)) {
                        if (value.isEmpty()) {
                            Text(
                                text = placeholder,
                                color = palette.gray.copy(alpha = 0.7f),
                                fontFamily = YoinksMonoFamily,
                                fontSize = 13.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        BasicTextField(
                            value = value,
                            onValueChange = onValueChange,
                            singleLine = true,
                            textStyle = TextStyle(
                                color = palette.primary,
                                fontFamily = YoinksMonoFamily,
                                fontSize = 13.sp,
                            ),
                            cursorBrush = SolidColor(palette.primary),
                            keyboardOptions = KeyboardOptions(
                                keyboardType = KeyboardType.Uri,
                                imeAction = ImeAction.Go,
                                autoCorrectEnabled = false,
                            ),
                            keyboardActions = KeyboardActions(
                                onGo = { onSubmit() },
                                onDone = { onSubmit() },
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                }
            }

            // Forged solid right-side `yoink` button
            Box(
                modifier = Modifier
                    .fillMaxHeight()
                    .background(buttonBg)
                    .clickable(enabled = !buttonDim, onClick = onSubmit)
                    .padding(horizontal = 18.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = buttonLabel,
                    color = buttonFg,
                    fontFamily = YoinksMonoFamily,
                    fontWeight = FontWeight.Bold,
                    fontSize = 14.sp,
                )
            }
        }

        // Title sitting cleanly on the top border (e.g. `╭─ Paste a link ────`)
        Text(
            text = " $title ",
            color = palette.primary,
            fontFamily = YoinksMonoFamily,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = 12.dp)
                .background(palette.background),
        )
    }
}

/**
 * Faithful Compose port of Yoinks `Panel` (`╭─ Download ────╮`).
 */
@Composable
fun TuiPanel(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val palette = LocalYoinksPalette.current
    Box(modifier = modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(top = 8.dp)
                .clip(RoundedCornerShape(6.dp))
                .border(1.dp, palette.border, RoundedCornerShape(6.dp))
                .padding(horizontal = 14.dp, vertical = 12.dp),
            content = content,
        )

        Text(
            text = " $title ",
            color = palette.primary,
            fontFamily = YoinksMonoFamily,
            fontSize = 12.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier
                .padding(start = 12.dp)
                .background(palette.background),
        )
    }
}

/**
 * Rounded TUI bordered button matching the `↵ yoink another` button on the Done screen.
 */
@Composable
fun TuiBorderButton(
    label: String,
    onClick: () -> Unit,
    emphasized: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .border(
                width = 1.dp,
                color = if (emphasized) palette.border else palette.border.copy(alpha = 0.6f),
                shape = RoundedCornerShape(6.dp),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 18.dp, vertical = 10.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            color = if (emphasized) palette.primary else palette.gray,
            fontFamily = YoinksMonoFamily,
            fontWeight = if (emphasized) FontWeight.Bold else FontWeight.Normal,
            fontSize = 13.sp,
        )
    }
}

/**
 * Faithful Compose port of Yoinks `ProgressBar`:
 * `████████████░░░░░░░░░░░░░░░░░░  42%`
 */
@Composable
fun TuiProgressBar(
    percent: Float,
    blocks: Int = 26,
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    val clamped = percent.coerceIn(0f, 1f)
    val filled = (clamped * blocks).roundToInt()
    val pctLabel = "${(clamped * 100f).roundToInt()}%".padStart(4, ' ')

    val annotated = buildAnnotatedString {
        withStyle(SpanStyle(color = palette.primary)) {
            append("█".repeat(filled))
        }
        withStyle(SpanStyle(color = palette.gray.copy(alpha = 0.45f))) {
            append("░".repeat((blocks - filled).coerceAtLeast(0)))
        }
        withStyle(SpanStyle(color = palette.primary)) {
            append(" $pctLabel")
        }
    }

    Text(
        text = annotated,
        fontFamily = YoinksMonoFamily,
        fontSize = 13.sp,
        maxLines = 1,
        softWrap = false,
        modifier = modifier,
    )
}

data class ShortcutHint(
    val key: String,
    val label: String,
    val onClick: (() -> Unit)? = null,
)

/**
 * Faithful Compose port of Yoinks `Shortcuts` footer bar (`↵ yoink  ·  ↑ history  ·  ◐ theme:auto`).
 * Every hint with an action is cleanly tappable on mobile.
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TuiShortcuts(
    items: List<ShortcutHint>,
    leadingStatus: String? = null,
    modifier: Modifier = Modifier,
) {
    val palette = LocalYoinksPalette.current
    FlowRow(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (leadingStatus != null) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BrailleSpinner()
                Spacer(Modifier.width(6.dp))
                Text(
                    text = leadingStatus,
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                )
            }
            if (items.isNotEmpty()) {
                Text(
                    text = "  ·  ",
                    color = palette.gray.copy(alpha = 0.6f),
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                )
            }
        }

        items.forEachIndexed { index, item ->
            if (index > 0) {
                Text(
                    text = "  ·  ",
                    color = palette.gray.copy(alpha = 0.6f),
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                )
            }
            val rowMod = if (item.onClick != null) {
                Modifier
                    .clip(RoundedCornerShape(4.dp))
                    .clickable(onClick = item.onClick)
                    .padding(horizontal = 3.dp, vertical = 2.dp)
            } else {
                Modifier.padding(horizontal = 3.dp, vertical = 2.dp)
            }
            Row(
                modifier = rowMod,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = item.key,
                    color = palette.primary,
                    fontFamily = YoinksMonoFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 12.sp,
                )
                Spacer(Modifier.width(4.dp))
                Text(
                    text = item.label,
                    color = palette.gray,
                    fontFamily = YoinksMonoFamily,
                    fontSize = 12.sp,
                )
            }
        }
    }
}
