package app.harvester.companion.browser.menu

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.settings.addons.editor.UnifiedUserscriptEditorDialog

@Composable
fun NewScriptTemplateDialog(
    title: String = "New Userscript",
    onReviewInstall: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    UnifiedUserscriptEditorDialog(
        title = title,
        initialCode = "",
        primaryActionLabel = "Install",
        onPrimaryAction = onReviewInstall,
        onDismiss = onDismiss,
    )
}

@Composable
internal fun ScriptsSheetFooterActions(
    hasDomain: Boolean,
    onApply: () -> Unit,
    onNewScript: () -> Unit,
    onManageAll: () -> Unit,
) {
    Spacer(modifier = Modifier.height(14.dp))
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (hasDomain) {
            Button(
                onClick = onApply,
                shape = RoundedCornerShape(14.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text("Apply", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        OutlinedButton(
            onClick = onNewScript,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text("New Script", fontSize = 13.sp)
        }
        OutlinedButton(
            onClick = onManageAll,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier.weight(1f),
        ) {
            Text("Manage All", fontSize = 13.sp)
        }
    }
    Spacer(modifier = Modifier.height(16.dp))
}
