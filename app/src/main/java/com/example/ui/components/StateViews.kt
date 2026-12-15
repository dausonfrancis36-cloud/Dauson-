package com.example.ui.components

import android.os.Build
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.NotificationsOff
import androidx.compose.material.icons.rounded.AirplanemodeActive
import androidx.compose.material.icons.rounded.Lock
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Schedule
import androidx.compose.material.icons.rounded.SimCardAlert
import androidx.compose.material.icons.rounded.Sms
import androidx.compose.material.icons.rounded.SignalCellularOff
import androidx.compose.material.icons.rounded.WarningAmber
import androidx.compose.material.icons.rounded.WifiOff
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.example.R
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.MuteDurationOption

@Composable
fun EmptyStateView(
    title: String,
    subtitle: String,
    actionLabel: String? = null,
    onActionClick: (() -> Unit)? = null,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 28.dp, vertical = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = RoundedCornerShape(28.dp),
            tonalElevation = 2.dp,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            modifier = Modifier.widthIn(max = 260.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.img_sms_empty_1796384592260),
                contentDescription = title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(175.dp)
                    .clip(RoundedCornerShape(28.dp))
            )
        }

        Spacer(modifier = Modifier.height(22.dp))

        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = subtitle,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 320.dp)
        )

        if (actionLabel != null && onActionClick != null) {
            Spacer(modifier = Modifier.height(20.dp))
            FilledTonalButton(
                onClick = onActionClick,
                modifier = Modifier.testTag("empty_state_action")
            ) {
                Text(actionLabel)
            }
        }
    }
}

@Composable
fun PermissionGateView(
    isDefaultSmsApp: Boolean,
    onRequestPermissions: () -> Unit,
    onRequestDefaultSms: () -> Unit,
    onOpenSettings: () -> Unit,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 28.dp, vertical = 20.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        Surface(
            shape = CircleShape,
            tonalElevation = 3.dp,
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            border = BorderStroke(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)),
            modifier = Modifier.size(132.dp)
        ) {
            Image(
                painter = painterResource(id = R.drawable.dauson_sms_logo),
                contentDescription = stringResource(R.string.dauson_logo_cd),
                contentScale = ContentScale.Fit,
                modifier = Modifier
                    .padding(6.dp)
                    .clip(CircleShape)
            )
        }

        Spacer(modifier = Modifier.height(20.dp))

        Text(
            text = stringResource(R.string.permissions_title),
            style = MaterialTheme.typography.headlineSmall,
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center
        )

        Spacer(modifier = Modifier.height(8.dp))

        Text(
            text = stringResource(R.string.permissions_subtitle),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 350.dp)
        )

        Spacer(modifier = Modifier.height(16.dp))

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainerLow,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.widthIn(max = 350.dp)
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Icon(
                        imageVector = Icons.Rounded.WifiOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.size(18.dp)
                    )
                    Spacer(modifier = Modifier.width(10.dp))
                    Text(
                        text = "Works offline without Wi-Fi or mobile data (requires active SIM card & cellular signal).",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                }
                Text(
                    text = "Android ${Build.VERSION.RELEASE} · Default SMS status: ${if (isDefaultSmsApp) "Active" else "Not set"}",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }

        Spacer(modifier = Modifier.height(20.dp))

        Button(
            onClick = onRequestPermissions,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 300.dp)
                .height(50.dp)
                .testTag("grant_permissions_button")
        ) {
            Icon(
                imageVector = Icons.Rounded.Lock,
                contentDescription = null,
                modifier = Modifier.size(18.dp)
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(stringResource(R.string.grant_permissions))
        }

        if (!isDefaultSmsApp) {
            Spacer(modifier = Modifier.height(10.dp))
            FilledTonalButton(
                onClick = onRequestDefaultSms,
                modifier = Modifier
                    .fillMaxWidth()
                    .widthIn(max = 300.dp)
                    .height(48.dp)
                    .testTag("onboarding_default_sms_button")
            ) {
                Text(stringResource(R.string.set_default))
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        OutlinedButton(
            onClick = onOpenSettings,
            modifier = Modifier
                .fillMaxWidth()
                .widthIn(max = 300.dp)
                .height(48.dp)
                .testTag("open_app_settings_button")
        ) {
            Text(stringResource(R.string.open_settings))
        }
    }
}

@Composable
fun DefaultSmsBanner(
    onSetDefaultClick: () -> Unit,
    onDismissClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = MaterialTheme.colorScheme.primary,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.Sms,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.default_sms_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.default_sms_banner_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onDismissClick,
                    modifier = Modifier.testTag("dismiss_default_sms_banner")
                ) {
                    Text(stringResource(R.string.dismiss))
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onSetDefaultClick,
                    modifier = Modifier.testTag("set_default_sms_button")
                ) {
                    Text(stringResource(R.string.set_default))
                }
            }
        }
    }
}

@Composable
fun NotificationPermissionBanner(
    onAllowClick: () -> Unit,
    onDismissClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Surface(
        color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.7f),
        shape = RoundedCornerShape(20.dp),
        modifier = modifier
            .fillMaxWidth()
            .testTag("notification_permission_banner")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 14.dp)
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Surface(
                    color = MaterialTheme.colorScheme.secondary,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.size(36.dp)
                ) {
                    Icon(
                        imageVector = Icons.Rounded.NotificationsActive,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondary,
                        modifier = Modifier.padding(8.dp)
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = stringResource(R.string.notification_banner_title),
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = stringResource(R.string.notification_banner_body),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.85f)
                    )
                }
            }
            Spacer(modifier = Modifier.height(10.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End
            ) {
                TextButton(
                    onClick = onDismissClick,
                    modifier = Modifier.testTag("dismiss_notification_banner")
                ) {
                    Text(stringResource(R.string.dismiss))
                }
                Spacer(modifier = Modifier.width(8.dp))
                FilledTonalButton(
                    onClick = onAllowClick,
                    modifier = Modifier.testTag("allow_notifications_button")
                ) {
                    Text(stringResource(R.string.allow_notifications))
                }
            }
        }
    }
}

