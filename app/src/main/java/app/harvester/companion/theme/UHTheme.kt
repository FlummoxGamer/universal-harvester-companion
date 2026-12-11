package app.harvester.companion.theme

import android.app.Activity
import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.core.view.WindowCompat
import app.harvester.companion.SettingsPrefs
import app.harvester.companion.ThemePrefs

// --- Section: UHColors ---

val UH_Dark_Bg = Color(0xFF0A0F1A)
val UH_Dark_Surface = Color(0xFF171B21)
val UH_Dark_Surface2 = Color(0xFF1E2329)
val UH_Dark_Surface3 = Color(0xFF262C33)
val UH_Dark_Border = Color(0xFF2A3138)
val UH_Dark_Text = Color(0xFFE6E9EE)
val UH_Dark_Subtext = Color(0xFF8A96A8)
val UH_Accent = Color(0xFF457B9D)
val UH_Accent_Strong = Color(0xFF1D3557)
val UH_Dark_PrimaryContainer = Color(0xFF1A2E44)
val UH_Dark_OnPrimaryContainer = Color(0xFFD8E6F2)
val UH_Dark_Secondary = Color(0xFF7A8FA6)
val UH_Dark_Tertiary = Color(0xFF94A3B8)
val UH_Dark_Red = Color(0xFFF87171)
val UH_Dark_ErrorContainer = Color(0xFF2D1719)
val UH_Dark_OnErrorContainer = Color(0xFFFCA5A5)

val UH_Amoled_Bg = Color(0xFF000000)
val UH_Amoled_Surface = Color(0xFF000000)
val UH_Amoled_Surface1 = Color(0xFF080808)
val UH_Amoled_Surface2 = Color(0xFF0E0E0E)
val UH_Amoled_Surface3 = Color(0xFF151515)
val UH_Amoled_Border = Color(0xFF222222)
val UH_Amoled_Text = Color(0xFFF2F4F7)
val UH_Amoled_Subtext = Color(0xFF9AA3B0)
val UH_Amoled_PrimaryContainer = Color(0xFF132234)
val UH_Amoled_OnPrimaryContainer = Color(0xFFDCE8F4)
val UH_Amoled_ErrorContainer = Color(0xFF261113)

val UH_Light_Bg = Color(0xFFFFFFFF)
val UH_Light_Surface = Color(0xFFF4F6F9)
val UH_Light_Surface2 = Color(0xFFE9EDF2)
val UH_Light_Surface3 = Color(0xFFDDE3EA)
val UH_Light_Border = Color(0xFFCFD6DE)
val UH_Light_Text = Color(0xFF1D3557)
val UH_Light_Subtext = Color(0xFF5A6470)
val UH_Light_PrimaryContainer = Color(0xFFDDE7F0)
val UH_Light_OnPrimaryContainer = Color(0xFF1D3557)
val UH_Light_Secondary = Color(0xFF475569)
val UH_Light_Tertiary = Color(0xFF64748B)
val UH_Light_Red = Color(0xFFDC2626)
val UH_Light_ErrorContainer = Color(0xFFFEE2E2)
val UH_Light_OnErrorContainer = Color(0xFF7F1D1D)

// --- Section: UHTheme ---

private val LocalUhThemeApplied = staticCompositionLocalOf { false }

private val DarkColorScheme = darkColorScheme(
    primary = UH_Accent,
    onPrimary = Color.White,
    primaryContainer = UH_Dark_PrimaryContainer,
    onPrimaryContainer = UH_Dark_OnPrimaryContainer,
    secondary = UH_Dark_Secondary,
    onSecondary = UH_Dark_Bg,
    secondaryContainer = UH_Dark_Surface3,
    onSecondaryContainer = UH_Dark_Text,
    tertiary = UH_Dark_Tertiary,
    onTertiary = UH_Dark_Bg,
    tertiaryContainer = UH_Dark_Surface2,
    onTertiaryContainer = UH_Dark_Text,
    background = UH_Dark_Bg,
    onBackground = UH_Dark_Text,
    surface = UH_Dark_Surface,
    onSurface = UH_Dark_Text,
    surfaceVariant = UH_Dark_Surface2,
    onSurfaceVariant = UH_Dark_Subtext,
    surfaceContainerLowest = UH_Dark_Bg,
    surfaceContainerLow = UH_Dark_Surface,
    surfaceContainer = UH_Dark_Surface2,
    surfaceContainerHigh = UH_Dark_Surface3,
    surfaceContainerHighest = UH_Dark_Surface3,
    inverseSurface = UH_Light_Surface,
    inverseOnSurface = UH_Light_Text,
    inversePrimary = UH_Accent_Strong,
    error = UH_Dark_Red,
    onError = UH_Dark_Bg,
    errorContainer = UH_Dark_ErrorContainer,
    onErrorContainer = UH_Dark_OnErrorContainer,
    outline = UH_Dark_Border,
    outlineVariant = UH_Dark_Border,
)

