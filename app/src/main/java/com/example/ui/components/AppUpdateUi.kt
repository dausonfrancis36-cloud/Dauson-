package com.example.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.ErrorOutline
import androidx.compose.material.icons.rounded.InstallMobile
import androidx.compose.material.icons.rounded.Security
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.example.domain.model.AppUpdateRelease
import com.example.domain.model.UpdateStatus
import java.util.Locale

private val UpdateGreenLight = Color(0xFF15803D)
private val UpdateGreenBright = Color(0xFF22C55E)
private val UpdateGreenGlowDark = Color(0xFF4ADE80)
private val UpdateGreenContainerLight = Color(0xFFDCFCE7)
private val UpdateGreenContainerDark = Color(0xFF14532D)

@Composable
fun UpdateAvailableIndicator(
    updateStatus: UpdateStatus,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    if (!updateStatus.showsAvailableIndicator) return

    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val accentDot = if (isDark) UpdateGreenGlowDark else UpdateGreenBright
    val textColor = if (isDark) UpdateGreenGlowDark else UpdateGreenLight
    val containerColor = if (isDark) UpdateGreenContainerDark else UpdateGreenContainerLight

    val infiniteTransition = rememberInfiniteTransition(label = "update_dot_pulse")
    val glowAlpha by infiniteTransition.animateFloat(
        initialValue = 0.2f,
        targetValue = 0.85f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "glow_alpha"
    )
    val haloScale by infiniteTransition.animateFloat(
        initialValue = 0.65f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1050, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse
        ),
        label = "halo_scale"
    )

    val labelText = when (updateStatus) {
        is UpdateStatus.Downloading -> {
            val pct = updateStatus.progressFraction?.let { (it * 100).toInt() }
            if (pct != null) "Downloading $pct%" else "Downloading..."
        }
        is UpdateStatus.Verifying -> "Verifying..."
        is UpdateStatus.ReadyToInstall -> "Install Update"
        is UpdateStatus.PermissionRequired -> "Allow Install"
        is UpdateStatus.Installing -> "Installing..."
        else -> "Update Available"
    }

    Box(
        modifier = modifier
            .minimumInteractiveComponentSize()
            .clip(RoundedCornerShape(50))
            .clickable(role = Role.Button, onClick = onClick)
            .testTag("update_available_indicator"),
        contentAlignment = Alignment.CenterStart
    ) {
        Surface(
            color = containerColor,
            shape = RoundedCornerShape(50),
            border = BorderStroke(1.dp, accentDot.copy(alpha = 0.5f))
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 10.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                Canvas(
                    modifier = Modifier
                        .size(14.dp)
                        .testTag("update_glowing_dot")
                ) {
                    val center = this.center
                    val maxRadius = size.minDimension / 2f
                    // Outer pulsing halo
                    drawCircle(
                        color = accentDot.copy(alpha = glowAlpha * 0.45f),
                        radius = maxRadius * haloScale,
                        center = center
                    )
                    // Inner glowing core dot
                    drawCircle(
                        color = accentDot.copy(alpha = 0.55f + (glowAlpha * 0.45f)),
                        radius = maxRadius * 0.46f,
                        center = center
                    )
                }

                Text(
                    text = labelText,
                    style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                    color = textColor,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }
        }
    }
}

