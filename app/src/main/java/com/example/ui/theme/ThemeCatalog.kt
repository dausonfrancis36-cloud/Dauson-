package com.example.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import com.example.domain.model.AppThemePreset
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.IncomingColorOption
import com.example.domain.model.OutgoingColorOption

@Immutable
data class SwiftSmsExtendedColors(
    val sentBubble: Color,
    val sentBubbleGradientEnd: Color,
    val onSentBubble: Color,
    val receivedBubble: Color,
    val onReceivedBubble: Color,
    val receivedBubbleBorder: Color,
    val unreadAccent: Color,
    val deliveredCheck: Color,
    val chatGlowStart: Color,
    val chatGlowEnd: Color,
    val previewSwatchPrimary: Color,
    val previewSwatchSecondary: Color
)

@Immutable
data class ResolvedThemeSpec(
    val colorScheme: ColorScheme,
    val extendedColors: SwiftSmsExtendedColors
)

object ThemeCatalog {

    fun resolve(
        preset: AppThemePreset,
        isDark: Boolean,
        appearance: ChatAppearancePreferences = ChatAppearancePreferences(themePreset = preset)
    ): ResolvedThemeSpec {
        val base = when (preset) {
            AppThemePreset.OCEAN_BLUE -> if (isDark) oceanBlueDark() else oceanBlueLight()
            AppThemePreset.MIDNIGHT -> if (isDark) midnightDark() else midnightLight()
            AppThemePreset.MINT_FRESH -> if (isDark) mintFreshDark() else mintFreshLight()
            AppThemePreset.SUNSET -> if (isDark) sunsetDark() else sunsetLight()
            AppThemePreset.LAVENDER -> if (isDark) lavenderDark() else lavenderLight()
            AppThemePreset.GRAPHITE -> if (isDark) graphiteDark() else graphiteLight()
        }

        val (sentStart, sentEnd, onSent) = resolveOutgoingColors(
            option = appearance.outgoingColor,
            base = base.extendedColors,
            isDark = isDark
        )
        val (recvBg, onRecv, recvBorder) = resolveIncomingColors(
            option = appearance.incomingColor,
            base = base.extendedColors,
            isDark = isDark
        )

        return base.copy(
            extendedColors = base.extendedColors.copy(
                sentBubble = sentStart,
                sentBubbleGradientEnd = sentEnd,
                onSentBubble = onSent,
                receivedBubble = recvBg,
                onReceivedBubble = onRecv,
                receivedBubbleBorder = recvBorder
            )
        )
    }

    fun swatchPreview(preset: AppThemePreset, isDark: Boolean): Pair<Color, Color> {
        val ext = resolve(preset, isDark).extendedColors
        return ext.previewSwatchPrimary to ext.previewSwatchSecondary
    }

    fun outgoingOptionColors(
        option: OutgoingColorOption,
        preset: AppThemePreset,
        isDark: Boolean
    ): Triple<Color, Color, Color> {
        val base = resolve(preset, isDark).extendedColors
        return resolveOutgoingColors(option, base, isDark)
    }

    fun incomingOptionColors(
        option: IncomingColorOption,
        preset: AppThemePreset,
        isDark: Boolean
    ): Triple<Color, Color, Color> {
        val base = resolve(preset, isDark).extendedColors
        return resolveIncomingColors(option, base, isDark)
    }

