package com.example.ui.screens.settings

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.Send
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DoneAll
import androidx.compose.material.icons.rounded.RestartAlt
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.domain.model.AppThemePreset
import com.example.domain.model.BubbleStyle
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.ChatBackgroundStyle
import com.example.domain.model.ChatFontSizeOption
import com.example.domain.model.IncomingColorOption
import com.example.domain.model.MessageSpacingOption
import com.example.domain.model.OutgoingColorOption
import com.example.domain.model.ThemeMode
import com.example.ui.components.bubbleContainerStyle
import com.example.ui.components.bubbleShapeFor
import com.example.ui.components.bubbleTailContentPadding
import com.example.ui.components.chatRoomBackground
import com.example.ui.theme.LocalChatAppearance
import com.example.ui.theme.LocalSwiftSmsColors
import com.example.ui.theme.ThemeCatalog
import kotlin.math.roundToInt

@Composable
fun ThemeGalleryContent(
    savedAppearance: ChatAppearancePreferences,
    themeMode: ThemeMode,
    onApplyAppearance: (ChatAppearancePreferences) -> Unit,
    modifier: Modifier = Modifier
) {
    var draft by remember(savedAppearance) { mutableStateOf(savedAppearance) }
    var justApplied by remember { mutableStateOf(false) }

    val useDark = when (themeMode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }

    val hasPendingChanges = draft != savedAppearance

    fun updateDraft(transform: (ChatAppearancePreferences) -> ChatAppearancePreferences) {
        draft = transform(draft)
        justApplied = false
    }

    Column(modifier = modifier.fillMaxWidth()) {
        // Live Conversation Preview stays anchored at top so every tweak is visible in real time
        LiveConversationPreview(
            appearance = draft,
            isDark = useDark,
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(modifier = Modifier.height(12.dp))

        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f, fill = false)
                .verticalScroll(rememberScrollState()),
            verticalArrangement = Arrangement.spacedBy(16.dp)
        ) {
            // 1. Six Selectable Themes
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Theme Gallery",
                    detail = draft.themePreset.displayName
                )

                val presets = AppThemePreset.entries
                presets.chunked(2).forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        rowPresets.forEach { preset ->
                            ThemePresetCard(
                                preset = preset,
                                isSelected = draft.themePreset == preset,
                                isDark = useDark,
                                onClick = {
                                    updateDraft { it.copy(themePreset = preset) }
                                },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }

            // 2. Three Selectable Bubble Styles
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Bubble Style",
                    detail = draft.bubbleStyle.displayName
                )

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    BubbleStyle.entries.forEach { style ->
                        BubbleStyleOptionCard(
                            style = style,
                            isSelected = draft.bubbleStyle == style,
                            previewAppearance = draft.copy(bubbleStyle = style),
                            isDark = useDark,
                            onClick = { updateDraft { it.copy(bubbleStyle = style) } },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
            }

            // 3. Outgoing Bubble Color
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Outgoing Message Color",
                    detail = draft.outgoingColor.displayName
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutgoingColorOption.entries.forEach { option ->
                        val (start, end, _) = ThemeCatalog.outgoingOptionColors(
                            option = option,
                            preset = draft.themePreset,
                            isDark = useDark
                        )
                        ColorSwatchChip(
                            label = option.displayName,
                            startColor = start,
                            endColor = end,
                            isSelected = draft.outgoingColor == option,
                            testTag = "outgoing_color_${option.name.lowercase()}",
                            onClick = { updateDraft { it.copy(outgoingColor = option) } }
                        )
                    }
                }
            }

            // 4. Incoming Bubble Color
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Incoming Message Color",
                    detail = draft.incomingColor.displayName
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    IncomingColorOption.entries.forEach { option ->
                        val (bg, _, border) = ThemeCatalog.incomingOptionColors(
                            option = option,
                            preset = draft.themePreset,
                            isDark = useDark
                        )
                        ColorSwatchChip(
                            label = option.displayName,
                            startColor = bg,
                            endColor = bg,
                            borderColor = border,
                            isSelected = draft.incomingColor == option,
                            testTag = "incoming_color_${option.name.lowercase()}",
                            onClick = { updateDraft { it.copy(incomingColor = option) } }
                        )
                    }
                }
            }

            // 5. Chat Background Style
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Chat Background",
                    detail = draft.backgroundStyle.displayName
                )
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ChatBackgroundStyle.entries.forEach { bg ->
                        FilterChip(
                            selected = draft.backgroundStyle == bg,
                            onClick = { updateDraft { it.copy(backgroundStyle = bg) } },
                            label = { Text(bg.displayName) },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = MaterialTheme.colorScheme.primaryContainer,
                                selectedLabelColor = MaterialTheme.colorScheme.onPrimaryContainer
                            ),
                            modifier = Modifier.testTag("chat_bg_${bg.name.lowercase()}")
                        )
                    }
                }
            }

            // 6. Bubble Corner Radius Slider
            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                SectionHeader(
                    title = "Bubble Corner Radius",
                    detail = "${draft.safeCornerRadiusDp} dp"
                )
                Slider(
                    value = draft.safeCornerRadiusDp.toFloat(),
                    onValueChange = { raw ->
                        updateDraft {
                            it.copy(
                                cornerRadiusDp = raw.roundToInt().coerceIn(
                                    ChatAppearancePreferences.MIN_CORNER_RADIUS_DP,
                                    ChatAppearancePreferences.MAX_CORNER_RADIUS_DP
                                )
                            )
                        }
                    },
                    valueRange = ChatAppearancePreferences.MIN_CORNER_RADIUS_DP.toFloat()..
                        ChatAppearancePreferences.MAX_CORNER_RADIUS_DP.toFloat(),
                    steps = (ChatAppearancePreferences.MAX_CORNER_RADIUS_DP -
                        ChatAppearancePreferences.MIN_CORNER_RADIUS_DP) - 1,
                    colors = SliderDefaults.colors(
                        thumbColor = MaterialTheme.colorScheme.primary,
                        activeTrackColor = MaterialTheme.colorScheme.primary
                    ),
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("bubble_radius_slider")
                )
            }

            // 7. Message Spacing
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Message Spacing",
                    detail = draft.messageSpacing.displayName
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    MessageSpacingOption.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = draft.messageSpacing == option,
                            onClick = { updateDraft { it.copy(messageSpacing = option) } },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = MessageSpacingOption.entries.size
                            ),
                            modifier = Modifier.testTag("spacing_${option.name.lowercase()}")
                        ) {
                            Text(option.displayName, maxLines = 1)
                        }
                    }
                }
            }

            // 8. Message Font Size
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SectionHeader(
                    title = "Message Font Size",
                    detail = "${draft.fontSize.displayName} (${draft.fontSize.bodySp.toInt()} sp)"
                )
                SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                    ChatFontSizeOption.entries.forEachIndexed { index, option ->
                        SegmentedButton(
                            selected = draft.fontSize == option,
                            onClick = { updateDraft { it.copy(fontSize = option) } },
                            shape = SegmentedButtonDefaults.itemShape(
                                index = index,
                                count = ChatFontSizeOption.entries.size
                            ),
                            modifier = Modifier.testTag("font_size_${option.name.lowercase()}")
                        ) {
                            Text(option.displayName, maxLines = 1)
                        }
                    }
                }
            }

            Spacer(modifier = Modifier.height(4.dp))
        }

        Spacer(modifier = Modifier.height(10.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(modifier = Modifier.height(10.dp))

        // Apply / Reset Bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedButton(
                onClick = {
                    val defaults = ChatAppearancePreferences()
                    draft = defaults
                    onApplyAppearance(defaults)
                    justApplied = true
                },
                contentPadding = PaddingValues(horizontal = 14.dp, vertical = 10.dp),
                modifier = Modifier.testTag("reset_theme_button")
            ) {
                Icon(
                    imageVector = Icons.Rounded.RestartAlt,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(modifier = Modifier.width(6.dp))
                Text("Reset")
            }

            Button(
                onClick = {
                    onApplyAppearance(draft)
                    justApplied = true
                },
                enabled = hasPendingChanges || !justApplied,
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.primary,
                    contentColor = MaterialTheme.colorScheme.onPrimary
                ),
                modifier = Modifier
                    .weight(1f)
                    .height(48.dp)
                    .testTag("apply_theme_button")
            ) {
                if (!hasPendingChanges && justApplied) {
                    Icon(
                        imageVector = Icons.Rounded.CheckCircle,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    Text("Applied to Dauson SMS")
                } else if (hasPendingChanges) {
                    Text("Apply Selection")
                } else {
                    Text("Current Active Theme")
                }
            }
        }
    }
}

