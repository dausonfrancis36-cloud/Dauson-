package com.example.data.sms

import com.example.domain.model.CellularStatus
import com.example.domain.model.ContactInfo
import com.example.domain.model.Conversation
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.SmsMessage
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

data class PermissionSnapshot(
    val hasReadSms: Boolean,
    val hasSendSms: Boolean,
    val hasReceiveSms: Boolean,
    val hasReadContacts: Boolean,
    val hasReadPhoneState: Boolean,
    val isDefaultSmsApp: Boolean,
    val hasPostNotifications: Boolean = true
) {
    val hasCoreSmsPermissions: Boolean
        get() = hasReadSms && hasSendSms && hasReceiveSms
}

interface SmsRepository {
    val conversations: StateFlow<List<Conversation>>
    val allMessages: Flow<List<SmsMessage>>
    val contacts: StateFlow<List<ContactInfo>>
    val permissions: StateFlow<PermissionSnapshot>
    val cellularStatus: StateFlow<CellularStatus>
    val isLoading: StateFlow<Boolean>
    val lastSyncError: StateFlow<String?>

    fun observeMessages(threadId: Long, address: String): Flow<List<SmsMessage>>
    fun findThreadIdForAddress(address: String): Long?
    fun resolveContactForAddress(address: String): ContactInfo?

    suspend fun refreshAll()
    suspend fun sendSms(
        address: String,
        body: String,
        existingThreadId: Long = -1L,
        subscriptionId: Int? = null
    ): Result<Unit>

    suspend fun sendMms(
        address: String,
        body: String,
        attachments: List<MessageAttachment>,
        existingThreadId: Long = -1L,
        subscriptionId: Int? = null
    ): Result<Unit>

    suspend fun retryFailedSms(failedMessage: SmsMessage, subscriptionId: Int? = null): Result<Unit>
    suspend fun markThreadAsRead(threadId: Long)
    suspend fun deleteThread(threadId: Long): Boolean
    suspend fun deleteThreads(threadIds: Collection<Long>): Set<Long>
    suspend fun deleteMessage(
        messageId: Long,
        localTag: String?,
        protocol: MessageProtocol = MessageProtocol.SMS
    ): Boolean
    suspend fun deleteMessages(messages: List<SmsMessage>): Int
    fun refreshPermissionSnapshot()
    fun refreshCellularStatus()
    fun clearSyncError()
}