    private fun resolveOutgoingColors(
        option: OutgoingColorOption,
        base: SwiftSmsExtendedColors,
        isDark: Boolean
    ): Triple<Color, Color, Color> = when (option) {
        OutgoingColorOption.THEME_DEFAULT -> Triple(
            base.sentBubble,
            base.sentBubbleGradientEnd,
            base.onSentBubble
        )
        OutgoingColorOption.ELECTRIC_BLUE -> Triple(
            Color(0xFF0D5BFF),
            Color(0xFF0099F7),
            Color.White
        )
        OutgoingColorOption.DEEP_NAVY -> Triple(
            Color(0xFF082257),
            Color(0xFF1745A3),
            Color.White
        )
        OutgoingColorOption.CYAN_TEAL -> Triple(
            if (isDark) Color(0xFF007EA8) else Color(0xFF0083B0),
            if (isDark) Color(0xFF00B4D8) else Color(0xFF00B4DB),
            Color.White
        )
        OutgoingColorOption.EMERALD_MINT -> Triple(
            Color(0xFF058A5E),
            Color(0xFF10B981),
            Color.White
        )
        OutgoingColorOption.CORAL_SUNSET -> Triple(
            Color(0xFFE85028),
            Color(0xFFEC4899),
            Color.White
        )
        OutgoingColorOption.ROYAL_VIOLET -> Triple(
            Color(0xFF6D28D9),
            Color(0xFFA855F7),
            Color.White
        )
        OutgoingColorOption.CHARCOAL_SLATE -> Triple(
            if (isDark) Color(0xFF333A47) else Color(0xFF282D36),
            if (isDark) Color(0xFF4B5565) else Color(0xFF464F5E),
            Color.White
        )
    }

    private fun resolveIncomingColors(
        option: IncomingColorOption,
        base: SwiftSmsExtendedColors,
        isDark: Boolean
    ): Triple<Color, Color, Color> = when (option) {
        IncomingColorOption.THEME_DEFAULT -> Triple(
            base.receivedBubble,
            base.onReceivedBubble,
            base.receivedBubbleBorder
        )
        IncomingColorOption.NEUTRAL_PAPER -> if (isDark) {
            Triple(Color(0xFF1B1F27), Color(0xFFF1F5F9), Color(0xFF303746))
        } else {
            Triple(Color(0xFFFFFFFF), Color(0xFF111827), Color(0xFFD9E0EA))
        }
        IncomingColorOption.COOL_ICE -> if (isDark) {
            Triple(Color(0xFF10223E), Color(0xFFEAF4FF), Color(0xFF233D66))
        } else {
            Triple(Color(0xFFEEF5FF), Color(0xFF0B1F42), Color(0xFFCDE0FA))
        }
        IncomingColorOption.MINT_TINT -> if (isDark) {
            Triple(Color(0xFF0E2A21), Color(0xFFE9FFF6), Color(0xFF1F4D3D))
        } else {
            Triple(Color(0xFFEAFBF3), Color(0xFF0A3224), Color(0xFFC2EBDA))
        }
        IncomingColorOption.WARM_BLUSH -> if (isDark) {
            Triple(Color(0xFF2B161B), Color(0xFFFFF1EE), Color(0xFF4E2A33))
        } else {
            Triple(Color(0xFFFFF0EB), Color(0xFF3D1710), Color(0xFFF5CFC3))
        }
        IncomingColorOption.LAVENDER_MIST -> if (isDark) {
            Triple(Color(0xFF211638), Color(0xFFF5EEFF), Color(0xFF3A295E))
        } else {
            Triple(Color(0xFFF4EEFF), Color(0xFF26124A), Color(0xFFDECFF7))
        }
        IncomingColorOption.SLATE_TINT -> if (isDark) {
            Triple(Color(0xFF20242C), Color(0xFFF3F4F6), Color(0xFF363D4A))
        } else {
            Triple(Color(0xFFEDEFF3), Color(0xFF1F242D), Color(0xFFD3D8E1))
        }
    }

