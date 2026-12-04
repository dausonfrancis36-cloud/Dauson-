package com.example.platform.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Telephony
import com.example.data.sms.SmsSyncBus

class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        val tag = intent.getStringExtra(EXTRA_LOCAL_TAG) ?: return
        val messageUriString = intent.getStringExtra(EXTRA_MESSAGE_URI)
        val messageUri = messageUriString?.let { Uri.parse(it) }

        when (intent.action) {
            ACTION_SMS_SENT -> {
                val success = resultCode == Activity.RESULT_OK
                SmsDeliveryTracker.markSent(tag, success)
                if (messageUri != null && DefaultSmsHelper.isDefaultSmsApp(context)) {
                    val values = ContentValues().apply {
                        put(
                            Telephony.Sms.TYPE,
                            if (success) Telephony.Sms.MESSAGE_TYPE_SENT else Telephony.Sms.MESSAGE_TYPE_FAILED
                        )
                        put(
                            Telephony.Sms.STATUS,
                            if (success) Telephony.Sms.STATUS_PENDING else Telephony.Sms.STATUS_FAILED
                        )
                    }
                    runCatching { context.contentResolver.update(messageUri, values, null, null) }
                }
                SmsSyncBus.notifyChanged()
            }

            ACTION_SMS_DELIVERED -> {
                val delivered = resultCode == Activity.RESULT_OK
                SmsDeliveryTracker.markDelivered(tag, delivered)
                if (delivered && messageUri != null && DefaultSmsHelper.isDefaultSmsApp(context)) {
                    val values = ContentValues().apply {
                        put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE)
                    }
                    runCatching { context.contentResolver.update(messageUri, values, null, null) }
                }
                SmsSyncBus.notifyChanged()
            }
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.example.swiftsms.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.swiftsms.ACTION_SMS_DELIVERED"
        const val EXTRA_LOCAL_TAG = "extra_local_tag"
        const val EXTRA_MESSAGE_URI = "extra_message_uri"
    }
}
