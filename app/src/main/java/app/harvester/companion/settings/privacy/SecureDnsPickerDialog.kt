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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.privacy.DohProvider
import app.harvester.companion.privacy.DohTier

/**
 * Tiered Secure DNS (DoH) picker dialog ranking resolvers by protection level
 * and highlighting the recommended default provider.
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
    var selectedCode by remember(initialCode) { mutableIntStateOf(initialCode) }
    val grouped = remember {
        DohTier.entries.map { tier -> tier to DohProvider.entries.filter { it.tier == tier } }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Column {
                Text("Secure DNS (DoH + ECH)", color = MaterialTheme.colorScheme.onSurface)
                Text(
                    text = "Encrypted DNS bypasses ISP blocks and works even if ad blocking is paused.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 11.5.sp,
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
                grouped.forEachIndexed { tierIdx, (tier, providers) ->
                    if (tierIdx > 0) Spacer(modifier = Modifier.height(10.dp))
                    Text(
                        text = tier.title,
                        color = MaterialTheme.colorScheme.primary,
                        fontSize = 11.5.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                    )
                    providers.forEach { provider ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .clickable { selectedCode = provider.code }
                                .padding(vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selectedCode == provider.code,
                                onClick = { selectedCode = provider.code },
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = provider.label,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Medium,
                                    )
                                    if (provider.recommended) {
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Recommended",
                                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(MaterialTheme.colorScheme.primaryContainer)
                                                .padding(horizontal = 6.dp, vertical = 2.dp),
                                        )
                                    }
                                }
                                if (provider.summary.isNotBlank()) {
                                    Text(
                                        text = provider.summary,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        fontSize = 11.5.sp,
                                    )
                                }
                            }
                        }
                    }
                }

                if (selectedCode == DohProvider.CUSTOM.code) {
                    Spacer(modifier = Modifier.height(8.dp))
                    OutlinedTextField(
                        value = draftCustomUrl,
                        onValueChange = { draftCustomUrl = it },
                        label = { Text("Custom DoH Endpoint") },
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
                    if (selectedCode == DohProvider.CUSTOM.code && !trimmed.startsWith("https://")) {
                        Toast.makeText(context, "Custom DoH URL must start with https://", Toast.LENGTH_SHORT).show()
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
        shape = RoundedCornerShape(20.dp),
    )
}