@Composable
fun UpdateAvailableDialog(
    installedVersionName: String,
    updateStatus: UpdateStatus,
    onDownloadClick: (AppUpdateRelease) -> Unit,
    onCancelDownloadClick: () -> Unit,
    onInstallClick: () -> Unit,
    onGrantInstallPermissionClick: () -> Unit,
    onDismiss: () -> Unit
) {
    val release = updateStatus.activeRelease ?: return
    val isDark = MaterialTheme.colorScheme.surface.luminance() < 0.5f
    val verifiedGreen = if (isDark) UpdateGreenGlowDark else UpdateGreenLight

    AlertDialog(
        onDismissRequest = {
            if (updateStatus !is UpdateStatus.Verifying) {
                onDismiss()
            }
        },
        modifier = Modifier.testTag("update_dialog"),
        icon = {
            Icon(
                imageVector = when (updateStatus) {
                    is UpdateStatus.ReadyToInstall -> Icons.Rounded.CheckCircle
                    is UpdateStatus.Error -> Icons.Rounded.ErrorOutline
                    is UpdateStatus.PermissionRequired -> Icons.Rounded.Security
                    else -> Icons.Rounded.SystemUpdate
                },
                contentDescription = null,
                tint = when (updateStatus) {
                    is UpdateStatus.ReadyToInstall -> verifiedGreen
                    is UpdateStatus.Error -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.primary
                }
            )
        },
        title = {
            Text(
                text = when (updateStatus) {
                    is UpdateStatus.ReadyToInstall -> "Ready to Install"
                    is UpdateStatus.PermissionRequired -> "Permission Needed"
                    is UpdateStatus.Downloading -> "Downloading Update"
                    is UpdateStatus.Verifying -> "Verifying Update"
                    is UpdateStatus.Error -> "Update Error"
                    else -> "Update Available"
                }
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Surface(
                    color = MaterialTheme.colorScheme.surfaceContainerHighest,
                    shape = RoundedCornerShape(12.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    Column(
                        modifier = Modifier.padding(12.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(
                            text = "Version ${release.versionName}",
                            style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                            color = MaterialTheme.colorScheme.onSurface
                        )
                        val sizeText = if (release.apkSizeBytes > 0L) {
                            " · ${formatMegabytes(release.apkSizeBytes)}"
                        } else {
                            ""
                        }
                        Text(
                            text = "Installed: v$installedVersionName$sizeText",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = release.apkAssetName,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                when (updateStatus) {
                    is UpdateStatus.Downloading -> {
                        val fraction = updateStatus.progressFraction
                        if (fraction != null) {
                            LinearProgressIndicator(
                                progress = { fraction },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress")
                            )
                        } else {
                            LinearProgressIndicator(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .testTag("update_download_progress")
                            )
                        }
                        val progressText = if (updateStatus.totalBytes > 0L) {
                            val pct = ((fraction ?: 0f) * 100).toInt()
                            "$pct% · ${formatMegabytes(updateStatus.bytesDownloaded)} / ${formatMegabytes(updateStatus.totalBytes)}"
                        } else {
                            formatMegabytes(updateStatus.bytesDownloaded)
                        }
                        Text(
                            text = progressText,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UpdateStatus.Verifying -> {
                        LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        Text(
                            text = "Checking package ID, version, checksum, and signing certificate...",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UpdateStatus.ReadyToInstall -> {
                        Text(
                            text = "Verified: same package ID (${updateStatus.verifiedInfo.packageName}), newer version code (${updateStatus.verifiedInfo.versionCode}), and compatible signing certificate.",
                            style = MaterialTheme.typography.bodySmall,
                            color = verifiedGreen
                        )
                        Text(
                            text = "SHA-256: ${updateStatus.verifiedInfo.sha256Hex.take(16)}...",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        Text(
                            text = "Your messages, contacts, settings, and app data will be preserved. Tap Install Update to continue.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UpdateStatus.PermissionRequired -> {
                        Text(
                            text = "The update APK passed verification. Android requires allowing Dauson SMS to install updates from this source before launching the installer.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UpdateStatus.Installing -> {
                        Text(
                            text = "Android package installer opened. Confirm the update in the system dialog to finish upgrading without losing data.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    is UpdateStatus.Error -> {
                        Text(
                            text = updateStatus.message,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.error
                        )
                    }
                    is UpdateStatus.UpdateAvailable -> {
                        if (updateStatus.isOfflineCached) {
                            Text(
                                text = "Saved offline · Connect to the internet to download this update.",
                                style = MaterialTheme.typography.bodySmall,
                                color = verifiedGreen
                            )
                        }
                        if (release.releaseNotes.isNotBlank()) {
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .heightIn(max = 150.dp)
                                    .verticalScroll(rememberScrollState())
                            ) {
                                Text(
                                    text = release.releaseNotes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant
                                )
                            }
                        }
                        Text(
                            text = "Downloaded from the official GitHub release and verified before installation. Your data will be preserved.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                    else -> Unit
                }
            }
        },
        confirmButton = {
            when (updateStatus) {
                is UpdateStatus.UpdateAvailable -> {
                    Button(
                        onClick = { onDownloadClick(release) },
                        modifier = Modifier.testTag("download_update_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Download,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download Update")
                    }
                }
                is UpdateStatus.ReadyToInstall -> {
                    Button(
                        onClick = onInstallClick,
                        modifier = Modifier.testTag("install_update_button")
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.InstallMobile,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp)
                        )
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Install Update")
                    }
                }
                is UpdateStatus.PermissionRequired -> {
                    Button(
                        onClick = onGrantInstallPermissionClick,
                        modifier = Modifier.testTag("grant_install_permission_button")
                    ) {
                        Text("Allow Install")
                    }
                }
                is UpdateStatus.Error -> {
                    Button(
                        onClick = { onDownloadClick(release) },
                        modifier = Modifier.testTag("retry_update_button")
                    ) {
                        Text("Retry")
                    }
                }
                is UpdateStatus.Downloading, is UpdateStatus.Verifying -> Unit
                is UpdateStatus.Installing -> {
                    Button(onClick = onDismiss) {
                        Text("Done")
                    }
                }
                else -> Unit
            }
        },
        dismissButton = {
            when (updateStatus) {
                is UpdateStatus.Downloading -> {
                    TextButton(
                        onClick = onCancelDownloadClick,
                        modifier = Modifier.testTag("cancel_update_download_button")
                    ) {
                        Text("Cancel")
                    }
                }
                is UpdateStatus.Verifying -> Unit
                else -> {
                    TextButton(
                        onClick = onDismiss,
                        modifier = Modifier.testTag("dismiss_update_dialog_button")
                    ) {
                        Text(if (updateStatus is UpdateStatus.UpdateAvailable) "Later" else "Close")
                    }
                }
            }
        }
    )
}

private fun formatMegabytes(bytes: Long): String {
    val mb = bytes.toDouble() / (1024.0 * 1024.0)
    return if (mb >= 0.1) {
        String.format(Locale.US, "%.1f MB", mb)
    } else {
        "${(bytes / 1024L).coerceAtLeast(1L)} KB"
    }
}
