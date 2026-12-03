package app.harvester.companion.safemode

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.graphics.drawable.ColorDrawable
import android.os.Bundle
import android.os.Process
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CleaningServices
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SaveAlt
import androidx.compose.material.icons.rounded.Shield
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.DownloadHelper
import app.harvester.companion.SessionService
import app.harvester.companion.ThemePrefs
import app.harvester.companion.core.downloads.UhDownloadService
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.utils.CrashChecker
import app.harvester.companion.utils.phoenix.ProcessPhoenix
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Recovery UI hosted in an isolated (:safemode) process so broken browser/Gecko state
 * can never destabilize crash recovery actions.
 */
class SafeModeActivity : AppCompatActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        ThemePrefs.applyNightModeOnly(this)
        window?.setBackgroundDrawable(ColorDrawable(ThemePrefs.resolveBackgroundColorInt(this)))
        super.onCreate(savedInstanceState)

        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        val logText = loadLatestCrashSummary()

        setContent {
            UHTheme {
                Surface(
                    modifier = Modifier.fillMaxSize(),
                    color = MaterialTheme.colorScheme.background
                ) {
                    SafeModeScreen(
                        logText = logText,
                        onRestart = {
                            stopAllBrowserProcesses()
                            clearCrashState(resetGecko = true)
                            ProcessPhoenix.triggerRebirth(this)
                        },
                        onClearCache = {
                            stopAllBrowserProcesses()
                            runCatching { cacheDir.deleteRecursively() }
                            clearCrashState(resetGecko = true)
                            ProcessPhoenix.triggerRebirth(this)
                        },
                        onClearData = {
                            stopAllBrowserProcesses()
                            runCatching {
                                cacheDir.deleteRecursively()
                                filesDir.deleteRecursively()
                                getExternalFilesDir(null)?.deleteRecursively()
                            }
                            clearCrashState(resetGecko = true)
                            ProcessPhoenix.triggerRebirth(this)
                        },
                        onSaveLog = {
                            saveCrashLogToDownloads(logText)
                        }
                    )
                }
            }
        }
    }

    private fun loadLatestCrashSummary(): String {
        val lastCrashFile = File(filesDir, "last_crash.txt")
        if (lastCrashFile.exists() && lastCrashFile.length() > 0L) {
            val txt = runCatching { lastCrashFile.readText() }.getOrNull().orEmpty()
            if (txt.isNotBlank()) {
                return if (txt.length > 10_000) txt.take(10_000) + "\n\n... [Truncated]" else txt
            }
        }
        val crashDir = File(filesDir, "crashes")
        val latestCrash = crashDir.listFiles()?.maxByOrNull { it.lastModified() }
        return if (latestCrash != null && latestCrash.exists()) {
            val fullText = runCatching { latestCrash.readText() }.getOrNull().orEmpty()
            if (fullText.length > 10_000) fullText.take(10_000) + "\n\n... [Truncated]" else fullText
        } else {
            "No crash trace was captured for the previous launch."
        }
    }

    private fun saveCrashLogToDownloads(logText: String) {
        try {
            if (logText.isBlank() || logText.startsWith("No crash trace")) {
                Toast.makeText(this, "No crash log available", Toast.LENGTH_SHORT).show()
                return
            }
            val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
            val fname = "uh_crash_$ts.txt"
            val ok = DownloadHelper.saveTextToDownloads(this, fname, logText)
            Toast.makeText(this, if (ok) "Saved to Downloads" else "Save failed", Toast.LENGTH_SHORT).show()
        } catch (_: Exception) {
            Toast.makeText(this, "Save failed", Toast.LENGTH_SHORT).show()
        }
    }

    private fun clearCrashState(resetGecko: Boolean) {
        try {
            CrashChecker.acknowledgeLatestExit(this)
            File(filesDir, "last_crash.txt").takeIf { it.exists() }?.delete()
            File(filesDir, "safe_mode.flag").takeIf { it.exists() }?.delete()
            File(filesDir, "crashes").takeIf { it.exists() }?.deleteRecursively()
            if (resetGecko) {
                File(filesDir, "mozilla").takeIf { it.exists() }?.deleteRecursively()
            }
        } catch (_: Exception) {}
    }

    private fun stopAllBrowserProcesses() {
        try {
            stopService(Intent(this, UhDownloadService::class.java))
            stopService(Intent(this, SessionService::class.java))
        } catch (_: Exception) {}

        // Kill any lingering non-safemode sibling processes safely
        try {
            val am = getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            val myPid = Process.myPid()
            am?.runningAppProcesses?.forEach { proc ->
                if (proc.pid != myPid && proc.processName.startsWith(packageName) && !proc.processName.endsWith(":safemode")) {
                    Process.killProcess(proc.pid)
                }
            }
        } catch (_: Exception) {}
    }
}

