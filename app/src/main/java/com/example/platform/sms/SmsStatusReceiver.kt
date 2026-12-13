package com.example.platform.sms

import android.app.Activity
import android.content.BroadcastReceiver
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import android.telephony.SmsManager
import android.telephony.SmsMessage as AndroidSmsMessage
import androidx.core.net.toUri
import com.example.data.sms.SmsSyncBus
import com.example.domain.model.MessageProtocol
import com.example.platform.mms.MmsController
import com.example.platform.mms.MmsPduCodec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.io.File

class SmsStatusReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        val safeIntent = intent ?: return
        val appContext = context.applicationContext
        SmsDeliveryTracker.initialize(appContext)

        when (safeIntent.action) {
            ACTION_SMS_SENT -> handleSmsSent(appContext, safeIntent)
            ACTION_SMS_DELIVERED -> handleSmsDelivered(appContext, safeIntent)
            ACTION_MMS_SENT -> handleMmsSent(appContext, safeIntent)
            ACTION_MMS_DOWNLOADED -> {
                val pendingResult = goAsync()
                CoroutineScope(Dispatchers.IO).launch {
                    try {
                        MmsController.completeMmsDownload(appContext, safeIntent, resultCode)
                    } finally {
                        pendingResult.finish()
                    }
                }
            }
        }
    }

    private fun handleSmsSent(context: Context, intent: Intent) {
        val tag = intent.getStringExtra(EXTRA_LOCAL_TAG) ?: return
        val messageUri = intent.getStringExtra(EXTRA_MESSAGE_URI)?.let { runCatching { it.toUri() }.getOrNull() }
        val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
        val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1).coerceAtLeast(1)

        val success = resultCode == Activity.RESULT_OK
        val failureReason = if (success) null else mapSmsErrorReason(resultCode)
        val outcome = SmsDeliveryTracker.recordPartSent(
            tag = tag,
            partIndex = partIndex,
            totalParts = partCount,
            success = success,
            failureReason = failureReason
        )

        if (outcome.isFinalized && messageUri != null && DefaultSmsHelper.isDefaultSmsApp(context)) {
            val allOk = outcome.allSucceeded
            val values = ContentValues().apply {
                put(
                    Telephony.Sms.TYPE,
                    if (allOk) Telephony.Sms.MESSAGE_TYPE_SENT else Telephony.Sms.MESSAGE_TYPE_FAILED
                )
                put(
                    Telephony.Sms.STATUS,
                    if (allOk) Telephony.Sms.STATUS_PENDING else Telephony.Sms.STATUS_FAILED
                )
            }
            val updated = runCatching {
                context.contentResolver.update(messageUri, values, null, null)
            }.getOrDefault(0)

            if (updated > 0) {
                if (!allOk && outcome.failureReason != null) {
                    runCatching { ContentUris.parseId(messageUri) }
                        .getOrNull()
                        ?.let { id ->
                            SmsDeliveryTracker.recordFailureReasonForId(
                                messageId = id,
                                reason = outcome.failureReason,
                                protocol = MessageProtocol.SMS
                            )
                        }
                }
                if (!allOk) {
                    // Remove tracker entry once persisted DB row carries MESSAGE_TYPE_FAILED + reason
                    SmsDeliveryTracker.removeByTag(tag)
                }
            }
        }
        SmsSyncBus.notifyChanged(delayMs = 0L)
    }

    private fun handleSmsDelivered(context: Context, intent: Intent) {
        val tag = intent.getStringExtra(EXTRA_LOCAL_TAG) ?: return
        val messageUri = intent.getStringExtra(EXTRA_MESSAGE_URI)?.let { runCatching { it.toUri() }.getOrNull() }
        val partIndex = intent.getIntExtra(EXTRA_PART_INDEX, 0)
        val partCount = intent.getIntExtra(EXTRA_PART_COUNT, 1).coerceAtLeast(1)

        val deliveryReportOk = isSmsDeliveryConfirmed(intent, resultCode)
        val allDelivered = SmsDeliveryTracker.recordPartDelivered(
            tag = tag,
            partIndex = partIndex,
            totalParts = partCount,
            delivered = deliveryReportOk
        )

        if (allDelivered && messageUri != null && DefaultSmsHelper.isDefaultSmsApp(context)) {
            val values = ContentValues().apply {
                put(Telephony.Sms.STATUS, Telephony.Sms.STATUS_COMPLETE)
            }
            val updated = runCatching {
                context.contentResolver.update(messageUri, values, null, null)
            }.getOrDefault(0)
            if (updated > 0) {
                SmsDeliveryTracker.removeByTag(tag)
            }
        }
        SmsSyncBus.notifyChanged(delayMs = 0L)
    }

    private fun handleMmsSent(context: Context, intent: Intent) {
        val pduPath = intent.getStringExtra(EXTRA_PDU_PATH)
        pduPath?.let { runCatching { File(it).delete() } }

        val tag = intent.getStringExtra(EXTRA_LOCAL_TAG) ?: return
        val mmsUri = intent.getStringExtra(EXTRA_MESSAGE_URI)?.let { runCatching { it.toUri() }.getOrNull() }

        val httpStatus = intent.getIntExtra(SmsManager.EXTRA_MMS_HTTP_STATUS, 200)
        val responsePdu = intent.getByteArrayExtra(SmsManager.EXTRA_MMS_DATA)
        val parsedConf = responsePdu?.let { MmsPduCodec.parseRetrieveConf(it) }
        val confStatusOk = parsedConf == null || parsedConf.responseStatus == MmsPduCodec.RESPONSE_STATUS_OK

        val success = resultCode == Activity.RESULT_OK &&
            (httpStatus in 200..299 || httpStatus == 0) &&
            confStatusOk

        val failureReason = if (success) {
            null
        } else {
            mapMmsErrorReason(resultCode, httpStatus, parsedConf?.responseStatus)
        }

        SmsDeliveryTracker.markSent(tag, success, failureReason)
        if (mmsUri != null && DefaultSmsHelper.isDefaultSmsApp(context)) {
            if (success) {
                MmsController.markTelephonyMmsSent(context, mmsUri)
                SmsDeliveryTracker.removeByTag(tag)
            } else {
                MmsController.markTelephonyMmsFailed(context, mmsUri, failureReason ?: "MMS send failed")
                SmsDeliveryTracker.removeByTag(tag)
            }
        }
        SmsSyncBus.notifyChanged(delayMs = 0L)
    }

    private fun isSmsDeliveryConfirmed(intent: Intent, broadcastResultCode: Int): Boolean {
        if (broadcastResultCode != Activity.RESULT_OK) return false
        val pdu = intent.getByteArrayExtra("pdu") ?: return true
        val format = intent.getStringExtra("format")
        val parsed = runCatching {
            if (!format.isNullOrBlank()) {
                AndroidSmsMessage.createFromPdu(pdu, format)
            } else {
                @Suppress("DEPRECATION")
                AndroidSmsMessage.createFromPdu(pdu)
            }
        }.getOrNull() ?: return true

        // TP-Status 0 == delivered on GSM; 0x40..0x7F == permanent/temporary failure, 0x20..0x3F == pending
        val tpStatus = parsed.status
        return tpStatus == Telephony.Sms.STATUS_COMPLETE || tpStatus == 0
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

    private fun mapMmsErrorReason(resultCode: Int, httpStatus: Int, pduResponseStatus: Int?): String {
        return when {
            resultCode == SmsManager.MMS_ERROR_UNABLE_CONNECT_MMS ->
                "Unable to connect to carrier MMS APN (mobile data required)"
            resultCode == SmsManager.MMS_ERROR_HTTP_FAILURE ->
                "MMS network error (HTTP $httpStatus)"
            resultCode == SmsManager.MMS_ERROR_INVALID_APN ->
                "Carrier MMS APN configuration missing or invalid"
            resultCode == SmsManager.MMS_ERROR_CONFIGURATION_ERROR ->
                "MMS carrier configuration error"
            resultCode == SmsManager.MMS_ERROR_NO_DATA_NETWORK ->
                "Cellular data unavailable for MMS"
            resultCode == SmsManager.MMS_ERROR_IO_ERROR ->
                "Unable to read MMS attachment payload"
            pduResponseStatus != null && pduResponseStatus != MmsPduCodec.RESPONSE_STATUS_OK ->
                "Carrier MMSC rejected MMS (code 0x${pduResponseStatus.toString(16)})"
            else -> "MMS send failed (error $resultCode)"
        }
    }

    companion object {
        const val ACTION_SMS_SENT = "com.example.swiftsms.ACTION_SMS_SENT"
        const val ACTION_SMS_DELIVERED = "com.example.swiftsms.ACTION_SMS_DELIVERED"
        const val ACTION_MMS_SENT = "com.example.swiftsms.ACTION_MMS_SENT"
        const val ACTION_MMS_DOWNLOADED = "com.example.swiftsms.ACTION_MMS_DOWNLOADED"

        const val EXTRA_LOCAL_TAG = "extra_local_tag"
        const val EXTRA_MESSAGE_URI = "extra_message_uri"
        const val EXTRA_PART_INDEX = "extra_part_index"
        const val EXTRA_PART_COUNT = "extra_part_count"
        const val EXTRA_PDU_PATH = "extra_pdu_path"
        const val EXTRA_FROM_ADDRESS = "extra_from_address"
        const val EXTRA_TRANSACTION_ID = "extra_transaction_id"
    }
}
