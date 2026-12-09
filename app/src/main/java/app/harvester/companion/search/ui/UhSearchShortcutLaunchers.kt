package app.harvester.companion.search.ui

import android.app.Activity
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.search.qr.QrScannerActivity
import java.util.Locale

internal class SearchShortcutLaunchers(
    val launchVoiceSearch: () -> Unit,
    val launchQrScanner: () -> Unit,
)

/**
 * Reusable Compose launchers for Voice Search and the built-in CameraX QR Scanner.
 */
@Composable
internal fun rememberSearchShortcutLaunchers(
    onVoiceResult: (String) -> Unit,
    onQrResult: (String) -> Unit,
): SearchShortcutLaunchers {
    val context = LocalContext.current

    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val spoken = result.data
                ?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)
                ?.firstOrNull()
                ?.trim()
            if (!spoken.isNullOrBlank()) {
                onVoiceResult(spoken)
            }
        }
    }

    val qrLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.StartActivityForResult(),
    ) { result ->
        if (result.resultCode == Activity.RESULT_OK) {
            val scanned = result.data
                ?.getStringExtra(QrScannerActivity.EXTRA_SCAN_RESULT)
                ?.trim()
            if (!scanned.isNullOrBlank()) {
                onQrResult(scanned)
            }
        }
    }

    return remember(context, voiceLauncher, qrLauncher) {
        SearchShortcutLaunchers(
            launchVoiceSearch = {
                val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH).apply {
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_WEB_SEARCH)
                    putExtra(RecognizerIntent.EXTRA_LANGUAGE, Locale.getDefault())
                    putExtra(RecognizerIntent.EXTRA_PROMPT, "Speak to search")
                }
                try {
                    voiceLauncher.launch(intent)
                } catch (_: Exception) {
                    Toast.makeText(context, "Voice search unavailable on this device", Toast.LENGTH_SHORT).show()
                }
            },
            launchQrScanner = {
                try {
                    qrLauncher.launch(Intent(context, QrScannerActivity::class.java))
                } catch (_: Exception) {
                    Toast.makeText(context, "Unable to open QR scanner", Toast.LENGTH_SHORT).show()
                }
            },
        )
    }
}
