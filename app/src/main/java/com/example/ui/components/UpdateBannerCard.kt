package com.example.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.example.data.update.UpdateUiState
import kotlin.math.roundToInt

@Composable
fun InboxUpdateCard(
    updateState: UpdateUiState,
    onUpdateNow: () -> Unit,
    onLater: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallDownloaded: () -> Unit,
    onRetry: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    when (updateState) {
        is UpdateUiState.Available -> {
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.65f),
                shape = RoundedCornerShape(20.dp),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inbox_update_available_card")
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
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = "Update Available",
                                tint = MaterialTheme.colorScheme.onPrimary,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Available",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onPrimaryContainer
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = "Version ${updateState.release.versionName} is available (Current: v${updateState.installedVersionName}).",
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
                            onClick = onLater,
                            modifier = Modifier.testTag("update_later_button")
                        ) {
                            Text("Later")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onUpdateNow,
                            modifier = Modifier.testTag("update_now_button")
                        ) {
                            Text("Update Now")
                        }
                    }
                }
            }
        }

        is UpdateUiState.Downloading -> {
            Surface(
                color = MaterialTheme.colorScheme.surfaceContainerHigh,
                shape = RoundedCornerShape(20.dp),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inbox_update_downloading_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Downloading Update",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Downloading Dauson SMS v${updateState.release.versionName}",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = formatProgressLabel(
                                    progress = updateState.progress,
                                    downloadedBytes = updateState.bytesDownloaded,
                                    totalBytes = updateState.totalBytes
                                ),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val fraction = updateState.progress
                    if (fraction != null) {
                        LinearProgressIndicator(
                            progress = { fraction.coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }

                    Spacer(modifier = Modifier.height(6.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onCancelDownload,
                            modifier = Modifier.testTag("update_cancel_button")
                        ) {
                            Text("Cancel")
                        }
                    }
                }
            }
        }

        is UpdateUiState.ReadyToInstall -> {
            Surface(
                color = MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.75f),
                shape = RoundedCornerShape(20.dp),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inbox_update_ready_card")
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
                                imageVector = Icons.Rounded.InstallMobile,
                                contentDescription = "Install Update",
                                tint = MaterialTheme.colorScheme.onSecondary,
                                modifier = Modifier.padding(8.dp)
                            )
                        }
                        Spacer(modifier = Modifier.width(12.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (updateState.needsPermissionGrant) {
                                    "Allow Install Permission"
                                } else {
                                    "Ready to Install v${updateState.release.versionName}"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSecondaryContainer
                            )
                            Spacer(modifier = Modifier.height(2.dp))
                            Text(
                                text = if (updateState.needsPermissionGrant) {
                                    "Enable \"Install unknown apps\" for Dauson SMS, then approve the update."
                                } else {
                                    "Your messages and settings will be preserved."
                                },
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
                            onClick = onLater,
                            modifier = Modifier.testTag("update_later_button")
                        ) {
                            Text("Later")
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        FilledTonalButton(
                            onClick = onInstallDownloaded,
                            modifier = Modifier.testTag("update_install_button")
                        ) {
                            Text(if (updateState.needsPermissionGrant) "Allow & Install" else "Install")
                        }
                    }
                }
            }
        }

        is UpdateUiState.Error -> {
            if (!updateState.visibleInInbox) return
            Surface(
                color = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f),
                shape = RoundedCornerShape(20.dp),
                modifier = modifier
                    .fillMaxWidth()
                    .testTag("inbox_update_error_card")
            ) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Update Error",
                            tint = MaterialTheme.colorScheme.onErrorContainer,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Couldn't Complete",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = updateState.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer.copy(alpha = 0.9f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        TextButton(
                            onClick = onDismissError,
                            modifier = Modifier.testTag("update_error_dismiss_button")
                        ) {
                            Text("Dismiss")
                        }
                        if (updateState.release != null) {
                            Spacer(modifier = Modifier.width(8.dp))
                            FilledTonalButton(
                                onClick = onRetry,
                                modifier = Modifier.testTag("update_retry_button")
                            ) {
                                Text("Retry")
                            }
                        }
                    }
                }
            }
        }

        UpdateUiState.Hidden,
        UpdateUiState.Checking,
        is UpdateUiState.UpToDate -> Unit
    }
}

@Composable
fun SettingsUpdateRow(
    installedVersionName: String,
    updateState: UpdateUiState,
    onCheckForUpdates: () -> Unit,
    onUpdateNow: () -> Unit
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
                    imageVector = if (updateState is UpdateUiState.UpToDate) {
                        Icons.Rounded.CheckCircle
                    } else {
                        Icons.Rounded.SystemUpdate
                    },
                    contentDescription = "App Updates",
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(22.dp)
                )
                Spacer(modifier = Modifier.width(12.dp))
                Column {
                    Text(
                        text = "App Updates",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    val subtitle = when (updateState) {
                        UpdateUiState.Checking -> "Checking GitHub Releases..."
                        is UpdateUiState.Available -> "Version ${updateState.release.versionName} available"
                        is UpdateUiState.Downloading -> {
                            val pct = updateState.progress?.let { "${(it * 100).roundToInt()}%" } ?: ""
                            "Downloading v${updateState.release.versionName} $pct".trim()
                        }
                        is UpdateUiState.ReadyToInstall -> "v${updateState.release.versionName} ready to install"
                        is UpdateUiState.UpToDate -> "Up to date (v$installedVersionName)"
                        is UpdateUiState.Error -> updateState.message
                        UpdateUiState.Hidden -> "Installed version: v$installedVersionName"
                    }
                    Text(
                        text = subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }

            Spacer(modifier = Modifier.width(10.dp))

            when (updateState) {
                UpdateUiState.Checking -> {
                    CircularProgressIndicator(
                        modifier = Modifier.size(24.dp),
                        strokeWidth = 2.5.dp
                    )
                }
                is UpdateUiState.Available -> {
                    FilledTonalButton(
                        onClick = onUpdateNow,
                        modifier = Modifier.testTag("settings_update_now_button")
                    ) {
                        Text("Update")
                    }
                }
                is UpdateUiState.Downloading -> Unit
                else -> {
                    FilledTonalButton(
                        onClick = onCheckForUpdates,
                        modifier = Modifier.testTag("settings_check_updates_button")
                    ) {
                        Text("Check")
                    }
                }
            }
        }
    }
}

private fun formatProgressLabel(
    progress: Float?,
    downloadedBytes: Long,
    totalBytes: Long
): String {
    val downloadedMb = downloadedBytes / (1024f * 1024f)
    return if (progress != null && totalBytes > 0L) {
        val totalMb = totalBytes / (1024f * 1024f)
        val pct = (progress * 100f).roundToInt().coerceIn(0, 100)
        "$pct% · ${"%.1f".format(downloadedMb)} / ${"%.1f".format(totalMb)} MB"
    } else {
        "${"%.1f".format(downloadedMb)} MB downloaded"
    }
}
