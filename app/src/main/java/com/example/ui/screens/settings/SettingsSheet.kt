package com.example.ui.screens.settings

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.KeyboardArrowRight
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material.icons.outlined.Tune
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.DarkMode
import androidx.compose.material.icons.rounded.LightMode
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.PermContactCalendar
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SimCard
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.data.sms.PermissionSnapshot
import com.example.domain.model.AppUpdatePreferences
import com.example.domain.model.ChatAppearancePreferences
import com.example.domain.model.InstalledAppInfo
import com.example.domain.model.ThemeMode
import com.example.domain.model.UpdateUiStatus
import com.example.ui.components.SettingsAppUpdateSection
import com.example.ui.theme.ThemeCatalog

enum class SettingsTab {
    GENERAL,
    THEME_GALLERY
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsSheet(
    themeMode: ThemeMode,
    chatAppearance: ChatAppearancePreferences,
    permissions: PermissionSnapshot,
    initialTab: SettingsTab = SettingsTab.GENERAL,
    onThemeModeSelected: (ThemeMode) -> Unit,
    onApplyChatAppearance: (ChatAppearancePreferences) -> Unit,
    onRequestDefaultSms: () -> Unit,
    onRequestSmsPermissions: () -> Unit,
    onRequestNotificationPermission: () -> Unit = {},
    onRequestContactsPermission: () -> Unit,
    onRequestPhoneStatePermission: () -> Unit,
    installedAppInfo: InstalledAppInfo? = null,
    updatePreferences: AppUpdatePreferences = AppUpdatePreferences(),
    updateStatus: UpdateUiStatus = UpdateUiStatus.Idle,
    onAutoUpdateCheckChanged: (Boolean) -> Unit = {},
    onCheckForUpdates: () -> Unit = {},
    onUpdateNow: () -> Unit = {},
    onInstallPreparedUpdate: () -> Unit = {},
    onCancelUpdateDownload: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var activeTab by remember(initialTab) { mutableStateOf(initialTab) }

    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLow
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .then(
                    if (activeTab == SettingsTab.THEME_GALLERY) {
                        Modifier.fillMaxHeight(0.92f)
                    } else {
                        Modifier
                    }
                )
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 20.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = if (activeTab == SettingsTab.THEME_GALLERY) {
                        "Theme Gallery"
                    } else {
                        stringResource(R.string.settings_title)
                    },
                    style = MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface
                )

