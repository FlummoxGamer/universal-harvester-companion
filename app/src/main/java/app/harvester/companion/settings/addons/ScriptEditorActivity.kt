package app.harvester.companion.settings.addons

import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.UserscriptManager
import app.harvester.companion.settings.addons.editor.EditorPresentationMode
import app.harvester.companion.settings.addons.editor.UnifiedUserscriptEditorHost
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.UserscriptSyntaxChecker

class ScriptEditorActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        val scriptName = intent.getStringExtra("name")
        if (scriptName == null) {
            finish()
            return
        }
        val initialScript = UserscriptManager.loadScript(this, scriptName)
        if (initialScript == null) {
            Toast.makeText(this, "Script not found", Toast.LENGTH_SHORT).show()
            finish()
            return
        }

        setContent {
            UHTheme {
                val context = LocalContext.current
                var originalBody by remember { mutableStateOf(initialScript.body) }
                var latestCode by remember { mutableStateOf(initialScript.body) }
                var pendingSaveCode by remember { mutableStateOf<String?>(null) }
                var pendingErrorIssues by remember { mutableStateOf<List<UserscriptSyntaxChecker.SyntaxIssue>>(emptyList()) }
                var showDiscardDialog by remember { mutableStateOf(false) }

                fun performSave(code: String) {
                    if (code.isBlank()) {
                        Toast.makeText(context, "Empty script", Toast.LENGTH_SHORT).show()
                    } else if (UserscriptManager.saveEdited(context, scriptName, code)) {
                        GeckoWebExtensionBridge.reloadScriptsOnActiveTab()
                        Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
                        finish()
                    } else {
                        Toast.makeText(context, "Save failed", Toast.LENGTH_SHORT).show()
                    }
                }

                fun confirmExit(currentCode: String) {
                    if (currentCode != originalBody) {
                        showDiscardDialog = true
                    } else {
                        finish()
                    }
                }

                BackHandler { confirmExit(latestCode) }

                if (showDiscardDialog) {
                    AlertDialog(
                        onDismissRequest = { showDiscardDialog = false },
                        title = { Text("Discard changes?", color = MaterialTheme.colorScheme.onSurface) },
                        confirmButton = {
                            TextButton(onClick = { showDiscardDialog = false; finish() }) {
                                Text("Discard", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showDiscardDialog = false }) {
                                Text("Keep editing", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                    )
                }

                if (pendingSaveCode != null) {
                    AlertDialog(
                        onDismissRequest = { pendingSaveCode = null },
                        title = { Text("Syntax issues found", color = MaterialTheme.colorScheme.onSurface) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                pendingErrorIssues.take(4).forEach { issue ->
                                    Text(
                                        text = "Line ${issue.line}: ${issue.message}",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(
                                onClick = {
                                    val code = pendingSaveCode ?: ""
                                    pendingSaveCode = null
                                    performSave(code)
                                },
                            ) {
                                Text("Save anyway", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { pendingSaveCode = null }) {
                                Text("Fix code", color = MaterialTheme.colorScheme.primary)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                    )
                }

                UnifiedUserscriptEditorHost(
                    title = initialScript.displayName.ifBlank { initialScript.name },
                    initialCode = initialScript.body,
                    primaryActionLabel = "Save",
                    scriptLogName = scriptName,
                    presentationMode = EditorPresentationMode.EDGE_TO_EDGE_FULLSCREEN,
                    canTogglePresentationMode = false,
                    onCodeChanged = { latestCode = it },
                    onReloadFromDisk = {
                        val reloaded = UserscriptManager.loadScript(context, scriptName)
                        if (reloaded != null) {
                            originalBody = reloaded.body
                            latestCode = reloaded.body
                            Toast.makeText(context, "Reloaded from disk", Toast.LENGTH_SHORT).show()
                            reloaded.body
                        } else {
                            null
                        }
                    },
                    onPrimaryAction = { code, issues ->
                        val errors = issues.filter { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
                        if (errors.isNotEmpty()) {
                            pendingErrorIssues = errors
                            pendingSaveCode = code
                        } else {
                            performSave(code)
                        }
                    },
                    onBackOrDismiss = { currentCode -> confirmExit(currentCode) },
                    modifier = Modifier.fillMaxSize(),
                )
            }
        }
    }
}
