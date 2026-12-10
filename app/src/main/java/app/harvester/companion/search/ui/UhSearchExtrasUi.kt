package app.harvester.companion.search.ui

import android.app.Activity
import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.speech.RecognizerIntent
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.search.model.UhSearchListItem
import app.harvester.companion.search.qr.QrScannerActivity
import java.util.Locale
import app.harvester.companion.theme.UhIconId

// --- Section: UhInstantAnswerCard ---

/**
 * Elevated instant-answer card displayed at the top of search suggestions for live
 * calculator and unit-converter results with one-tap copy.
 */
@Composable
internal fun UhInstantAnswerCard(
    item: UhSearchListItem.InstantAnswer,
    onFillResult: (String) -> Unit,
) {
    val context = LocalContext.current
    val copyResult = {
        val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as? ClipboardManager
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("Answer", item.result))
            Toast.makeText(context, "Copied ${item.result}", Toast.LENGTH_SHORT).show()
        }
    }

    Surface(
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.42f),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 14.dp, vertical = 6.dp)
            .clickable { copyResult() },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "${item.category} · ${item.expression}",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = "= ${item.result}",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            IconButton(
                onClick = { onFillResult(item.result) },
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_EDIT_24),
                    contentDescription = "Use answer",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(18.dp),
                )
            }
            IconButton(
                onClick = copyResult,
                modifier = Modifier.size(34.dp),
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_COPY_24),
                    contentDescription = "Copy answer",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(18.dp),
                )
            }
        }
    }
}

// --- Section: UhSearchShortcutLaunchers ---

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
