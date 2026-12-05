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
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.UserscriptLogLevel
import app.harvester.companion.userscript.UserscriptLogStore
import app.harvester.companion.userscript.UserscriptUpdater
import kotlinx.coroutines.launch

/**
 * Slim host Activity for managing installed userscripts, auto-updates, and live error logs.
 * UI cards and dialogs are modularized in [ScriptsComponents.kt] and [ScriptsDialogs.kt].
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

                val rows = remember(tick, allLogs) {
                    UserscriptManager.loadScripts(context).map { s ->
                        val errCount = allLogs.count { it.scriptName == s.name && it.level == UserscriptLogLevel.ERROR }
                        ScriptRowUi(
                            name = s.name,
                            displayName = s.displayName,
                            description = s.description,
                            version = s.version,
                            author = s.author,
                            homepage = s.homepage,
                            updateUrl = s.updateUrl,
                            downloadUrl = s.downloadUrl,
                            runAt = s.runAt,
                            patterns = s.patterns,
                            grants = s.grants,
                            connects = s.connects,
                            requires = s.requires,
                            usesSystemjs = s.usesSystemjs,
                            fileSize = s.fileSize,
                            enabled = UserscriptStore.isEnabled(context, s.name),
                            iconUrl = s.iconUrl,
                            disabledHosts = UserscriptStore.getDisabledHosts(context, s.name),
                            errorCount = errCount,
                        )
                    }
                }

                var showInstallOptions by remember { mutableStateOf(false) }
                var showUrlDialog by remember { mutableStateOf(false) }
                var showTextDialog by remember { mutableStateOf(false) }
                var infoRow by remember { mutableStateOf<ScriptRowUi?>(null) }
                var logTarget by remember { mutableStateOf<ScriptRowUi?>(null) }
                var deleteTarget by remember { mutableStateOf<String?>(null) }
                var checkingUpdates by remember { mutableStateOf(false) }

                val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
                    uri?.let {
                        if (UserscriptManager.installFromUri(context, it)) {
                            GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                            Toast.makeText(context, "Installed", Toast.LENGTH_SHORT).show()
                            reloadTick++
                        } else {
                            Toast.makeText(context, "Install failed", Toast.LENGTH_SHORT).show()
                        }
                    }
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
                            if (trimmed.isNotBlank()) {
                                Toast.makeText(context, "Downloading…", Toast.LENGTH_SHORT).show()
                                UserscriptManager.installFromUrl(context, trimmed) { ok ->
                                    runOnUiThread {
                                        if (ok) GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                        Toast.makeText(context, if (ok) "Installed" else "Failed", Toast.LENGTH_SHORT).show()
                                        reloadTick++
                                    }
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
                            if (body.isNotBlank()) {
                                if (UserscriptManager.installFromText(context, body)) {
                                    GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                    Toast.makeText(context, "Installed", Toast.LENGTH_SHORT).show()
                                    reloadTick++
                                } else {
                                    Toast.makeText(context, "Install failed", Toast.LENGTH_SHORT).show()
                                }
                            }
                        },
                        onDismiss = { showTextDialog = false },
                    )
                }

                infoRow?.let { row ->
                    ScriptInfoDialog(
                        row = row,
                        onClearDisabledHosts = {
                            UserscriptStore.clearDisabledHosts(context, row.name)
                            infoRow = null
                            reloadTick++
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
                                        checkingUpdates = false
                                        if (updated > 0) {
                                            GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                                            reloadTick++
                                        }
                                        val msg = if (updated > 0) "Updated $updated script(s)" else "All scripts up to date"
                                        Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                                    }
                                }
                            ) {
                                Icon(
                                    painter = painterResource(id = R.drawable.fx_ic_update_24),
                                    contentDescription = "Check updates",
                                    tint = MaterialTheme.colorScheme.onSurface
                                )
                            }
                        }
                        Button(
                            onClick = { showInstallOptions = true },
                            shape = RoundedCornerShape(14.dp),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            modifier = Modifier.padding(end = 8.dp)
                        ) {
                            Text("Install", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        }
                    }
                ) {
                    if (rows.isEmpty()) {
                        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(
                                    painter = painterResource(id = R.drawable.fx_ic_scripts_24),
                                    contentDescription = null,
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f),
                                    modifier = Modifier.size(44.dp)
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Text(
                                    text = "No userscripts installed",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 15.sp
                                )
                            }
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier.fillMaxSize(),
                            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 8.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            items(rows, key = { it.name }) { row ->
                                ScriptCard(
                                    row = row,
                                    onToggle = { enabled ->
                                        UserscriptStore.setEnabled(context, row.name, enabled)
                                        reloadTick++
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
                                    },
                                    onOpenHomepage = {
                                        if (row.homepage.isNotBlank()) {
                                            try {
                                                context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(row.homepage)))
                                            } catch (_: Exception) {}
                                        }
                                    },
                                    onDelete = { deleteTarget = row.name }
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
