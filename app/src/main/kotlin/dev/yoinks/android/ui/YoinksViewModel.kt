package dev.yoinks.android.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.yausername.youtubedl_android.YoutubeDL
import dev.yoinks.android.YoinksApp
import dev.yoinks.android.core.DownloadChoice
import dev.yoinks.android.core.DownloadProgress
import dev.yoinks.android.core.GifConverter
import dev.yoinks.android.core.HistoryStore
import dev.yoinks.android.core.ImageExtractor
import dev.yoinks.android.core.InstagramWebExtractor
import dev.yoinks.android.core.MediaInfo
import dev.yoinks.android.core.MediaProbeCoordinator
import dev.yoinks.android.core.MediaStorage
import dev.yoinks.android.core.Platform
import dev.yoinks.android.core.SavedMedia
import dev.yoinks.android.core.YtDlpEngine
import dev.yoinks.android.core.detectPlatform
import dev.yoinks.android.core.extractFirstUrl
import dev.yoinks.android.core.isProbablyUrl
import dev.yoinks.android.ui.theme.ThemeMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

sealed interface YoinksPhase {
    data class Input(val warning: String? = null) : YoinksPhase
    data class Probing(val status: String, val platform: Platform) : YoinksPhase
    data class Picking(
        val mediaInfo: MediaInfo,
        val choices: List<DownloadChoice>,
        val selectedIndex: Int = 0,
    ) : YoinksPhase
    data class Downloading(
        val mediaInfo: MediaInfo,
        val choice: DownloadChoice,
        val progress: DownloadProgress? = null,
        val processing: Boolean = false,
        val refreshing: Boolean = false,
    ) : YoinksPhase
    data class Done(val saved: SavedMedia) : YoinksPhase
    data class Error(val message: String, val showIgAuthAction: Boolean = false) : YoinksPhase
}

data class YoinksUiState(
    val phase: YoinksPhase = YoinksPhase.Input(),
    val url: String = "",
    val urlInput: String = "",
    val clipboardUrl: String? = null,
    val themeMode: ThemeMode = ThemeMode.AUTO,
    val history: List<String> = emptyList(),
    val showHistory: Boolean = false,
    val showEngine: Boolean = false,
    val showInstagramLogin: Boolean = false,
    val ytDlpVersion: String? = null,
    val isUpdatingEngine: Boolean = false,
    val engineUpdateStatus: String? = null,
    val hasInstagramSession: Boolean = false,
)

class YoinksViewModel(application: Application) : AndroidViewModel(application) {
    private val app = application as YoinksApp
    private val historyStore = HistoryStore(application)
    private val ytDlpEngine = YtDlpEngine(application)
    private val imageExtractor = ImageExtractor()
    private val instagramWebExtractor = InstagramWebExtractor(application)
    private val gifConverter = GifConverter(application)
    private val mediaStorage = MediaStorage(application)
    private val coordinator = MediaProbeCoordinator(
        context = application,
        ytDlpEngine = ytDlpEngine,
        imageExtractor = imageExtractor,
        instagramWebExtractor = instagramWebExtractor,
        gifConverter = gifConverter,
        historyStore = historyStore,
        mediaStorage = mediaStorage,
    )

    private val _uiState = MutableStateFlow(
        YoinksUiState(
            themeMode = historyStore.loadThemeMode(),
            history = historyStore.loadHistory(),
            hasInstagramSession = historyStore.loadInstagramCookieHeader() != null,
        ),
    )
    val uiState: StateFlow<YoinksUiState> = _uiState.asStateFlow()

    private var activeJob: Job? = null

    init {
        viewModelScope.launch {
            app.engineReady.await()
            _uiState.update { it.copy(ytDlpVersion = ytDlpEngine.version()) }
        }
    }

    fun onUrlInputChange(value: String) {
        _uiState.update { state ->
            state.copy(
                urlInput = value,
                phase = if (state.phase is YoinksPhase.Input) YoinksPhase.Input(warning = null) else state.phase,
            )
        }
    }

    fun updateClipboardCandidate(rawClipboard: String?) {
        val candidate = extractFirstUrl(rawClipboard)
        _uiState.update { it.copy(clipboardUrl = candidate) }
    }

