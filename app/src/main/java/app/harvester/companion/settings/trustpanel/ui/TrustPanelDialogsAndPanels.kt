package app.harvester.companion.settings.trustpanel.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.components.menu.compose.MenuGroup
import app.harvester.companion.components.menu.compose.MenuItem
import app.harvester.companion.components.menu.compose.MenuScaffold
import app.harvester.companion.components.menu.compose.header.SubmenuHeader
import app.harvester.companion.settings.trustpanel.store.AutoplayValue
import app.harvester.companion.settings.trustpanel.store.WebsiteInfoState
import app.harvester.companion.trackingprotection.TrackerBuckets
import app.harvester.companion.trackingprotection.TrackingProtectionCategory
import java.security.MessageDigest

// --- Section: ClearSiteDataDialog ---

@Composable
fun ClearSiteDataDialog(
    baseDomain: String,
    onClearSiteDataClick: () -> Unit,
    onCancelClick: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onCancelClick,
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        title = { Text(text = "Clear site data?") },
        text = { Text(text = "This will clear all cookies and site data for $baseDomain.") },
        confirmButton = {
            TextButton(onClick = { onClearSiteDataClick() }) {
                Text("Clear", color = MaterialTheme.colorScheme.error)
            }
        },
        dismissButton = {
            TextButton(onClick = { onCancelClick() }) {
                Text("Cancel")
            }
        },
    )
}

// --- Section: TrustPanelDialogs ---

@Composable
internal fun TrustCertificateDialog(
    websiteInfoState: WebsiteInfoState,
    onDismiss: () -> Unit,
) {
    val cert = websiteInfoState.certificate
    val sha256 = remember(cert) {
        try {
            cert?.encoded?.let { bytes ->
                MessageDigest.getInstance("SHA-256").digest(bytes)
                    .joinToString(":") { "%02X".format(it) }
            } ?: "Unavailable"
        } catch (_: Exception) {
            "Unavailable"
        }
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = if (websiteInfoState.isSecured) "TLS Certificate" else "Connection Info",
                color = MaterialTheme.colorScheme.onSurface,
            )
        },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                if (cert != null) {
                    CertField("Issued To", cert.subjectX500Principal.name)
                    CertField("Issued By", cert.issuerX500Principal.name)
                    CertField("Valid From", cert.notBefore.toString())
                    CertField("Expires", cert.notAfter.toString())
                    CertField("SHA-256 Fingerprint", sha256, mono = true)
                } else {
                    Text(
                        text = if (websiteInfoState.isSecured) {
                            "Encrypted HTTPS connection verified by the browser."
                        } else {
                            "This connection is unencrypted HTTP."
                        },
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                    )
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Close", color = MaterialTheme.colorScheme.primary)
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(20.dp),
    )
}

@Composable
internal fun TrustAutoplayDialog(
    onSelectAutoplay: (AutoplayValue) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Autoplay Setting", color = MaterialTheme.colorScheme.onSurface) },
        text = {
            Column {
                listOf(
                    AutoplayValue.AUTOPLAY_ALLOW_ALL to "Allow audio and video",
                    AutoplayValue.AUTOPLAY_BLOCK_AUDIBLE to "Block audio only",
                    AutoplayValue.AUTOPLAY_BLOCK_ALL to "Block audio and video",
                ).forEach { (value, label) ->
                    TextButton(
                        onClick = { onSelectAutoplay(value) },
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(label, color = MaterialTheme.colorScheme.onSurface, modifier = Modifier.fillMaxWidth())
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) {
                Text("Cancel", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        },
        containerColor = MaterialTheme.colorScheme.background,
        shape = RoundedCornerShape(20.dp),
    )
}

@Composable
private fun CertField(label: String, value: String, mono: Boolean = false) {
    Column(modifier = Modifier.padding(bottom = 4.dp)) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.primary,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 12.sp,
            fontFamily = if (mono) FontFamily.Monospace else FontFamily.Default,
        )
    }
}

// --- Section: TrackerCategoryDetailsPanel ---

@Composable
internal fun TrackerCategoryDetailsPanel(
    title: String,
    url: String,
    detailedTrackerCategory: TrackingProtectionCategory?,
    bucketedTrackers: TrackerBuckets,
    onBackButtonClick: () -> Unit,
) {
    MenuScaffold(header = { SubmenuHeader(title = title, url = url, onClick = onBackButtonClick) }) {
        Column(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp)) {
            if (detailedTrackerCategory != null) {
                Text(text = stringResource(id = detailedTrackerCategory.title), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                Text(text = stringResource(id = detailedTrackerCategory.description), color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodyMedium)
                Spacer(modifier = Modifier.height(16.dp))
                Text(text = "Blocked", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
                Spacer(modifier = Modifier.height(8.dp))
                bucketedTrackers.get(detailedTrackerCategory, true).forEach { tracker ->
                    key(tracker.url) {
                        Text(text = tracker.url, color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }
    }
}

// --- Section: TrackersBlockedPanel ---

@Composable
internal fun TrackersBlockedPanel(
    title: String,
    url: String,
    numberOfTrackersBlocked: Int,
    bucketedTrackers: TrackerBuckets,
    onTrackerCategoryClick: (TrackingProtectionCategory) -> Unit,
    onBackButtonClick: () -> Unit,
) {
    MenuScaffold(
        header = {
            SubmenuHeader(title = title, url = url, onClick = onBackButtonClick)
        }
    ) {
        Column {
            Row(modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(text = "$numberOfTrackersBlocked trackers blocked", color = MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.titleMedium)
            }
            Spacer(modifier = Modifier.height(8.dp))
            MenuGroup {
                TrackingProtectionCategory.entries.filter { bucketedTrackers.get(it, true).isNotEmpty() }.forEach { category ->
                    key(category) {
                        MenuItem(
                            label = "${category.name.lowercase().replaceFirstChar { it.uppercase() }} (${bucketedTrackers.get(category, true).size})",
                            beforeIconPainter = uhIconPainter(id = category.icon),
                            onClick = { onTrackerCategoryClick(category) },
                        )
                    }
                }
            }
        }
    }
}
