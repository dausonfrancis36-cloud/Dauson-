package com.example.platform.sms

import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.provider.Telephony
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsSyncBus

class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val pdus = Telephony.Sms.Intents.getMessagesFromIntent(intent) ?: return
        if (pdus.isEmpty()) return

        val groupedBodies = linkedMapOf<String, StringBuilder>()
        val timestamps = hashMapOf<String, Long>()

        for (sms in pdus) {
            val origin = sms.displayOriginatingAddress ?: sms.originatingAddress ?: continue
            groupedBodies.getOrPut(origin) { StringBuilder() }.append(sms.displayMessageBody ?: "")
            timestamps[origin] = sms.timestampMillis
        }

        for ((address, bodyBuilder) in groupedBodies) {
            val body = bodyBuilder.toString()
            val timestamp = timestamps[address] ?: System.currentTimeMillis()
            val threadId = runCatching {
                Telephony.Threads.getOrCreateThreadId(context, address)
            }.getOrDefault(-1L)

            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, address)
                put(Telephony.Sms.BODY, body)
                put(Telephony.Sms.DATE, timestamp)
                put(Telephony.Sms.READ, 0)
                put(Telephony.Sms.SEEN, 0)
                put(Telephony.Sms.TYPE, Telephony.Sms.MESSAGE_TYPE_INBOX)
                if (threadId >= 0L) {
                    put(Telephony.Sms.THREAD_ID, threadId)
                }
            }

            runCatching {
                context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
            }

            val title = ContactsDataSource.formatDisplayNumber(address)
            SmsNotificationHelper.showIncomingSmsNotification(
                context = context,
                senderTitle = title,
                address = address,
                threadId = threadId,
                body = body
            )
        }

        SmsSyncBus.notifyChanged()
    }
}
