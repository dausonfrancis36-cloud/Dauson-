package com.example.domain.model

enum class AppThemePreset(
    val displayName: String,
    val description: String
) {
    OCEAN_BLUE("Ocean Blue", "Deep blue, cyan & white"),
    MIDNIGHT("Midnight", "AMOLED black, navy & purple"),
    MINT_FRESH("Mint Fresh", "Mint green & soft white"),
    SUNSET("Sunset", "Warm orange, coral & pink"),
    LAVENDER("Lavender", "Purple & soft violet"),
    GRAPHITE("Graphite", "Charcoal, grey & crisp white");

    companion object {
        fun fromName(raw: String?): AppThemePreset =
            entries.firstOrNull { it.name == raw } ?: OCEAN_BLUE
    }
}

enum class BubbleStyle(
    val displayName: String,
    val subtitle: String
) {
    GRADIENT("Gradient", "Luminous directional gradient"),
    SMOOTH("Smooth", "Clean modern rounded cards"),
    CLASSIC_TAIL("Classic Tail", "Traditional speech tails");

    companion object {
        fun fromName(raw: String?): BubbleStyle =
            entries.firstOrNull { it.name == raw } ?: GRADIENT
    }
}

enum class OutgoingColorOption(val displayName: String) {
    THEME_DEFAULT("Theme Default"),
    ELECTRIC_BLUE("Electric Blue"),
    DEEP_NAVY("Deep Navy"),
    CYAN_TEAL("Cyan Wave"),
    EMERALD_MINT("Mint Emerald"),
    CORAL_SUNSET("Sunset Coral"),
    ROYAL_VIOLET("Royal Violet"),
    CHARCOAL_SLATE("Graphite");

    companion object {
        fun fromName(raw: String?): OutgoingColorOption =
            entries.firstOrNull { it.name == raw } ?: THEME_DEFAULT
    }
}

enum class IncomingColorOption(val displayName: String) {
    THEME_DEFAULT("Theme Default"),
    NEUTRAL_PAPER("Soft Neutral"),
    COOL_ICE("Cool Mist"),
    MINT_TINT("Mint Tint"),
    WARM_BLUSH("Warm Blush"),
    LAVENDER_MIST("Violet Mist"),
    SLATE_TINT("Slate Tint");

    companion object {
        fun fromName(raw: String?): IncomingColorOption =
            entries.firstOrNull { it.name == raw } ?: THEME_DEFAULT
    }
}

enum class ChatBackgroundStyle(val displayName: String) {
    THEME_DEFAULT("Default"),
    SOFT_GRADIENT("Gradient"),
    DOT_GRID("Subtle Dots"),
    AMBIENT_GLOW("Glow"),
    SOLID_CLEAN("Solid");

    companion object {
        fun fromName(raw: String?): ChatBackgroundStyle =
            entries.firstOrNull { it.name == raw } ?: THEME_DEFAULT
    }
}

enum class MessageSpacingOption(
    val displayName: String,
    val groupTopDp: Float,
    val siblingTopDp: Float
) {
    COMPACT("Compact", 5f, 1.5f),
    BALANCED("Balanced", 8f, 2.5f),
    RELAXED("Relaxed", 13f, 4f);

    companion object {
        fun fromName(raw: String?): MessageSpacingOption =
            entries.firstOrNull { it.name == raw } ?: BALANCED
    }
}

enum class ChatFontSizeOption(
    val displayName: String,
    val bodySp: Float,
    val lineHeightSp: Float
) {
    SMALL("Small", 13.5f, 19f),
    MEDIUM("Standard", 15.5f, 22f),
    LARGE("Large", 17.5f, 24.5f),
    EXTRA_LARGE("XL", 19.5f, 27f);

    companion object {
        fun fromName(raw: String?): ChatFontSizeOption =
            entries.firstOrNull { it.name == raw } ?: MEDIUM
    }
}

data class ChatAppearancePreferences(
    val themePreset: AppThemePreset = AppThemePreset.OCEAN_BLUE,
    val bubbleStyle: BubbleStyle = BubbleStyle.GRADIENT,
    val outgoingColor: OutgoingColorOption = OutgoingColorOption.THEME_DEFAULT,
    val incomingColor: IncomingColorOption = IncomingColorOption.THEME_DEFAULT,
    val cornerRadiusDp: Int = DEFAULT_CORNER_RADIUS_DP,
    val backgroundStyle: ChatBackgroundStyle = ChatBackgroundStyle.THEME_DEFAULT,
    val messageSpacing: MessageSpacingOption = MessageSpacingOption.BALANCED,
    val fontSize: ChatFontSizeOption = ChatFontSizeOption.MEDIUM
) {
    val safeCornerRadiusDp: Int
        get() = cornerRadiusDp.coerceIn(MIN_CORNER_RADIUS_DP, MAX_CORNER_RADIUS_DP)

    companion object {
        const val MIN_CORNER_RADIUS_DP = 10
        const val MAX_CORNER_RADIUS_DP = 26
        const val DEFAULT_CORNER_RADIUS_DP = 18
    }
}
