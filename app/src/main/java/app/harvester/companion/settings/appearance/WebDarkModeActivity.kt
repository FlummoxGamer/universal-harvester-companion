package app.harvester.companion.settings.appearance

import android.graphics.Color as AndroidColor
import android.os.Bundle
import android.widget.Toast
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs
import app.harvester.companion.settings.components.SettingsRow
import app.harvester.companion.settings.components.SettingsSwitchItem
import app.harvester.companion.settings.components.UhSettingsCardGroup
import app.harvester.companion.settings.components.UhSettingsDivider
import app.harvester.companion.settings.components.UhSettingsScaffold
import app.harvester.companion.theme.UHTheme
import app.harvester.companion.theme.UhIconId
import java.util.Locale
import kotlin.math.roundToInt

// --- Section: WebDarkModeActivity ---

class WebDarkModeActivity : AppCompatActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(AndroidColor.TRANSPARENT, AndroidColor.TRANSPARENT),
        )

        setContent {
            UHTheme {
                val context = LocalContext.current
                val themeMode by ThemePrefs.modeFlow(context).collectAsState()
                val amoledPref by SettingsPrefs.enhanceDarkFlow(context).collectAsState()
                val systemDark = isSystemInDarkTheme()
                val isDarkActive = themeMode == ThemePrefs.MODE_DARK ||
                    (themeMode == ThemePrefs.MODE_SYSTEM && systemDark)
                val isAmoledActive = isDarkActive && amoledPref

                var selectedEngine by remember { mutableStateOf(SettingsPrefs.getWebDarkEngine(context)) }
                var selectedScheme by remember { mutableStateOf(SettingsPrefs.getWebDarkScheme(context)) }
                var customBgHex by remember { mutableStateOf(SettingsPrefs.getWebDarkCustomBg(context)) }
                var customTextHex by remember { mutableStateOf(SettingsPrefs.getWebDarkCustomText(context)) }
                var brightness by remember { mutableIntStateOf(SettingsPrefs.getWebDarkBrightness(context)) }
                var contrast by remember { mutableIntStateOf(SettingsPrefs.getWebDarkContrast(context)) }
                var sepia by remember { mutableIntStateOf(SettingsPrefs.getWebDarkSepia(context)) }
                var grayscale by remember { mutableIntStateOf(SettingsPrefs.getWebDarkGrayscale(context)) }
                var useFont by remember { mutableStateOf(SettingsPrefs.isWebDarkUseFont(context)) }
                var fontFamily by remember { mutableStateOf(SettingsPrefs.getWebDarkFontFamily(context)) }
                var textStrokeSteps by remember { mutableIntStateOf(SettingsPrefs.getWebDarkTextStrokeSteps(context)) }
                var selectionColor by remember { mutableStateOf(SettingsPrefs.getWebDarkSelectionColor(context)) }
                var scrollbarColor by remember { mutableStateOf(SettingsPrefs.getWebDarkScrollbarColor(context)) }
                var detectNativeDark by remember { mutableStateOf(SettingsPrefs.isWebDarkDetectNative(context)) }
                var enablePdf by remember { mutableStateOf(SettingsPrefs.isWebDarkEnablePdf(context)) }
                var immediateModify by remember { mutableStateOf(SettingsPrefs.isWebDarkImmediateModify(context)) }
                var lightEyeComfort by remember { mutableStateOf(SettingsPrefs.isWebDarkLightEyeComfort(context)) }

                var showCustomColorDialog by remember { mutableStateOf(false) }
                var showCustomFontDialog by remember { mutableStateOf(false) }

                val state = WebDarkUiState(
                    isDarkActive = isDarkActive,
                    isAmoledActive = isAmoledActive,
                    selectedEngine = selectedEngine,
                    selectedScheme = selectedScheme,
                    customBgHex = customBgHex,
                    customTextHex = customTextHex,
                    brightness = brightness,
                    contrast = contrast,
                    sepia = sepia,
                    grayscale = grayscale,
                    useFont = useFont,
                    fontFamily = fontFamily,
                    textStrokeSteps = textStrokeSteps,
                    selectionColor = selectionColor,
                    scrollbarColor = scrollbarColor,
                    detectNativeDark = detectNativeDark,
                    enablePdf = enablePdf,
                    immediateModify = immediateModify,
                    lightEyeComfort = lightEyeComfort,
                )

                WebDarkModeScreen(
                    state = state,
                    onBack = { finish() },
                    onEngineSelected = { id ->
                        selectedEngine = id
                        SettingsPrefs.setWebDarkEngine(context, id)
                    },
                    onSchemeSelected = { name ->
                        selectedScheme = name
                        SettingsPrefs.setWebDarkScheme(context, name)
                    },
                    onOpenCustomColors = { showCustomColorDialog = true },
                    onBrightnessChange = { brightness = it },
                    onBrightnessCommit = { SettingsPrefs.setWebDarkBrightness(context, brightness) },
                    onContrastChange = { contrast = it },
                    onContrastCommit = { SettingsPrefs.setWebDarkContrast(context, contrast) },
                    onSepiaChange = { sepia = it },
                    onSepiaCommit = { SettingsPrefs.setWebDarkSepia(context, sepia) },
                    onGrayscaleChange = { grayscale = it },
                    onGrayscaleCommit = { SettingsPrefs.setWebDarkGrayscale(context, grayscale) },
                    onUseFontChanged = { checked ->
                        useFont = checked
                        SettingsPrefs.setWebDarkUseFont(context, checked)
                    },
                    onFontSelected = { family ->
                        fontFamily = family
                        SettingsPrefs.setWebDarkFontFamily(context, family)
                    },
                    onOpenCustomFont = { showCustomFontDialog = true },
                    onTextStrokeChange = { textStrokeSteps = it },
                    onTextStrokeCommit = { SettingsPrefs.setWebDarkTextStrokeSteps(context, textStrokeSteps) },
                    onSelectionColorSelected = { value ->
                        selectionColor = value
                        SettingsPrefs.setWebDarkSelectionColor(context, value)
                    },
                    onScrollbarColorSelected = { value ->
                        scrollbarColor = value
                        SettingsPrefs.setWebDarkScrollbarColor(context, value)
                    },
                    onDetectNativeChanged = { checked ->
                        detectNativeDark = checked
                        SettingsPrefs.setWebDarkDetectNative(context, checked)
                    },
                    onEnablePdfChanged = { checked ->
                        enablePdf = checked
                        SettingsPrefs.setWebDarkEnablePdf(context, checked)
                    },
                    onImmediateModifyChanged = { checked ->
                        immediateModify = checked
                        SettingsPrefs.setWebDarkImmediateModify(context, checked)
                    },
                    onLightEyeComfortChanged = { checked ->
                        lightEyeComfort = checked
                        SettingsPrefs.setWebDarkLightEyeComfort(context, checked)
                    },
                    onResetDefaults = {
                        selectedEngine = "dynamic"
                        selectedScheme = "Default"
                        customBgHex = "#181A1B"
                        customTextHex = "#E8E6E3"
                        brightness = 100
                        contrast = 100
                        sepia = 0
                        grayscale = 0
                        useFont = false
                        fontFamily = "Open Sans"
                        textStrokeSteps = 0
                        selectionColor = "auto"
                        scrollbarColor = ""
                        detectNativeDark = false
                        enablePdf = true
                        immediateModify = false
                        lightEyeComfort = false
                        SettingsPrefs.resetWebDarkDefaults(context)
                        Toast.makeText(context, "Web Dark Mode reset to defaults", Toast.LENGTH_SHORT).show()
                    },
                )

                if (showCustomColorDialog) {
                    WebDarkCustomColorsDialog(
                        initialBgHex = customBgHex,
                        initialTextHex = customTextHex,
                        onDismiss = { showCustomColorDialog = false },
                        onSave = { bg, text ->
                            customBgHex = bg
                            customTextHex = text
                            selectedScheme = "Custom"
                            showCustomColorDialog = false
                            SettingsPrefs.setWebDarkCustomColors(context, bg, text, selectCustomScheme = true)
                        },
                    )
                }

                if (showCustomFontDialog) {
                    WebDarkCustomFontDialog(
                        initialFont = fontFamily,
                        onDismiss = { showCustomFontDialog = false },
                        onSave = { family ->
                            fontFamily = family
                            showCustomFontDialog = false
                            SettingsPrefs.setWebDarkFontFamily(context, family)
                        },
                    )
                }
            }
        }
    }
}

