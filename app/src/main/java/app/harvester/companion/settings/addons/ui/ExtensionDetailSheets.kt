package app.harvester.companion.settings.addons.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.R
import app.harvester.companion.UHBrand
import app.harvester.companion.settings.addons.ExtensionPermissionsFormatter
import app.harvester.companion.settings.addons.InstalledExtensionItem
import app.harvester.companion.theme.UhIconId

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun InstalledExtensionDetailSheet(
    item: InstalledExtensionItem,
    isUpdating: Boolean,
    isCheckingUpdates: Boolean,
    onToggleEnabled: (Boolean) -> Unit,
    onTogglePrivateBrowsing: (Boolean) -> Unit,
    onOpenOptions: (String) -> Unit,
    onOpenHomepage: (String) -> Unit,
    onUpdateNow: () -> Unit,
    onCheckUpdates: () -> Unit,
    onUninstall: () -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var showUninstallConfirm by remember { mutableStateOf(false) }

    val formattedPermissions = remember(
        item.id,
        item.requiredPermissions,
        item.requiredOrigins,
        item.grantedOptionalPermissions,
        item.grantedOptionalOrigins
    ) {
        ExtensionPermissionsFormatter.formatPermissions(
            permissions = item.requiredPermissions + item.grantedOptionalPermissions,
            origins = item.requiredOrigins + item.grantedOptionalOrigins
        )
    }

    if (showUninstallConfirm) {
        AlertDialog(
            onDismissRequest = { showUninstallConfirm = false },
            title = { Text("Uninstall ${item.name}?", color = MaterialTheme.colorScheme.onSurface) },
            text = {
                Text(
                    text = "This extension and its stored browser permissions will be removed from ${UHBrand.NAME}.",
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        showUninstallConfirm = false
                        onDismiss()
                        onUninstall()
                    }
                ) {
                    Text("Uninstall", color = MaterialTheme.colorScheme.error, fontWeight = FontWeight.SemiBold)
                }
            },
            dismissButton = {
                TextButton(onClick = { showUninstallConfirm = false }) {
                    Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            },
            containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            shape = RoundedCornerShape(20.dp)
        )
    }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        shape = RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 28.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                InstalledExtensionIcon(extension = item.extensionRef, sizeDp = 52)
                Spacer(modifier = Modifier.width(14.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = item.name,
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Text(
                        text = buildString {
                            if (item.version.isNotBlank()) append("v${item.version}")
                            if (item.creatorName.isNotBlank()) {
                                if (isNotEmpty()) append(" · ")
                                append(item.creatorName)
                            }
                        }.ifBlank { item.id },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 12.sp
                    )
                }
            }

            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 13.sp,
                    lineHeight = 18.sp
                )
            }

            if (item.updateInfo != null) {
                Surface(
                    shape = RoundedCornerShape(16.dp),
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.12f),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update to v${item.updateInfo.latestVersion}",
                                color = MaterialTheme.colorScheme.onSurface,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "Installed: v${item.version}",
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                fontSize = 11.sp
                            )
                        }
                        Button(
                            onClick = onUpdateNow,
                            enabled = !isUpdating,
                            shape = RoundedCornerShape(12.dp)
                        ) {
                            if (isUpdating) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary
                                )
                            } else {
                                Text("Update", fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    DetailSwitchRow(
                        iconRes = UhIconId.UH_IC_EXTENSIONS_24,
                        title = "Enabled",
                        subtitle = if (item.enabled) "Active while browsing" else "Currently turned off",
                        checked = item.enabled,
                        onCheckedChange = onToggleEnabled
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )
                    DetailSwitchRow(
                        iconRes = UhIconId.UH_IC_PRIVATE_MODE_24,
                        title = "Allow in Private Browsing",
                        subtitle = "Permit this extension to run in private tabs",
                        checked = item.allowedInPrivateBrowsing,
                        onCheckedChange = onTogglePrivateBrowsing
                    )

                    if (!item.optionsPageUrl.isNullOrBlank()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        DetailActionRow(
                            iconRes = UhIconId.UH_IC_SETTINGS_24,
                            title = "Extension Settings",
                            subtitle = "Open this extension's options page",
                            onClick = {
                                onDismiss()
                                onOpenOptions(item.optionsPageUrl)
                            }
                        )
                    }

                    HorizontalDivider(
                        modifier = Modifier.padding(horizontal = 14.dp),
                        color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                    )
                    DetailActionRow(
                        iconRes = R.drawable.uh_ic_update_24,
                        title = if (isCheckingUpdates) "Checking for Updates…" else "Check for Updates",
                        subtitle = "Verify whether a newer package version is available",
                        onClick = onCheckUpdates
                    )

                    if (item.homepageUrl.isNotBlank()) {
                        HorizontalDivider(
                            modifier = Modifier.padding(horizontal = 14.dp),
                            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.2f)
                        )
                        DetailActionRow(
                            iconRes = UhIconId.UH_IC_LINK_24,
                            title = "Developer Homepage",
                            subtitle = item.homepageUrl,
                            onClick = {
                                onDismiss()
                                onOpenHomepage(item.homepageUrl)
                            }
                        )
                    }
                }
            }

            Surface(
                shape = RoundedCornerShape(18.dp),
                color = MaterialTheme.colorScheme.surface,
                modifier = Modifier.fillMaxWidth()
            ) {
                Column(
                    modifier = Modifier.padding(14.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = "Granted Permissions",
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    if (formattedPermissions.isEmpty()) {
                        Text(
                            text = "No special permissions granted.",
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            fontSize = 12.sp
                        )
                    } else {
                        formattedPermissions.forEach { perm ->
                            PermissionBulletRow(title = perm.title, isSensitive = perm.isSensitive)
                        }
                    }
                }
            }

            OutlinedButton(
                onClick = { showUninstallConfirm = true },
                shape = RoundedCornerShape(14.dp),
                colors = ButtonDefaults.outlinedButtonColors(
                    contentColor = MaterialTheme.colorScheme.error
                ),
                modifier = Modifier.fillMaxWidth()
            ) {
                Icon(
                    painter = uhIconPainter(id = UhIconId.UH_IC_DELETE_24),
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Text("Uninstall Extension", fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
    }
}
