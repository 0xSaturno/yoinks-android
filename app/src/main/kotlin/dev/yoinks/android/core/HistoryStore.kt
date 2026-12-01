package dev.yoinks.android.core

import android.content.Context
import dev.yoinks.android.ui.theme.ThemeMode
import kotlinx.serialization.json.Json
import java.io.File

class HistoryStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val historyFile = File(context.applicationContext.filesDir, "history.json")
    private val cookiesFile = File(context.applicationContext.filesDir, "ig_cookies.txt")
    private val json = Json { ignoreUnknownKeys = true }

    fun loadHistory(): List<String> {
        return try {
            if (!historyFile.exists()) return emptyList()
            json.decodeFromString<List<String>>(historyFile.readText())
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun addToHistory(url: String): List<String> {
        val next = (listOf(url) + loadHistory().filter { it != url }).take(HISTORY_LIMIT)
        try {
            historyFile.writeText(json.encodeToString(next))
        } catch (_: Exception) {
            // History is a convenience feature — never fail a download over it.
        }
        return next
    }

    fun clearHistory(): List<String> {
        try {
            if (historyFile.exists()) historyFile.delete()
        } catch (_: Exception) {
        }
        return emptyList()
    }

    fun loadThemeMode(): ThemeMode = ThemeMode.fromStorage(prefs.getString(KEY_THEME, null))

    fun saveThemeMode(mode: ThemeMode) {
        prefs.edit().putString(KEY_THEME, mode.label).apply()
    }

    fun loadInstagramCookieHeader(): String? =
        prefs.getString(KEY_IG_COOKIE, null)?.takeIf { it.isNotBlank() }

    fun saveInstagramCookieHeader(cookieHeader: String) {
        prefs.edit().putString(KEY_IG_COOKIE, cookieHeader).apply()
        writeNetscapeCookieFile(cookieHeader)
    }

    fun clearInstagramCookieHeader() {
        prefs.edit().remove(KEY_IG_COOKIE).apply()
        try {
            if (cookiesFile.exists()) cookiesFile.delete()
        } catch (_: Exception) {
        }
    }

    /**
     * Returns a Netscape-format cookies.txt file for yt-dlp when an Instagram session exists.
     */
    fun getInstagramCookieFile(): File? {
        val header = loadInstagramCookieHeader() ?: return null
        if (!cookiesFile.exists()) {
            writeNetscapeCookieFile(header)
        }
        return cookiesFile.takeIf { it.exists() }
    }

    private fun writeNetscapeCookieFile(cookieHeader: String) {
        try {
            val sb = StringBuilder("# Netscape HTTP Cookie File\n")
            val expiry = (System.currentTimeMillis() / 1000L) + 31_536_000L
            cookieHeader.split(";")
                .map { it.trim() }
                .filter { it.contains("=") }
                .forEach { pair ->
                    val idx = pair.indexOf('=')
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isNotEmpty()) {
                        sb.append(".instagram.com\tTRUE\t/\tTRUE\t")
                            .append(expiry)
                            .append('\t')
                            .append(name)
                            .append('\t')
                            .append(value)
                            .append('\n')
                    }
                }
            cookiesFile.writeText(sb.toString())
        } catch (_: Exception) {
        }
    }

    companion object {
        private const val PREFS_NAME = "yoinks_prefs"
        private const val KEY_THEME = "theme_mode"
        private const val KEY_IG_COOKIE = "instagram_cookie_header"
        private const val HISTORY_LIMIT = 50
    }
}
