package app.harvester.companion.settings.privacy

import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.privacy.DohProvider
import app.harvester.companion.privacy.UhDohConfig

/**
 * Clean, modern Secure DNS (DoH) resolver picker ordered silently by recommendation
 * with zero duplicate providers, zero tier headers, and single-line badge formatting.
 */
@Composable
internal fun SecureDnsPickerDialog(
    initialCode: Int,
    initialCustomUrl: String,
    onDismiss: () -> Unit,
    onSave: (selectedCode: Int, customUrl: String) -> Unit,
) {
    val context = LocalContext.current
    var draftCustomUrl by remember(initialCustomUrl) { mutableStateOf(initialCustomUrl) }
    var selectedCode by remember(initialCode) { mutableIntStateOf(DohProvider.fromCode(initialCode).code) }
    val providers = remember { DohProvider.entries }

    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = {
            Column {
                Text(
                    text = "Secure DNS",
                    color = MaterialTheme.colorScheme.onSurface,
                    fontSize = 19.sp,
                    fontWeight = FontWeight.SemiBold,
                )
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Encrypts DNS lookups with DoH & ECH and yields to active VPNs.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                )
            }
        },
        text = {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 420.dp)
                    .verticalScroll(rememberScrollState()),
            ) {
                providers.forEach { provider ->
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable { selectedCode = provider.code }
                            .padding(vertical = 7.dp, horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        RadioButton(
                            selected = selectedCode == provider.code,
                            onClick = { selectedCode = provider.code },
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Row(
                                verticalAlignment = Alignment.CenterVertically,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = provider.label,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 14.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f, fill = false),
                                )
                                if (provider.recommended) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(
                                        text = "Recommended",
                                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                                        fontSize = 10.5.sp,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        softWrap = false,
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(MaterialTheme.colorScheme.primaryContainer)
                                            .padding(horizontal = 7.dp, vertical = 2.dp),
                                    )
                                }
                            }
                            if (provider.summary.isNotBlank()) {
                                Text(
                                    text = provider.summary,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }
                }

                if (selectedCode == DohProvider.CUSTOM.code) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = draftCustomUrl,
                        onValueChange = { draftCustomUrl = it },
                        label = { Text("Custom DoH URL") },
                        placeholder = { Text("https://dns.example.com/dns-query") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val trimmed = draftCustomUrl.trim()
                    if (selectedCode == DohProvider.CUSTOM.code && !UhDohConfig.isValidCustomDohUrl(trimmed)) {
                        Toast.makeText(context, "Enter a valid https:// DoH URL", Toast.LENGTH_SHORT).show()
                        return@TextButton
                    }
                    onSave(selectedCode, trimmed)
                },
            ) {
                Text("Save", color = MaterialTheme.colorScheme.primary)
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel")
            }
        },
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(22.dp),
    )
}
