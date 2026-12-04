package com.example.platform.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.net.toUri
import com.example.data.sms.SmsSyncBus

class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val safeIntent = intent ?: return
        val tag = safeIntent.getStringExtra(EXTRA_LOCAL_TAG) ?: return
        val messageUriString = safeIntent.getStringExtra(EXTRA_MESSAGE_URI)
        val messageUri = messageUriString?.let { runCatching { it.toUri() }.getOrNull() }

        when (safeIntent.action) {
            ACTION_SMS_SENT -> {
                val success = resultCode == Activity.RESULT_OK
                val failureReason = if (success) null else mapSmsErrorReason(resultCode)
                SmsDeliveryTracker.markSent(tag, success, failureReason)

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
                    val updated = runCatching {
                        context.contentResolver.update(messageUri, values, null, null)
                    }.getOrDefault(0)

                    if (updated > 0) {
                        if (!success && failureReason != null) {
                            runCatching { ContentUris.parseId(messageUri) }
                                .getOrNull()
                                ?.let { id -> SmsDeliveryTracker.recordFailureReasonForId(id, failureReason) }
                        }
                        SmsDeliveryTracker.removeByTag(tag)
                    }
                }
                SmsSyncBus.notifyChanged(delayMs = 0L)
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
                SmsSyncBus.notifyChanged(delayMs = 0L)
            }
        }
    }

    private fun mapSmsErrorReason(resultCode: Int): String {
        return when (resultCode) {
            SmsManager.RESULT_ERROR_NO_SERVICE -> "No cellular service"
            SmsManager.RESULT_ERROR_RADIO_OFF -> "Cellular radio off or Airplane Mode"
            SmsManager.RESULT_ERROR_NULL_PDU -> "Invalid message data"
            SmsManager.RESULT_ERROR_LIMIT_EXCEEDED -> "SMS send limit exceeded"
            SmsManager.RESULT_ERROR_SHORT_CODE_NOT_ALLOWED -> "Short code messaging not allowed"
            SmsManager.RESULT_ERROR_SHORT_CODE_NEVER_ALLOWED -> "Short code blocked by carrier"
            SmsManager.RESULT_ERROR_FDN_CHECK_FAILURE -> "Blocked by Fixed Dialing Numbers"
            SmsManager.RESULT_ERROR_GENERIC_FAILURE -> "Carrier failed to send message"
            else -> "Message failed to send (error $resultCode)"
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.example.swiftsms.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.swiftsms.ACTION_SMS_DELIVERED"
        const val EXTRA_LOCAL_TAG = "extra_local_tag"
        const val EXTRA_MESSAGE_URI = "extra_message_uri"
    }
}