private val AmoledColorScheme = darkColorScheme(
    primary = UH_Accent,
    onPrimary = Color.White,
    primaryContainer = UH_Amoled_PrimaryContainer,
    onPrimaryContainer = UH_Amoled_OnPrimaryContainer,
    secondary = UH_Dark_Secondary,
    onSecondary = UH_Amoled_Bg,
    secondaryContainer = UH_Amoled_Surface3,
    onSecondaryContainer = UH_Amoled_Text,
    tertiary = UH_Dark_Tertiary,
    onTertiary = UH_Amoled_Bg,
    tertiaryContainer = UH_Amoled_Surface2,
    onTertiaryContainer = UH_Amoled_Text,
    background = UH_Amoled_Bg,
    onBackground = UH_Amoled_Text,
    surface = UH_Amoled_Surface,
    onSurface = UH_Amoled_Text,
    surfaceVariant = UH_Amoled_Surface2,
    onSurfaceVariant = UH_Amoled_Subtext,
    surfaceContainerLowest = UH_Amoled_Bg,
    surfaceContainerLow = UH_Amoled_Surface1,
    surfaceContainer = UH_Amoled_Surface2,
    surfaceContainerHigh = UH_Amoled_Surface3,
    surfaceContainerHighest = UH_Amoled_Surface3,
    inverseSurface = UH_Light_Surface,
    inverseOnSurface = UH_Light_Text,
    inversePrimary = UH_Accent_Strong,
    error = UH_Dark_Red,
    onError = UH_Amoled_Bg,
    errorContainer = UH_Amoled_ErrorContainer,
    onErrorContainer = UH_Dark_OnErrorContainer,
    outline = UH_Amoled_Border,
    outlineVariant = UH_Amoled_Border,
)

private val LightColorScheme = lightColorScheme(
    primary = UH_Accent,
    onPrimary = UH_Light_Bg,
    primaryContainer = UH_Light_PrimaryContainer,
    onPrimaryContainer = UH_Light_OnPrimaryContainer,
    secondary = UH_Light_Secondary,
    onSecondary = UH_Light_Bg,
    secondaryContainer = UH_Light_Surface3,
    onSecondaryContainer = UH_Light_Text,
    tertiary = UH_Light_Tertiary,
    onTertiary = UH_Light_Bg,
    tertiaryContainer = UH_Light_Surface2,
    onTertiaryContainer = UH_Light_Text,
    background = UH_Light_Bg,
    onBackground = UH_Light_Text,
    surface = UH_Light_Surface,
    onSurface = UH_Light_Text,
    surfaceVariant = UH_Light_Surface2,
    onSurfaceVariant = UH_Light_Subtext,
    surfaceContainerLowest = UH_Light_Bg,
    surfaceContainerLow = UH_Light_Surface,
    surfaceContainer = UH_Light_Surface2,
    surfaceContainerHigh = UH_Light_Surface3,
    surfaceContainerHighest = UH_Light_Surface3,
    inverseSurface = UH_Dark_Surface,
    inverseOnSurface = UH_Dark_Text,
    inversePrimary = UH_Accent,
    error = UH_Light_Red,
    onError = UH_Light_Bg,
    errorContainer = UH_Light_ErrorContainer,
    onErrorContainer = UH_Light_OnErrorContainer,
    outline = UH_Light_Border,
    outlineVariant = UH_Light_Border,
)

@Composable
fun UHTheme(
    lightStatusBarOverride: Boolean? = null,
    lightNavigationBarOverride: Boolean? = null,
    applySystemBars: Boolean = !LocalUhThemeApplied.current,
    content: @Composable () -> Unit
) {
    val context = LocalContext.current
    val mode by ThemePrefs.modeFlow(context).collectAsState()
    val amoledEnabled by SettingsPrefs.enhanceDarkFlow(context).collectAsState()
    val systemDark = isSystemInDarkTheme()
    val isDark = when (mode) {
        ThemePrefs.MODE_DARK -> true
        ThemePrefs.MODE_LIGHT -> false
        else -> systemDark
    }
    val isAmoled = isDark && amoledEnabled
    val colorScheme = when {
        isAmoled -> AmoledColorScheme
        isDark -> DarkColorScheme
        else -> LightColorScheme
    }
    val view = LocalView.current
    if (applySystemBars && !view.isInEditMode) {
        val useLightStatus = lightStatusBarOverride ?: !isDark
        val useLightNav = lightNavigationBarOverride ?: !isDark
        val bgArgb = colorScheme.background.toArgb()
        SideEffect {
            val window = (view.context as? Activity)?.window
            if (window != null) {
                @Suppress("DEPRECATION")
                window.statusBarColor = android.graphics.Color.TRANSPARENT
                @Suppress("DEPRECATION")
                window.navigationBarColor = android.graphics.Color.TRANSPARENT
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    @Suppress("DEPRECATION")
                    window.isStatusBarContrastEnforced = false
                    window.isNavigationBarContrastEnforced = false
                }
                if (lightStatusBarOverride == null && lightNavigationBarOverride == null) {
                    window.decorView.setBackgroundColor(bgArgb)
                }
                val controller = WindowCompat.getInsetsController(window, window.decorView)
                controller.isAppearanceLightStatusBars = useLightStatus
                controller.isAppearanceLightNavigationBars = useLightNav
            }
        }
    }
    CompositionLocalProvider(LocalUhThemeApplied provides true) {
        MaterialTheme(colorScheme = colorScheme, content = content)
    }
}
