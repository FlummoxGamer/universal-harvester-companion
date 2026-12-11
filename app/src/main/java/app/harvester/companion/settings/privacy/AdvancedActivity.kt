package app.harvester.companion.settings.privacy

import android.graphics.Color
import android.os.Bundle
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.privacy.DohProvider
import app.harvester.companion.privacy.UhAntiFingerprintPolicy
import app.harvester.companion.privacy.UhPrivacyController
import app.harvester.companion.privacy.WebRtcPolicy
import app.harvester.companion.settings.components.SettingsCategory
import app.harvester.companion.settings.components.SettingsRow
import app.harvester.companion.settings.components.SettingsSwitchRow
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.theme.UhIconId

class AdvancedActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current

                var dohCode by remember {
                    SettingsPrefs.runDefaultsMigrationIfNeeded(context)
                    mutableIntStateOf(
                        SettingsPrefs.getInt(
                            context,
                            SettingsPrefs.K_ADV_DOH_PROVIDER,
                            DohProvider.DEFAULT_PROVIDER.code,
                        )
                    )
                }
                var customDohUrl by remember {
                    mutableStateOf(SettingsPrefs.getString(context, SettingsPrefs.K_ADV_DOH_CUSTOM_URL, ""))
                }
                var webrtcCode by remember {
                    mutableIntStateOf(
                        SettingsPrefs.getInt(
                            context,
                            SettingsPrefs.K_ADV_WEBRTC_POLICY,
                            WebRtcPolicy.DISABLE_NON_PROXIED_UDP.code,
                        ),
                    )
                }

                var showDohDialog by remember { mutableStateOf(false) }
                var showWebRtcDialog by remember { mutableStateOf(false) }

                val webrtcPolicies = WebRtcPolicy.entries

                if (showDohDialog) {
                    SecureDnsPickerDialog(
                        initialCode = dohCode,
                        initialCustomUrl = customDohUrl,
                        onDismiss = { showDohDialog = false },
                        onSave = { selectedCode, trimmedUrl ->
                            dohCode = selectedCode
                            customDohUrl = trimmedUrl
                            SettingsPrefs.setInt(context, SettingsPrefs.K_ADV_DOH_PROVIDER, dohCode)
                            SettingsPrefs.setString(context, SettingsPrefs.K_ADV_DOH_CUSTOM_URL, customDohUrl)
                            SettingsPrefs.setBool(context, SettingsPrefs.K_ADV_SECURE_DNS, dohCode != DohProvider.OFF.code)
                            app.harvester.companion.privacy.UhDohConfig.resetFailover()
                            app.harvester.companion.privacy.IspBlockRecoveryState.clearSessionOverride()
                            UhPrivacyController.applyAllToEngine(context)
                            showDohDialog = false
                        },
                    )
                }

                if (showWebRtcDialog) {
                    ChoiceDialogWithSummary(
                        title = "WebRTC IP Protection",
                        options = webrtcPolicies.map { it.label to it.summary },
                        selectedIndex = webrtcPolicies.indexOfFirst { it.code == webrtcCode }.coerceAtLeast(0),
                        onSelect = { idx ->
                            val chosen = webrtcPolicies[idx]
                            webrtcCode = chosen.code
                            SettingsPrefs.setInt(context, SettingsPrefs.K_ADV_WEBRTC_POLICY, chosen.code)
                            UhPrivacyController.applyAllToEngine(context)
                            showWebRtcDialog = false
                        },
                        onDismiss = { showWebRtcDialog = false },
                    )
                }

                val currentDoh = DohProvider.fromCode(dohCode)
                val dohSubtitle = if (currentDoh == DohProvider.CUSTOM && customDohUrl.isNotBlank()) {
                    customDohUrl.removePrefix("https://").substringBefore("/")
                } else {
                    currentDoh.label
                }
                val currentWebRtc = WebRtcPolicy.fromCode(webrtcCode)
                val effectiveWebRtc = UhAntiFingerprintPolicy.resolveEffectiveWebRtcPolicy(context)
                val webrtcElevated = effectiveWebRtc.code > currentWebRtc.code
                val webrtcSubtitle = if (webrtcElevated) {
                    "${effectiveWebRtc.label} (enforced by Anti-Fingerprinting)"
                } else {
                    "${currentWebRtc.label} — ${currentWebRtc.summary}"
                }

                UhSettingsScaffold(
                    title = "Advanced Protections",
                    onBack = { finish() },
                ) {
                    SettingsCategory("Browsing & Privacy Signals")
                    UhSettingsCardGroup {
                        SettingsSwitchRow(
                            title = "Safe Browsing",
                            subtitle = "Warn against phishing, malware & deceptive downloads",
                            key = SettingsPrefs.K_ADV_SAFE_BROWSING,
                            default = true,
                            iconRes = UhIconId.UH_IC_PG_SAFE_BROWSING_24,
                            insideCard = true,
                            onChanged = { UhPrivacyController.applyAllToEngine(context) },
                        )
                        UhSettingsDivider()
                        SettingsSwitchRow(
                            title = "Auto De-AMP",
                            subtitle = "Open canonical pages instead of AMP wrappers",
                            key = SettingsPrefs.K_ADV_DEAMP,
                            default = true,
                            iconRes = UhIconId.UH_IC_PG_DEAMP_24,
                            insideCard = true,
                            onChanged = { UhPrivacyController.applyAllToEngine(context) },
                        )
                        UhSettingsDivider()
                        SettingsSwitchRow(
                            title = "Global Privacy Control (GPC)",
                            subtitle = "Signal sites not to sell or share your data",
                            key = SettingsPrefs.K_ADV_GPC,
                            default = true,
                            iconRes = UhIconId.UH_IC_PG_GPC_24,
                            insideCard = true,
                            onChanged = { UhPrivacyController.applyAllToEngine(context) },
                        )
                        UhSettingsDivider()
                        SettingsSwitchRow(
                            title = "Do Not Track (DNT)",
                            subtitle = "Send legacy DNT header (auto-off with Anti-Fingerprinting)",
                            key = SettingsPrefs.K_ADV_DNT,
                            default = false,
                            iconRes = UhIconId.UH_IC_PG_DNT_24,
                            insideCard = true,
                            onChanged = { UhPrivacyController.applyAllToEngine(context) },
                        )
                    }

                    SettingsCategory("Network & IP Hardening")
                    UhSettingsCardGroup {
                        SettingsRow(
                            title = "Secure DNS (DNS-over-HTTPS)",
                            subtitle = dohSubtitle,
                            iconRes = UhIconId.UH_IC_PG_DOH_DNS_24,
                            showChevron = true,
                            insideCard = true,
                            onClick = { showDohDialog = true },
                        )
                        UhSettingsDivider()
                        SettingsRow(
                            title = "WebRTC IP Protection",
                            subtitle = webrtcSubtitle,
                            iconRes = UhIconId.UH_IC_PG_WEBRTC_24,
                            showChevron = true,
                            insideCard = true,
                            onClick = { showWebRtcDialog = true },
                        )
                    }

                    SettingsCategory("Rendering & Performance")
                    UhSettingsCardGroup {
                        SettingsSwitchRow(
                            title = "Reduce Heavy Blur Effects",
                            subtitle = "Disable frosted-glass blur on complex websites for smoother scrolling",
                            key = SettingsPrefs.K_ADV_DISABLE_BACKDROP_FILTER,
                            default = false,
                            iconRes = UhIconId.UH_IC_PG_SAFE_BROWSING_24,
                            insideCard = true,
                            onChanged = { UhPrivacyController.applyAllToEngine(context) },
                        )
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}
