package dev.yoinks.android.core

import java.util.Locale
import kotlin.math.roundToInt
import kotlin.math.roundToLong

fun formatBytes(bytes: Long?): String {
    if (bytes == null || bytes <= 0L) return ""
    val units = arrayOf("B", "KB", "MB", "GB")
    var value = bytes.toDouble()
    var unit = 0
    while (value >= 1024.0 && unit < units.lastIndex) {
        value /= 1024.0
        unit++
    }
    val formatted = if (value >= 10.0 || unit == 0) {
        value.roundToLong().toString()
    } else {
        String.format(Locale.US, "%.1f", value)
    }
    return "$formatted ${units[unit]}"
}

fun formatDuration(seconds: Double?): String {
    if (seconds == null || !seconds.isFinite() || seconds <= 0.0) return ""
    val s = seconds.roundToInt()
    val h = s / 3600
    val m = (s % 3600) / 60
    val sec = s % 60
    val mm = if (h > 0) m.toString().padStart(2, '0') else m.toString()
    val ss = sec.toString().padStart(2, '0')
    return if (h > 0) "$h:$mm:$ss" else "$mm:$ss"
}

fun formatSpeed(bytesPerSecond: Double?): String {
    if (bytesPerSecond == null || !bytesPerSecond.isFinite() || bytesPerSecond <= 0.0) return ""
    return "${formatBytes(bytesPerSecond.roundToLong())}/s"
}

fun formatEta(seconds: Long?): String {
    if (seconds == null || seconds <= 0L) return ""
    return formatDuration(seconds.toDouble())
}

fun truncate(text: String, max: Int): String =
    if (text.length > max) "${text.take((max - 1).coerceAtLeast(1))}…" else text

fun sanitizeFileName(raw: String, maxLength: Int = 60): String {
    val cleaned = raw
        .replace(Regex("""[\\/:*?"<>|\r\n\t]+"""), " ")
        .replace(Regex("""\s+"""), " ")
        .trim()
        .trim('.')
    if (cleaned.isEmpty()) return "yoink_${System.currentTimeMillis()}"
    return cleaned.take(maxLength).trim().trim('.')
}
