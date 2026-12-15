package com.example.ui.components

import androidx.compose.foundation.BorderStroke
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
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material.icons.rounded.VerifiedUser
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.data.update.AppUpdateManager
import com.example.domain.model.AppUpdatePreferences
import com.example.domain.model.InstalledAppInfo
import com.example.domain.model.UpdateUiStatus
import java.text.DateFormat
import java.util.Date
import java.util.Locale

@Composable
fun InboxUpdateCard(
    status: UpdateUiStatus,
    installedVersionName: String,
    onUpdateNow: () -> Unit,
    onLater: () -> Unit,
    onCancelDownload: () -> Unit,
    onInstallPrepared: () -> Unit,
    onDismissError: () -> Unit,
    modifier: Modifier = Modifier
) {
    val shouldRender = when (status) {
        is UpdateUiStatus.UpdateAvailable -> !status.dismissedForNow
        is UpdateUiStatus.Downloading -> true
        is UpdateUiStatus.Verifying -> true
        is UpdateUiStatus.ReadyToInstall -> true
        is UpdateUiStatus.InstallerLaunched -> true
        is UpdateUiStatus.Failed -> status.release != null
        else -> false
    }
    if (!shouldRender) return

    val isError = status is UpdateUiStatus.Failed
    val containerColor = if (isError) {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.8f)
    } else {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.45f)
    }
    val borderColor = if (isError) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.4f)
    } else {
        MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
    }

    Surface(
        color = containerColor,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, borderColor),
        modifier = modifier
            .fillMaxWidth()
            .testTag("inbox_update_card")
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp)
        ) {
            when (status) {
                is UpdateUiStatus.UpdateAvailable -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "Update available",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(24.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Available",
                                style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Latest: v${status.release.versionName} · Current: v$installedVersionName",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    Text(
                        text = status.release.releaseNotes,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        TextButton(
                            onClick = onLater,
                            modifier = Modifier.testTag("inbox_update_later_button")
                        ) {
                            Text("Later")
                        }
                        Button(
                            onClick = onUpdateNow,
                            modifier = Modifier.testTag("inbox_update_now_button")
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.Download,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Update Now")
                        }
                    }
                }

                is UpdateUiStatus.Downloading -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = "Downloading update",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            val pctText = status.progressPercent?.let { " ($it%)" }.orEmpty()
                            Text(
                                text = "Downloading Dauson SMS v${status.release.versionName}$pctText",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            val sizeSummary = formatDownloadBytes(status.bytesDownloaded, status.totalBytes)
                            if (sizeSummary.isNotBlank()) {
                                Text(
                                    text = sizeSummary,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        TextButton(
                            onClick = onCancelDownload,
                            modifier = Modifier.testTag("inbox_update_cancel_button")
                        ) {
                            Text("Cancel")
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    val pct = status.progressPercent
                    if (pct != null) {
                        LinearProgressIndicator(
                            progress = { (pct / 100f).coerceIn(0f, 1f) },
                            modifier = Modifier.fillMaxWidth()
                        )
                    } else {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                    }
                }

                is UpdateUiStatus.Verifying -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        CircularProgressIndicator(
                            strokeWidth = 2.5.dp,
                            modifier = Modifier.size(20.dp)
                        )
                        Spacer(modifier = Modifier.width(12.dp))
                        Column {
                            Text(
                                text = "Verifying update package",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Checking APK integrity and signing certificate...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }

                is UpdateUiStatus.ReadyToInstall -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.VerifiedUser,
                            contentDescription = "Verified update ready",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = if (status.permissionRequired) {
                                    "Allow Install Permission"
                                } else {
                                    "Update Ready to Install"
                                },
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = if (status.permissionRequired) {
                                    "Enable \"Install unknown apps\" for Dauson SMS to install v${status.release.versionName}."
                                } else {
                                    "v${status.release.versionName} verified. Messages, contacts, and settings stay intact."
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        Button(
                            onClick = onInstallPrepared,
                            modifier = Modifier.testTag("inbox_update_install_button")
                        ) {
                            Text(if (status.permissionRequired) "Allow & Install" else "Install Update")
                        }
                    }
                }

                is UpdateUiStatus.InstallerLaunched -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = "System installer opened",
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Confirm Installation",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onSurface
                            )
                            Text(
                                text = "Tap Update in the Android installer prompt to complete v${status.release.versionName}.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.End
                    ) {
                        OutlinedButton(
                            onClick = onInstallPrepared,
                            modifier = Modifier.testTag("inbox_update_reopen_button")
                        ) {
                            Text("Reopen Installer")
                        }
                    }
                }

                is UpdateUiStatus.Failed -> {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(
                            imageVector = Icons.Rounded.ErrorOutline,
                            contentDescription = "Update error",
                            tint = MaterialTheme.colorScheme.error,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Update Interrupted",
                                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.SemiBold),
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                            Text(
                                text = status.message,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onErrorContainer
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)
                    ) {
                        TextButton(
                            onClick = onDismissError,
                            modifier = Modifier.testTag("inbox_update_dismiss_error_button")
                        ) {
                            Text("Dismiss")
                        }
                        if (status.canRetryDownload && status.release != null) {
                            FilledTonalButton(
                                onClick = onUpdateNow,
                                modifier = Modifier.testTag("inbox_update_retry_button")
                            ) {
                                Text("Retry")
                            }
                        } else if (status.release != null) {
                            FilledTonalButton(
                                onClick = onInstallPrepared,
                                modifier = Modifier.testTag("inbox_update_retry_button")
                            ) {
                                Text("Install Update")
                            }
                        }
                    }
                }

                else -> Unit
            }
        }
    }
}

