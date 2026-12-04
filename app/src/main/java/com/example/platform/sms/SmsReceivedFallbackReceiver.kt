package com.example.platform.sms

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.data.sms.SmsSyncBus

class SmsReceivedFallbackReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_RECEIVED_ACTION) return
        // When Swift SMS is the default SMS app, SmsDeliverReceiver handles delivery directly.
        if (DefaultSmsHelper.isDefaultSmsApp(context)) return

        // Delay slightly so the system default SMS app finishes writing to Telephony.Sms before refresh.
        SmsSyncBus.notifyChanged(delayMs = 450L)
    }
}
