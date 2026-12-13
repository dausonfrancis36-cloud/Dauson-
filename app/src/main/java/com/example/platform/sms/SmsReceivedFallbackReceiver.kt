package com.example.platform.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.SmsSyncBus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SmsReceivedFallbackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // When Dauson SMS is the default SMS app, SmsDeliverReceiver handles delivery directly.
        if (DefaultSmsHelper.isDefaultSmsApp(context)) return

        val pdus = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull()

        if (!pdus.isNullOrEmpty()) {
            val origins = pdus.mapNotNull { sms ->
                (sms?.displayOriginatingAddress ?: sms?.originatingAddress)?.takeIf { it.isNotBlank() }
            }.distinct()

            if (origins.isNotEmpty()) {
                val pendingResult = goAsync()
                val appContext = context.applicationContext
                CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
                    try {
                        val prefsRepository = UserPreferencesRepository(appContext)
                        origins.forEach { addr ->
                            runCatching {
                                prefsRepository.onIncomingMessageForConversation(addr, -1L)
                            }
                        }
                        // Delay slightly so the system default SMS app finishes writing to Telephony.Sms before refresh.
                        SmsSyncBus.notifyChanged(delayMs = 450L)
                    } finally {
                        pendingResult.finish()
                    }
                }
                return
            }
        }

        // Delay slightly so the system default SMS app finishes writing to Telephony.Sms before refresh.
        SmsSyncBus.notifyChanged(delayMs = 450L)
    }
}
