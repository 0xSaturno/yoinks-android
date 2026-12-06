package dev.yoinks.android.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.ViewGroup
import android.webkit.CookieManager
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import dev.yoinks.android.core.detectPlatform
import dev.yoinks.android.ui.theme.LocalYoinksPalette
import dev.yoinks.android.ui.theme.YoinksMonoFamily
import kotlinx.coroutines.delay

@Composable
fun HistoryDialog(
    history: List<String>,
    onSelect: (String) -> Unit,
    onClear: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalYoinksPalette.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.background)
                .padding(14.dp),
        ) {
            Column {
                TuiPanel(title = "History (${history.size})") {
                    if (history.isEmpty()) {
                        Text(
                            text = "no recent links yet",
                            color = palette.gray,
                            fontFamily = YoinksMonoFamily,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(vertical = 8.dp),
                        )
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(max = 320.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            itemsIndexed(history) { idx, url ->
                                val platform = remember(url) { detectPlatform(url) }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(4.dp))
                                        .clickable { onSelect(url) }
                                        .padding(vertical = 6.dp, horizontal = 4.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Text(
                                        text = if (idx == 0) "❯" else "·",
                                        color = if (idx == 0) palette.primary else palette.gray,
                                        fontFamily = YoinksMonoFamily,
                                        fontSize = 12.sp,
                                    )
                                    Spacer(Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f)) {
                                        Text(
                                            text = platform.label,
                                            color = palette.primary,
                                            fontFamily = YoinksMonoFamily,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 11.sp,
                                        )
                                        Text(
                                            text = url,
                                            color = palette.gray,
                                            fontFamily = YoinksMonoFamily,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                TuiShortcuts(
                    items = buildList {
                        if (history.isNotEmpty()) {
                            add(ShortcutHint("×", "clear", onClear))
                        }
                        add(ShortcutHint("esc", "close", onDismiss))
                    },
                )
            }
        }
    }
}

@Composable
fun EngineDialog(
    ytDlpVersion: String?,
    isUpdating: Boolean,
    updateStatus: String?,
    hasInstagramSession: Boolean,
    onUpdateYtDlp: () -> Unit,
    onOpenInstagramLogin: () -> Unit,
    onClearInstagramSession: () -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalYoinksPalette.current
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(0.92f)
                .clip(RoundedCornerShape(8.dp))
                .background(palette.background)
                .padding(14.dp),
        ) {
            Column {
                TuiPanel(title = "Engine") {
                    Text(
                        text = "yt-dlp · ${ytDlpVersion ?: "ready"}",
                        color = palette.primary,
                        fontFamily = YoinksMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "runs 100% on-device with bundled python + ffmpeg",
                        color = palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 11.sp,
                    )

                    Spacer(Modifier.height(12.dp))

                    if (isUpdating) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            BrailleSpinner()
                            Spacer(Modifier.width(8.dp))
                            Text(
                                text = updateStatus ?: "updating yt-dlp…",
                                color = palette.gray,
                                fontFamily = YoinksMonoFamily,
                                fontSize = 12.sp,
                            )
                        }
                    } else {
                        TuiBorderButton(
                            label = "⟳ update yt-dlp",
                            onClick = onUpdateYtDlp,
                            modifier = Modifier.fillMaxWidth(),
                        )
                        if (updateStatus != null) {
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = updateStatus,
                                color = palette.gray,
                                fontFamily = YoinksMonoFamily,
                                fontSize = 11.sp,
                            )
                        }
                    }

                    Spacer(Modifier.height(16.dp))

                    Text(
                        text = "instagram session · ${if (hasInstagramSession) "connected" else "anonymous"}",
                        color = palette.primary,
                        fontFamily = YoinksMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                    Text(
                        text = "optional local cookies for private or rate-limited instagram photos & carousels",
                        color = palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 11.sp,
                    )

                    Spacer(Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        TuiBorderButton(
                            label = if (hasInstagramSession) "↻ refresh ig" else "▸ sign in ig",
                            onClick = onOpenInstagramLogin,
                            modifier = Modifier.weight(1f),
                        )
                        if (hasInstagramSession) {
                            TuiBorderButton(
                                label = "× clear",
                                emphasized = false,
                                onClick = onClearInstagramSession,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                TuiShortcuts(
                    items = listOf(ShortcutHint("esc", "close", onDismiss)),
                )
            }
        }
    }
}

/**
 * In-app WebView dialog so users can optionally authenticate with Instagram locally
 * (only needed if Instagram blocks anonymous photo/carousel fetches). Cookies stay
 * strictly on-device in SharedPreferences and are never sent anywhere else.
 */
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun InstagramLoginDialog(
    onCookiesCaptured: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val palette = LocalYoinksPalette.current
    var statusText by remember { mutableStateOf("sign in to instagram, then tap save") }
    var detectedSession by remember { mutableStateOf(false) }

    // Poll CookieManager since Instagram login is a React SPA and doesn't always fire onPageFinished
    LaunchedEffect(Unit) {
        while (!detectedSession) {
            delay(1500L)
            val raw = CookieManager.getInstance()
                .getCookie("https://www.instagram.com")
                .orEmpty()
            if (raw.contains("sessionid=")) {
                detectedSession = true
                statusText = "✓ session detected — tap save"
            }
        }
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(
            usePlatformDefaultWidth = false,
            decorFitsSystemWindows = false,
        ),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .fillMaxHeight(0.86f)
                .imePadding()
                .clip(RoundedCornerShape(8.dp))
                .background(palette.background)
                .border(1.dp, palette.border, RoundedCornerShape(8.dp))
                .padding(10.dp),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(bottom = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Instagram Session (local only)",
                        color = palette.primary,
                        fontFamily = YoinksMonoFamily,
                        fontWeight = FontWeight.Bold,
                        fontSize = 13.sp,
                    )
                    Text(
                        text = statusText,
                        color = if (detectedSession) palette.selectionAccent else palette.gray,
                        fontFamily = YoinksMonoFamily,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.width(8.dp))
                TuiBorderButton(
                    label = if (detectedSession) "✓ save" else "save",
                    onClick = {
                        val cm = CookieManager.getInstance()
                        cm.flush()
                        val raw = cm.getCookie("https://www.instagram.com").orEmpty()
                        if (raw.contains("sessionid=")) {
                            onCookiesCaptured(raw)
                        } else {
                            statusText = "no sessionid yet — finish signing in"
                        }
                    },
                )
            }

            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(6.dp))
                    .border(1.dp, palette.border, RoundedCornerShape(6.dp)),
            ) {
                AndroidView(
                    modifier = Modifier.fillMaxSize(),
                    factory = { context ->
                        val cm = CookieManager.getInstance()
                        cm.setAcceptCookie(true)
                        WebView(context).apply {
                            layoutParams = ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.MATCH_PARENT,
                            )
                            setBackgroundColor(AndroidColor.WHITE)
                            settings.apply {
                                javaScriptEnabled = true
                                domStorageEnabled = true
                                databaseEnabled = true
                                useWideViewPort = true
                                loadWithOverviewMode = true
                                javaScriptCanOpenWindowsAutomatically = true
                                mixedContentMode = WebSettings.MIXED_CONTENT_COMPATIBILITY_MODE
                                // Strip Android WebView `; wv)` token so Instagram renders its web login cleanly
                                userAgentString =
                                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
                            }
                            cm.setAcceptThirdPartyCookies(this, true)
                            webChromeClient = WebChromeClient()
                            var retriedRedirect = false
                            webViewClient = object : WebViewClient() {
                                override fun shouldOverrideUrlLoading(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                ): Boolean {
                                    val scheme = request?.url?.scheme?.lowercase() ?: return false
                                    // Block instagram:// and intent:// app-switch redirects that leave WebView blank
                                    return scheme != "http" && scheme != "https"
                                }

                                override fun onReceivedError(
                                    view: WebView?,
                                    request: WebResourceRequest?,
                                    error: WebResourceError?,
                                ) {
                                    super.onReceivedError(view, request, error)
                                    if (request?.isForMainFrame == true &&
                                        error?.errorCode == ERROR_REDIRECT_LOOP &&
                                        !retriedRedirect
                                    ) {
                                        retriedRedirect = true
                                        statusText = "clearing stale cookies & reloading…"
                                        CookieManager.getInstance().removeAllCookies {
                                            CookieManager.getInstance().flush()
                                            view?.clearCache(true)
                                            view?.loadUrl("https://www.instagram.com/accounts/login/")
                                        }
                                    }
                                }

                                override fun onPageFinished(view: WebView?, url: String?) {
                                    super.onPageFinished(view, url)
                                    val raw = CookieManager.getInstance()
                                        .getCookie("https://www.instagram.com")
                                        .orEmpty()
                                    if (raw.contains("sessionid=")) {
                                        detectedSession = true
                                        statusText = "✓ session detected — tap save"
                                    }
                                }
                            }
                            // Always clear stale cookies before opening /accounts/login/ to prevent
                            // ERR_TOO_MANY_REDIRECTS loops from expired/challenged sessions
                            cm.removeAllCookies {
                                cm.flush()
                                clearCache(true)
                                loadUrl("https://www.instagram.com/accounts/login/")
                            }
                        }
                    },
                    onRelease = { webView ->
                        webView.stopLoading()
                        webView.destroy()
                    },
                )
            }

            Spacer(Modifier.height(8.dp))
            TuiShortcuts(
                items = listOf(ShortcutHint("esc", "cancel", onDismiss)),
            )
        }
    }
}
