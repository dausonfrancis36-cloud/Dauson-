package com.example.platform.sms

import android.Manifest
import android.content.BroadcastReceiver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.ContactsContract
import android.provider.Telephony
import androidx.core.content.ContextCompat
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsSyncBus

class SmsDeliverReceiver : BroadcastReceiver() {

    override fun onReceive(context: Context, intent: Intent?) {
        if (intent?.action != Telephony.Sms.Intents.SMS_DELIVER_ACTION) return
        val pdus = runCatching {
            Telephony.Sms.Intents.getMessagesFromIntent(intent)
        }.getOrNull() ?: return
        if (pdus.isEmpty()) return

        val groupedBodies = linkedMapOf<String, StringBuilder>()
        val timestamps = hashMapOf<String, Long>()

        for (sms in pdus) {
            val origin = sms?.displayOriginatingAddress ?: sms?.originatingAddress ?: continue
            if (origin.isBlank()) continue
            groupedBodies.getOrPut(origin) { StringBuilder() }.append(sms.displayMessageBody.orEmpty())
            val ts = sms.timestampMillis.takeIf { it > 0L } ?: System.currentTimeMillis()
            timestamps[origin] = ts
        }

        var insertedAny = false
        for ((address, bodyBuilder) in groupedBodies) {
            val body = bodyBuilder.toString()
            val timestamp = timestamps[address] ?: System.currentTimeMillis()

            if (SmsDeduplicator.isDuplicate(address, body, timestamp)) {
                continue
            }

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

            val inserted = runCatching {
                context.contentResolver.insert(Telephony.Sms.Inbox.CONTENT_URI, values)
            }.getOrNull()

            if (inserted != null) {
                insertedAny = true
                val title = resolveSenderName(context, address)
                    ?: ContactsDataSource.formatDisplayNumber(address)
                SmsNotificationHelper.showIncomingSmsNotification(
                    context = context,
                    senderTitle = title,
                    address = address,
                    threadId = threadId,
                    body = body
                )
            }
        }

        if (insertedAny) {
            SmsSyncBus.notifyChanged(delayMs = 0L)
        }
    }

    private fun resolveSenderName(context: Context, address: String): String? {
        val hasContacts = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return null

        return runCatching {
            val lookupUri = Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                Uri.encode(address)
            )
            context.contentResolver.query(
                lookupUri,
                arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    cursor.getString(0)?.takeIf { it.isNotBlank() }
                } else {
                    null
                }
            }
        }.getOrNull()
    }
}
