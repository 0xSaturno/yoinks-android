package dev.yoinks.android.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import dev.yoinks.android.ui.theme.LocalYoinksPalette
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.pow
import kotlin.random.Random

/**
 * Pixel-crisp Compose port of pablostanley/yoinks `src/components/logo.tsx`.
 *
 * Uses the exact 3-row block-art grid, flicker-in intro animation, and periodic
 * diagonal shimmer sweep, rendered directly onto a Canvas so there are zero
 * horizontal font-fallback gaps between rows on any Android device.
 */
private val LOGO_ART = listOf(
    "▓ ▓ █▀█ ▀█▀ █▀▄█ █ █ █▀▀",
    "▀█▀ █ ▓  ▓  █  ▓ ▓▀▄ ▀▀▓",
    " ▀  ▀▀▀ ▀▀▀ ▀  ▀ ▀ ▀ ▀▀▀",
)

private val LOGO_GRID: List<CharArray> = LOGO_ART.map { it.toCharArray() }
private const val ROWS = 3
private val COLS = LOGO_GRID[0].size

private const val INTRO_MS = 900L
private const val INTRO_SPREAD_MS = 550.0
private const val SWEEP_MS = 1000L
private const val SWEEP_EVERY_MS = 7_000L
private const val TILT = 2.0
private const val HALF = 2.4

private enum class LogoPhase { INTRO, IDLE, SWEEP }

private fun easeOutCubic(t: Double): Double = 1.0 - (1.0 - t.coerceIn(0.0, 1.0)).pow(3.0)

private data class CellRender(
    val glyph: Char,
    val useGray: Boolean,
)

private fun cellAt(
    ch: Char,
    row: Int,
    col: Int,
    phase: LogoPhase,
    elapsedMs: Long,
    introDelayMs: Double,
): CellRender {
    if (ch == ' ' || phase == LogoPhase.IDLE) {
        return CellRender(ch, useGray = false)
    }
    val isHalf = ch == '▀' || ch == '▄'
    if (phase == LogoPhase.INTRO) {
        val dt = elapsedMs - introDelayMs
        if (dt < 0.0) return CellRender(' ', useGray = false)
        if (dt < 110.0) return CellRender(if (isHalf) ch else '░', useGray = true)
        if (dt < 220.0) return CellRender(if (isHalf) ch else '▒', useGray = true)
        return CellRender(ch, useGray = false)
    }

    // Diagonal shimmer sweep leaning right as it climbs
    val pMin = -TILT * ROWS - HALF
    val pMax = COLS + HALF
    val progress = elapsedMs.toDouble() / SWEEP_MS.toDouble()
    val p = pMin + easeOutCubic(progress) * (pMax - pMin)
    val d = abs(col - (ROWS - 1 - row) * TILT - p)
    if (d <= HALF && 1.0 - d / HALF > 0.35) {
        if (isHalf) return CellRender(ch, useGray = true)
        val lighter = when (ch) {
            '█' -> '▒'
            '▓' -> '░'
            else -> ch
        }
        return CellRender(lighter, useGray = false)
    }
    return CellRender(ch, useGray = false)
}

@Composable
fun YoinksLogo(
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    cellWidth: Dp = 9.dp,
    cellHeight: Dp = 18.dp,
) {
    val palette = LocalYoinksPalette.current
    val delays = remember {
        Array(ROWS) {
            DoubleArray(COLS) { Random.nextDouble() * INTRO_SPREAD_MS }
        }
    }

    var phase by remember { mutableStateOf(LogoPhase.INTRO) }
    var elapsedMs by remember { mutableLongStateOf(0L) }

    LaunchedEffect(phase) {
        if (phase == LogoPhase.IDLE) {
            delay(SWEEP_EVERY_MS)
            elapsedMs = 0L
            phase = LogoPhase.SWEEP
        } else {
            val duration = if (phase == LogoPhase.INTRO) INTRO_MS else SWEEP_MS
            val start = System.currentTimeMillis()
            while (true) {
                val now = System.currentTimeMillis() - start
                if (now >= duration) {
                    elapsedMs = 0L
                    phase = LogoPhase.IDLE
                    break
                }
                elapsedMs = now
                delay(33L)
            }
        }
    }

    val totalWidth = cellWidth * COLS
    val totalHeight = cellHeight * ROWS

    Canvas(
        modifier = modifier
            .width(totalWidth)
            .height(totalHeight)
            .semantics { contentDescription = "Yoinks home" }
            .clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                role = Role.Button,
                onClick = onClick,
            ),
    ) {
        val cw = size.width / COLS
        val ch = size.height / ROWS
        // Tiny overlap (0.5px) prevents sub-pixel hairline seams between adjacent blocks
        val pad = 0.5f

        for (row in 0 until ROWS) {
            for (col in 0 until COLS) {
                val raw = LOGO_GRID[row][col]
                val cell = cellAt(raw, row, col, phase, elapsedMs, delays[row][col])
                if (cell.glyph == ' ') continue

                val baseColor = if (cell.useGray) palette.gray else palette.primary
                val x = col * cw
                val y = row * ch

                when (cell.glyph) {
                    '█' -> drawRect(
                        color = baseColor,
                        topLeft = Offset(x, y),
                        size = Size(cw + pad, ch + pad),
                    )
                    '▓' -> drawRect(
                        color = if (cell.useGray) palette.gray.copy(alpha = 0.65f) else palette.primary.copy(alpha = 0.72f),
                        topLeft = Offset(x, y),
                        size = Size(cw + pad, ch + pad),
                    )
                    '▒' -> drawRect(
                        color = baseColor.copy(alpha = 0.46f),
                        topLeft = Offset(x, y),
                        size = Size(cw + pad, ch + pad),
                    )
                    '░' -> drawRect(
                        color = baseColor.copy(alpha = 0.24f),
                        topLeft = Offset(x, y),
                        size = Size(cw + pad, ch + pad),
                    )
                    '▀' -> drawRect(
                        color = baseColor,
                        topLeft = Offset(x, y),
                        size = Size(cw + pad, ch / 2f + pad),
                    )
                    '▄' -> drawRect(
                        color = baseColor,
                        topLeft = Offset(x, y + ch / 2f),
                        size = Size(cw + pad, ch / 2f + pad),
                    )
                }
            }
        }
    }
}