@Composable
private fun SafeModeScreen(
    logText: String,
    onRestart: () -> Unit,
    onClearCache: () -> Unit,
    onClearData: () -> Unit,
    onSaveLog: () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .navigationBarsPadding()
            .padding(horizontal = 20.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.Start
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 8.dp, bottom = 6.dp)
        ) {
            Surface(
                shape = RoundedCornerShape(14.dp),
                color = MaterialTheme.colorScheme.error.copy(alpha = 0.14f),
                modifier = Modifier.size(44.dp)
            ) {
                Box(contentAlignment = Alignment.Center) {
                    Icon(
                        imageVector = Icons.Rounded.Shield,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(24.dp)
                    )
                }
            }
            Spacer(modifier = Modifier.width(14.dp))
            Column {
                Text(
                    text = "Safe Mode",
                    color = MaterialTheme.colorScheme.onBackground,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.Bold
                )
                Text(
                    text = "Isolated crash recovery",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        Text(
            text = "The previous session exited unexpectedly. Inspect the diagnostic trace or pick a recovery action before restarting.",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            lineHeight = 20.sp
        )

        Spacer(modifier = Modifier.height(16.dp))

        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f),
            color = MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f),
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
        ) {
            val scrollState = rememberScrollState()
            Text(
                text = logText,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 12.sp,
                lineHeight = 17.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .padding(14.dp)
                    .verticalScroll(scrollState)
            )
        }

        Spacer(modifier = Modifier.height(18.dp))

        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SafeModeActionCard(
                    icon = Icons.Rounded.Refresh,
                    title = "Restart Browser",
                    subtitle = "Clear recovery flag",
                    isPrimary = true,
                    onClick = onRestart,
                    modifier = Modifier.weight(1f)
                )
                SafeModeActionCard(
                    icon = Icons.Rounded.CleaningServices,
                    title = "Clear Cache",
                    subtitle = "Free temp files",
                    isPrimary = false,
                    onClick = onClearCache,
                    modifier = Modifier.weight(1f)
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                SafeModeActionCard(
                    icon = Icons.Rounded.DeleteSweep,
                    title = "Reset Data",
                    subtitle = "Clean fresh state",
                    isPrimary = false,
                    isDestructive = true,
                    onClick = onClearData,
                    modifier = Modifier.weight(1f)
                )
                SafeModeActionCard(
                    icon = Icons.Rounded.SaveAlt,
                    title = "Save Log",
                    subtitle = "Export to Downloads",
                    isPrimary = false,
                    onClick = onSaveLog,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
private fun SafeModeActionCard(
    icon: ImageVector,
    title: String,
    subtitle: String,
    isPrimary: Boolean,
    isDestructive: Boolean = false,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val containerColor = when {
        isPrimary -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        isDestructive -> MaterialTheme.colorScheme.error.copy(alpha = 0.12f)
        else -> MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.72f)
    }
    val contentTint = when {
        isPrimary -> MaterialTheme.colorScheme.primary
        isDestructive -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.onSurface
    }
    val shape = RoundedCornerShape(18.dp)

    Surface(
        modifier = modifier
            .height(92.dp)
            .clip(shape)
            .clickable(onClick = onClick),
        shape = shape,
        color = containerColor,
        border = BorderStroke(1.dp, contentTint.copy(alpha = 0.2f))
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.SpaceBetween
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentTint,
                modifier = Modifier.size(22.dp)
            )
            Column {
                Text(
                    text = title,
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = subtitle,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}
