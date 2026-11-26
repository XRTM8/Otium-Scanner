package com.otium.lab.ui.theme

import android.content.Context
import android.content.SharedPreferences
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.graphics.Color

enum class AppThemeMode(
    val labelAr: String,
    val isLightAppearance: Boolean
) {
    LIGHT("أبيض ناصع", true),
    CREAM("كريمي ورقي", true),
    AMOLED("أموليـد أسود", false)
}

// 1. Light Theme: XRTM8 Obsidian White + Deep Burgundy (#72142B)
val LightPalette = lightColorScheme(
    primary = Color(0xFF72142B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF4DCE2),
    onPrimaryContainer = Color(0xFF4A0B1B),
    secondary = Color(0xFF8B1538),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFECEEF2),
    onSecondaryContainer = Color(0xFF72142B),
    background = Color(0xFFFFFFFF),
    onBackground = Color(0xFF0F1014),
    surface = Color(0xFFF6F7F9),
    onSurface = Color(0xFF0F1014),
    surfaceVariant = Color(0xFFECEEF2),
    onSurfaceVariant = Color(0xFF5A606E),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFFFFFFFF),
    surfaceContainerLow = Color(0xFFF6F7F9),
    surfaceContainer = Color(0xFFECEEF2),
    surfaceContainerHigh = Color(0xFFDFE2E8),
    surfaceContainerHighest = Color(0xFFD5D9E1),
    outline = Color(0x2E000000),
    outlineVariant = Color(0x1F000000),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF)
)

// 2. Cream Theme: Warm Paper + Deep Burgundy (#72142B)
val CreamPalette = lightColorScheme(
    primary = Color(0xFF72142B),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFFF3D5DC),
    onPrimaryContainer = Color(0xFF4A0B1B),
    secondary = Color(0xFF8B1538),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0xFFEBE1D0),
    onSecondaryContainer = Color(0xFF72142B),
    background = Color(0xFFFBF7EE),
    onBackground = Color(0xFF231815),
    surface = Color(0xFFF4ECE0),
    onSurface = Color(0xFF231815),
    surfaceVariant = Color(0xFFE9DEC9),
    onSurfaceVariant = Color(0xFF6B5B49),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFFFDFBF5),
    surfaceContainerLow = Color(0xFFF4ECE0),
    surfaceContainer = Color(0xFFEBE1D0),
    surfaceContainerHigh = Color(0xFFE2D5C0),
    surfaceContainerHighest = Color(0xFFD8C9B1),
    outline = Color(0x2E000000),
    outlineVariant = Color(0x1F000000),
    error = Color(0xFFB91C1C),
    onError = Color(0xFFFFFFFF)
)

// 3. AMOLED Theme: XRTM8 Pure AMOLED Black + Velvet Burgundy (#9E1B42)
val AmoledPalette = darkColorScheme(
    primary = Color(0xFF9E1B42),
    onPrimary = Color(0xFFFFFFFF),
    primaryContainer = Color(0xFF330D1A),
    onPrimaryContainer = Color(0xFFF5F6F8),
    secondary = Color(0xFF8B1538),
    onSecondary = Color(0xFFFFFFFF),
    secondaryContainer = Color(0x249E1B42),
    onSecondaryContainer = Color(0xFFE86488),
    background = Color(0xFF000000),
    onBackground = Color(0xFFF5F6F8),
    surface = Color(0xFF14151B),
    onSurface = Color(0xFFF5F6F8),
    surfaceVariant = Color(0xFF1E2028),
    onSurfaceVariant = Color(0xFFA1A3AF),
    surfaceTint = Color.Transparent,
    surfaceContainerLowest = Color(0xFF0A0B0E),
    surfaceContainerLow = Color(0xFF14151B),
    surfaceContainer = Color(0xFF1E2028),
    surfaceContainerHigh = Color(0xFF282A36),
    surfaceContainerHighest = Color(0xFF323544),
    outline = Color(0x24FFFFFF),
    outlineVariant = Color(0x14FFFFFF),
    error = Color(0xFFE02447),
    onError = Color(0xFFFFFFFF)
)

class ThemePreferences(context: Context) {
    private val prefs: SharedPreferences =
        context.getSharedPreferences("otium_theme_prefs", Context.MODE_PRIVATE)

    var currentTheme = mutableStateOf(loadTheme())
        private set

    var keepScreenOn = mutableStateOf(prefs.getBoolean("keep_screen_on", true))
        private set

    var defaultHorizontalLayout = mutableStateOf(prefs.getBoolean("default_horizontal_layout", false))
        private set

    var volumeKeysPageTurn = mutableStateOf(prefs.getBoolean("volume_keys_page_turn", false))
        private set

    private fun loadTheme(): AppThemeMode {
        val name = prefs.getString("theme_mode", AppThemeMode.AMOLED.name)
        return try {
            AppThemeMode.valueOf(name ?: AppThemeMode.AMOLED.name)
        } catch (_: Exception) {
            AppThemeMode.AMOLED
        }
    }

    fun setTheme(theme: AppThemeMode) {
        currentTheme.value = theme
        prefs.edit().putString("theme_mode", theme.name).apply()
    }

    fun setKeepScreenOn(enabled: Boolean) {
        keepScreenOn.value = enabled
        prefs.edit().putBoolean("keep_screen_on", enabled).apply()
    }

    fun setDefaultHorizontalLayout(enabled: Boolean) {
        defaultHorizontalLayout.value = enabled
        prefs.edit().putBoolean("default_horizontal_layout", enabled).apply()
    }

    fun setVolumeKeysPageTurn(enabled: Boolean) {
        volumeKeysPageTurn.value = enabled
        prefs.edit().putBoolean("volume_keys_page_turn", enabled).apply()
    }

    fun getColorScheme(): ColorScheme {
        return when (currentTheme.value) {
            AppThemeMode.LIGHT -> LightPalette
            AppThemeMode.CREAM -> CreamPalette
            AppThemeMode.AMOLED -> AmoledPalette
        }
    }
}