@Composable
fun SettingsAppUpdateSection(
    installedAppInfo: InstalledAppInfo?,
    updatePreferences: AppUpdatePreferences,
    updateStatus: UpdateUiStatus,
    onAutoCheckChanged: (Boolean) -> Unit,
    onCheckForUpdates: () -> Unit,
    onUpdateNow: () -> Unit,
    onInstallPrepared: () -> Unit,
    onCancelDownload: () -> Unit,
    modifier: Modifier = Modifier
) {
    val installedVersionName = installedAppInfo?.versionName ?: "1.0"
    val installedVersionCode = installedAppInfo?.versionCode ?: 1L
    val lastCheckedText = remember(updatePreferences.lastCheckedAtMillis) {
        if (updatePreferences.lastCheckedAtMillis <= 0L) {
            "Not checked yet"
        } else {
            DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT, Locale.getDefault())
                .format(Date(updatePreferences.lastCheckedAtMillis))
        }
    }

    val isBusy = updateStatus is UpdateUiStatus.Checking ||
        updateStatus is UpdateUiStatus.Downloading ||
        updateStatus is UpdateUiStatus.Verifying

    Column(modifier = modifier.fillMaxWidth()) {
        Text(
            text = "App Updates",
            style = MaterialTheme.typography.labelLarge,
            color = MaterialTheme.colorScheme.primary
        )

        Spacer(modifier = Modifier.height(10.dp))

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(18.dp),
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("settings_app_update_card")
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp)
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        modifier = Modifier.weight(1f)
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.SystemUpdate,
                            contentDescription = null,
                            tint = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.size(22.dp)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        Column {
                            Text(
                                text = "Current version: v$installedVersionName (Build $installedVersionCode)",
                                style = MaterialTheme.typography.titleSmall,
                                color = MaterialTheme.colorScheme.onSurface,
                                modifier = Modifier.testTag("settings_current_version")
                            )
                            Text(
                                text = "Last checked: $lastCheckedText",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("settings_last_checked")
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                when (updateStatus) {
                    is UpdateUiStatus.Checking -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            CircularProgressIndicator(
                                strokeWidth = 2.dp,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Checking GitHub Releases for updates...",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.testTag("settings_update_status_text")
                            )
                        }
                    }

                    is UpdateUiStatus.UpToDate -> {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(
                                imageVector = Icons.Rounded.CheckCircle,
                                contentDescription = "Up to date",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = updateStatus.message,
                                style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                                color = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.testTag("settings_update_status_text")
                            )
                        }
                    }

                    is UpdateUiStatus.UpdateAvailable -> {
                        Text(
                            text = "New version available: v${updateStatus.release.versionName} (Build ${updateStatus.release.versionCode})",
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = updateStatus.release.releaseNotes,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    is UpdateUiStatus.Downloading -> {
                        val pct = updateStatus.progressPercent
                        val pctText = pct?.let { " ($it%)" }.orEmpty()
                        Text(
                            text = "Downloading v${updateStatus.release.versionName}$pctText...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                        Spacer(modifier = Modifier.height(6.dp))
                        if (pct != null) {
                            LinearProgressIndicator(
                                progress = { (pct / 100f).coerceIn(0f, 1f) },
                                modifier = Modifier.fillMaxWidth()
                            )
                        } else {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }
                    }

                    is UpdateUiStatus.Verifying -> {
                        Text(
                            text = "Verifying APK integrity and signing certificate...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                    }

                    is UpdateUiStatus.ReadyToInstall -> {
                        Text(
                            text = if (updateStatus.permissionRequired) {
                                "v${updateStatus.release.versionName} downloaded. Allow \"Install unknown apps\" to continue."
                            } else {
                                "v${updateStatus.release.versionName} verified and ready to install."
                            },
                            style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.Medium),
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                    }

                    is UpdateUiStatus.InstallerLaunched -> {
                        Text(
                            text = "Android installer opened for v${updateStatus.release.versionName}.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.primary,
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                    }

                    is UpdateUiStatus.Failed -> {
                        Text(
                            text = updateStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error,
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                    }

                    is UpdateUiStatus.Idle -> {
                        val checkedAndCurrent = updatePreferences.lastCheckedAtMillis > 0L &&
                            (installedAppInfo == null ||
                                updatePreferences.latestKnownVersionCode <= installedAppInfo.versionCode)
                        Text(
                            text = if (checkedAndCurrent) {
                                AppUpdateManager.UP_TO_DATE_MESSAGE
                            } else {
                                "Updates install securely from official GitHub Releases without deleting messages or settings."
                            },
                            style = MaterialTheme.typography.bodySmall,
                            color = if (checkedAndCurrent) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurfaceVariant
                            },
                            modifier = Modifier.testTag("settings_update_status_text")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    when (updateStatus) {
                        is UpdateUiStatus.UpdateAvailable -> {
                            OutlinedButton(
                                onClick = onCheckForUpdates,
                                modifier = Modifier.testTag("settings_check_updates_button")
                            ) {
                                Text("Recheck")
                            }
                            Button(
                                onClick = onUpdateNow,
                                modifier = Modifier.testTag("settings_update_now_button")
                            ) {
                                Text("Update Now")
                            }
                        }

                        is UpdateUiStatus.Downloading -> {
                            OutlinedButton(
                                onClick = onCancelDownload,
                                modifier = Modifier.testTag("settings_cancel_download_button")
                            ) {
                                Text("Cancel")
                            }
                        }

                        is UpdateUiStatus.ReadyToInstall,
                        is UpdateUiStatus.InstallerLaunched -> {
                            Button(
                                onClick = onInstallPrepared,
                                modifier = Modifier.testTag("settings_install_update_button")
                            ) {
                                Text(
                                    if (updateStatus is UpdateUiStatus.ReadyToInstall && updateStatus.permissionRequired) {
                                        "Allow & Install"
                                    } else {
                                        "Install Update"
                                    }
                                )
                            }
                        }

                        is UpdateUiStatus.Failed -> {
                            OutlinedButton(
                                onClick = onCheckForUpdates,
                                modifier = Modifier.testTag("settings_check_updates_button")
                            ) {
                                Text("Check for Updates")
                            }
                            if (updateStatus.release != null) {
                                Button(
                                    onClick = if (updateStatus.canRetryDownload) onUpdateNow else onInstallPrepared,
                                    modifier = Modifier.testTag("settings_retry_update_button")
                                ) {
                                    Text("Retry")
                                }
                            }
                        }

                        else -> {
                            FilledTonalButton(
                                onClick = onCheckForUpdates,
                                enabled = !isBusy,
                                modifier = Modifier.testTag("settings_check_updates_button")
                            ) {
                                Icon(
                                    imageVector = Icons.Rounded.Refresh,
                                    contentDescription = null,
                                    modifier = Modifier.size(18.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(if (isBusy) "Checking..." else "Check for Updates")
                            }
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        Surface(
            color = MaterialTheme.colorScheme.surfaceContainer,
            shape = RoundedCornerShape(16.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Automatic update checks",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Text(
                        text = "Quietly check GitHub Releases for newer stable builds",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
                Spacer(modifier = Modifier.width(12.dp))
                Switch(
                    checked = updatePreferences.autoCheckEnabled,
                    onCheckedChange = onAutoCheckChanged,
                    modifier = Modifier.testTag("settings_auto_update_switch")
                )
            }
        }
    }
}

private fun formatDownloadBytes(downloaded: Long, total: Long): String {
    val downloadedMb = downloaded / (1024.0 * 1024.0)
    return if (total > 0L) {
        val totalMb = total / (1024.0 * 1024.0)
        String.format(Locale.US, "%.1f MB / %.1f MB", downloadedMb, totalMb)
    } else if (downloaded > 0L) {
        String.format(Locale.US, "%.1f MB", downloadedMb)
    } else {
        ""
    }
}
