package com.example.platform.sms

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.IBinder
import android.telephony.TelephonyManager
import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult
import com.example.data.sms.SmsSyncBus

class HeadlessSmsSendService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val uri: Uri? = intent.data
            val destination = uri?.schemeSpecificPart?.substringBefore('?')?.trim().orEmpty()
            val message = intent.getStringExtra(Intent.EXTRA_TEXT)?.trim().orEmpty()
            val validation = PhoneNumberValidator.validate(destination)

            if (validation is PhoneValidationResult.Valid && message.isNotBlank()) {
                val smsManager = SimAndNetworkHelper.resolveSmsManager(this, null)
                if (smsManager != null) {
                    runCatching {
                        val parts = smsManager.divideMessage(message)
                        if (parts.size > 1) {
                            smsManager.sendMultipartTextMessage(
                                validation.sanitizedAddress,
                                null,
                                parts,
                                null,
                                null
                            )
                        } else {
                            smsManager.sendTextMessage(
                                validation.sanitizedAddress,
                                null,
                                message,
                                null,
                                null
                            )
                        }
                        SmsSyncBus.notifyChanged(delayMs = 200L)
                    }
                }
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
