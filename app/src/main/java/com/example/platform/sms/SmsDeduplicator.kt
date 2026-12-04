package com.example.platform.sms

import com.example.data.sms.ContactsDataSource
import java.util.LinkedHashMap

object SmsDeduplicator {

    private const val DEDUP_WINDOW_MS = 10_000L
    private const val MAX_ENTRIES = 64

    private val recentSignatures = object : LinkedHashMap<String, Long>(MAX_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Long>): Boolean {
            return size > MAX_ENTRIES
        }
    }

    @Synchronized
    fun isDuplicate(address: String, body: String, timestampMs: Long): Boolean {
        val now = System.currentTimeMillis()
        val key = "${ContactsDataSource.normalizePhoneKey(address)}|${body.hashCode()}|${timestampMs / 2_000L}"
        val previousSeenAt = recentSignatures[key]
        if (previousSeenAt != null && (now - previousSeenAt) < DEDUP_WINDOW_MS) {
            return true
        }
        recentSignatures[key] = now
        return false
    }
}
