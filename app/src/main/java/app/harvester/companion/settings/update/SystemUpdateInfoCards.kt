package app.harvester.companion.settings.update

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.BuildConfig
import app.harvester.companion.R
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.update.UpdateChannel
import app.harvester.companion.update.UpdateManifestInfo
import app.harvester.companion.update.UpdateMirrorResolver

@Composable
internal fun ExpandableChangelogCard(manifest: UpdateManifestInfo?) {
    var expanded by remember { mutableStateOf(true) }
    val titleVer = manifest?.let { "What's New • v${it.versionName}" } ?: "What's New"

    UhSettingsCardGroup {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .clickable { expanded = !expanded }
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = titleVer,
                color = MaterialTheme.colorScheme.onSurface,
                fontSize = 15.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(R.drawable.ic_triangle_down),
                contentDescription = if (expanded) "Collapse changelog" else "Expand changelog",
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .size(18.dp)
                    .rotate(if (expanded) 180f else 0f),
            )
        }
        AnimatedVisibility(visible = expanded) {
            Column(modifier = Modifier.padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) {
                CategorizedChangelogView(rawNotes = manifest?.changelog)
                if (!manifest?.builtAt.isNullOrBlank()) {
                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Built: ${manifest?.builtAt}",
                        color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.75f),
                        fontSize = 11.sp,
                    )
                }
            }
        }
    }
}

@Composable
internal fun BuildDetailsCard(channel: UpdateChannel) {
    val buildFlavor = if (UpdateMirrorResolver.isFlavorDev()) "Dev" else "Stable"
    val buildType = if (BuildConfig.DEBUG) "Debug" else "Release"
    val engineVersion = remember { resolveBrowserEngineVersion() }
    val abi = remember { UpdateMirrorResolver.primaryAbi() }

    UhSettingsCardGroup {
        DetailKeyValueRow("Version", "${BuildConfig.VERSION_NAME} (Build ${BuildConfig.VERSION_CODE})")
        UhSettingsDivider()
        DetailKeyValueRow("Flavor & Build Type", "$buildFlavor • $buildType")
        UhSettingsDivider()
        DetailKeyValueRow("Active Channel", channel.label)
        UhSettingsDivider()
        DetailKeyValueRow("Device ABI", abi)
        UhSettingsDivider()
        DetailKeyValueRow("Browser Engine", engineVersion)
        UhSettingsDivider()
        DetailKeyValueRow("Package ID", BuildConfig.APPLICATION_ID)
    }
}

@Composable
internal fun DetailKeyValueRow(label: String, value: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 12.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = label,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 13.sp,
            modifier = Modifier.padding(end = 12.dp),
        )
        Text(
            text = value,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
