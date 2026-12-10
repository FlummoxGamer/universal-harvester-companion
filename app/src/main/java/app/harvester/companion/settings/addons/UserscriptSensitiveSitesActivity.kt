package app.harvester.companion.settings.addons

import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.GeckoWebExtensionBridge
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.userscript.UserscriptGlobalSettings
import app.harvester.companion.userscript.UserscriptSensitiveSiteCatalog
import app.harvester.companion.userscript.UserscriptSensitiveSiteEngine
import app.harvester.companion.userscript.UserscriptSettingsStore
import app.harvester.companion.theme.UhIconId

/**
 * Full-screen manager for Sensitive-Site Userscript Shield:
 * master switch, category filters, custom protected sites, and user-allowed exceptions.
 */
class UserscriptSensitiveSitesActivity : AppCompatActivity() {

    companion object {
        fun createIntent(context: Context): Intent =
            Intent(context, UserscriptSensitiveSitesActivity::class.java)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current
                var settings by remember { mutableStateOf(UserscriptSettingsStore.getGlobal(context)) }
                var customInput by remember { mutableStateOf("") }

                fun update(next: UserscriptGlobalSettings) {
                    settings = next
                    UserscriptSettingsStore.setGlobal(context, next)
                    GeckoWebExtensionBridge.syncUserscriptsRegistry()
                }

                UhSettingsScaffold(
                    title = "Sensitive-Site Shield",
                    subtitle = "Automatically pause user-added scripts on sensitive pages",
                    scrollable = true,
                    onBack = { finish() },
                ) {
                    SettingsCardContainer {
                        SettingsToggleRow(
                            title = "Auto-pause on sensitive sites",
                            subtitle = "Applies to user-added scripts only; built-in browser features stay active",
                            checked = settings.sensitiveSiteProtectionEnabled,
                            onCheckedChange = { enabled ->
                                update(settings.copy(sensitiveSiteProtectionEnabled = enabled))
                            },
                        )
                    }

                    if (settings.sensitiveSiteProtectionEnabled) {
                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSectionLabel("Protected Categories")
                        SettingsCardContainer {
                            UserscriptSensitiveSiteCatalog.toggleableCategories.forEachIndexed { index, category ->
                                val isCategoryProtected = category.id !in settings.disabledSensitiveCategories
                                SettingsToggleRow(
                                    title = category.title,
                                    subtitle = category.subtitle,
                                    checked = isCategoryProtected,
                                    onCheckedChange = { protect ->
                                        val nextDisabled = settings.disabledSensitiveCategories.toMutableSet()
                                        if (protect) nextDisabled.remove(category.id) else nextDisabled.add(category.id)
                                        update(settings.copy(disabledSensitiveCategories = nextDisabled))
                                    },
                                )
                                if (index < UserscriptSensitiveSiteCatalog.toggleableCategories.lastIndex) {
                                    UhSettingsDivider()
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSectionLabel("Custom Protected Sites")
                        SettingsCardContainer {
                            Column(modifier = Modifier.padding(14.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    OutlinedTextField(
                                        value = customInput,
                                        onValueChange = { customInput = it },
                                        placeholder = { Text("example-bank.com", fontSize = 13.sp) },
                                        singleLine = true,
                                        shape = RoundedCornerShape(12.dp),
                                        modifier = Modifier.weight(1f),
                                    )
                                    Button(
                                        onClick = {
                                            if (UserscriptSensitiveSiteEngine.addCustomSite(context, customInput)) {
                                                customInput = ""
                                                settings = UserscriptSettingsStore.getGlobal(context)
                                                GeckoWebExtensionBridge.syncUserscriptsRegistry()
                                                Toast.makeText(context, "Added protected site", Toast.LENGTH_SHORT).show()
                                            } else {
                                                Toast.makeText(context, "Enter a valid domain (e.g. bank.com)", Toast.LENGTH_SHORT).show()
                                            }
                                        },
                                        shape = RoundedCornerShape(12.dp),
                                    ) {
                                        Text("Add", fontWeight = FontWeight.SemiBold)
                                    }
                                }

                                if (settings.customSensitiveSites.isNotEmpty()) {
                                    Spacer(modifier = Modifier.height(10.dp))
                                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        settings.customSensitiveSites.forEach { host ->
                                            SiteRuleRow(
                                                host = host,
                                                badge = "Paused",
                                                actionDescription = "Remove site",
                                                onRemove = {
                                                    UserscriptSensitiveSiteEngine.removeCustomSite(context, host)
                                                    settings = UserscriptSettingsStore.getGlobal(context)
                                                    GeckoWebExtensionBridge.syncUserscriptsRegistry()
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        SettingsSectionLabel("Allowed Exceptions (${settings.allowedSensitiveSites.size})")
                        SettingsCardContainer {
                            if (settings.allowedSensitiveSites.isEmpty()) {
                                Text(
                                    text = "No exceptions yet. You can allow a sensitive site anytime from the Userscripts sheet.",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(14.dp),
                                )
                            } else {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    settings.allowedSensitiveSites.forEach { host ->
                                        SiteRuleRow(
                                            host = host,
                                            badge = "Allowed",
                                            actionDescription = "Re-enable shield",
                                            onRemove = {
                                                UserscriptSensitiveSiteEngine.revokeAllowedHost(context, host)
                                                settings = UserscriptSettingsStore.getGlobal(context)
                                                GeckoWebExtensionBridge.syncUserscriptsRegistry()
                                                Toast.makeText(context, "Shield re-enabled for $host", Toast.LENGTH_SHORT).show()
                                            },
                                        )
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(28.dp))
                }
            }
        }
    }
}

@Composable
private fun SiteRuleRow(
    host: String,
    badge: String,
    actionDescription: String,
    onRemove: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.2f), RoundedCornerShape(10.dp))
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = host,
            color = MaterialTheme.colorScheme.onSurface,
            fontSize = 13.sp,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Spacer(modifier = Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(6.dp))
                .background(MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f))
                .padding(horizontal = 7.dp, vertical = 2.dp),
        ) {
            Text(
                text = badge,
                color = MaterialTheme.colorScheme.primary,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        IconButton(
            onClick = onRemove,
            modifier = Modifier.size(48.dp),
        ) {
            Icon(
                painter = uhIconPainter(UhIconId.UH_IC_DELETE_24),
                contentDescription = actionDescription,
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}
