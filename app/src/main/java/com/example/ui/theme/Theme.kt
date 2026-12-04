package com.example.ui.theme

import android.app.Activity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.example.domain.model.ThemeMode

@Immutable
data class SwiftSmsExtendedColors(
    val sentBubble: Color,
    val onSentBubble: Color,
    val receivedBubble: Color,
    val onReceivedBubble: Color,
    val receivedBubbleBorder: Color,
    val unreadAccent: Color,
    val deliveredCheck: Color
)

val LocalSwiftSmsColors = staticCompositionLocalOf {
    SwiftSmsExtendedColors(
        sentBubble = SentBubbleLight,
        onSentBubble = OnSentBubbleLight,
        receivedBubble = ReceivedBubbleLight,
        onReceivedBubble = OnReceivedBubbleLight,
        receivedBubbleBorder = ReceivedBubbleBorderLight,
        unreadAccent = BrandBlueLight,
        deliveredCheck = BrandBlueLight
    )
}

private val LightColorScheme = lightColorScheme(
    primary = BrandBlueLight,
    onPrimary = OnBrandBlueLight,
    primaryContainer = BrandBlueContainerLight,
    onPrimaryContainer = OnBrandBlueContainerLight,
    secondary = SlateSecondaryLight,
    onSecondary = OnSlateSecondaryLight,
    secondaryContainer = SlateContainerLight,
    onSecondaryContainer = OnSlateContainerLight,
    tertiary = WarmCoralLight,
    onTertiary = OnWarmCoralLight,
    tertiaryContainer = WarmCoralContainerLight,
    onTertiaryContainer = OnWarmCoralContainerLight,
    background = BackgroundLight,
    onBackground = OnSurfaceLight,
    surface = SurfaceLight,
    onSurface = OnSurfaceLight,
    surfaceVariant = SurfaceContainerLight,
    onSurfaceVariant = OnSurfaceVariantLight,
    surfaceContainerLowest = SurfaceContainerLowLight,
    surfaceContainerLow = SurfaceContainerLowLight,
    surfaceContainer = SurfaceContainerLight,
    surfaceContainerHigh = SurfaceContainerHighLight,
    surfaceContainerHighest = SurfaceContainerHighLight,
    outline = OutlineLight,
    outlineVariant = OutlineVariantLight,
    error = ErrorLight,
    onError = OnErrorLight,
    errorContainer = ErrorContainerLight,
    onErrorContainer = OnErrorContainerLight
)

private val DarkColorScheme = darkColorScheme(
    primary = BrandBlueDark,
    onPrimary = OnBrandBlueDark,
    primaryContainer = BrandBlueContainerDark,
    onPrimaryContainer = OnBrandBlueContainerDark,
    secondary = SlateSecondaryDark,
    onSecondary = OnSlateSecondaryDark,
    secondaryContainer = SlateContainerDark,
    onSecondaryContainer = OnSlateContainerDark,
    tertiary = WarmCoralDark,
    onTertiary = OnWarmCoralDark,
    tertiaryContainer = WarmCoralContainerDark,
    onTertiaryContainer = OnWarmCoralContainerDark,
    background = BackgroundDark,
    onBackground = OnSurfaceDark,
    surface = SurfaceDark,
    onSurface = OnSurfaceDark,
    surfaceVariant = SurfaceContainerDark,
    onSurfaceVariant = OnSurfaceVariantDark,
    surfaceContainerLowest = SurfaceContainerLowDark,
    surfaceContainerLow = SurfaceContainerLowDark,
    surfaceContainer = SurfaceContainerDark,
    surfaceContainerHigh = SurfaceContainerHighDark,
    surfaceContainerHighest = SurfaceContainerHighDark,
    outline = OutlineDark,
    outlineVariant = OutlineVariantDark,
    error = ErrorDark,
    onError = OnErrorDark,
    errorContainer = ErrorContainerDark,
    onErrorContainer = OnErrorContainerDark
)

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

    val colorScheme = if (useDark) DarkColorScheme else LightColorScheme
    val extendedColors = if (useDark) {
        SwiftSmsExtendedColors(
            sentBubble = SentBubbleDark,
            onSentBubble = OnSentBubbleDark,
            receivedBubble = ReceivedBubbleDark,
            onReceivedBubble = OnReceivedBubbleDark,
            receivedBubbleBorder = ReceivedBubbleBorderDark,
            unreadAccent = BrandBlueDark,
            deliveredCheck = BrandBlueDark
        )
    } else {
        SwiftSmsExtendedColors(
            sentBubble = SentBubbleLight,
            onSentBubble = OnSentBubbleLight,
            receivedBubble = ReceivedBubbleLight,
            onReceivedBubble = OnReceivedBubbleLight,
            receivedBubbleBorder = ReceivedBubbleBorderLight,
            unreadAccent = BrandBlueLight,
            deliveredCheck = BrandBlueLight
        )
    }

    CompositionLocalProvider(LocalSwiftSmsColors provides extendedColors) {
        MaterialTheme(
            colorScheme = colorScheme,
            typography = Typography,
            shapes = SwiftSmsShapes,
            content = content
        )
    }
}
