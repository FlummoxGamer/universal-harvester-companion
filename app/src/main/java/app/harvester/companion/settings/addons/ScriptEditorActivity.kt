package app.harvester.companion.settings.addons

import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.UserscriptManager
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.UserscriptSyntaxChecker
import app.harvester.companion.userscript.UserscriptTemplateCatalog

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
                var body by remember { mutableStateOf(initialScript.body) }
                var showDiscardDialog by remember { mutableStateOf(false) }
                var showTemplateDialog by remember { mutableStateOf(false) }
                var showSyntaxSaveWarning by remember { mutableStateOf(false) }
                var showAllIssues by remember { mutableStateOf(false) }

                val syntaxIssues = remember(body) { UserscriptSyntaxChecker.analyze(body) }
                val errorIssues = remember(syntaxIssues) {
                    syntaxIssues.filter { it.severity == UserscriptSyntaxChecker.Severity.ERROR }
                }

                fun performSave() {
                    if (body.isBlank()) {
                        Toast.makeText(context, "Empty script", Toast.LENGTH_SHORT).show()
                    } else if (UserscriptManager.saveEdited(context, scriptName, body)) {
                        Toast.makeText(context, "Saved", Toast.LENGTH_SHORT).show()
                        finish()
                    } else {
                        Toast.makeText(context, "Save failed", Toast.LENGTH_SHORT).show()
                    }
                }

                fun confirmExit() {
                    if (body != originalBody) {
                        showDiscardDialog = true
                    } else {
                        finish()
                    }
                }

                BackHandler { confirmExit() }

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

                if (showSyntaxSaveWarning) {
                    AlertDialog(
                        onDismissRequest = { showSyntaxSaveWarning = false },
                        title = { Text("Syntax issues found", color = MaterialTheme.colorScheme.onSurface) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                errorIssues.take(4).forEach { issue ->
                                    Text(
                                        text = "Line ${issue.line}: ${issue.message}",
                                        color = MaterialTheme.colorScheme.error,
                                        fontSize = 12.sp,
                                    )
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showSyntaxSaveWarning = false; performSave() }) {
                                Text("Save anyway", color = MaterialTheme.colorScheme.error)
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showSyntaxSaveWarning = false }) {
                                Text("Fix code", color = MaterialTheme.colorScheme.primary)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                    )
                }

                if (showTemplateDialog) {
                    AlertDialog(
                        onDismissRequest = { showTemplateDialog = false },
                        title = { Text("Insert template", color = MaterialTheme.colorScheme.onSurface) },
                        text = {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                UserscriptTemplateCatalog.templates.forEach { tpl ->
                                    Column(
                                        modifier = Modifier
                                            .fillMaxWidth()
                                            .clip(RoundedCornerShape(12.dp))
                                            .background(MaterialTheme.colorScheme.surface)
                                            .border(
                                                1.dp,
                                                MaterialTheme.colorScheme.outline.copy(alpha = 0.25f),
                                                RoundedCornerShape(12.dp),
                                            )
                                            .clickable {
                                                body = tpl.code
                                                showTemplateDialog = false
                                            }
                                            .padding(10.dp),
                                    ) {
                                        Text(tpl.title, color = MaterialTheme.colorScheme.onSurface, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                                        Text(tpl.subtitle, color = MaterialTheme.colorScheme.onSurfaceVariant, fontSize = 11.sp)
                                    }
                                }
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = { showTemplateDialog = false }) {
                                Text("Close", color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                        },
                        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(20.dp),
                    )
                }

                UhSettingsScaffold(
                    title = initialScript.displayName.ifBlank { initialScript.name },
                    scrollable = false,
                    onBack = { confirmExit() },
                    actions = {
                        Row(modifier = Modifier.padding(end = 8.dp)) {
                            OutlinedButton(
                                onClick = { showTemplateDialog = true },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Templates", fontSize = 12.sp)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            OutlinedButton(
                                onClick = {
                                    val reloaded = UserscriptManager.loadScript(context, scriptName)
                                    if (reloaded != null) {
                                        originalBody = reloaded.body
                                        body = reloaded.body
                                        Toast.makeText(context, "Reloaded from disk", Toast.LENGTH_SHORT).show()
                                    }
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 6.dp),
                            ) {
                                Text("Reload", fontSize = 12.sp)
                            }
                            Spacer(modifier = Modifier.width(6.dp))
                            Button(
                                onClick = {
                                    if (errorIssues.isNotEmpty()) showSyntaxSaveWarning = true
                                    else performSave()
                                },
                                shape = RoundedCornerShape(12.dp),
                                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                            ) {
                                Text("Save", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    },
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .padding(horizontal = 16.dp, vertical = 8.dp)
                            .imePadding(),
                    ) {
                        val hasErrors = errorIssues.isNotEmpty()
                        val hasWarnings = !hasErrors && syntaxIssues.isNotEmpty()
                        val statusBg = when {
                            hasErrors -> MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.65f)
                            hasWarnings -> MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.55f)
                            else -> MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
                        }
                        val statusFg = when {
                            hasErrors -> MaterialTheme.colorScheme.error
                            hasWarnings -> MaterialTheme.colorScheme.tertiary
                            else -> MaterialTheme.colorScheme.primary
                        }
                        val statusText = when {
                            syntaxIssues.isEmpty() -> "Syntax & header OK"
                            syntaxIssues.size == 1 -> "Line ${syntaxIssues.first().line}: ${syntaxIssues.first().message}"
                            else -> "Line ${syntaxIssues.first().line}: ${syntaxIssues.first().message} (+${syntaxIssues.size - 1})"
                        }
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(12.dp))
                                .background(statusBg)
                                .clickable(enabled = syntaxIssues.size > 1) { showAllIssues = !showAllIssues }
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween,
                            ) {
                                Text(
                                    text = statusText,
                                    color = statusFg,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                Text(
                                    text = "${body.count { it == '\n' } + 1} lines",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                )
                            }
                            if (showAllIssues && syntaxIssues.size > 1) {
                                Spacer(modifier = Modifier.height(4.dp))
                                syntaxIssues.drop(1).forEach { issue ->
                                    Text(
                                        text = "Line ${issue.line}: ${issue.message}",
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 11.sp,
                                    )
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        BasicTextField(
                            value = body,
                            onValueChange = { body = it },
                            textStyle = TextStyle(
                                color = MaterialTheme.colorScheme.onSurface,
                                fontFamily = FontFamily.Monospace,
                                fontSize = 13.sp,
                                lineHeight = 19.sp,
                            ),
                            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                            modifier = Modifier
                                .fillMaxSize()
                                .clip(RoundedCornerShape(18.dp))
                                .background(MaterialTheme.colorScheme.surface)
                                .horizontalScroll(rememberScrollState())
                                .padding(14.dp),
                        )
                    }
                }
            }
        }
    }
}
