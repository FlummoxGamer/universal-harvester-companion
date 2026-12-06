package app.harvester.companion.settings.addons

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.R
import app.harvester.companion.UserscriptManager
import app.harvester.companion.UserscriptStore
import app.harvester.companion.browser.menu.UserscriptInstallSheet
import app.harvester.companion.core.network.UhHttpClient
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.PendingUserscriptInstall
import app.harvester.companion.userscript.UserscriptInstallCoordinator
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptSecurityGuard
import app.harvester.companion.userscript.UserscriptSecurityScanner
import app.harvester.companion.userscript.UserscriptSettingsStore
import app.harvester.companion.userscript.UserscriptUpdater
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Request

/**
 * Slim host Activity for managing installed userscripts, universal & per-script settings,
 * permission/security-gated installs & updates, and live runtime logs.
 */
class ScriptsActivity : AppCompatActivity() {

    private var reloadTick by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current
                val coroutineScope = rememberCoroutineScope()
                val tick = reloadTick
                val allLogs by UserscriptLogStore.logsFlow.collectAsState()

                val scripts = remember(tick) { UserscriptManager.loadScripts(context) }
                val rows = remember(scripts, allLogs, tick) {
                    scripts.map { s ->
                        val cfg = UserscriptSettingsStore.getScript(context, s.name)
                        val errCount = allLogs.count { it.scriptName == s.name && it.level == UserscriptLogLevel.ERROR }
                        ScriptRowUi(
                            name = s.name,
                            displayName = s.displayName,
                            description = s.description,
                            version = s.version,
                            author = s.author,
                            homepage = s.homepage,
                            supportUrl = s.supportUrl,
                            updateUrl = cfg.customUpdateUrl.ifBlank { s.updateUrl },
                            downloadUrl = cfg.customDownloadUrl.ifBlank { s.downloadUrl },
                            siteSummary = UserscriptSecurityScanner.summarizeSites(s),
                            fileSize = s.fileSize,
                            enabled = UserscriptStore.isEnabled(context, s.name),
                            iconUrl = s.iconUrl,
                            errorCount = errCount,
                        )
                    }
                }

                var showInstallOptions by remember { mutableStateOf(false) }
                var showUrlDialog by remember { mutableStateOf(false) }
                var showTextDialog by remember { mutableStateOf(false) }
                var showGlobalSettings by remember { mutableStateOf(false) }
                var pendingInstall by remember { mutableStateOf<PendingUserscriptInstall?>(null) }
                var settingsTarget by remember { mutableStateOf<UserscriptManager.Script?>(null) }
                var infoRow by remember { mutableStateOf<ScriptRowUi?>(null) }
                var logTarget by remember { mutableStateOf<ScriptRowUi?>(null) }
                var deleteTarget by remember { mutableStateOf<String?>(null) }
                var checkingUpdates by remember { mutableStateOf(false) }