    private fun oceanBlueLight() = ResolvedThemeSpec(
        colorScheme = lightColorScheme(
            primary = BrandBlueLight,
            onPrimary = OnBrandBlueLight,
            primaryContainer = BrandBlueContainerLight,
            onPrimaryContainer = OnBrandBlueContainerLight,
            secondary = NavySecondaryLight,
            onSecondary = OnNavySecondaryLight,
            secondaryContainer = NavyContainerLight,
            onSecondaryContainer = OnNavyContainerLight,
            tertiary = CyanTertiaryLight,
            onTertiary = OnCyanTertiaryLight,
            tertiaryContainer = CyanContainerLight,
            onTertiaryContainer = OnCyanContainerLight,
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
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF0D5BFF),
            sentBubbleGradientEnd = Color(0xFF0099F7),
            onSentBubble = Color.White,
            receivedBubble = Color.White,
            onReceivedBubble = OnSurfaceLight,
            receivedBubbleBorder = OutlineVariantLight,
            unreadAccent = Color(0xFF0D5BFF),
            deliveredCheck = Color(0xFF008BBF),
            chatGlowStart = Color(0xFF0D5BFF),
            chatGlowEnd = Color(0xFF00B8F0),
            previewSwatchPrimary = Color(0xFF0D5BFF),
            previewSwatchSecondary = Color(0xFF00B8F0)
        )
    )

    private fun oceanBlueDark() = ResolvedThemeSpec(
        colorScheme = darkColorScheme(
            primary = BrandBlueDark,
            onPrimary = OnBrandBlueDark,
            primaryContainer = BrandBlueContainerDark,
            onPrimaryContainer = OnBrandBlueContainerDark,
            secondary = NavySecondaryDark,
            onSecondary = OnNavySecondaryDark,
            secondaryContainer = NavyContainerDark,
            onSecondaryContainer = OnNavyContainerDark,
            tertiary = CyanTertiaryDark,
            onTertiary = OnCyanTertiaryDark,
            tertiaryContainer = CyanContainerDark,
            onTertiaryContainer = OnCyanContainerDark,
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
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF1258FA),
            sentBubbleGradientEnd = Color(0xFF0096DC),
            onSentBubble = Color.White,
            receivedBubble = ReceivedBubbleDark,
            onReceivedBubble = OnReceivedBubbleDark,
            receivedBubbleBorder = ReceivedBubbleBorderDark,
            unreadAccent = Color(0xFF26D4FF),
            deliveredCheck = Color(0xFF26D4FF),
            chatGlowStart = Color(0xFF0D47C9),
            chatGlowEnd = Color(0xFF00A3D9),
            previewSwatchPrimary = Color(0xFF051642),
            previewSwatchSecondary = Color(0xFF26D4FF)
        )
    )

    private fun midnightLight() = ResolvedThemeSpec(
        colorScheme = lightColorScheme(
            primary = Color(0xFF3E35C9),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE3E1FF),
            onPrimaryContainer = Color(0xFF110D4F),
            secondary = Color(0xFF1D295E),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFDDE2F8),
            onSecondaryContainer = Color(0xFF0E163B),
            tertiary = Color(0xFF7C3AED),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFEDE2FF),
            onTertiaryContainer = Color(0xFF2E0B6B),
            background = Color(0xFFF4F5FB),
            onBackground = Color(0xFF0D1126),
            surface = Color(0xFFF4F5FB),
            onSurface = Color(0xFF0D1126),
            surfaceVariant = Color(0xFFE9ECF8),
            onSurfaceVariant = Color(0xFF4A5070),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFEBEDF8),
            surfaceContainerHigh = Color(0xFFDFE3F4),
            surfaceContainerHighest = Color(0xFFD6DCF0),
            outline = Color(0xFF72789A),
            outlineVariant = Color(0xFFD4D9EE),
            error = ErrorLight,
            onError = OnErrorLight,
            errorContainer = ErrorContainerLight,
            onErrorContainer = OnErrorContainerLight
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF3E35C9),
            sentBubbleGradientEnd = Color(0xFF7C3AED),
            onSentBubble = Color.White,
            receivedBubble = Color.White,
            onReceivedBubble = Color(0xFF0D1126),
            receivedBubbleBorder = Color(0xFFD4D9EE),
            unreadAccent = Color(0xFF6D28D9),
            deliveredCheck = Color(0xFF6D28D9),
            chatGlowStart = Color(0xFF3E35C9),
            chatGlowEnd = Color(0xFF7C3AED),
            previewSwatchPrimary = Color(0xFF141836),
            previewSwatchSecondary = Color(0xFF7C3AED)
        )
    )

    private fun midnightDark() = ResolvedThemeSpec(
        colorScheme = darkColorScheme(
            primary = Color(0xFF9E8CFF),
            onPrimary = Color(0xFF120842),
            primaryContainer = Color(0xFF282068),
            onPrimaryContainer = Color(0xFFEDE9FF),
            secondary = Color(0xFF6892FF),
            onSecondary = Color(0xFF04143B),
            secondaryContainer = Color(0xFF101C42),
            onSecondaryContainer = Color(0xFFDCE6FF),
            tertiary = Color(0xFFC084FC),
            onTertiary = Color(0xFF28054D),
            tertiaryContainer = Color(0xFF36125E),
            onTertiaryContainer = Color(0xFFF3E4FF),
            background = Color(0xFF000000), // True AMOLED Black
            onBackground = Color(0xFFF5F7FF),
            surface = Color(0xFF000000),
            onSurface = Color(0xFFF5F7FF),
            surfaceVariant = Color(0xFF0D1224),
            onSurfaceVariant = Color(0xFFA0A9CC),
            surfaceContainerLowest = Color(0xFF050814),
            surfaceContainerLow = Color(0xFF090E1E),
            surfaceContainer = Color(0xFF0F152B),
            surfaceContainerHigh = Color(0xFF161E3B),
            surfaceContainerHighest = Color(0xFF1D2647),
            outline = Color(0xFF545F88),
            outlineVariant = Color(0xFF20284A),
            error = ErrorDark,
            onError = OnErrorDark,
            errorContainer = ErrorContainerDark,
            onErrorContainer = OnErrorContainerDark
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF3949AB),
            sentBubbleGradientEnd = Color(0xFF7C3AED),
            onSentBubble = Color.White,
            receivedBubble = Color(0xFF0F152B),
            onReceivedBubble = Color(0xFFF3F6FF),
            receivedBubbleBorder = Color(0xFF252E54),
            unreadAccent = Color(0xFFA855F7),
            deliveredCheck = Color(0xFFA855F7),
            chatGlowStart = Color(0xFF1E2B6E),
            chatGlowEnd = Color(0xFF6D28D9),
            previewSwatchPrimary = Color(0xFF000000),
            previewSwatchSecondary = Color(0xFF8B5CF6)
        )
    )

    private fun mintFreshLight() = ResolvedThemeSpec(
        colorScheme = lightColorScheme(
            primary = Color(0xFF04875C),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFCFF6E5),
            onPrimaryContainer = Color(0xFF023322),
            secondary = Color(0xFF0E5C48),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFD5EFE6),
            onSecondaryContainer = Color(0xFF082E24),
            tertiary = Color(0xFF0D9488),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFCCFBF1),
            onTertiaryContainer = Color(0xFF042F2E),
            background = Color(0xFFF3FBF7),
            onBackground = Color(0xFF0A241B),
            surface = Color(0xFFF3FBF7),
            onSurface = Color(0xFF0A241B),
            surfaceVariant = Color(0xFFE4F4EC),
            onSurfaceVariant = Color(0xFF406154),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFE7F6EE),
            surfaceContainerHigh = Color(0xFFD9EFE4),
            surfaceContainerHighest = Color(0xFFCCE7D9),
            outline = Color(0xFF678B7B),
            outlineVariant = Color(0xFFC8E7D7),
            error = ErrorLight,
            onError = OnErrorLight,
            errorContainer = ErrorContainerLight,
            onErrorContainer = OnErrorContainerLight
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF04875C),
            sentBubbleGradientEnd = Color(0xFF10B981),
            onSentBubble = Color.White,
            receivedBubble = Color.White,
            onReceivedBubble = Color(0xFF0A241B),
            receivedBubbleBorder = Color(0xFFC8E7D7),
            unreadAccent = Color(0xFF04875C),
            deliveredCheck = Color(0xFF0D9488),
            chatGlowStart = Color(0xFF059669),
            chatGlowEnd = Color(0xFF34D399),
            previewSwatchPrimary = Color(0xFF04875C),
            previewSwatchSecondary = Color(0xFF6EE7B7)
        )
    )

    private fun mintFreshDark() = ResolvedThemeSpec(
        colorScheme = darkColorScheme(
            primary = Color(0xFF3EE0A5),
            onPrimary = Color(0xFF002B1B),
            primaryContainer = Color(0xFF09593D),
            onPrimaryContainer = Color(0xFFCFFCE8),
            secondary = Color(0xFF6CEAD2),
            onSecondary = Color(0xFF002A24),
            secondaryContainer = Color(0xFF0C4238),
            onSecondaryContainer = Color(0xFFD1FAF1),
            tertiary = Color(0xFF5EEAD4),
            onTertiary = Color(0xFF002B25),
            tertiaryContainer = Color(0xFF0E473F),
            onTertiaryContainer = Color(0xFFCCFBF1),
            background = Color(0xFF061510),
            onBackground = Color(0xFFEBFBF4),
            surface = Color(0xFF061510),
            onSurface = Color(0xFFEBFBF4),
            surfaceVariant = Color(0xFF0F2B21),
            onSurfaceVariant = Color(0xFF9AC4B3),
            surfaceContainerLowest = Color(0xFF091D16),
            surfaceContainerLow = Color(0xFF0B221A),
            surfaceContainer = Color(0xFF102E23),
            surfaceContainerHigh = Color(0xFF163B2D),
            surfaceContainerHighest = Color(0xFF1D4737),
            outline = Color(0xFF4F7A68),
            outlineVariant = Color(0xFF1E4737),
            error = ErrorDark,
            onError = OnErrorDark,
            errorContainer = ErrorContainerDark,
            onErrorContainer = OnErrorContainerDark
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF058A5E),
            sentBubbleGradientEnd = Color(0xFF0D9488),
            onSentBubble = Color.White,
            receivedBubble = Color(0xFF0E2A20),
            onReceivedBubble = Color(0xFFEBFBF4),
            receivedBubbleBorder = Color(0xFF1F4B3B),
            unreadAccent = Color(0xFF3EE0A5),
            deliveredCheck = Color(0xFF5EEAD4),
            chatGlowStart = Color(0xFF059669),
            chatGlowEnd = Color(0xFF2DD4BF),
            previewSwatchPrimary = Color(0xFF064E3B),
            previewSwatchSecondary = Color(0xFF3EE0A5)
        )
    )

    private fun sunsetLight() = ResolvedThemeSpec(
        colorScheme = lightColorScheme(
            primary = Color(0xFFE24E26),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFFFDFD5),
            onPrimaryContainer = Color(0xFF471002),
            secondary = Color(0xFFC82E62),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFFFD9E3),
            onSecondaryContainer = Color(0xFF45061D),
            tertiary = Color(0xFFD97706),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFFEF0D1),
            onTertiaryContainer = Color(0xFF3D1D00),
            background = Color(0xFFFFF8F5),
            onBackground = Color(0xFF2B130E),
            surface = Color(0xFFFFF8F5),
            onSurface = Color(0xFF2B130E),
            surfaceVariant = Color(0xFFFBEDE8),
            onSurfaceVariant = Color(0xFF734D45),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFFEEDEA),
            surfaceContainerHigh = Color(0xFFF9DFD7),
            surfaceContainerHighest = Color(0xFFF3D2C8),
            outline = Color(0xFFA0756C),
            outlineVariant = Color(0xFFF0CFC4),
            error = ErrorLight,
            onError = OnErrorLight,
            errorContainer = ErrorContainerLight,
            onErrorContainer = OnErrorContainerLight
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFFF25C2A),
            sentBubbleGradientEnd = Color(0xFFE63975),
            onSentBubble = Color.White,
            receivedBubble = Color.White,
            onReceivedBubble = Color(0xFF2B130E),
            receivedBubbleBorder = Color(0xFFF0CFC4),
            unreadAccent = Color(0xFFE24E26),
            deliveredCheck = Color(0xFFC82E62),
            chatGlowStart = Color(0xFFF97316),
            chatGlowEnd = Color(0xFFEC4899),
            previewSwatchPrimary = Color(0xFFF25C2A),
            previewSwatchSecondary = Color(0xFFEC4899)
        )
    )

    private fun sunsetDark() = ResolvedThemeSpec(
        colorScheme = darkColorScheme(
            primary = Color(0xFFFF8A65),
            onPrimary = Color(0xFF471100),
            primaryContainer = Color(0xFF8C2A0D),
            onPrimaryContainer = Color(0xFFFFE1D6),
            secondary = Color(0xFFFF7597),
            onSecondary = Color(0xFF4A071D),
            secondaryContainer = Color(0xFF7D193B),
            onSecondaryContainer = Color(0xFFFFD9E3),
            tertiary = Color(0xFFFFB74D),
            onTertiary = Color(0xFF3E2200),
            tertiaryContainer = Color(0xFF693B00),
            onTertiaryContainer = Color(0xFFFFEACC),
            background = Color(0xFF170A0D),
            onBackground = Color(0xFFFFF1ED),
            surface = Color(0xFF170A0D),
            onSurface = Color(0xFFFFF1ED),
            surfaceVariant = Color(0xFF2B1419),
            onSurfaceVariant = Color(0xFFD6A89E),
            surfaceContainerLowest = Color(0xFF1E0D11),
            surfaceContainerLow = Color(0xFF241015),
            surfaceContainer = Color(0xFF30171D),
            surfaceContainerHigh = Color(0xFF3B1E25),
            surfaceContainerHighest = Color(0xFF47262E),
            outline = Color(0xFF94645B),
            outlineVariant = Color(0xFF4C272F),
            error = ErrorDark,
            onError = OnErrorDark,
            errorContainer = ErrorContainerDark,
            onErrorContainer = OnErrorContainerDark
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFFEA580C),
            sentBubbleGradientEnd = Color(0xFFDB2777),
            onSentBubble = Color.White,
            receivedBubble = Color(0xFF2A1419),
            onReceivedBubble = Color(0xFFFFF1ED),
            receivedBubbleBorder = Color(0xFF4E2730),
            unreadAccent = Color(0xFFFF8A65),
            deliveredCheck = Color(0xFFFF7597),
            chatGlowStart = Color(0xFFEA580C),
            chatGlowEnd = Color(0xFFDB2777),
            previewSwatchPrimary = Color(0xFF9A3412),
            previewSwatchSecondary = Color(0xFFFF7597)
        )
    )

    private fun lavenderLight() = ResolvedThemeSpec(
        colorScheme = lightColorScheme(
            primary = Color(0xFF7B3FE4),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFEDE0FF),
            onPrimaryContainer = Color(0xFF2A0963),
            secondary = Color(0xFF5B21B6),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFE7DAFF),
            onSecondaryContainer = Color(0xFF220552),
            tertiary = Color(0xFFA855F7),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFF6E2FF),
            onTertiaryContainer = Color(0xFF3B0764),
            background = Color(0xFFFAF6FF),
            onBackground = Color(0xFF1F1136),
            surface = Color(0xFFFAF6FF),
            onSurface = Color(0xFF1F1136),
            surfaceVariant = Color(0xFFF1E8FD),
            onSurfaceVariant = Color(0xFF604D7D),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFF2EAFF),
            surfaceContainerHigh = Color(0xFFE8DCFA),
            surfaceContainerHighest = Color(0xFFDECFF5),
            outline = Color(0xFF8C77AD),
            outlineVariant = Color(0xFFE1D2F8),
            error = ErrorLight,
            onError = OnErrorLight,
            errorContainer = ErrorContainerLight,
            onErrorContainer = OnErrorContainerLight
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF7B3FE4),
            sentBubbleGradientEnd = Color(0xFFA855F7),
            onSentBubble = Color.White,
            receivedBubble = Color.White,
            onReceivedBubble = Color(0xFF1F1136),
            receivedBubbleBorder = Color(0xFFE1D2F8),
            unreadAccent = Color(0xFF7B3FE4),
            deliveredCheck = Color(0xFF9333EA),
            chatGlowStart = Color(0xFF7C3AED),
            chatGlowEnd = Color(0xFFC084FC),
            previewSwatchPrimary = Color(0xFF7B3FE4),
            previewSwatchSecondary = Color(0xFFC084FC)
        )
    )

    private fun lavenderDark() = ResolvedThemeSpec(
        colorScheme = darkColorScheme(
            primary = Color(0xFFC49BFF),
            onPrimary = Color(0xFF2B0963),
            primaryContainer = Color(0xFF4F239E),
            onPrimaryContainer = Color(0xFFF2E8FF),
            secondary = Color(0xFFA78BFA),
            onSecondary = Color(0xFF1F0954),
            secondaryContainer = Color(0xFF3C2080),
            onSecondaryContainer = Color(0xFFECE4FF),
            tertiary = Color(0xFFE879F9),
            onTertiary = Color(0xFF3B0747),
            tertiaryContainer = Color(0xFF5D146E),
            onTertiaryContainer = Color(0xFFFCE7FF),
            background = Color(0xFF110A1F),
            onBackground = Color(0xFFF6F0FF),
            surface = Color(0xFF110A1F),
            onSurface = Color(0xFFF6F0FF),
            surfaceVariant = Color(0xFF21153B),
            onSurfaceVariant = Color(0xFFB9A6DB),
            surfaceContainerLowest = Color(0xFF160D29),
            surfaceContainerLow = Color(0xFF1A1030),
            surfaceContainer = Color(0xFF231740),
            surfaceContainerHigh = Color(0xFF2D1E52),
            surfaceContainerHighest = Color(0xFF362561),
            outline = Color(0xFF7A63A3),
            outlineVariant = Color(0xFF38265E),
            error = ErrorDark,
            onError = OnErrorDark,
            errorContainer = ErrorContainerDark,
            onErrorContainer = OnErrorContainerDark
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF7C3AED),
            sentBubbleGradientEnd = Color(0xFFA855F7),
            onSentBubble = Color.White,
            receivedBubble = Color(0xFF1F1438),
            onReceivedBubble = Color(0xFFF6F0FF),
            receivedBubbleBorder = Color(0xFF38265E),
            unreadAccent = Color(0xFFC49BFF),
            deliveredCheck = Color(0xFFD8B4FE),
            chatGlowStart = Color(0xFF6D28D9),
            chatGlowEnd = Color(0xFFC084FC),
            previewSwatchPrimary = Color(0xFF4C1D95),
            previewSwatchSecondary = Color(0xFFC49BFF)
        )
    )

    private fun graphiteLight() = ResolvedThemeSpec(
        colorScheme = lightColorScheme(
            primary = Color(0xFF2B313B),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFE1E5EB),
            onPrimaryContainer = Color(0xFF14171D),
            secondary = Color(0xFF4A5362),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFE7EAEE),
            onSecondaryContainer = Color(0xFF1C2026),
            tertiary = Color(0xFF5D6778),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFEBECEF),
            onTertiaryContainer = Color(0xFF21262E),
            background = Color(0xFFF5F6F8),
            onBackground = Color(0xFF16191F),
            surface = Color(0xFFF5F6F8),
            onSurface = Color(0xFF16191F),
            surfaceVariant = Color(0xFFE8EBEF),
            onSurfaceVariant = Color(0xFF555E6D),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color.White,
            surfaceContainer = Color(0xFFECEEF1),
            surfaceContainerHigh = Color(0xFFE1E4E8),
            surfaceContainerHighest = Color(0xFFD6DAE0),
            outline = Color(0xFF7D8594),
            outlineVariant = Color(0xFFD5DAE1),
            error = ErrorLight,
            onError = OnErrorLight,
            errorContainer = ErrorContainerLight,
            onErrorContainer = OnErrorContainerLight
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF2A303A),
            sentBubbleGradientEnd = Color(0xFF495262),
            onSentBubble = Color.White,
            receivedBubble = Color.White,
            onReceivedBubble = Color(0xFF16191F),
            receivedBubbleBorder = Color(0xFFD5DAE1),
            unreadAccent = Color(0xFF2B313B),
            deliveredCheck = Color(0xFF4A5362),
            chatGlowStart = Color(0xFF4A5362),
            chatGlowEnd = Color(0xFF7D8594),
            previewSwatchPrimary = Color(0xFF2A303A),
            previewSwatchSecondary = Color(0xFF9CA3AF)
        )
    )

    private fun graphiteDark() = ResolvedThemeSpec(
        colorScheme = darkColorScheme(
            primary = Color(0xFFE5E9F0),
            onPrimary = Color(0xFF13161B),
            primaryContainer = Color(0xFF343B46),
            onPrimaryContainer = Color(0xFFF5F7FA),
            secondary = Color(0xFFA7B0BE),
            onSecondary = Color(0xFF181C22),
            secondaryContainer = Color(0xFF2A303A),
            onSecondaryContainer = Color(0xFFEBEEF3),
            tertiary = Color(0xFFC0C7D2),
            onTertiary = Color(0xFF1B1E24),
            tertiaryContainer = Color(0xFF313742),
            onTertiaryContainer = Color(0xFFEEF1F6),
            background = Color(0xFF101216),
            onBackground = Color(0xFFF3F5F8),
            surface = Color(0xFF101216),
            onSurface = Color(0xFFF3F5F8),
            surfaceVariant = Color(0xFF20242C),
            onSurfaceVariant = Color(0xFFA2AAB8),
            surfaceContainerLowest = Color(0xFF14171C),
            surfaceContainerLow = Color(0xFF181B21),
            surfaceContainer = Color(0xFF21262E),
            surfaceContainerHigh = Color(0xFF2A303A),
            surfaceContainerHighest = Color(0xFF343B47),
            outline = Color(0xFF666F7E),
            outlineVariant = Color(0xFF2F3642),
            error = ErrorDark,
            onError = OnErrorDark,
            errorContainer = ErrorContainerDark,
            onErrorContainer = OnErrorContainerDark
        ),
        extendedColors = SwiftSmsExtendedColors(
            sentBubble = Color(0xFF38404D),
            sentBubbleGradientEnd = Color(0xFF525D70),
            onSentBubble = Color.White,
            receivedBubble = Color(0xFF1B1F26),
            onReceivedBubble = Color(0xFFF3F5F8),
            receivedBubbleBorder = Color(0xFF303743),
            unreadAccent = Color(0xFFE5E9F0),
            deliveredCheck = Color(0xFFC0C7D2),
            chatGlowStart = Color(0xFF38404D),
            chatGlowEnd = Color(0xFF64748B),
            previewSwatchPrimary = Color(0xFF181B21),
            previewSwatchSecondary = Color(0xFFC0C7D2)
        )
    )
}