    fun acceptClipboard() {
        val clip = _uiState.value.clipboardUrl ?: return
        _uiState.update { it.copy(urlInput = clip) }
    }

    fun handleIncomingSharedText(sharedText: String?) {
        val extracted = extractFirstUrl(sharedText) ?: return
        _uiState.update {
            it.copy(
                urlInput = extracted,
                url = extracted,
                showHistory = false,
                showEngine = false,
            )
        }
        startProbe(extracted)
    }

    fun submitCurrentInput() {
        val raw = _uiState.value.urlInput.trim()
        val candidate = extractFirstUrl(raw)
        if (candidate == null || !isProbablyUrl(candidate)) {
            _uiState.update {
                it.copy(phase = YoinksPhase.Input(warning = "that doesn’t look like a link — paste a full url"))
            }
            return
        }
        _uiState.update { it.copy(url = candidate, urlInput = candidate) }
        startProbe(candidate)
    }

    fun selectFromHistory(url: String) {
        _uiState.update {
            it.copy(
                showHistory = false,
                urlInput = url,
                url = url,
            )
        }
        startProbe(url)
    }

    fun clearHistory() {
        val updated = historyStore.clearHistory()
        _uiState.update { it.copy(history = updated) }
    }

    fun startProbe(targetUrl: String) {
        activeJob?.cancel()
        coordinator.cancelActive()
        val platform = detectPlatform(targetUrl)

        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    url = targetUrl,
                    phase = YoinksPhase.Probing(status = "warming up…", platform = platform),
                )
            }

            // Ensure on-device Python / yt-dlp / FFmpeg finished bootstrapping
            val initResult = app.engineReady.await()
            if (initResult.isFailure && ImageExtractor.directImageExtension(targetUrl) == null) {
                val err = initResult.exceptionOrNull()?.message ?: "Could not initialize on-device engine."
                _uiState.update { it.copy(phase = YoinksPhase.Error(err)) }
                return@launch
            }

            try {
                val probed = coordinator.probe(targetUrl) { status ->
                    _uiState.update { state ->
                        if (state.phase is YoinksPhase.Probing) {
                            state.copy(phase = YoinksPhase.Probing(status = status, platform = platform))
                        } else {
                            state
                        }
                    }
                }
                _uiState.update {
                    it.copy(
                        phase = YoinksPhase.Picking(
                            mediaInfo = probed.mediaInfo,
                            choices = probed.choices,
                            selectedIndex = 0,
                        ),
                    )
                }
            } catch (_: CancellationException) {
                // User cancelled — handled by cancelRun()
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Could not inspect link."
                val suggestIgAuth = platform.key == "instagram" &&
                    (msg.contains("instagram", ignoreCase = true) || msg.contains("login", ignoreCase = true))
                _uiState.update {
                    it.copy(phase = YoinksPhase.Error(message = msg, showIgAuthAction = suggestIgAuth))
                }
            }
        }
    }

    fun highlightChoice(index: Int) {
        _uiState.update { state ->
            val picking = state.phase as? YoinksPhase.Picking ?: return@update state
            state.copy(phase = picking.copy(selectedIndex = index.coerceIn(0, picking.choices.lastIndex)))
        }
    }

    fun pickChoice(index: Int) {
        val picking = _uiState.value.phase as? YoinksPhase.Picking ?: return
        val choice = picking.choices.getOrNull(index) ?: return
        val mediaInfo = picking.mediaInfo

        activeJob?.cancel()
        coordinator.cancelActive()

        activeJob = viewModelScope.launch {
            _uiState.update {
                it.copy(
                    phase = YoinksPhase.Downloading(
                        mediaInfo = mediaInfo,
                        choice = choice,
                    ),
                )
            }

            try {
                val saved = coordinator.download(
                    mediaInfo = mediaInfo,
                    choice = choice,
                    onProgress = { progress ->
                        _uiState.update { state ->
                            val dl = state.phase as? YoinksPhase.Downloading ?: return@update state
                            state.copy(phase = dl.copy(progress = progress, processing = false, refreshing = false))
                        }
                    },
                    onProcessing = {
                        _uiState.update { state ->
                            val dl = state.phase as? YoinksPhase.Downloading ?: return@update state
                            state.copy(phase = dl.copy(processing = true))
                        }
                    },
                    onRefreshing = {
                        _uiState.update { state ->
                            val dl = state.phase as? YoinksPhase.Downloading ?: return@update state
                            state.copy(phase = dl.copy(progress = null, processing = false, refreshing = true))
                        }
                    },
                )

                val updatedHistory = historyStore.addToHistory(mediaInfo.sourceUrl)
                _uiState.update {
                    it.copy(
                        history = updatedHistory,
                        phase = YoinksPhase.Done(saved),
                    )
                }
            } catch (_: CancellationException) {
                // Cancelled intentionally
            } catch (e: Exception) {
                val msg = e.message?.takeIf { it.isNotBlank() } ?: "Download failed."
                _uiState.update { it.copy(phase = YoinksPhase.Error(msg)) }
            }
        }
    }

    fun cancelRun() {
        activeJob?.cancel()
        activeJob = null
        coordinator.cancelActive()
        val keepUrl = _uiState.value.url
        _uiState.update {
            it.copy(
                url = "",
                urlInput = keepUrl, // keep the link around so cancel isn't destructive
                phase = YoinksPhase.Input(),
            )
        }
    }

    fun resetToInput() {
        activeJob?.cancel()
        activeJob = null
        coordinator.cancelActive()
        _uiState.update {
            it.copy(
                url = "",
                urlInput = "",
                phase = YoinksPhase.Input(),
            )
        }
    }

    fun onLogoTap() {
        when (_uiState.value.phase) {
            is YoinksPhase.Probing, is YoinksPhase.Downloading -> cancelRun()
            is YoinksPhase.Input -> Unit
            else -> resetToInput()
        }
    }

    fun cycleTheme() {
        val next = _uiState.value.themeMode.next()
        historyStore.saveThemeMode(next)
        _uiState.update { it.copy(themeMode = next) }
    }

    fun setShowHistory(show: Boolean) {
        _uiState.update { it.copy(showHistory = show) }
    }

    fun setShowEngine(show: Boolean) {
        _uiState.update { it.copy(showEngine = show, engineUpdateStatus = if (!show) null else it.engineUpdateStatus) }
    }

    fun setShowInstagramLogin(show: Boolean) {
        _uiState.update { it.copy(showInstagramLogin = show, showEngine = if (show) false else it.showEngine) }
    }

    fun saveInstagramCookies(cookieHeader: String) {
        historyStore.saveInstagramCookieHeader(cookieHeader)
        val pendingUrl = _uiState.value.url.takeIf { it.contains("instagram", ignoreCase = true) }
        _uiState.update {
            it.copy(
                hasInstagramSession = true,
                showInstagramLogin = false,
                engineUpdateStatus = "✓ instagram session saved locally",
            )
        }
        // Automatically re-probe if the user just logged in after an Instagram error
        if (pendingUrl != null && _uiState.value.phase is YoinksPhase.Error) {
            startProbe(pendingUrl)
        }
    }

    fun clearInstagramCookies() {
        historyStore.clearInstagramCookieHeader()
        _uiState.update {
            it.copy(
                hasInstagramSession = false,
                engineUpdateStatus = "instagram session cleared",
            )
        }
    }

    fun updateYtDlp() {
        if (_uiState.value.isUpdatingEngine) return
        viewModelScope.launch {
            _uiState.update { it.copy(isUpdatingEngine = true, engineUpdateStatus = "checking for yt-dlp updates…") }
            try {
                app.engineReady.await()
                val status = ytDlpEngine.updateEngine()
                val message = when (status) {
                    YoutubeDL.UpdateStatus.DONE -> "✓ yt-dlp updated!"
                    YoutubeDL.UpdateStatus.ALREADY_UP_TO_DATE -> "✓ yt-dlp is already up to date"
                    null -> "could not verify update status"
                }
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        ytDlpVersion = ytDlpEngine.version(),
                        engineUpdateStatus = message,
                    )
                }
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(
                        isUpdatingEngine = false,
                        engineUpdateStatus = "✗ update failed: ${e.message ?: "network error"}",
                    )
                }
            }
        }
    }
}
