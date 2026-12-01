package dev.yoinks.android

import android.Manifest
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.yoinks.android.core.SavedMedia
import dev.yoinks.android.ui.YoinksScreen
import dev.yoinks.android.ui.YoinksViewModel
import dev.yoinks.android.ui.theme.ThemeMode
import dev.yoinks.android.ui.theme.YoinksTheme

class MainActivity : ComponentActivity() {

    private val viewModel: YoinksViewModel by viewModels()

    private val legacyStoragePermissionLauncher =
        registerForActivityResult(ActivityResultContracts.RequestPermission()) { /* handled gracefully */ }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )

        requestLegacyStoragePermissionIfNeeded()
        handleIntentIfShare(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val isDark = when (state.themeMode) {
                ThemeMode.AUTO -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }

            LaunchedEffect(isDark) {
                enableEdgeToEdge(
                    statusBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                    navigationBarStyle = if (isDark) {
                        SystemBarStyle.dark(Color.TRANSPARENT)
                    } else {
                        SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                    },
                )
            }

            YoinksTheme(mode = state.themeMode) {
                YoinksScreen(
                    state = state,
                    onUrlChange = viewModel::onUrlInputChange,
                    onSubmitUrl = viewModel::submitCurrentInput,
                    onAcceptClipboard = viewModel::acceptClipboard,
                    onPickChoice = viewModel::pickChoice,
                    onCancelRun = viewModel::cancelRun,
                    onResetToInput = viewModel::resetToInput,
                    onLogoTap = viewModel::onLogoTap,
                    onCycleTheme = viewModel::cycleTheme,
                    onOpenHistory = { viewModel.setShowHistory(true) },
                    onCloseHistory = { viewModel.setShowHistory(false) },
                    onSelectHistory = viewModel::selectFromHistory,
                    onClearHistory = viewModel::clearHistory,
                    onOpenEngine = { viewModel.setShowEngine(true) },
                    onCloseEngine = { viewModel.setShowEngine(false) },
                    onUpdateYtDlp = viewModel::updateYtDlp,
                    onOpenInstagramLogin = { viewModel.setShowInstagramLogin(true) },
                    onCloseInstagramLogin = { viewModel.setShowInstagramLogin(false) },
                    onSaveInstagramCookies = viewModel::saveInstagramCookies,
                    onClearInstagramCookies = viewModel::clearInstagramCookies,
                    onOpenSavedMedia = ::openSavedMedia,
                    onShareSavedMedia = ::shareSavedMedia,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntentIfShare(intent)
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            refreshClipboardOffer()
        }
    }

    private fun refreshClipboardOffer() {
        try {
            val clipboard = getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager ?: return
            val text = clipboard.primaryClip?.takeIf { it.itemCount > 0 }
                ?.getItemAt(0)?.coerceToText(this)?.toString()
            viewModel.updateClipboardCandidate(text)
        } catch (_: Exception) {
        }
    }

    private fun handleIntentIfShare(intent: Intent?) {
        if (intent?.action == Intent.ACTION_SEND && intent.type == "text/plain") {
            val shared = intent.getStringExtra(Intent.EXTRA_TEXT)
            viewModel.handleIncomingSharedText(shared)
        }
    }

    private fun requestLegacyStoragePermissionIfNeeded() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            val granted = ContextCompat.checkSelfPermission(
                this,
                Manifest.permission.WRITE_EXTERNAL_STORAGE,
            ) == PackageManager.PERMISSION_GRANTED
            if (!granted) {
                legacyStoragePermissionLauncher.launch(Manifest.permission.WRITE_EXTERNAL_STORAGE)
            }
        }
    }

    private fun openSavedMedia(saved: SavedMedia) {
        val uri = saved.contentUri ?: return
        try {
            val viewIntent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, saved.mimeType)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(viewIntent, "Open with"))
        } catch (_: Exception) {
            Toast.makeText(this, "Saved to ${saved.displayPath}", Toast.LENGTH_SHORT).show()
        }
    }

    private fun shareSavedMedia(saved: SavedMedia) {
        val uri = saved.contentUri ?: return
        try {
            val shareIntent = Intent(Intent.ACTION_SEND).apply {
                type = saved.mimeType
                putExtra(Intent.EXTRA_STREAM, uri)
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            startActivity(Intent.createChooser(shareIntent, "Share media"))
        } catch (_: Exception) {
            Toast.makeText(this, "Could not open share sheet", Toast.LENGTH_SHORT).show()
        }
    }
}
