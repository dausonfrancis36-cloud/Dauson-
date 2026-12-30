package com.example.platform.offline

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.wifi.WifiManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.domain.model.OfflineCompatibilityStatus

object OfflineGroupCompatibility {

    fun requiredRuntimePermission(sdkInt: Int = Build.VERSION.SDK_INT): String {
        return if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            Manifest.permission.NEARBY_WIFI_DEVICES
        } else {
            Manifest.permission.ACCESS_FINE_LOCATION
        }
    }

    fun permissionRationale(sdkInt: Int = Build.VERSION.SDK_INT): String {
        return if (sdkInt >= Build.VERSION_CODES.TIRAMISU) {
            "Allow Nearby Wi-Fi Devices permission so Dauson SMS can discover and message nearby group members offline."
        } else {
            "On Android 12 and older, Android requires Location permission to discover nearby Wi-Fi Direct devices offline."
        }
    }

    fun evaluate(
        hasWifiDirectHardware: Boolean,
        isWifiEnabled: Boolean,
        hasNearbyPermission: Boolean,
        sdkInt: Int = Build.VERSION.SDK_INT
    ): OfflineCompatibilityStatus {
        return OfflineCompatibilityStatus(
            hasWifiDirectHardware = hasWifiDirectHardware,
            isWifiEnabled = isWifiEnabled,
            hasNearbyPermission = hasNearbyPermission,
            requiredPermission = requiredRuntimePermission(sdkInt),
            permissionRationale = permissionRationale(sdkInt)
        )
    }

    fun check(context: Context): OfflineCompatibilityStatus {
        val hasHardware = context.packageManager.hasSystemFeature(PackageManager.FEATURE_WIFI_DIRECT)
        val wifiManager = context.applicationContext.getSystemService(WifiManager::class.java)
        val isWifiEnabled = runCatching { wifiManager?.isWifiEnabled == true }.getOrDefault(false)
        val permission = requiredRuntimePermission()
        val granted = ContextCompat.checkSelfPermission(
            context,
            permission
        ) == PackageManager.PERMISSION_GRANTED
        return evaluate(
            hasWifiDirectHardware = hasHardware,
            isWifiEnabled = isWifiEnabled,
            hasNearbyPermission = granted
        )
    }
}
