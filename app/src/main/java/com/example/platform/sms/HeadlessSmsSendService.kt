package com.example.platform.sms

import android.app.Service
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.telephony.SmsManager
import android.telephony.TelephonyManager
import com.example.data.sms.SmsSyncBus

class HeadlessSmsSendService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == TelephonyManager.ACTION_RESPOND_VIA_MESSAGE) {
            val uri: Uri? = intent.data
            val destination = uri?.schemeSpecificPart?.substringBefore('?')?.trim()
            val message = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!destination.isNullOrBlank() && !message.isNullOrBlank()) {
                val smsManager = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    getSystemService(SmsManager::class.java)
                } else {
                    @Suppress("DEPRECATION")
                    SmsManager.getDefault()
                }
                runCatching {
                    val parts = smsManager.divideMessage(message)
                    if (parts.size > 1) {
                        smsManager.sendMultipartTextMessage(destination, null, parts, null, null)
                    } else {
                        smsManager.sendTextMessage(destination, null, message, null, null)
                    }
                    SmsSyncBus.notifyChanged()
                }
            }
        }
        stopSelf(startId)
        return START_NOT_STICKY
    }
}
