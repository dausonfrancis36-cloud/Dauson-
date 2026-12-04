package com.example.platform.sms

import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import android.telephony.ServiceState
import android.telephony.SmsManager
import android.telephony.SubscriptionManager
import android.telephony.TelephonyManager
import androidx.core.content.ContextCompat
import com.example.domain.model.CellularReadiness
import com.example.domain.model.CellularStatus
import com.example.domain.model.SimCardInfo

object SimAndNetworkHelper {

    fun inspectCellularStatus(context: Context): CellularStatus {
        val packageManager = context.packageManager
        val hasTelephony = packageManager.hasSystemFeature(PackageManager.FEATURE_TELEPHONY)
        if (!hasTelephony) {
            return CellularStatus(
                readiness = CellularReadiness.NO_TELEPHONY_HARDWARE,
                statusMessage = "This device does not support cellular SMS hardware."
            )
        }

        val airplaneModeOn = runCatching {
            Settings.Global.getInt(context.contentResolver, Settings.Global.AIRPLANE_MODE_ON, 0) != 0
        }.getOrDefault(false)

        if (airplaneModeOn) {
            return CellularStatus(
                readiness = CellularReadiness.AIRPLANE_MODE_ON,
                statusMessage = "Airplane Mode is on. Turn it off to send or receive SMS via your mobile network."
            )
        }

        val telephonyManager = context.getSystemService(TelephonyManager::class.java)
        val activeSims = loadActiveSims(context)

        val simReady = isAnySimReady(telephonyManager, activeSims)
        if (!simReady) {
            val simState = runCatching { telephonyManager?.simState }.getOrNull()
            val isLocked = simState == TelephonyManager.SIM_STATE_PIN_REQUIRED ||
                simState == TelephonyManager.SIM_STATE_PUK_REQUIRED ||
                simState == TelephonyManager.SIM_STATE_NETWORK_LOCKED
            return if (isLocked) {
                CellularStatus(
                    readiness = CellularReadiness.SIM_LOCKED,
                    activeSims = activeSims,
                    statusMessage = "Your SIM card is locked. Unlock it to send SMS messages."
                )
            } else {
                CellularStatus(
                    readiness = CellularReadiness.NO_SIM_CARD,
                    activeSims = activeSims,
                    statusMessage = "No active SIM card detected. Insert or enable a SIM card to send SMS."
                )
            }
        }

        val serviceOutOfService = isCellularOutOfService(context, telephonyManager)
        if (serviceOutOfService) {
            return CellularStatus(
                readiness = CellularReadiness.NO_CELLULAR_SIGNAL,
                activeSims = activeSims,
                statusMessage = "No cellular network signal. SMS requires an active carrier connection."
            )
        }

        return CellularStatus(
            readiness = CellularReadiness.READY,
            activeSims = activeSims,
            statusMessage = null
        )
    }

    @SuppressLint("MissingPermission")
    fun loadActiveSims(context: Context): List<SimCardInfo> {
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return emptyList()

        return runCatching {
            val subManager = context.getSystemService(SubscriptionManager::class.java)
                ?: return emptyList()
            val list = subManager.activeSubscriptionInfoList.orEmpty()
            list.map { info ->
                val number = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    runCatching { subManager.getPhoneNumber(info.subscriptionId) }.getOrNull()
                } else {
                    @Suppress("DEPRECATION")
                    info.number
                }
                SimCardInfo(
                    subscriptionId = info.subscriptionId,
                    slotIndex = info.simSlotIndex,
                    displayName = info.displayName?.toString().orEmpty(),
                    carrierName = info.carrierName?.toString().orEmpty(),
                    phoneNumber = number?.takeIf { it.isNotBlank() }
                )
            }.sortedBy { it.slotIndex }
        }.getOrDefault(emptyList())
    }

    private fun isAnySimReady(
        telephonyManager: TelephonyManager?,
        activeSims: List<SimCardInfo>
    ): Boolean {
        if (activeSims.isNotEmpty()) return true
        if (telephonyManager == null) return false

        val defaultState = runCatching { telephonyManager.simState }
            .getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
        if (defaultState == TelephonyManager.SIM_STATE_READY) return true

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val slotCount = runCatching {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    telephonyManager.activeModemCount
                } else {
                    @Suppress("DEPRECATION")
                    telephonyManager.phoneCount
                }
            }.getOrDefault(1).coerceIn(1, 4)

            for (slot in 0 until slotCount) {
                val slotState = runCatching { telephonyManager.getSimState(slot) }
                    .getOrDefault(TelephonyManager.SIM_STATE_UNKNOWN)
                if (slotState == TelephonyManager.SIM_STATE_READY) return true
            }
        }

        // Treat UNKNOWN conservatively as potentially ready on devices/emulators that don't expose simState
        return defaultState == TelephonyManager.SIM_STATE_UNKNOWN
    }

    @SuppressLint("MissingPermission")
    private fun isCellularOutOfService(
        context: Context,
        telephonyManager: TelephonyManager?
    ): Boolean {
        if (telephonyManager == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return false
        val hasPhoneState = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_PHONE_STATE
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasPhoneState) return false

        return runCatching {
            val state = telephonyManager.serviceState?.state ?: return false
            state == ServiceState.STATE_OUT_OF_SERVICE ||
                state == ServiceState.STATE_POWER_OFF ||
                state == ServiceState.STATE_EMERGENCY_ONLY
        }.getOrDefault(false)
    }

    fun resolveSmsManager(context: Context, subscriptionId: Int?): SmsManager? {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            val defaultManager = context.getSystemService(SmsManager::class.java) ?: return null
            if (subscriptionId != null && subscriptionId >= 0) {
                runCatching { defaultManager.createForSubscriptionId(subscriptionId) }
                    .getOrDefault(defaultManager)
            } else {
                defaultManager
            }
        } else {
            @Suppress("DEPRECATION")
            if (subscriptionId != null && subscriptionId >= 0) {
                runCatching { SmsManager.getSmsManagerForSubscriptionId(subscriptionId) }
                    .getOrElse {
                        @Suppress("DEPRECATION")
                        SmsManager.getDefault()
                    }
            } else {
                @Suppress("DEPRECATION")
                SmsManager.getDefault()
            }
        }
    }
}