@Composable
private fun LiveConversationPreview(
    appearance: ChatAppearancePreferences,
    isDark: Boolean,
    modifier: Modifier = Modifier
) {
    val resolved = remember(appearance, isDark) {
        ThemeCatalog.resolve(
            preset = appearance.themePreset,
            isDark = isDark,
            appearance = appearance
        )
    }

    CompositionLocalProvider(
        LocalSwiftSmsColors provides resolved.extendedColors,
        LocalChatAppearance provides appearance
    ) {
        MaterialTheme(colorScheme = resolved.colorScheme) {
            val colors = resolved.colorScheme
            val ext = resolved.extendedColors

            Surface(
                shape = RoundedCornerShape(22.dp),
                border = BorderStroke(1.dp, colors.outlineVariant),
                tonalElevation = 2.dp,
                color = colors.background,
                modifier = modifier.testTag("live_theme_preview")
            ) {
                Column(modifier = Modifier.fillMaxWidth()) {
                    // Mini Top Bar preview
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceContainerLow)
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Box(
                                modifier = Modifier
                                    .size(26.dp)
                                    .clip(CircleShape)
                                    .background(
                                        Brush.linearGradient(
                                            listOf(ext.previewSwatchPrimary, ext.previewSwatchSecondary)
                                        )
                                    ),
                                contentAlignment = Alignment.Center
                            ) {
                                Text(
                                    text = "D",
                                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                    color = Color.White
                                )
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            Column {
                                Text(
                                    text = "Live Chat Preview",
                                    style = MaterialTheme.typography.labelLarge,
                                    color = colors.onSurface
                                )
                                Text(
                                    text = "${appearance.themePreset.displayName} · ${appearance.bubbleStyle.displayName}",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = colors.onSurfaceVariant
                                )
                            }
                        }

                        Surface(
                            color = colors.primaryContainer,
                            shape = RoundedCornerShape(10.dp)
                        ) {
                            Text(
                                text = if (isDark) "Dark" else "Light",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onPrimaryContainer,
                                modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp)
                            )
                        }
                    }

                    HorizontalDivider(color = colors.outlineVariant.copy(alpha = 0.6f))

                    // Mini Sample Conversation Canvas
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .chatRoomBackground(
                                style = appearance.backgroundStyle,
                                baseColor = colors.background,
                                glowStart = ext.chatGlowStart,
                                glowEnd = ext.chatGlowEnd,
                                dotColor = colors.onSurfaceVariant
                            )
                            .padding(horizontal = 12.dp, vertical = 10.dp)
                    ) {
                        PreviewBubble(
                            text = "Hey! Are we still on for today?",
                            isOutgoing = false,
                            isFirstInGroup = true,
                            isLastInGroup = true,
                            appearance = appearance,
                            sentStart = ext.sentBubble,
                            sentEnd = ext.sentBubbleGradientEnd,
                            onSent = ext.onSentBubble,
                            receivedBg = ext.receivedBubble,
                            onReceived = ext.onReceivedBubble,
                            receivedBorder = ext.receivedBubbleBorder
                        )

                        Spacer(modifier = Modifier.height(appearance.messageSpacing.groupTopDp.dp))

                        PreviewBubble(
                            text = "Yes! Loving the new Dauson SMS look.",
                            isOutgoing = true,
                            isFirstInGroup = true,
                            isLastInGroup = true,
                            appearance = appearance,
                            sentStart = ext.sentBubble,
                            sentEnd = ext.sentBubbleGradientEnd,
                            onSent = ext.onSentBubble,
                            receivedBg = ext.receivedBubble,
                            onReceived = ext.onReceivedBubble,
                            receivedBorder = ext.receivedBubbleBorder
                        )

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(top = 3.dp, end = 4.dp),
                            horizontalArrangement = Arrangement.End,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "9:41 AM",
                                style = MaterialTheme.typography.labelSmall,
                                color = colors.onSurfaceVariant
                            )
                            Spacer(modifier = Modifier.width(3.dp))
                            Icon(
                                imageVector = Icons.Rounded.DoneAll,
                                contentDescription = null,
                                tint = ext.deliveredCheck,
                                modifier = Modifier.size(13.dp)
                            )
                        }
                    }

                    // Mini Composer Bar preview
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(colors.surfaceContainerLow)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Surface(
                            color = colors.surfaceContainer,
                            shape = RoundedCornerShape(18.dp),
                            border = BorderStroke(1.dp, colors.outlineVariant.copy(alpha = 0.65f)),
                            modifier = Modifier.weight(1f)
                        ) {
                            Text(
                                text = "Text message",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .size(30.dp)
                                .clip(CircleShape)
                                .background(colors.primary),
                            contentAlignment = Alignment.Center
                        ) {
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.Send,
                                contentDescription = null,
                                tint = colors.onPrimary,
                                modifier = Modifier.size(15.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PreviewBubble(
    text: String,
    isOutgoing: Boolean,
    isFirstInGroup: Boolean,
    isLastInGroup: Boolean,
    appearance: ChatAppearancePreferences,
    sentStart: Color,
    sentEnd: Color,
    onSent: Color,
    receivedBg: Color,
    onReceived: Color,
    receivedBorder: Color
) {
    val shape = bubbleShapeFor(
        style = appearance.bubbleStyle,
        isOutgoing = isOutgoing,
        isFirstInGroup = isFirstInGroup,
        isLastInGroup = isLastInGroup,
        cornerRadiusDp = appearance.safeCornerRadiusDp
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = if (isOutgoing) Arrangement.End else Arrangement.Start
    ) {
        Box(
            modifier = Modifier
                .widthIn(max = 240.dp)
                .bubbleContainerStyle(
                    shape = shape,
                    isOutgoing = isOutgoing,
                    isFailed = false,
                    bubbleStyle = appearance.bubbleStyle,
                    sentStart = sentStart,
                    sentEnd = sentEnd,
                    receivedColor = receivedBg,
                    receivedBorderColor = receivedBorder,
                    failedColor = MaterialTheme.colorScheme.errorContainer
                )
                .bubbleTailContentPadding(
                    bubbleStyle = appearance.bubbleStyle,
                    isOutgoing = isOutgoing
                )
        ) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium.copy(
                    fontSize = (appearance.fontSize.bodySp * 0.9f).sp,
                    lineHeight = (appearance.fontSize.lineHeightSp * 0.9f).sp
                ),
                color = if (isOutgoing) onSent else onReceived,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp)
            )
        }
    }
}