// --- Section: WebDarkModeScreen ---

@Composable
internal fun WebDarkModeScreen(
    state: WebDarkUiState,
    onBack: () -> Unit,
    onEngineSelected: (String) -> Unit,
    onSchemeSelected: (String) -> Unit,
    onOpenCustomColors: () -> Unit,
    onBrightnessChange: (Int) -> Unit,
    onBrightnessCommit: () -> Unit,
    onContrastChange: (Int) -> Unit,
    onContrastCommit: () -> Unit,
    onSepiaChange: (Int) -> Unit,
    onSepiaCommit: () -> Unit,
    onGrayscaleChange: (Int) -> Unit,
    onGrayscaleCommit: () -> Unit,
    onUseFontChanged: (Boolean) -> Unit,
    onFontSelected: (String) -> Unit,
    onOpenCustomFont: () -> Unit,
    onTextStrokeChange: (Int) -> Unit,
    onTextStrokeCommit: () -> Unit,
    onSelectionColorSelected: (String) -> Unit,
    onScrollbarColorSelected: (String) -> Unit,
    onDetectNativeChanged: (Boolean) -> Unit,
    onEnablePdfChanged: (Boolean) -> Unit,
    onImmediateModifyChanged: (Boolean) -> Unit,
    onLightEyeComfortChanged: (Boolean) -> Unit,
    onResetDefaults: () -> Unit,
) {
    val customBgColor = parseHexColorOrNull(state.customBgHex) ?: Color(0xFF181A1B)
    val customTextColor = parseHexColorOrNull(state.customTextHex) ?: Color(0xFFE8E6E3)
    val isPresetFont = WEB_DARK_FONT_CHIPS.any { it.value.equals(state.fontFamily, ignoreCase = true) }

    UhSettingsScaffold(
        title = "Web Dark Mode",
        subtitle = when {
            state.isDarkActive -> "Active across websites when Dark theme is enabled"
            state.lightEyeComfort -> "Eye-Comfort warmth & filters active in Light theme"
            else -> "Waiting for Dark theme — settings saved for dark browsing"
        },
        onBack = onBack,
    ) {
        if (!state.isDarkActive && state.lightEyeComfort) {
            Spacer(modifier = Modifier.height(8.dp))
            WebDarkStatusBannerCard(
                title = "Light theme Eye-Comfort active",
                message = "Brightness, Contrast, Sepia, Grayscale & typography gently soften bright webpages while keeping Light theme.",
            )
        } else if (!state.isDarkActive) {
            Spacer(modifier = Modifier.height(8.dp))
            WebDarkStatusBannerCard(
                title = "Light theme is active",
                message = "Web Dark Mode activates in Dark or Follow System night mode, or turn on Eye-Comfort below for warm Light filtering.",
            )
        } else if (state.isAmoledActive) {
            Spacer(modifier = Modifier.height(8.dp))
            WebDarkStatusBannerCard(
                title = "AMOLED pure black active",
                message = "Webpage backgrounds use true #000000 black while keeping your selected scheme's text palette.",
            )
        }

        WebDarkSectionHeading("Dark Engine")
        UhSettingsCardGroup {
            WEB_DARK_ENGINES.forEachIndexed { idx, option ->
                if (idx > 0) UhSettingsDivider()
                WebDarkEngineOptionRow(
                    option = option,
                    selected = state.selectedEngine == option.id,
                    onClick = { onEngineSelected(option.id) },
                )
            }
        }

        WebDarkSectionHeading("Color Scheme & Custom Hex")
        UhSettingsCardGroup {
            Column(modifier = Modifier.padding(vertical = 12.dp)) {
                Text(
                    text = if (state.selectedScheme == "Custom") {
                        "Active preset: Custom (${state.customBgHex} / ${state.customTextHex})"
                    } else {
                        "Active preset: ${state.selectedScheme}"
                    },
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 12.sp,
                    modifier = Modifier.padding(horizontal = 16.dp, vertical = 2.dp),
                )
                Spacer(modifier = Modifier.height(8.dp))
                LazyRow(
                    contentPadding = PaddingValues(horizontal = 14.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    item(key = "custom_hex_scheme") {
                        WebDarkSchemeSwatchTile(
                            label = "Custom",
                            bgColor = customBgColor,
                            fgColor = customTextColor,
                            selected = state.selectedScheme == "Custom",
                            isAmoledOverride = state.isAmoledActive,
                            isCustomTile = true,
                            onClick = {
                                if (state.selectedScheme == "Custom") {
                                    onOpenCustomColors()
                                } else {
                                    onSchemeSelected("Custom")
                                }
                            },
                        )
                    }
                    items(WEB_DARK_PRESETS, key = { it.name }) { preset ->
                        WebDarkSchemeSwatchTile(
                            label = preset.name,
                            bgColor = Color(preset.backgroundHex),
                            fgColor = Color(preset.textHex),
                            selected = state.selectedScheme == preset.name,
                            isAmoledOverride = state.isAmoledActive,
                            onClick = { onSchemeSelected(preset.name) },
                        )
                    }
                }
            }
            UhSettingsDivider()
            SettingsRow(
                title = "Edit Custom Hex Colors",
                subtitle = "Background ${state.customBgHex} • Text ${state.customTextHex}",
                iconRes = UhIconId.UH_IC_EDIT_24,
                showChevron = true,
                insideCard = true,
                onClick = onOpenCustomColors,
            )
        }

        WebDarkSectionHeading("Display Adjustments")
        UhSettingsCardGroup {
            WebDarkToneSliderRow(
                label = "Brightness",
                value = state.brightness.toFloat(),
                valueRange = 50f..150f,
                formattedValue = if (state.brightness == 100) "100% (Default)" else "${state.brightness}%",
                isDefault = state.brightness == 100,
                onValueChange = { onBrightnessChange(it.roundToInt()) },
                onValueChangeFinished = onBrightnessCommit,
            )
            UhSettingsDivider()
            WebDarkToneSliderRow(
                label = "Contrast",
                value = state.contrast.toFloat(),
                valueRange = 50f..150f,
                formattedValue = if (state.contrast == 100) "100% (Default)" else "${state.contrast}%",
                isDefault = state.contrast == 100,
                onValueChange = { onContrastChange(it.roundToInt()) },
                onValueChangeFinished = onContrastCommit,
            )
            UhSettingsDivider()
            WebDarkToneSliderRow(
                label = "Sepia",
                value = state.sepia.toFloat(),
                valueRange = 0f..100f,
                formattedValue = if (state.sepia == 0) "0% (Default)" else "${state.sepia}%",
                isDefault = state.sepia == 0,
                onValueChange = { onSepiaChange(it.roundToInt()) },
                onValueChangeFinished = onSepiaCommit,
            )
            UhSettingsDivider()
            WebDarkToneSliderRow(
                label = "Grayscale",
                value = state.grayscale.toFloat(),
                valueRange = 0f..100f,
                formattedValue = if (state.grayscale == 0) "0% (Default)" else "${state.grayscale}%",
                isDefault = state.grayscale == 0,
                onValueChange = { onGrayscaleChange(it.roundToInt()) },
                onValueChangeFinished = onGrayscaleCommit,
            )
        }

        WebDarkSectionHeading("Typography & Readability")
        UhSettingsCardGroup {
            val strokeLabel = if (state.textStrokeSteps == 0) {
                "Off (Default)"
            } else {
                String.format(Locale.US, "+%.1fpx", state.textStrokeSteps / 10f)
            }
            WebDarkToneSliderRow(
                label = "Text Weight Boost",
                value = state.textStrokeSteps.toFloat(),
                valueRange = 0f..10f,
                steps = 9,
                formattedValue = strokeLabel,
                isDefault = state.textStrokeSteps == 0,
                onValueChange = { onTextStrokeChange(it.roundToInt().coerceIn(0, 10)) },
                onValueChangeFinished = onTextStrokeCommit,
            )
            UhSettingsDivider()
            SettingsSwitchItem(
                title = "Override Page Font",
                subtitle = "Replace thin or hard-to-read site fonts with ${state.fontFamily}",
                checked = state.useFont,
                iconRes = UhIconId.UH_IC_READER_MODE_24,
                insideCard = true,
                onCheckedChange = onUseFontChanged,
            )
            AnimatedVisibility(visible = state.useFont) {
                Column {
                    UhSettingsDivider()
                    WebDarkChoiceChipRow(
                        title = "Reading Font Family",
                        subtitle = "Active font: ${state.fontFamily}",
                        chips = WEB_DARK_FONT_CHIPS,
                        selectedValue = state.fontFamily,
                        extraChipLabel = if (!isPresetFont) "Custom: ${state.fontFamily}" else "Custom...",
                        extraChipSelected = !isPresetFont,
                        onChipSelected = onFontSelected,
                        onExtraChipClick = onOpenCustomFont,
                    )
                }
            }
        }

        WebDarkSectionHeading("Selection & Scrollbars")
        UhSettingsCardGroup {
            WebDarkChoiceChipRow(
                title = "Text Selection Highlight",
                chips = WEB_DARK_SELECTION_CHIPS,
                selectedValue = state.selectionColor,
                onChipSelected = onSelectionColorSelected,
            )
            UhSettingsDivider()
            WebDarkChoiceChipRow(
                title = "Scrollbar Style",
                chips = WEB_DARK_SCROLLBAR_CHIPS,
                selectedValue = state.scrollbarColor,
                onChipSelected = onScrollbarColorSelected,
            )
        }

        WebDarkSectionHeading("Behavior & Compatibility")
        UhSettingsCardGroup {
            SettingsSwitchItem(
                title = "Skip Native Dark Sites",
                subtitle = "Leave known dark websites and sites with their own dark theme unchanged",
                checked = state.detectNativeDark,
                iconRes = UhIconId.UH_IC_SLEEP_MOON_24,
                insideCard = true,
                onCheckedChange = onDetectNativeChanged,
            )
            UhSettingsDivider()
            SettingsSwitchItem(
                title = "Darken PDFs",
                subtitle = "Apply dark styling to opened PDF documents cleanly",
                checked = state.enablePdf,
                iconRes = UhIconId.UH_IC_FILE_DOCUMENT_24,
                insideCard = true,
                onCheckedChange = onEnablePdfChanged,
            )
            UhSettingsDivider()
            SettingsSwitchItem(
                title = "Pre-darken Background Tabs",
                subtitle = "Style tabs loaded in the background immediately before switching to them",
                checked = state.immediateModify,
                iconRes = UhIconId.UH_IC_LIGHTNING_24,
                insideCard = true,
                onCheckedChange = onImmediateModifyChanged,
            )
            UhSettingsDivider()
            SettingsSwitchItem(
                title = "Eye-Comfort in Light Theme",
                subtitle = "Keep Brightness, Contrast, Sepia & Grayscale active when using Light theme",
                checked = state.lightEyeComfort,
                iconRes = UhIconId.UH_IC_APPEARANCE_24,
                insideCard = true,
                onCheckedChange = onLightEyeComfortChanged,
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        UhSettingsCardGroup {
            SettingsRow(
                title = "Reset to Defaults",
                subtitle = "Restore Dynamic engine, Default preset, 100% tone & default toggles",
                iconRes = UhIconId.AC_IC_ARROW_COUNTER_CLOCKWISE_24,
                insideCard = true,
                onClick = onResetDefaults,
            )
        }

        Spacer(modifier = Modifier.height(28.dp))
    }
}