@Composable
fun CellularWarningBanner(
    cellularStatus: CellularStatus,
    modifier: Modifier = Modifier
) {
    val message = cellularStatus.statusMessage ?: return
    val icon = when (cellularStatus.readiness) {
        CellularReadiness.AIRPLANE_MODE_ON -> Icons.Rounded.AirplanemodeActive
        CellularReadiness.NO_SIM_CARD, CellularReadiness.SIM_LOCKED -> Icons.Rounded.SimCardAlert
        CellularReadiness.NO_CELLULAR_SIGNAL -> Icons.Rounded.SignalCellularOff
        CellularReadiness.NO_TELEPHONY_HARDWARE -> Icons.Rounded.WarningAmber
        CellularReadiness.READY -> return
    }

    Surface(
        color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.75f),
        shape = RoundedCornerShape(16.dp),
        modifier = modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier.size(20.dp)
            )
            Spacer(modifier = Modifier.width(10.dp))
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer
            )
        }
    }
}

@Composable
fun DeleteConversationDialog(
    conversationTitle: String,
    selectedCount: Int = 1,
    isDefaultSmsApp: Boolean = true,
    onConfirm: () -> Unit,
    onRequestDefaultSms: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val isBulk = selectedCount > 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    !isDefaultSmsApp -> "Default SMS app required"
                    isBulk -> "Delete $selectedCount conversations?"
                    else -> "Delete conversation?"
                },
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Text(
                text = when {
                    !isDefaultSmsApp ->
                        "Android restricts permanent SMS and MMS deletion to your active Default SMS app. Set Dauson SMS as default to delete ${if (isBulk) "these $selectedCount conversations" else "your conversation with $conversationTitle"} from this device."
                    isBulk ->
                        "This will permanently delete all SMS and MMS messages in the $selectedCount selected conversations from your device. This cannot be undone."
                    else ->
                        "This will permanently delete all SMS and MMS messages in your conversation with $conversationTitle from your device. This cannot be undone."
                },
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            if (isDefaultSmsApp) {
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_conversation")
                ) {
                    Text(if (isBulk) "Delete ($selectedCount)" else "Delete")
                }
            } else {
                Button(
                    onClick = {
                        onDismiss()
                        onRequestDefaultSms()
                    },
                    modifier = Modifier.testTag("request_default_sms_for_delete")
                ) {
                    Text(stringResource(R.string.set_default))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_delete_conversation")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun DeleteMessagesDialog(
    selectedCount: Int,
    isDefaultSmsApp: Boolean,
    hasLocalOnlyOnly: Boolean = false,
    onConfirm: () -> Unit,
    onRequestDefaultSms: () -> Unit = {},
    onDismiss: () -> Unit
) {
    val canProceed = isDefaultSmsApp || hasLocalOnlyOnly
    val isBulk = selectedCount > 1
    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                text = when {
                    !canProceed -> "Default SMS app required"
                    isBulk -> "Delete $selectedCount messages?"
                    else -> "Delete 1 message?"
                },
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Text(
                text = when {
                    !canProceed ->
                        "Android restricts permanent SMS and MMS deletion to your active Default SMS app. Set Dauson SMS as default to delete ${if (isBulk) "these $selectedCount selected messages" else "this message"} from this device."
                    isBulk ->
                        "Only the $selectedCount selected messages will be permanently removed from this device. Unselected messages in this conversation will remain untouched."
                    else ->
                        "Only this selected message will be permanently removed from this device. Unselected messages in this conversation will remain untouched."
                },
                style = MaterialTheme.typography.bodyMedium
            )
        },
        confirmButton = {
            if (canProceed) {
                Button(
                    onClick = onConfirm,
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError
                    ),
                    modifier = Modifier.testTag("confirm_delete_messages")
                ) {
                    Text(if (isBulk) "Delete ($selectedCount)" else "Delete")
                }
            } else {
                Button(
                    onClick = {
                        onDismiss()
                        onRequestDefaultSms()
                    },
                    modifier = Modifier.testTag("request_default_sms_for_message_delete")
                ) {
                    Text(stringResource(R.string.set_default))
                }
            }
        },
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_delete_messages")
            ) {
                Text("Cancel")
            }
        }
    )
}

@Composable
fun MuteConversationDialog(
    title: String,
    onSelectDuration: (MuteDurationOption) -> Unit,
    onDismiss: () -> Unit
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        icon = {
            Icon(
                imageVector = Icons.Outlined.NotificationsOff,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary
            )
        },
        title = {
            Text(
                text = "Mute notifications",
                style = MaterialTheme.typography.titleLarge
            )
        },
        text = {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Text(
                    text = "Suppress incoming notifications for $title only. Other conversations continue notifying normally.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 6.dp)
                )
                MuteDurationOption.entries.forEach { option ->
                    Surface(
                        color = MaterialTheme.colorScheme.surfaceContainerHigh,
                        shape = RoundedCornerShape(14.dp),
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(min = 48.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable { onSelectDuration(option) }
                            .testTag("mute_option_${option.name.lowercase()}")
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 14.dp, vertical = 12.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Schedule,
                                contentDescription = null,
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Text(
                                text = option.label,
                                style = MaterialTheme.typography.bodyLarge.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {},
        dismissButton = {
            TextButton(
                onClick = onDismiss,
                modifier = Modifier.testTag("cancel_mute_dialog")
            ) {
                Text("Cancel")
            }
        }
    )
}
