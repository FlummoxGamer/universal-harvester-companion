package app.harvester.companion.settings.privacy

import android.graphics.Color
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import app.harvester.companion.theme.uhIconPainter
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.privacy.FilterCategoryTier
import app.harvester.companion.privacy.FilterPackTier
import app.harvester.companion.privacy.UhShieldEngine
import app.harvester.companion.settings.components.SettingsCategory
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import java.text.NumberFormat
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import app.harvester.companion.theme.UhIconId

class FilterListsActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current
                val state by UhShieldEngine.state.collectAsState()

                var showCustomRulesSection by remember { mutableStateOf(false) }
                var showAddListDialog by remember { mutableStateOf(false) }
                var customNameInput by remember { mutableStateOf("") }
                var customUrlInput by remember { mutableStateOf("") }
                var customRulesDraft by remember(state.customUserRules) {
                    mutableStateOf(state.customUserRules)
                }

                val coreCategories = remember(state.categories) {
                    state.categories.filter { it.def.tier == FilterCategoryTier.CORE }
                }
                val extraCategories = remember(state.categories) {
                    state.categories.filter { it.def.tier == FilterCategoryTier.EXTRA }
                }
                val customLists = remember(state.lists) {
                    state.lists.filter { it.def.tier == FilterPackTier.CUSTOM }
                }
                val anyEnabled = remember(state.lists, state.customUserRules) {
                    state.lists.any { it.enabled } || state.customUserRules.isNotBlank()
                }
                val numberFmt = remember { NumberFormat.getIntegerInstance() }

                if (showAddListDialog) {
                    AddCustomFilterListDialog(
                        customNameInput = customNameInput,
                        customUrlInput = customUrlInput,
                        onNameChange = { customNameInput = it },
                        onUrlChange = { customUrlInput = it },
                        onDismiss = { showAddListDialog = false },
                        onConfirm = {
                            val added = UhShieldEngine.addCustomFilterList(customNameInput, customUrlInput)
                            if (added) {
                                customNameInput = ""
                                customUrlInput = ""
                                showAddListDialog = false
                                Toast.makeText(context, "Filter list added and syncing", Toast.LENGTH_SHORT).show()
                            } else {
                                Toast.makeText(context, "Enter a valid unique https:// URL", Toast.LENGTH_SHORT).show()
                            }
                        },
                    )
                }

                val lastSyncLabel = remember(state.lastSyncMs, anyEnabled, state.totalCompiledRules) {
                    when {
                        !anyEnabled -> "All filter packs disabled"
                        state.lastSyncMs <= 0L -> "Built-in protection rules active"
                        else -> {
                            val fmt = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault())
                            "Last updated ${fmt.format(Date(state.lastSyncMs))}"
                        }
                    }
                }

                UhSettingsScaffold(
                    title = "Filter Lists",
                    onBack = { finish() },
                ) {
                    FilterListsHeroCard(
                        totalCompiledRules = state.totalCompiledRules,
                        lastSyncLabel = lastSyncLabel,
                        lastSyncError = state.lastSyncError,
                        isSyncing = state.isSyncing,
                        anyEnabled = anyEnabled,
                        numberFmt = numberFmt,
                        onSyncNow = { UhShieldEngine.syncEnabledLists(force = true) },
                    )

                    SettingsCategory("Core Essentials")
                    UhSettingsCardGroup {
                        coreCategories.forEachIndexed { index, status ->
                            if (index > 0) UhSettingsDivider()
                            FilterCategoryRow(
                                status = status,
                                numberFmt = numberFmt,
                                onToggle = { enabled -> UhShieldEngine.setCategoryEnabled(status.def.id, enabled) },
                            )
                        }
                    }

                    SettingsCategory("Extra Protection Packs")
                    UhSettingsCardGroup {
                        extraCategories.forEachIndexed { index, status ->
                            if (index > 0) UhSettingsDivider()
                            FilterCategoryRow(
                                status = status,
                                numberFmt = numberFmt,
                                onToggle = { enabled -> UhShieldEngine.setCategoryEnabled(status.def.id, enabled) },
                            )
                        }
                    }

                    SettingsCategory("Custom Filter Lists")
                    UhSettingsCardGroup {
                        customLists.forEach { status ->
                            CustomFilterListRow(
                                status = status,
                                numberFmt = numberFmt,
                                onToggle = { enabled -> UhShieldEngine.setListEnabled(status.def.id, enabled) },
                                onDelete = { UhShieldEngine.removeCustomFilterList(status.def.id) },
                            )
                            UhSettingsDivider()
                        }
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showAddListDialog = true }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = uhIconPainter(id = UhIconId.IC_ADD_ROUNDED),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Text(
                                text = "Add Custom Filter List URL",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }

                    SettingsCategory("Custom User Rules")
                    UhSettingsCardGroup {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable { showCustomRulesSection = !showCustomRulesSection }
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Icon(
                                painter = uhIconPainter(id = UhIconId.UH_IC_CAT_CUSTOM_RULES_24),
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.size(22.dp),
                            )
                            Spacer(modifier = Modifier.width(14.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "My Rules Editor",
                                    color = MaterialTheme.colorScheme.onSurface,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Medium,
                                )
                                val lineCount = state.customUserRules.lines().count {
                                    val t = it.trim()
                                    t.isNotEmpty() && !t.startsWith("!") && !t.startsWith("# ")
                                }
                                Text(
                                    text = if (lineCount > 0) "$lineCount custom rules active" else "Add ||domain^, @@||allow^, or ##.selector rules",
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 12.sp,
                                )
                            }
                            Text(
                                text = if (showCustomRulesSection) "Close" else "Edit",
                                color = MaterialTheme.colorScheme.primary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold,
                            )
                        }

                        AnimatedVisibility(visible = showCustomRulesSection) {
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 16.dp, vertical = 12.dp),
                            ) {
                                OutlinedTextField(
                                    value = customRulesDraft,
                                    onValueChange = { customRulesDraft = it },
                                    placeholder = {
                                        Text(
                                            "! Example rules:\n||ads.example.com^\n@@||trusted.example.com^\n##.annoying-banner",
                                            fontSize = 12.sp,
                                            fontFamily = FontFamily.Monospace,
                                        )
                                    },
                                    minLines = 4,
                                    maxLines = 10,
                                    modifier = Modifier.fillMaxWidth(),
                                )
                                Spacer(modifier = Modifier.height(10.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.End,
                                ) {
                                    OutlinedButton(
                                        onClick = {
                                            UhShieldEngine.saveCustomUserRules(customRulesDraft)
                                            Toast.makeText(context, "Custom rules saved & applied", Toast.LENGTH_SHORT).show()
                                        },
                                        shape = RoundedCornerShape(10.dp),
                                    ) {
                                        Text("Save & Apply")
                                    }
                                }
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(24.dp))
                }
            }
        }
    }
}
