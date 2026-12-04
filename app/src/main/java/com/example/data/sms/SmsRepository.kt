package com.example.data.sms

import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.SmsMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class PermissionSnapshot(
    val hasReadSms: Boolean,
    val hasSendSms: Boolean,
    val hasReceiveSms: Boolean,
    val hasReadContacts: Boolean,
    val isDefaultSmsApp: Boolean
) {
    val hasCoreSmsPermissions: Boolean
        get() = hasReadSms && hasSendSms
}

interface SmsRepository {
    val conversations: StateFlow<List<Conversation>>
    val contacts: StateFlow<List<ContactInfo>>
    val permissions: StateFlow<PermissionSnapshot>
    val isLoading: StateFlow<Boolean>

    fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>>
    fun findThreadIdForAddress(address: String): Long?
    fun resolveContactForAddress(address: String): ContactInfo?

    suspend fun refreshAll()
    suspend fun sendSms(address: String, body: String, existingThreadId: Long = -1L): Result<Unit>
    suspend fun retryFailedSms(failedMessage: SmsMessage): Result<Unit>
    suspend fun markThreadAsRead(threadId: Long)
    suspend fun deleteThread(threadId: Long): Boolean
    suspend fun deleteMessage(messageId: Long, localTag: String?): Boolean
    fun refreshPermissionSnapshot()
}
