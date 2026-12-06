package dev.yoinks.android.core

import android.annotation.SuppressLint
import android.content.Context
import android.webkit.CookieManager
import android.webkit.JavascriptInterface
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebView
import android.webkit.WebViewClient
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Off-screen Chromium WebView fallback for Instagram Reels (and Stories when logged in).
 *
 * When Instagram's server-side embed returns only a "Watch on Instagram" thumbnail or
 * blocks anonymous API calls, loading the Reel URL inside Android's real Chromium WebView
 * runs Instagram's live JS bundle (with real TLS/tokens/current doc_id) and lets us capture
 * the actual progressive `.mp4` `video_versions` / `video_url` right on-device.
 */
class InstagramWebExtractor(private val context: Context) {

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }
    @Volatile
    private var activeWebView: WebView? = null

    fun cancelActive() {
        val wv = activeWebView ?: return
        activeWebView = null
        wv.post {
            try {
                wv.stopLoading()
                wv.destroy()
            } catch (_: Exception) {
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled", "AddJavascriptInterface")
    suspend fun extractReelOrStory(
        url: String,
        cookieHeader: String? = null,
        timeoutMs: Long = 11_000L,
    ): ImageExtractionResult? = withContext(Dispatchers.Main) {
        val resultDeferred = CompletableDeferred<ImageExtractionResult?>()
        val finished = AtomicBoolean(false)
        val fallbackInterceptedMp4 = AtomicReference<String?>(null)
        val capturedTitle = AtomicReference<String?>(null)
        val capturedThumb = AtomicReference<String?>(null)

        fun completeOnce(result: ImageExtractionResult?) {
            if (finished.compareAndSet(false, true)) {
                resultDeferred.complete(result)
            }
        }

        // Sync cookies intentionally: if cookieHeader is null (anonymous Reel mode), clear any
        // stale Instagram cookies in WebView's CookieManager so we never hit ERR_TOO_MANY_REDIRECTS!
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(true)
        if (!cookieHeader.isNullOrBlank()) {
            cookieHeader.split(";").map { it.trim() }.filter { it.contains("=") }.forEach { pair ->
                cm.setCookie("https://www.instagram.com", pair)
            }
            cm.flush()
        } else {
            val cleared = CompletableDeferred<Unit>()
            cm.removeAllCookies { cleared.complete(Unit) }
            withTimeoutOrNull(1000L) { cleared.await() }
            cm.flush()
        }

        val webView = WebView(context.applicationContext)
        activeWebView = webView

        try {
            webView.settings.apply {
                javaScriptEnabled = true
                domStorageEnabled = true
                mediaPlaybackRequiresUserGesture = false
                loadsImagesAutomatically = false
                blockNetworkImage = true
                userAgentString =
                    "Mozilla/5.0 (Linux; Android 14; Pixel 8) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36"
            }
            cm.setAcceptThirdPartyCookies(webView, true)

            val bridge = object {
                @JavascriptInterface
                fun onMediaJson(payload: String) {
                    try {
                        val obj = json.parseToJsonElement(payload) as? JsonObject ?: return
                        val videoUrl = obj["videoUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") }
                        val imageUrl = obj["imageUrl"]?.jsonPrimitive?.contentOrNull?.takeIf { it.startsWith("http") }
                        val title = obj["title"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        val uploader = obj["uploader"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                        val width = obj["width"]?.jsonPrimitive?.intOrNull
                        val height = obj["height"]?.jsonPrimitive?.intOrNull

                        if (title != null) capturedTitle.set(title)
                        if (imageUrl != null) capturedThumb.compareAndSet(null, imageUrl)

                        if (videoUrl != null) {
                            val dimPart = if (width != null && height != null && width > 0 && height > 0) {
                                " · ${width}×${height}"
                            } else {
                                ""
                            }
                            val images = if (imageUrl != null) {
                                listOf(ExtractedImage(url = imageUrl, width = width, height = height, ext = "jpg", index = 1))
                            } else {
                                emptyList()
                            }
                            completeOnce(
                                ImageExtractionResult(
                                    title = title ?: "Instagram Reel",
                                    uploader = uploader?.let { if (it.startsWith("@")) it else "@$it" },
                                    images = images,
                                    directVideos = listOf(
                                        DownloadChoice.DirectVideo(
                                            label = "reel · mp4$dimPart",
                                            url = videoUrl,
                                            ext = "mp4",
                                        ),
                                    ),
                                ),
                            )
                        }
                    } catch (_: Exception) {
                    }
                }
            }

            webView.addJavascriptInterface(bridge, "YoinksBridge")

            webView.webViewClient = object : WebViewClient() {
                override fun shouldInterceptRequest(
                    view: WebView?,
                    request: WebResourceRequest?,
                ): WebResourceResponse? {
                    val reqUrl = request?.url?.toString() ?: return null
                    if (isInstagramVideoMediaUrl(reqUrl)) {
                        val cleanUrl = stripByteRangeParams(reqUrl)
                        // Prefer progressive MP4s (without bytestart/DASH init), keep DASH fallback too
                        if (!reqUrl.contains("bytestart=", ignoreCase = true)) {
                            fallbackInterceptedMp4.set(cleanUrl)
                            completeOnce(
                                ImageExtractionResult(
                                    title = capturedTitle.get() ?: "Instagram Reel",
                                    images = capturedThumb.get()?.let {
                                        listOf(ExtractedImage(url = it, ext = "jpg", index = 1))
                                    }.orEmpty(),
                                    directVideos = listOf(
                                        DownloadChoice.DirectVideo(
                                            label = "reel · mp4",
                                            url = cleanUrl,
                                            ext = "mp4",
                                        ),
                                    ),
                                ),
                            )
                        } else {
                            fallbackInterceptedMp4.compareAndSet(null, cleanUrl)
                        }
                    }
                    return null
                }

                override fun onReceivedError(
                    view: WebView?,
                    request: WebResourceRequest?,
                    error: WebResourceError?,
                ) {
                    super.onReceivedError(view, request, error)
                    if (request?.isForMainFrame == true && error?.errorCode == ERROR_REDIRECT_LOOP) {
                        completeOnce(null)
                    }
                }

                override fun onPageFinished(view: WebView?, loadedUrl: String?) {
                    super.onPageFinished(view, loadedUrl)
                    view?.evaluateJavascript(EXTRACTOR_JS, null)
                }
            }

            webView.loadUrl(url)

            val awaited = withTimeoutOrNull(timeoutMs) {
                resultDeferred.await()
            }

            if (awaited != null) {
                awaited
            } else {
                val mp4 = fallbackInterceptedMp4.get()
                if (mp4 != null) {
                    ImageExtractionResult(
                        title = capturedTitle.get() ?: "Instagram Reel",
                        images = capturedThumb.get()?.let {
                            listOf(ExtractedImage(url = it, ext = "jpg", index = 1))
                        }.orEmpty(),
                        directVideos = listOf(
                            DownloadChoice.DirectVideo(
                                label = "reel · mp4",
                                url = mp4,
                                ext = "mp4",
                            ),
                        ),
                    )
                } else {
                    null
                }
            }
        } finally {
            if (activeWebView === webView) activeWebView = null
            try {
                webView.stopLoading()
                webView.removeJavascriptInterface("YoinksBridge")
                webView.destroy()
            } catch (_: Exception) {
            }
        }
    }

    companion object {
        internal fun isInstagramVideoMediaUrl(url: String): Boolean {
            val lower = url.lowercase()
            val isMetaCdn = lower.contains("cdninstagram.com") || lower.contains("fbcdn.net")
            return isMetaCdn && (lower.contains(".mp4") || lower.contains("mime_type=video"))
        }

        internal fun stripByteRangeParams(url: String): String {
            return url
                .replace(Regex("""([?&])bytestart=\d+"""), "$1")
                .replace(Regex("""([?&])byteend=\d+"""), "$1")
                .replace("?&", "?")
                .replace("&&", "&")
                .trimEnd('?', '&')
        }

        /**
         * Inspects hydrated Instagram JSON scripts, `<video>` elements, and hooks `fetch`/`XHR`
         * to capture the progressive `video_versions` / `video_url` as soon as Instagram loads it.
         */
        private val EXTRACTOR_JS = """
            (function() {
              if (window.__yoinksHooked) return;
              window.__yoinksHooked = true;

              function findMediaInObject(obj, depth) {
                if (!obj || typeof obj !== 'object' || depth > 14) return null;
                if (Array.isArray(obj)) {
                  for (var i = 0; i < obj.length; i++) {
                    var r = findMediaInObject(obj[i], depth + 1);
                    if (r) return r;
                  }
                  return null;
                }
                if (typeof obj.video_url === 'string' && obj.video_url.indexOf('http') === 0) {
                  return {
                    videoUrl: obj.video_url,
                    imageUrl: obj.display_url || null,
                    width: obj.dimensions ? obj.dimensions.width : null,
                    height: obj.dimensions ? obj.dimensions.height : null,
                    uploader: obj.owner && obj.owner.username ? obj.owner.username : null,
                    title: (obj.edge_media_to_caption && obj.edge_media_to_caption.edges && obj.edge_media_to_caption.edges[0])
                      ? obj.edge_media_to_caption.edges[0].node.text : null
                  };
                }
                if (Array.isArray(obj.video_versions) && obj.video_versions.length > 0) {
                  var best = obj.video_versions[0];
                  for (var j = 1; j < obj.video_versions.length; j++) {
                    var cur = obj.video_versions[j];
                    if ((cur.width || 0) * (cur.height || 0) > (best.width || 0) * (best.height || 0)) best = cur;
                  }
                  var img = null;
                  if (obj.image_versions2 && Array.isArray(obj.image_versions2.candidates) && obj.image_versions2.candidates.length > 0) {
                    img = obj.image_versions2.candidates[0].url;
                  }
                  if (best && typeof best.url === 'string' && best.url.indexOf('http') === 0) {
                    return {
                      videoUrl: best.url,
                      imageUrl: img,
                      width: best.width || null,
                      height: best.height || null,
                      uploader: obj.user && obj.user.username ? obj.user.username : null,
                      title: obj.caption && obj.caption.text ? obj.caption.text : null
                    };
                  }
                }
                var keys = Object.keys(obj);
                for (var k = 0; k < keys.length; k++) {
                  var res = findMediaInObject(obj[keys[k]], depth + 1);
                  if (res) return res;
                }
                return null;
              }

              function emit(data) {
                if (!data || !data.videoUrl) return false;
                if (!data.title) {
                  var og = document.querySelector('meta[property="og:title"]');
                  if (og) data.title = og.getAttribute('content');
                }
                try { YoinksBridge.onMediaJson(JSON.stringify(data)); } catch (e) {}
                return true;
              }

              function scanDom() {
                var scripts = document.querySelectorAll('script[type="application/json"]');
                for (var i = 0; i < scripts.length; i++) {
                  var txt = scripts[i].textContent || '';
                  if (txt.indexOf('video_versions') === -1 && txt.indexOf('video_url') === -1) continue;
                  try {
                    var parsed = JSON.parse(txt);
                    var found = findMediaInObject(parsed, 0);
                    if (emit(found)) return true;
                  } catch (e) {}
                }
                var videos = document.querySelectorAll('video');
                for (var v = 0; v < videos.length; v++) {
                  var src = videos[v].currentSrc || videos[v].src;
                  if (!src) {
                    var s = videos[v].querySelector('source');
                    if (s) src = s.src;
                  }
                  if (src && src.indexOf('http') === 0 && src.indexOf('blob:') !== 0) {
                    if (emit({ videoUrl: src, imageUrl: videos[v].poster || null })) return true;
                  }
                }
                return false;
              }

              // Hook fetch & XHR to catch live GraphQL/API responses
              var origFetch = window.fetch;
              if (origFetch) {
                window.fetch = function() {
                  return origFetch.apply(this, arguments).then(function(resp) {
                    try {
                      var url = resp.url || '';
                      if (url.indexOf('graphql') !== -1 || url.indexOf('/api/v1/') !== -1) {
                        resp.clone().text().then(function(txt) {
                          if (txt.indexOf('video_versions') !== -1 || txt.indexOf('video_url') !== -1) {
                            try { emit(findMediaInObject(JSON.parse(txt), 0)); } catch (e) {}
                          }
                        }).catch(function() {});
                      }
                    } catch (e) {}
                    return resp;
                  });
                };
              }

              var origOpen = XMLHttpRequest.prototype.open;
              XMLHttpRequest.prototype.open = function(method, url) {
                this.__yoinksUrl = url;
                return origOpen.apply(this, arguments);
              };
              var origSend = XMLHttpRequest.prototype.send;
              XMLHttpRequest.prototype.send = function() {
                this.addEventListener('load', function() {
                  try {
                    var u = this.__yoinksUrl || '';
                    if ((u.indexOf('graphql') !== -1 || u.indexOf('/api/v1/') !== -1) && typeof this.responseText === 'string') {
                      if (this.responseText.indexOf('video_versions') !== -1 || this.responseText.indexOf('video_url') !== -1) {
                        emit(findMediaInObject(JSON.parse(this.responseText), 0));
                      }
                    }
                  } catch (e) {}
                });
                return origSend.apply(this, arguments);
              };

              if (!scanDom()) {
                var attempts = 0;
                var timer = setInterval(function() {
                  attempts++;
                  if (scanDom() || attempts >= 14) clearInterval(timer);
                }, 600);
              }
            })();
        """.trimIndent()
    }
}
