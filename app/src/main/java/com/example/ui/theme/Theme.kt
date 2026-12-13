package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.domain.model.AppThemePreset
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ThemeMode

val LocalSwiftSmsColors = staticCompositionLocalOf {
    ThemeCatalog.resolve(
        preset = AppThemePreset.OCEAN_BLUE,
        isDark = false
    ).extendedColors
}

val LocalChatAppearance = staticCompositionLocalOf {
    ChatAppearancePreferences()
}

private val SwiftSmsShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(12.dp),
    medium = RoundedCornerShape(16.dp),
    large = RoundedCornerShape(24.dp),
    extraLarge = RoundedCornerShape(32.dp)
)

@Composable
fun SwiftSmsTheme(
    themeMode: ThemeMode = ThemeMode.SYSTEM,
    chatAppearance: ChatAppearancePreferences = ChatAppearancePreferences(),
    content: @Composable () -> Unit
) {
    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val view = LocalView.current
    if (!view.isInEditMode) {
        SideEffect {
            val window = (view.context as? Activity)?.window ?: return@SideEffect
            val insetsController = WindowCompat.getInsetsController(window, view)
            insetsController.isAppearanceLightStatusBars = !useDark
            insetsController.isAppearanceLightNavigationBars = !useDark
        }
    }

    val resolved = ThemeCatalog.resolve(
        preset = chatAppearance.themePreset,
        isDark = useDark,
        appearance = chatAppearance
    )

    CompositionLocalProvider(
        LocalSwiftSmsColors provides resolved.extendedColors,
        LocalChatAppearance provides chatAppearance
    ) {
        MaterialTheme(
            colorScheme = resolved.colorScheme,
            typography = Typography,
            shapes = SwiftSmsShapes,
            content = content
        )
    }
}
