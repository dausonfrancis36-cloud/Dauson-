package com.example.domain.model

const val BACKUP_FORMAT_ID = "dauson_sms_backup"
const val BACKUP_SCHEMA_VERSION = 1

data class BackupSmsRecord(
    val address: String,
    val body: String,
    val timestampMillis: Long,
    val type: Int,
    val read: Boolean,
    val status: Int,
    val threadId: Long = -1L
)

data class BackupMmsPart(
    val seq: Int,
    val contentType: String,
    val fileName: String,
    val text: String? = null,
    val dataBase64: String? = null
)

data class BackupMmsRecord(
    val address: String,
    val timestampMillis: Long,
    val messageBox: Int,
    val read: Boolean,
    val subject: String? = null,
    val transactionId: String? = null,
    val parts: List<BackupMmsPart> = emptyList(),
    val threadId: Long = -1L
) {
    fun textSummary(): String {
        return parts.firstNotNullOfOrNull { part ->
            part.text?.trim()?.takeIf { it.isNotEmpty() }
        }.orEmpty()
    }
}

data class BackupConversationMeta(
    val conversationKey: String,
    val isPinned: Boolean = false,
    val isArchived: Boolean = false,
    val mutedUntilMillis: Long? = null,
    val isMarkedUnread: Boolean = false
)

data class SmsBackupBundle(
    val formatId: String = BACKUP_FORMAT_ID,
    val schemaVersion: Int = BACKUP_SCHEMA_VERSION,
    val createdAtMillis: Long,
    val appPackage: String,
    val smsMessages: List<BackupSmsRecord> = emptyList(),
    val mmsMessages: List<BackupMmsRecord> = emptyList(),
    val conversationMeta: List<BackupConversationMeta> = emptyList()
)

data class BackupSummary(
    val smsCount: Int,
    val mmsCount: Int,
    val conversationMetaCount: Int,
    val skippedOversizedParts: Int = 0,
    val createdAtMillis: Long
)

data class RestorePreview(
    val bundle: SmsBackupBundle,
    val totalSms: Int,
    val newSmsToRestore: Int,
    val duplicateSmsToSkip: Int,
    val totalMms: Int,
    val newMmsToRestore: Int,
    val duplicateMmsToSkip: Int,
    val conversationMetaCount: Int,
    val isDefaultSmsApp: Boolean,
    val hasReadSmsPermission: Boolean
)

data class RestoreResult(
    val restoredSms: Int,
    val skippedDuplicateSms: Int,
    val restoredMms: Int,
    val skippedDuplicateMms: Int,
    val restoredConversationPrefs: Int,
    val failedCount: Int,
    val warningMessage: String? = null
)

sealed class BackupParseResult {
    data class Success(val bundle: SmsBackupBundle) : BackupParseResult()
    data class Error(val message: String) : BackupParseResult()
}