@Composable
private fun ThemePresetCard(
    preset: AppThemePreset,
    isSelected: Boolean,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val resolved = remember(preset, isDark) { ThemeCatalog.resolve(preset, isDark) }
    val ext = resolved.extendedColors
    val borderColor by animateColorAsState(
        targetValue = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        label = "theme_card_border"
    )

    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (isSelected) 2.dp else 1.dp, borderColor),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("theme_card_${preset.name.lowercase()}")
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Dual-color swatch showing theme palette + mini surface dot
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(
                        Brush.linearGradient(
                            colors = listOf(ext.previewSwatchPrimary, ext.previewSwatchSecondary)
                        )
                    )
                    .border(1.dp, Color.White.copy(alpha = 0.45f), CircleShape),
                contentAlignment = Alignment.Center
            ) {
                if (isSelected) {
                    Icon(
                        imageVector = Icons.Rounded.Check,
                        contentDescription = "Selected",
                        tint = Color.White,
                        modifier = Modifier.size(18.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = preset.displayName,
                    style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = preset.description,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
private fun BubbleStyleOptionCard(
    style: BubbleStyle,
    isSelected: Boolean,
    previewAppearance: ChatAppearancePreferences,
    isDark: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    val resolved = remember(previewAppearance, isDark) {
        ThemeCatalog.resolve(previewAppearance.themePreset, isDark, previewAppearance)
    }
    val ext = resolved.extendedColors
    val miniShape = bubbleShapeFor(
        style = style,
        isOutgoing = true,
        isFirstInGroup = true,
        isLastInGroup = true,
        cornerRadiusDp = 12
    )

    Surface(
        color = if (isSelected) {
            MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.surfaceContainer
        },
        shape = RoundedCornerShape(16.dp),
        border = BorderStroke(
            if (isSelected) 2.dp else 1.dp,
            if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant
        ),
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .testTag("bubble_style_${style.name.lowercase()}")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 8.dp, vertical = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Box(
                modifier = Modifier
                    .width(54.dp)
                    .height(26.dp)
                    .bubbleContainerStyle(
                        shape = miniShape,
                        isOutgoing = true,
                        isFailed = false,
                        bubbleStyle = style,
                        sentStart = ext.sentBubble,
                        sentEnd = ext.sentBubbleGradientEnd,
                        receivedColor = ext.receivedBubble,
                        receivedBorderColor = ext.receivedBubbleBorder,
                        failedColor = MaterialTheme.colorScheme.errorContainer
                    )
            )
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = style.displayName,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
        }
    }
}

@Composable
private fun ColorSwatchChip(
    label: String,
    startColor: Color,
    endColor: Color,
    isSelected: Boolean,
    testTag: String,
    onClick: () -> Unit,
    borderColor: Color = Color.White.copy(alpha = 0.35f)
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        modifier = Modifier
            .width(64.dp)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick)
            .padding(vertical = 4.dp)
            .testTag(testTag)
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(CircleShape)
                .then(
                    if (isSelected) {
                        Modifier.border(2.5.dp, MaterialTheme.colorScheme.primary, CircleShape)
                    } else {
                        Modifier
                    }
                )
                .padding(if (isSelected) 3.dp else 0.dp)
                .clip(CircleShape)
                .background(Brush.linearGradient(listOf(startColor, endColor)))
                .border(1.dp, borderColor, CircleShape),
            contentAlignment = Alignment.Center
        ) {
            if (isSelected) {
                val isBrightBg = (startColor.red * 0.299f + startColor.green * 0.587f + startColor.blue * 0.114f) > 0.62f
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = "Selected",
                    tint = if (isBrightBg) Color(0xFF0A1426) else Color.White,
                    modifier = Modifier.size(16.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = if (isSelected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun SectionHeader(
    title: String,
    detail: String
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
