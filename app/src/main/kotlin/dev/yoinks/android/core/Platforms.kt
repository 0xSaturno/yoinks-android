package dev.yoinks.android.core

import java.net.URI

data class Platform(
    val key: String,
    val label: String,
)

private val KNOWN_PLATFORMS: List<Pair<List<String>, Platform>> = listOf(
    listOf("youtube.com", "youtu.be", "music.youtube.com") to Platform("youtube", "YouTube"),
    listOf("x.com", "twitter.com") to Platform("x", "X / Twitter"),
    listOf("instagram.com", "instagr.am") to Platform("instagram", "Instagram"),
    listOf("threads.net", "threads.com") to Platform("threads", "Threads"),
    listOf("tiktok.com", "vm.tiktok.com", "vt.tiktok.com") to Platform("tiktok", "TikTok"),
    listOf("vimeo.com") to Platform("vimeo", "Vimeo"),
    listOf("twitch.tv") to Platform("twitch", "Twitch"),
    listOf("reddit.com", "redd.it", "i.redd.it", "v.redd.it") to Platform("reddit", "Reddit"),
    listOf("facebook.com", "fb.watch", "fb.com") to Platform("facebook", "Facebook"),
    listOf("pinterest.com", "pin.it") to Platform("pinterest", "Pinterest"),
    listOf("bsky.app") to Platform("bluesky", "Bluesky"),
)

private val URL_REGEX = Regex("""https?://[^\s<>"]+""", RegexOption.IGNORE_CASE)

fun detectPlatform(url: String): Platform {
    val host = try {
        URI(url.trim()).host?.lowercase()?.removePrefix("www.") ?: return Platform("unknown", "Unknown site")
    } catch (_: Exception) {
        return Platform("unknown", "Unknown site")
    }

    for ((hosts, platform) in KNOWN_PLATFORMS) {
        if (hosts.any { h -> host == h || host.endsWith(".$h") }) {
            return platform
        }
    }
    return Platform("generic", host)
}

fun isProbablyUrl(input: String): Boolean {
    val trimmed = input.trim()
    if (trimmed.isEmpty() || trimmed.any { it.isWhitespace() }) return false
    return try {
        val uri = URI(trimmed)
        val scheme = uri.scheme?.lowercase()
        (scheme == "http" || scheme == "https") && !uri.host.isNullOrBlank()
    } catch (_: Exception) {
        false
    }
}

/**
 * Android Share Sheets often include caption text alongside a URL (e.g. "Look at this https://...").
 * Pulls out the first valid http(s) URL cleanly.
 */
fun extractFirstUrl(text: String?): String? {
    if (text.isNullOrBlank()) return null
    val trimmed = text.trim()
    if (isProbablyUrl(trimmed)) return trimmed
    val match = URL_REGEX.find(trimmed)?.value?.trimEnd('.', ',', ')', ']', ';') ?: return null
    return match.takeIf(::isProbablyUrl)
}