                val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                    uri ?: return@rememberLauncherForActivityResult
                    coroutineScope.launch {
                        val raw = withContext(Dispatchers.IO) {
                            runCatching {
                                context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                            }.getOrNull()
                        }
                        if (raw == null || raw.isEmpty()) {
                            Toast.makeText(context, "Could not read file", Toast.LENGTH_SHORT).show()
                            return@launch
                        }
                        if (raw.size >= 4 && raw[0] == 0x50.toByte() && raw[1] == 0x4B.toByte()) {
                            // ZIP file fallback
                            val ok = withContext(Dispatchers.IO) { UserscriptManager.installFromUri(context, uri) }
                            if (ok) {
                                GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                Toast.makeText(context, "Installed", Toast.LENGTH_SHORT).show()
                                reloadTick++
                            } else {
                                Toast.makeText(context, "Install failed", Toast.LENGTH_SHORT).show()
                            }
                        } else {
                            val text = String(raw, Charsets.UTF_8)
                            val pending = UserscriptInstallCoordinator.buildPendingInstall(context, uri.lastPathSegment.orEmpty(), text)
                            if (pending != null) {
                                pendingInstall = pending
                            } else {
                                Toast.makeText(context, "Invalid script file", Toast.LENGTH_SHORT).show()
                            }
                        }
                    }
                }

                pendingInstall?.let { pending ->
                    UserscriptInstallSheet(
                        pending = pending,
                        onInstalled = { reloadTick++ },
                        onDismiss = { pendingInstall = null },
                    )
                }

                if (showGlobalSettings) {
                    UserscriptGlobalSettingsSheet(
                        onChanged = { reloadTick++ },
                        onDismiss = { showGlobalSettings = false },
                    )
                }

                settingsTarget?.let { script ->
                    UserscriptPerScriptSettingsSheet(
                        script = script,
                        onChanged = { reloadTick++ },
                        onDismiss = { settingsTarget = null },
                    )
                }

                if (showInstallOptions) {
                    InstallOptionsDialog(
                        onFromUrl = { showInstallOptions = false; showUrlDialog = true },
                        onFromFile = { showInstallOptions = false; filePicker.launch(arrayOf("*/*")) },
                        onFromText = { showInstallOptions = false; showTextDialog = true },
                        onDismiss = { showInstallOptions = false },
                    )
                }

                if (showUrlDialog) {
                    InstallFromUrlDialog(
                        onInstall = { trimmed ->
                            showUrlDialog = false
                            if (trimmed.isBlank() || !UserscriptSecurityGuard.isAllowedNetworkUrl(trimmed)) {
                                Toast.makeText(context, "Invalid URL", Toast.LENGTH_SHORT).show()
                                return@InstallFromUrlDialog
                            }
                            Toast.makeText(context, "Downloading…", Toast.LENGTH_SHORT).show()
                            coroutineScope.launch {
                                val code = withContext(Dispatchers.IO) {
                                    runCatching {
                                        val req = Request.Builder()
                                            .url(trimmed)
                                            .header("User-Agent", UhHttpClient.DEFAULT_USER_AGENT)
                                            .build()
                                        UhHttpClient.client.newCall(req).execute().use { resp ->
                                            if (resp.isSuccessful) resp.body?.string() else null
                                        }
                                    }.getOrNull()
                                }
                                val pending = code?.let {
                                    UserscriptInstallCoordinator.buildPendingInstall(context, trimmed, it)
                                }
                                if (pending != null) {
                                    pendingInstall = pending
                                } else {
                                    Toast.makeText(context, "Failed to download userscript", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onDismiss = { showUrlDialog = false },
                    )
                }

                if (showTextDialog) {
                    InstallFromTextDialog(
                        onInstall = { body ->
                            showTextDialog = false
                            val pending = UserscriptInstallCoordinator.buildPendingInstall(context, "", body)
                            if (pending != null) {
                                pendingInstall = pending
                            } else {
                                Toast.makeText(context, "Invalid or empty script", Toast.LENGTH_SHORT).show()
                            }
                        },
                        onDismiss = { showTextDialog = false },
                    )
                }

                infoRow?.let { row ->
                    ScriptInfoDialog(
                        row = row,
                        onOpenSettings = {
                            settingsTarget = UserscriptManager.loadScript(context, row.name)
                        },
                        onDismiss = { infoRow = null },
                    )
                }

                logTarget?.let { row ->
                    ScriptErrorViewerDialog(
                        scriptName = row.name,
                        displayName = row.displayName,
                        onDismiss = { logTarget = null },
                    )
                }

                deleteTarget?.let { targetName ->
                    DeleteScriptDialog(
                        targetName = targetName,
                        onConfirm = {
                            deleteTarget = null
                            UserscriptManager.uninstall(context, targetName)
                            reloadTick++
                        },
                        onDismiss = { deleteTarget = null },
                    )
                }

                UhSettingsScaffold(
                    title = "Scripts",
                    scrollable = false,
                    onBack = { finish() },
                    actions = {
                        if (rows.any { it.canUpdate }) {
                            IconButton(
                                enabled = !checkingUpdates,
                                onClick = {
                                    checkingUpdates = true
                                    Toast.makeText(context, "Checking updates…", Toast.LENGTH_SHORT).show()
                                    coroutineScope.launch {
                                        val results = UserscriptUpdater.checkAllUpdates(context)
                                        val updated = results.count { it.updated }
                                        val flagged = results.firstOrNull { it.needsConfirmation && !it.pendingCode.isNullOrBlank() }
                                        checkingUpdates = false
                                        if (updated > 0) {
                                            GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                            reloadTick++
                                        }
                                        if (flagged != null && flagged.pendingCode != null) {
                                            pendingInstall = UserscriptInstallCoordinator.buildPendingInstall(
                                                context,
                                                flagged.sourceUrl,
                                                flagged.pendingCode,
                                            )
                                        } else {
                                            val msg = if (updated > 0) "Updated $updated script(s)" else "All scripts up to date"
                                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                        }
                                    }
                                },
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.uh_ic_script_update_all_24),
                                    contentDescription = "Check all updates",
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                            }
                        }
                        IconButton(onClick = { showGlobalSettings = true }) {
                            Icon(
                                painter = painterResource(id = R.drawable.fx_ic_settings_24),
                                contentDescription = "Userscript settings",
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                        Button(
                            onClick = { showInstallOptions = true },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.padding(end = 8.dp),
                        ) {
                            Text("Install", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    },
                ) {
                    if (rows.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    painter = painterResource(id = R.drawable.fx_ic_scripts_24),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(44.dp),
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "No userscripts installed",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 15.sp,
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            items(rows, key = { it.name }) { row ->
                                ScriptCard(
                                    row = row,
                                    onToggle = { enabled ->
                                        UserscriptStore.setEnabled(context, row.name, enabled)
                                        reloadTick++
                                    },
                                    onSettings = {
                                        settingsTarget = UserscriptManager.loadScript(context, row.name)
                                    },
                                    onEdit = {
                                        context.startActivity(
                                            Intent(context, ScriptEditorActivity::class.java)
                                                .putExtra("name", row.name)
                                        )
                                    },
                                    onInfo = { infoRow = row },
                                    onLogs = { logTarget = row },
                                    onUpdate = {
                                        val script = UserscriptManager.loadScript(context, row.name) ?: return@ScriptCard
                                        Toast.makeText(context, "Checking ${row.displayName}…", Toast.LENGTH_SHORT).show()
                                        coroutineScope.launch {
                                            val res = UserscriptUpdater.checkAndUpdateScript(context, script)
                                            if (res.needsConfirmation && !res.pendingCode.isNullOrBlank()) {
                                                pendingInstall = UserscriptInstallCoordinator.buildPendingInstall(
                                                    context,
                                                    res.sourceUrl,
                                                    res.pendingCode,
                                                )
                                            } else {
                                                val msg = when {
                                                    res.updated -> {
                                                        GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                                        reloadTick++
                                                        "Updated to v${res.latestVersion}"
                                                    }
                                                    res.error != null -> res.error
                                                    else -> "Already up to date"
                                                }
                                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                            }
                                        }
                                    },
                                    onDelete = { deleteTarget = row.name },
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        reloadTick++
    }
}