                Surface(
                    color = MaterialTheme.colorScheme.primaryContainer,
                    shape = RoundedCornerShape(12.dp)
                ) {
                    Text(
                        text = chatAppearance.themePreset.displayName,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp)
                    )
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Section switcher: General vs Theme Gallery
            SingleChoiceSegmentedButtonRow(modifier = Modifier.fillMaxWidth()) {
                SegmentedButton(
                    selected = activeTab == SettingsTab.GENERAL,
                    onClick = { activeTab = SettingsTab.GENERAL },
                    shape = SegmentedButtonDefaults.itemShape(index = 0, count = 2),
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.Tune,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("settings_tab_general")
                ) {
                    Text("General")
                }

                SegmentedButton(
                    selected = activeTab == SettingsTab.THEME_GALLERY,
                    onClick = { activeTab = SettingsTab.THEME_GALLERY },
                    shape = SegmentedButtonDefaults.itemShape(index = 1, count = 2),
                    icon = {
                        Icon(
                            imageVector = Icons.Outlined.Palette,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                    },
                    modifier = Modifier.testTag("settings_tab_theme_gallery")
                ) {
                    Text("Theme Gallery")
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Mode selector stays accessible regardless of tab so Light/Dark/System always works seamlessly
            val themeOptions = listOf(
                Triple(ThemeMode.SYSTEM, "System", Icons.Rounded.PhoneAndroid),
                Triple(ThemeMode.LIGHT, "Light", Icons.Rounded.LightMode),
                Triple(ThemeMode.DARK, "Dark", Icons.Rounded.DarkMode)
            )

            SingleChoiceSegmentedButtonRow(
                modifier = Modifier.fillMaxWidth()
            ) {
                themeOptions.forEachIndexed { index, (mode, label, icon) ->
                    SegmentedButton(
                        selected = themeMode == mode,
                        onClick = { onThemeModeSelected(mode) },
                        shape = SegmentedButtonDefaults.itemShape(
                            index = index,
                            count = themeOptions.size
                        ),
                        icon = {
                            Icon(
                                imageVector = icon,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                        },
                        modifier = Modifier.testTag("theme_option_${mode.name.lowercase()}")
                    ) {
                        Text(label)
                    }
                }
            }

            Spacer(modifier = Modifier.height(14.dp))

            if (activeTab == SettingsTab.THEME_GALLERY) {
                ThemeGalleryContent(
                    savedAppearance = chatAppearance,
                    themeMode = themeMode,
                    onApplyAppearance = onApplyChatAppearance,
                    modifier = Modifier.weight(1f)
                )
            } else {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState())
                ) {
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(20.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Image(
                                painter = painterResource(id = R.drawable.dauson_sms_logo),
                                contentDescription = stringResource(R.string.dauson_logo_cd),
                                contentScale = ContentScale.Fit,
                                modifier = Modifier
                                    .size(50.dp)
                                    .clip(CircleShape)
                                    .testTag("settings_brand_logo")
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "Official Offline Messaging",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Image(
                                painter = painterResource(id = R.drawable.dauson_portrait_circle),
                                contentDescription = stringResource(R.string.dauson_portrait_cd),
                                contentScale = ContentScale.Crop,
                                modifier = Modifier
                                    .size(48.dp)
                                    .clip(CircleShape)
                                    .border(2.dp, MaterialTheme.colorScheme.primary, CircleShape)
                                    .testTag("settings_brand_portrait")
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    // Quick Entry Card to Theme Gallery & Bubble Studio
                    val isDark = when (themeMode) {
                        ThemeMode.SYSTEM -> isSystemInDarkTheme()
                        ThemeMode.LIGHT -> false
                        ThemeMode.DARK -> true
                    }
                    val (swatchPrimary, swatchSecondary) = remember(chatAppearance.themePreset, isDark) {
                        ThemeCatalog.swatchPreview(chatAppearance.themePreset, isDark)
                    }

                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        shape = RoundedCornerShape(18.dp),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(18.dp))
                            .clickable { activeTab = SettingsTab.THEME_GALLERY }
                            .testTag("open_theme_gallery_card")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(38.dp)
                                    .clip(CircleShape)
                                    .background(Brush.linearGradient(listOf(swatchPrimary, swatchSecondary))),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = Icons.Outlined.Palette,
                                    contentDescription = null,
                                    tint = androidx.compose.ui.graphics.Color.White,
                                    modifier = Modifier.size(20.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Chat Themes & Bubbles",
                                    style = MaterialTheme.typography.titleSmall,
                                    color = MaterialTheme.colorScheme.onSurface
                                )
                                Text(
                                    text = "${chatAppearance.themePreset.displayName} · ${chatAppearance.bubbleStyle.displayName} · ${chatAppearance.safeCornerRadiusDp}dp",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                            Icon(
                                imageVector = Icons.AutoMirrored.Rounded.KeyboardArrowRight,
                                contentDescription = "Open Theme Gallery",
                                tint = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(18.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(16.dp))

                    Text(
                        text = "Messaging & Permissions",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    SettingsStatusRow(
                        icon = Icons.Rounded.Sms,
                        title = "Default SMS App",
                        subtitle = if (permissions.isDefaultSmsApp) {
                            "Dauson SMS is your default messaging app"
                        } else {
                            "Required to delete messages & mark read"
                        },
                        isGranted = permissions.isDefaultSmsApp,
                        actionLabel = "Enable",
                        actionTag = "settings_set_default_sms",
                        onActionClick = onRequestDefaultSms
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    SettingsStatusRow(
                        icon = Icons.Rounded.Security,
                        title = "SMS Access",
                        subtitle = if (permissions.hasCoreSmsPermissions) {
                            "Read, send, and receive SMS granted"
                        } else {
                            "Required for offline SMS messaging"
                        },
                        isGranted = permissions.hasCoreSmsPermissions,
                        actionLabel = "Grant",
                        actionTag = "settings_grant_sms",
                        onActionClick = onRequestSmsPermissions
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    SettingsStatusRow(
                        icon = Icons.Rounded.NotificationsActive,
                        title = "Message Notifications",
                        subtitle = if (permissions.hasPostNotifications) {
                            "Incoming message alerts enabled"
                        } else {
                            "Allow alerts when new messages arrive"
                        },
                        isGranted = permissions.hasPostNotifications,
                        actionLabel = "Allow",
                        actionTag = "settings_grant_notifications",
                        onActionClick = onRequestNotificationPermission
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    SettingsStatusRow(
                        icon = Icons.Rounded.PermContactCalendar,
                        title = "Contacts Access",
                        subtitle = if (permissions.hasReadContacts) {
                            "Showing saved contact names & photos"
                        } else {
                            "Optional · Enable to resolve contact names"
                        },
                        isGranted = permissions.hasReadContacts,
                        actionLabel = "Allow",
                        actionTag = "settings_grant_contacts",
                        onActionClick = onRequestContactsPermission
                    )

                    Spacer(modifier = Modifier.height(8.dp))

                    SettingsStatusRow(
                        icon = Icons.Rounded.SimCard,
                        title = "Dual-SIM & Signal Info",
                        subtitle = if (permissions.hasReadPhoneState) {
                            "SIM selection & network checks active"
                        } else {
                            "Optional · Enable for multi-SIM selection"
                        },
                        isGranted = permissions.hasReadPhoneState,
                        actionLabel = "Allow",
                        actionTag = "settings_grant_phone_state",
                        onActionClick = onRequestPhoneStatePermission
                    )

                    Spacer(modifier = Modifier.height(16.dp))
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                    Spacer(modifier = Modifier.height(16.dp))

                    SettingsAppUpdateSection(
                        installedAppInfo = installedAppInfo,
                        updatePreferences = updatePreferences,
                        updateStatus = updateStatus,
                        onAutoCheckChanged = onAutoUpdateCheckChanged,
                        onCheckForUpdates = onCheckForUpdates,
                        onUpdateNow = onUpdateNow,
                        onInstallPrepared = onInstallPreparedUpdate,
                        onCancelDownload = onCancelUpdateDownload
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Surface(
                        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                        shape = RoundedCornerShape(16.dp),
                        modifier = Modifier.fillMaxWidth()
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.WifiOff,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(20.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = "Offline Native Mode · Works without Wi-Fi or mobile data. Requires an active SIM card, cellular signal, and carrier SMS service.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingsStatusRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    title: String,
    subtitle: String,
    isGranted: Boolean,
    actionLabel: String,
    actionTag: String,
    onActionClick: () -> Unit
) {
    Surface(
        color = MaterialTheme.colorScheme.surfaceContainer,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.weight(1f)
            ) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = title,
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            if (isGranted) {
                Icon(
                    imageVector = Icons.Rounded.CheckCircle,
                    contentDescription = "Active",
                    tint = MaterialTheme.colorScheme.primary
                )
            } else {
                FilledTonalButton(
                    onClick = onActionClick,
                    modifier = Modifier.testTag(actionTag)
                ) {
                    Text(actionLabel)
                }
            }
        }
    }
}
