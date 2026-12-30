package com.example.platform.backup

import android.Manifest
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.provider.Telephony
import android.util.Base64
import androidx.core.content.ContextCompat
import androidx.core.net.toUri
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsSyncBus
import com.example.domain.model.BACKUP_FORMAT_ID
import com.example.domain.model.BACKUP_SCHEMA_VERSION
import com.example.domain.model.BackupConversationMeta
import com.example.domain.model.BackupMmsPart
import com.example.domain.model.BackupMmsRecord
import com.example.domain.model.BackupParseResult
import com.example.domain.model.BackupSmsRecord
import com.example.domain.model.BackupSummary
import com.example.domain.model.ConversationManagementPrefs
import com.example.domain.model.RestorePreview
import com.example.domain.model.RestoreResult
import com.example.domain.model.SmsBackupBundle
import com.example.platform.mms.MmsPduCodec
import com.example.platform.sms.DefaultSmsHelper
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.FileNotFoundException
import java.util.Locale

object SmsBackupManager {

    private const val ADDRESS_TYPE_FROM = 137
    private const val ADDRESS_TYPE_TO = 151
    private const val CHARSET_UTF8 = 106
    private const val MAX_BINARY_PART_BYTES = 5L * 1024L * 1024L
    private const val MAX_BACKUP_FILE_BYTES = 50L * 1024L * 1024L
    private const val MMS_MS_THRESHOLD = 100_000_000_000L
    private val BASE64_REGEX = Regex("^[A-Za-z0-9+/]*={0,2}$")

    fun smsSignature(address: String, type: Int, timestampMillis: Long, body: String): String {
        val normAddr = ContactsDataSource.normalizePhoneKey(address).ifBlank {
            address.trim().lowercase(Locale.ROOT)
        }
        return "$normAddr|$type|$timestampMillis|${body.trim()}"
    }

    fun mmsSignature(
        address: String,
        messageBox: Int,
        timestampMillis: Long,
        subject: String?,
        textSummary: String
    ): String {
        val normAddr = ContactsDataSource.normalizePhoneKey(address).ifBlank {
            address.trim().lowercase(Locale.ROOT)
        }
        val tsSeconds = timestampMillis / 1000L
        return "$normAddr|$messageBox|$tsSeconds|${subject.orEmpty().trim()}|${textSummary.trim()}"
    }

    fun encodeBundleToJson(bundle: SmsBackupBundle): String {
        val root = JSONObject().apply {
            put("formatId", bundle.formatId)
            put("schemaVersion", bundle.schemaVersion)
            put("createdAtMillis", bundle.createdAtMillis)
            put("appPackage", bundle.appPackage)

            val smsArr = JSONArray()
            for (sms in bundle.smsMessages) {
                smsArr.put(
                    JSONObject().apply {
                        put("address", sms.address)
                        put("body", sms.body)
                        put("timestampMillis", sms.timestampMillis)
                        put("type", sms.type)
                        put("read", sms.read)
                        put("status", sms.status)
                        put("threadId", sms.threadId)
                    }
                )
            }
            put("smsMessages", smsArr)

            val mmsArr = JSONArray()
            for (mms in bundle.mmsMessages) {
                val partsArr = JSONArray()
                for (part in mms.parts) {
                    partsArr.put(
                        JSONObject().apply {
                            put("seq", part.seq)
                            put("contentType", part.contentType)
                            put("fileName", part.fileName)
                            if (part.text != null) put("text", part.text)
                            if (part.dataBase64 != null) put("dataBase64", part.dataBase64)
                        }
                    )
                }
                mmsArr.put(
                    JSONObject().apply {
                        put("address", mms.address)
                        put("timestampMillis", mms.timestampMillis)
                        put("messageBox", mms.messageBox)
                        put("read", mms.read)
                        if (mms.subject != null) put("subject", mms.subject)
                        if (mms.transactionId != null) put("transactionId", mms.transactionId)
                        put("threadId", mms.threadId)
                        put("parts", partsArr)
                    }
                )
            }
            put("mmsMessages", mmsArr)

            val metaArr = JSONArray()
            for (meta in bundle.conversationMeta) {
                metaArr.put(
                    JSONObject().apply {
                        put("conversationKey", meta.conversationKey)
                        put("isPinned", meta.isPinned)
                        put("isArchived", meta.isArchived)
                        if (meta.mutedUntilMillis != null) {
                            put("mutedUntilMillis", meta.mutedUntilMillis)
                        }
                        put("isMarkedUnread", meta.isMarkedUnread)
                    }
                )
            }
            put("conversationMeta", metaArr)
        }
        return root.toString()
    }

    fun parseBundleFromJson(rawJson: String): BackupParseResult {
        if (rawJson.isBlank()) {
            return BackupParseResult.Error("Backup file is empty.")
        }

        val root = runCatching { JSONObject(rawJson) }.getOrElse {
            return BackupParseResult.Error("Backup file is corrupted or not valid JSON.")
        }

        val formatId = root.optString("formatId", "").trim()
        if (formatId != BACKUP_FORMAT_ID) {
            return BackupParseResult.Error("This file is not a valid Dauson SMS backup.")
        }

        val schemaVersion = root.optInt("schemaVersion", -1)
        if (schemaVersion <= 0) {
            return BackupParseResult.Error("Backup file is missing a valid version number.")
        }
        if (schemaVersion > BACKUP_SCHEMA_VERSION) {
            return BackupParseResult.Error(
                "Incompatible backup version (v$schemaVersion). Please update Dauson SMS to restore it."
            )
        }

        if (root.has("smsMessages") && root.optJSONArray("smsMessages") == null) {
            return BackupParseResult.Error("Backup SMS section is corrupted.")
        }
        if (root.has("mmsMessages") && root.optJSONArray("mmsMessages") == null) {
            return BackupParseResult.Error("Backup MMS section is corrupted.")
        }
        if (root.has("conversationMeta") && root.optJSONArray("conversationMeta") == null) {
            return BackupParseResult.Error("Backup conversation metadata section is corrupted.")
        }

        val createdAtMillis = root.optLong("createdAtMillis", 0L)
        if (createdAtMillis <= 0L) {
            return BackupParseResult.Error("Backup file is missing a valid creation timestamp.")
        }

        val smsList = mutableListOf<BackupSmsRecord>()
        val smsArr = root.optJSONArray("smsMessages")
        if (smsArr != null) {
            for (i in 0 until smsArr.length()) {
                val obj = smsArr.optJSONObject(i)
                    ?: return BackupParseResult.Error("Backup SMS record #$i is corrupted.")
                val address = obj.optString("address", "").trim()
                val timestamp = obj.optLong("timestampMillis", 0L)
                if (address.isBlank() || timestamp <= 0L) {
                    return BackupParseResult.Error("Backup SMS record #$i is missing required fields.")
                }
                smsList.add(
                    BackupSmsRecord(
                        address = address,
                        body = obj.optString("body", ""),
                        timestampMillis = timestamp,
                        type = obj.optInt("type", Telephony.Sms.MESSAGE_TYPE_INBOX),
                        read = obj.optBoolean("read", true),
                        status = obj.optInt("status", Telephony.Sms.STATUS_NONE),
                        threadId = obj.optLong("threadId", -1L)
                    )
                )
            }
        }

        val mmsList = mutableListOf<BackupMmsRecord>()
        val mmsArr = root.optJSONArray("mmsMessages")
        if (mmsArr != null) {
            for (i in 0 until mmsArr.length()) {
                val obj = mmsArr.optJSONObject(i)
                    ?: return BackupParseResult.Error("Backup MMS record #$i is corrupted.")
                val address = obj.optString("address", "").trim()
                val timestamp = obj.optLong("timestampMillis", 0L)
                if (address.isBlank() || timestamp <= 0L) {
                    return BackupParseResult.Error("Backup MMS record #$i is missing required fields.")
                }
                val parts = mutableListOf<BackupMmsPart>()
                val partsArr = obj.optJSONArray("parts")
                if (partsArr != null) {
                    for (j in 0 until partsArr.length()) {
                        val pObj = partsArr.optJSONObject(j)
                            ?: return BackupParseResult.Error("Backup MMS part #$j in record #$i is corrupted.")
                        val contentType = pObj.optString("contentType", "application/octet-stream").trim()
                            .ifBlank { "application/octet-stream" }
                        val dataB64 = if (pObj.has("dataBase64") && !pObj.isNull("dataBase64")) {
                            pObj.optString("dataBase64")
                        } else {
                            null
                        }
                        if (dataB64 != null) {
                            val compactB64 = dataB64.filterNot { it.isWhitespace() }
                            val validCharset = compactB64.isEmpty() ||
                                (compactB64.length % 4 == 0 && BASE64_REGEX.matches(compactB64))
                            val validB64 = validCharset &&
                                runCatching { Base64.decode(compactB64, Base64.DEFAULT) }.isSuccess
                            if (!validB64) {
                                return BackupParseResult.Error("Backup MMS attachment in record #$i is corrupted.")
                            }
                        }
                        parts.add(
                            BackupMmsPart(
                                seq = pObj.optInt("seq", j),
                                contentType = contentType,
                                fileName = pObj.optString("fileName", "part_$j").ifBlank { "part_$j" },
                                text = if (pObj.has("text") && !pObj.isNull("text")) pObj.optString("text") else null,
                                dataBase64 = dataB64
                            )
                        )
                    }
                }
                mmsList.add(
                    BackupMmsRecord(
                        address = address,
                        timestampMillis = timestamp,
                        messageBox = obj.optInt("messageBox", Telephony.Mms.MESSAGE_BOX_INBOX),
                        read = obj.optBoolean("read", true),
                        subject = if (obj.has("subject") && !obj.isNull("subject")) obj.optString("subject") else null,
                        transactionId = if (obj.has("transactionId") && !obj.isNull("transactionId")) {
                            obj.optString("transactionId")
                        } else {
                            null
                        },
                        parts = parts,
                        threadId = obj.optLong("threadId", -1L)
                    )
                )
            }
        }

        val metaList = mutableListOf<BackupConversationMeta>()
        val metaArr = root.optJSONArray("conversationMeta")
        if (metaArr != null) {
            for (i in 0 until metaArr.length()) {
                val obj = metaArr.optJSONObject(i) ?: continue
                val key = obj.optString("conversationKey", "").trim()
                if (key.isBlank()) continue
                val mutedUntil = if (obj.has("mutedUntilMillis") && !obj.isNull("mutedUntilMillis")) {
                    obj.optLong("mutedUntilMillis", 0L).takeIf { it > 0L }
                } else {
                    null
                }
                metaList.add(
                    BackupConversationMeta(
                        conversationKey = key,
                        isPinned = obj.optBoolean("isPinned", false),
                        isArchived = obj.optBoolean("isArchived", false),
                        mutedUntilMillis = mutedUntil,
                        isMarkedUnread = obj.optBoolean("isMarkedUnread", false)
                    )
                )
            }
        }

        return BackupParseResult.Success(
            SmsBackupBundle(
                formatId = formatId,
                schemaVersion = schemaVersion,
                createdAtMillis = createdAtMillis,
                appPackage = root.optString("appPackage", ""),
                smsMessages = smsList,
                mmsMessages = mmsList,
                conversationMeta = metaList
            )
        )
    }

    fun buildConversationMetaList(prefs: ConversationManagementPrefs, nowMillis: Long = System.currentTimeMillis()): List<BackupConversationMeta> {
        val activeMuted = prefs.mutedUntilByKey.filterValues { until ->
            until == ConversationManagementPrefs.MUTE_INDEFINITELY_MILLIS || until > nowMillis
        }
        val allKeys = buildSet {
            addAll(prefs.pinnedKeys)
            addAll(prefs.archivedKeys)
            addAll(prefs.manualUnreadKeys)
            addAll(activeMuted.keys)
        }
        return allKeys.sorted().map { key ->
            BackupConversationMeta(
                conversationKey = key,
                isPinned = key in prefs.pinnedKeys,
                isArchived = key in prefs.archivedKeys,
                mutedUntilMillis = activeMuted[key],
                isMarkedUnread = key in prefs.manualUnreadKeys
            )
        }
    }

    fun suggestedBackupFileName(nowMillis: Long = System.currentTimeMillis()): String {
        val fmt = java.text.SimpleDateFormat("yyyy-MM-dd_HHmm", Locale.US)
        return "dauson_sms_backup_${fmt.format(java.util.Date(nowMillis))}.json"
    }

    suspend fun exportToUri(
        context: Context,
        destinationUri: Uri,
        prefsRepository: UserPreferencesRepository
    ): Result<BackupSummary> = withContext(Dispatchers.IO) {
        if (!hasReadSmsPermission(context)) {
            return@withContext Result.failure(
                SecurityException("SMS permission is required to back up messages.")
            )
        }

        val now = System.currentTimeMillis()
        val smsMessages = runCatching { readAllSmsRecords(context) }.getOrElse { error ->
            return@withContext Result.failure(
                IllegalStateException("Unable to read SMS messages: ${error.localizedMessage ?: "unknown error"}")
            )
        }

        val (mmsMessages, skippedOversized) = runCatching { readAllMmsRecords(context) }.getOrElse { error ->
            return@withContext Result.failure(
                IllegalStateException("Unable to read MMS messages: ${error.localizedMessage ?: "unknown error"}")
            )
        }

        val prefs = runCatching { prefsRepository.conversationManagement.first() }
            .getOrDefault(ConversationManagementPrefs())
        val metaList = buildConversationMetaList(prefs, now)

        val bundle = SmsBackupBundle(
            formatId = BACKUP_FORMAT_ID,
            schemaVersion = BACKUP_SCHEMA_VERSION,
            createdAtMillis = now,
            appPackage = context.packageName,
            smsMessages = smsMessages,
            mmsMessages = mmsMessages,
            conversationMeta = metaList
        )

        val json = encodeBundleToJson(bundle)
        try {
            val stream = context.contentResolver.openOutputStream(destinationUri, "wt")
                ?: return@withContext Result.failure(
                    IllegalStateException("Unable to open the selected backup location for writing.")
                )
            stream.use { out ->
                out.write(json.toByteArray(Charsets.UTF_8))
                out.flush()
            }
        } catch (se: SecurityException) {
            return@withContext Result.failure(
                SecurityException("Permission denied for the selected backup location.")
            )
        } catch (e: Exception) {
            return@withContext Result.failure(
                IllegalStateException("Failed to write backup file: ${e.localizedMessage ?: "unknown error"}")
            )
        }

        Result.success(
            BackupSummary(
                smsCount = smsMessages.size,
                mmsCount = mmsMessages.size,
                conversationMetaCount = metaList.size,
                skippedOversizedParts = skippedOversized,
                createdAtMillis = now
            )
        )
    }

    suspend fun parseFromUri(
        context: Context,
        sourceUri: Uri
    ): BackupParseResult = withContext(Dispatchers.IO) {
        val rawBytes = try {
            val stream = context.contentResolver.openInputStream(sourceUri)
                ?: return@withContext BackupParseResult.Error("Backup file could not be found or opened.")
            stream.use { input ->
                readStreamWithLimit(input, MAX_BACKUP_FILE_BYTES)
                    ?: return@withContext BackupParseResult.Error(
                        "Backup file is too large to restore safely (max 50 MB)."
                    )
            }
        } catch (_: FileNotFoundException) {
            return@withContext BackupParseResult.Error("Backup file was not found.")
        } catch (_: SecurityException) {
            return@withContext BackupParseResult.Error("Permission denied when reading the backup file.")
        } catch (e: Exception) {
            return@withContext BackupParseResult.Error(
                "Unable to read backup file: ${e.localizedMessage ?: "unknown error"}."
            )
        }

        val rawJson = rawBytes.toString(Charsets.UTF_8)
        parseBundleFromJson(rawJson)
    }

    suspend fun buildRestorePreview(
        context: Context,
        bundle: SmsBackupBundle
    ): RestorePreview = withContext(Dispatchers.IO) {
        val hasReadSms = hasReadSmsPermission(context)
        val isDefault = DefaultSmsHelper.isDefaultSmsApp(context)

        val existingSmsSigs = if (hasReadSms) {
            runCatching {
                readAllSmsRecords(context).mapTo(hashSetOf()) {
                    smsSignature(it.address, it.type, it.timestampMillis, it.body)
                }
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }

        val existingMmsSigs = if (hasReadSms) {
            runCatching {
                readAllMmsRecords(context, includeBinaryData = false).first.mapTo(hashSetOf()) {
                    mmsSignature(it.address, it.messageBox, it.timestampMillis, it.subject, it.textSummary())
                }
            }.getOrDefault(emptySet())
        } else {
            emptySet()
        }

        val seenBackupSms = hashSetOf<String>()
        var dupSms = 0
        var newSms = 0
        for (sms in bundle.smsMessages) {
            val sig = smsSignature(sms.address, sms.type, sms.timestampMillis, sms.body)
            if (sig in existingSmsSigs || !seenBackupSms.add(sig)) {
                dupSms++
            } else {
                newSms++
            }
        }

        val seenBackupMms = hashSetOf<String>()
        var dupMms = 0
        var newMms = 0
        for (mms in bundle.mmsMessages) {
            val sig = mmsSignature(mms.address, mms.messageBox, mms.timestampMillis, mms.subject, mms.textSummary())
            if (sig in existingMmsSigs || !seenBackupMms.add(sig)) {
                dupMms++
            } else {
                newMms++
            }
        }

        RestorePreview(
            bundle = bundle,
            totalSms = bundle.smsMessages.size,
            newSmsToRestore = newSms,
            duplicateSmsToSkip = dupSms,
            totalMms = bundle.mmsMessages.size,
            newMmsToRestore = newMms,
            duplicateMmsToSkip = dupMms,
            conversationMetaCount = bundle.conversationMeta.size,
            isDefaultSmsApp = isDefault,
            hasReadSmsPermission = hasReadSms
        )
    }

    /**
     * Non-destructively restores SMS/MMS messages and conversation metadata.
     * Existing messages are never overwritten or deleted; duplicates are skipped.
     */
    suspend fun restoreFromBundle(
        context: Context,
        bundle: SmsBackupBundle,
        prefsRepository: UserPreferencesRepository
    ): Result<RestoreResult> = withContext(Dispatchers.IO) {
        if (!hasReadSmsPermission(context)) {
            return@withContext Result.failure(
                SecurityException("SMS permission is required to restore messages.")
            )
        }
        if (!DefaultSmsHelper.isDefaultSmsApp(context)) {
            return@withContext Result.failure(
                IllegalStateException(
                    "Set Dauson SMS as your default SMS app to restore SMS/MMS messages."
                )
            )
        }

        val cr = context.contentResolver
        val existingSmsSigs = runCatching {
            readAllSmsRecords(context).mapTo(hashSetOf()) {
                smsSignature(it.address, it.type, it.timestampMillis, it.body)
            }
        }.getOrElse {
            return@withContext Result.failure(
                IllegalStateException("Could not inspect existing SMS messages before restore.")
            )
        }

        val existingMmsSigs = runCatching {
            readAllMmsRecords(context, includeBinaryData = false).first.mapTo(hashSetOf()) {
                mmsSignature(it.address, it.messageBox, it.timestampMillis, it.subject, it.textSummary())
            }
        }.getOrDefault(hashSetOf())

        val threadIdCache = hashMapOf<String, Long>()
        fun resolveThreadId(address: String): Long {
            val key = ContactsDataSource.normalizePhoneKey(address).ifBlank { address.trim() }
            return threadIdCache.getOrPut(key) {
                runCatching { Telephony.Threads.getOrCreateThreadId(context, address) }.getOrDefault(-1L)
            }
        }

        var restoredSms = 0
        var skippedSms = 0
        var failedCount = 0

        for (sms in bundle.smsMessages) {
            val sig = smsSignature(sms.address, sms.type, sms.timestampMillis, sms.body)
            if (!existingSmsSigs.add(sig)) {
                skippedSms++
                continue
            }
            val threadId = resolveThreadId(sms.address)
            val values = ContentValues().apply {
                put(Telephony.Sms.ADDRESS, sms.address)
                put(Telephony.Sms.BODY, sms.body)
                put(Telephony.Sms.DATE, sms.timestampMillis)
                put(Telephony.Sms.TYPE, sms.type)
                put(Telephony.Sms.READ, if (sms.read) 1 else 0)
                put(Telephony.Sms.SEEN, 1)
                put(Telephony.Sms.STATUS, sms.status)
                if (threadId > 0L) put(Telephony.Sms.THREAD_ID, threadId)
            }
            val inserted = runCatching {
                cr.insert(Telephony.Sms.CONTENT_URI, values)
            }.getOrNull()
            if (inserted != null) {
                restoredSms++
            } else {
                failedCount++
            }
        }

        var restoredMms = 0
        var skippedMms = 0

        for (mms in bundle.mmsMessages) {
            val sig = mmsSignature(mms.address, mms.messageBox, mms.timestampMillis, mms.subject, mms.textSummary())
            if (!existingMmsSigs.add(sig)) {
                skippedMms++
                continue
            }
            val threadId = resolveThreadId(mms.address)
            val targetUri = when (mms.messageBox) {
                Telephony.Mms.MESSAGE_BOX_SENT -> Telephony.Mms.Sent.CONTENT_URI
                Telephony.Mms.MESSAGE_BOX_OUTBOX -> Telephony.Mms.Outbox.CONTENT_URI
                Telephony.Mms.MESSAGE_BOX_DRAFTS -> Telephony.Mms.Draft.CONTENT_URI
                else -> Telephony.Mms.Inbox.CONTENT_URI
            }
            val mmsValues = ContentValues().apply {
                put(Telephony.Mms.MESSAGE_BOX, mms.messageBox)
                put(
                    Telephony.Mms.MESSAGE_TYPE,
                    if (mms.messageBox == Telephony.Mms.MESSAGE_BOX_INBOX) {
                        MmsPduCodec.PDU_TYPE_RETRIEVE_CONF
                    } else {
                        MmsPduCodec.PDU_TYPE_SEND_REQ
                    }
                )
                put(Telephony.Mms.DATE, mms.timestampMillis / 1000L)
                put(Telephony.Mms.READ, if (mms.read) 1 else 0)
                put(Telephony.Mms.SEEN, 1)
                put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.mixed")
                if (!mms.subject.isNullOrBlank()) put(Telephony.Mms.SUBJECT, mms.subject)
                if (!mms.transactionId.isNullOrBlank()) put(Telephony.Mms.TRANSACTION_ID, mms.transactionId)
                if (threadId > 0L) put(Telephony.Mms.THREAD_ID, threadId)
            }
            val msgUri = runCatching { cr.insert(targetUri, mmsValues) }.getOrNull()
            if (msgUri == null) {
                failedCount++
                continue
            }
            val mmsId = runCatching { ContentUris.parseId(msgUri) }.getOrDefault(-1L)
            if (mmsId > 0L) {
                runCatching {
                    val addrUri = "content://mms/$mmsId/addr".toUri()
                    val addrType = if (mms.messageBox == Telephony.Mms.MESSAGE_BOX_INBOX) {
                        ADDRESS_TYPE_FROM
                    } else {
                        ADDRESS_TYPE_TO
                    }
                    cr.insert(
                        addrUri,
                        ContentValues().apply {
                            put(Telephony.Mms.Addr.ADDRESS, mms.address)
                            put(Telephony.Mms.Addr.TYPE, addrType)
                            put(Telephony.Mms.Addr.CHARSET, CHARSET_UTF8)
                        }
                    )
                }

                val partBaseUri = "content://mms/$mmsId/part".toUri()
                for (part in mms.parts) {
                    runCatching {
                        val isText = part.contentType.startsWith("text/plain", ignoreCase = true)
                        val partValues = ContentValues().apply {
                            put(Telephony.Mms.Part.SEQ, part.seq)
                            put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                            put(Telephony.Mms.Part.NAME, part.fileName)
                            put(Telephony.Mms.Part.CONTENT_LOCATION, part.fileName)
                            if (isText && part.text != null) {
                                put(Telephony.Mms.Part.TEXT, part.text)
                                put(Telephony.Mms.Part.CHARSET, CHARSET_UTF8)
                            }
                        }
                        val insertedPart = cr.insert(partBaseUri, partValues)
                        if (insertedPart != null && !isText && !part.dataBase64.isNullOrBlank()) {
                            val bytes = Base64.decode(part.dataBase64, Base64.DEFAULT)
                            cr.openOutputStream(insertedPart)?.use { out ->
                                out.write(bytes)
                                out.flush()
                            }
                        }
                    }
                }
            }
            restoredMms++
        }

        val restoredPrefsCount = runCatching {
            prefsRepository.mergeRestoredConversationMeta(bundle.conversationMeta)
        }.getOrDefault(0)

        if (restoredSms > 0 || restoredMms > 0 || restoredPrefsCount > 0) {
            SmsSyncBus.notifyChanged(delayMs = 0L)
        }

        val warning = if (failedCount > 0) {
            "$failedCount message(s) could not be inserted into the device message store."
        } else {
            null
        }

        Result.success(
            RestoreResult(
                restoredSms = restoredSms,
                skippedDuplicateSms = skippedSms,
                restoredMms = restoredMms,
                skippedDuplicateMms = skippedMms,
                restoredConversationPrefs = restoredPrefsCount,
                failedCount = failedCount,
                warningMessage = warning
            )
        )
    }

    private fun hasReadSmsPermission(context: Context): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_SMS
        ) == PackageManager.PERMISSION_GRANTED
    }

    private fun readAllSmsRecords(context: Context): List<BackupSmsRecord> {
        val result = mutableListOf<BackupSmsRecord>()
        val projection = arrayOf(
            Telephony.Sms.THREAD_ID,
            Telephony.Sms.ADDRESS,
            Telephony.Sms.BODY,
            Telephony.Sms.DATE,
            Telephony.Sms.TYPE,
            Telephony.Sms.READ,
            Telephony.Sms.STATUS
        )
        context.contentResolver.query(
            Telephony.Sms.CONTENT_URI,
            projection,
            null,
            null,
            "${Telephony.Sms.DATE} ASC"
        )?.use { cursor ->
            val threadIdx = cursor.getColumnIndex(Telephony.Sms.THREAD_ID)
            val addrIdx = cursor.getColumnIndex(Telephony.Sms.ADDRESS)
            val bodyIdx = cursor.getColumnIndex(Telephony.Sms.BODY)
            val dateIdx = cursor.getColumnIndex(Telephony.Sms.DATE)
            val typeIdx = cursor.getColumnIndex(Telephony.Sms.TYPE)
            val readIdx = cursor.getColumnIndex(Telephony.Sms.READ)
            val statusIdx = cursor.getColumnIndex(Telephony.Sms.STATUS)

            while (cursor.moveToNext()) {
                val address = if (addrIdx >= 0 && !cursor.isNull(addrIdx)) cursor.getString(addrIdx)?.trim().orEmpty() else ""
                if (address.isBlank()) continue
                val dateMs = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) cursor.getLong(dateIdx) else 0L
                if (dateMs <= 0L) continue
                result.add(
                    BackupSmsRecord(
                        address = address,
                        body = if (bodyIdx >= 0 && !cursor.isNull(bodyIdx)) cursor.getString(bodyIdx).orEmpty() else "",
                        timestampMillis = dateMs,
                        type = if (typeIdx >= 0 && !cursor.isNull(typeIdx)) cursor.getInt(typeIdx) else Telephony.Sms.MESSAGE_TYPE_INBOX,
                        read = if (readIdx >= 0 && !cursor.isNull(readIdx)) cursor.getInt(readIdx) == 1 else true,
                        status = if (statusIdx >= 0 && !cursor.isNull(statusIdx)) cursor.getInt(statusIdx) else Telephony.Sms.STATUS_NONE,
                        threadId = if (threadIdx >= 0 && !cursor.isNull(threadIdx)) cursor.getLong(threadIdx) else -1L
                    )
                )
            }
        }
        return result
    }

    private fun readAllMmsRecords(
        context: Context,
        includeBinaryData: Boolean = true
    ): Pair<List<BackupMmsRecord>, Int> {
        val records = mutableListOf<BackupMmsRecord>()
        var skippedOversizedParts = 0

        val addrMap = readAllMmsAddresses(context)
        val (partsMap, oversizedCount) = readAllMmsParts(context, includeBinaryData)
        skippedOversizedParts += oversizedCount

        val projection = arrayOf(
            Telephony.Mms._ID,
            Telephony.Mms.THREAD_ID,
            Telephony.Mms.DATE,
            Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.READ,
            Telephony.Mms.SUBJECT,
            Telephony.Mms.TRANSACTION_ID
        )
        runCatching {
            context.contentResolver.query(
                Telephony.Mms.CONTENT_URI,
                projection,
                null,
                null,
                "${Telephony.Mms.DATE} ASC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Mms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Mms.THREAD_ID)
                val dateIdx = cursor.getColumnIndex(Telephony.Mms.DATE)
                val boxIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_BOX)
                val readIdx = cursor.getColumnIndex(Telephony.Mms.READ)
                val subjIdx = cursor.getColumnIndex(Telephony.Mms.SUBJECT)
                val txIdx = cursor.getColumnIndex(Telephony.Mms.TRANSACTION_ID)

                while (cursor.moveToNext()) {
                    val mmsId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getLong(idIdx) else -1L
                    if (mmsId <= 0L) continue
                    val rawDate = if (dateIdx >= 0 && !cursor.isNull(dateIdx)) cursor.getLong(dateIdx) else 0L
                    if (rawDate <= 0L) continue
                    val dateMs = if (rawDate > MMS_MS_THRESHOLD) rawDate else rawDate * 1000L
                    val box = if (boxIdx >= 0 && !cursor.isNull(boxIdx)) cursor.getInt(boxIdx) else Telephony.Mms.MESSAGE_BOX_INBOX
                    val addresses = addrMap[mmsId].orEmpty()
                    val resolvedAddr = if (box == Telephony.Mms.MESSAGE_BOX_INBOX) {
                        addresses.firstOrNull { it.first == ADDRESS_TYPE_FROM }?.second
                            ?: addresses.firstOrNull()?.second
                    } else {
                        addresses.firstOrNull { it.first == ADDRESS_TYPE_TO }?.second
                            ?: addresses.firstOrNull()?.second
                    } ?: continue

                    records.add(
                        BackupMmsRecord(
                            address = resolvedAddr,
                            timestampMillis = dateMs,
                            messageBox = box,
                            read = if (readIdx >= 0 && !cursor.isNull(readIdx)) cursor.getInt(readIdx) == 1 else true,
                            subject = if (subjIdx >= 0 && !cursor.isNull(subjIdx)) cursor.getString(subjIdx)?.takeIf { it.isNotBlank() } else null,
                            transactionId = if (txIdx >= 0 && !cursor.isNull(txIdx)) cursor.getString(txIdx)?.takeIf { it.isNotBlank() } else null,
                            parts = partsMap[mmsId].orEmpty(),
                            threadId = if (threadIdx >= 0 && !cursor.isNull(threadIdx)) cursor.getLong(threadIdx) else -1L
                        )
                    )
                }
            }
        }
        return records to skippedOversizedParts
    }

    private fun readAllMmsAddresses(context: Context): Map<Long, List<Pair<Int, String>>> {
        val map = hashMapOf<Long, MutableList<Pair<Int, String>>>()
        runCatching {
            context.contentResolver.query(
                "content://mms/addr".toUri(),
                arrayOf(Telephony.Mms.Addr.MSG_ID, Telephony.Mms.Addr.TYPE, Telephony.Mms.Addr.ADDRESS),
                null,
                null,
                null
            )?.use { cursor ->
                val msgIdx = cursor.getColumnIndex(Telephony.Mms.Addr.MSG_ID)
                val typeIdx = cursor.getColumnIndex(Telephony.Mms.Addr.TYPE)
                val addrIdx = cursor.getColumnIndex(Telephony.Mms.Addr.ADDRESS)
                while (cursor.moveToNext()) {
                    val mid = if (msgIdx >= 0 && !cursor.isNull(msgIdx)) cursor.getLong(msgIdx) else -1L
                    val addrType = if (typeIdx >= 0 && !cursor.isNull(typeIdx)) cursor.getInt(typeIdx) else 0
                    val rawAddr = if (addrIdx >= 0 && !cursor.isNull(addrIdx)) cursor.getString(addrIdx).orEmpty() else ""
                    val addr = ContactsDataSource.sanitizeRawPhone(rawAddr)
                    if (mid > 0L && addr.isNotBlank() && addr != "insert-address-token") {
                        map.getOrPut(mid) { mutableListOf() }.add(addrType to addr)
                    }
                }
            }
        }
        return map
    }

    private fun readAllMmsParts(
        context: Context,
        includeBinaryData: Boolean
    ): Pair<Map<Long, List<BackupMmsPart>>, Int> {
        val map = hashMapOf<Long, MutableList<BackupMmsPart>>()
        var skippedOversized = 0
        runCatching {
            context.contentResolver.query(
                "content://mms/part".toUri(),
                arrayOf(
                    Telephony.Mms.Part._ID,
                    Telephony.Mms.Part.MSG_ID,
                    Telephony.Mms.Part.SEQ,
                    Telephony.Mms.Part.CONTENT_TYPE,
                    Telephony.Mms.Part.NAME,
                    Telephony.Mms.Part.CONTENT_LOCATION,
                    Telephony.Mms.Part.TEXT
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Mms.Part._ID)
                val midIdx = cursor.getColumnIndex(Telephony.Mms.Part.MSG_ID)
                val seqIdx = cursor.getColumnIndex(Telephony.Mms.Part.SEQ)
                val ctIdx = cursor.getColumnIndex(Telephony.Mms.Part.CONTENT_TYPE)
                val nameIdx = cursor.getColumnIndex(Telephony.Mms.Part.NAME)
                val clIdx = cursor.getColumnIndex(Telephony.Mms.Part.CONTENT_LOCATION)
                val textIdx = cursor.getColumnIndex(Telephony.Mms.Part.TEXT)

                while (cursor.moveToNext()) {
                    val partId = if (idIdx >= 0 && !cursor.isNull(idIdx)) cursor.getLong(idIdx) else -1L
                    val mid = if (midIdx >= 0 && !cursor.isNull(midIdx)) cursor.getLong(midIdx) else -1L
                    val ct = if (ctIdx >= 0 && !cursor.isNull(ctIdx)) {
                        cursor.getString(ctIdx)?.lowercase(Locale.ROOT).orEmpty()
                    } else {
                        ""
                    }
                    if (partId < 0L || mid <= 0L || ct == "application/smil") continue

                    val seq = if (seqIdx >= 0 && !cursor.isNull(seqIdx)) cursor.getInt(seqIdx) else 0
                    val fileName = (if (nameIdx >= 0 && !cursor.isNull(nameIdx)) cursor.getString(nameIdx) else null)
                        ?.takeIf { it.isNotBlank() }
                        ?: (if (clIdx >= 0 && !cursor.isNull(clIdx)) cursor.getString(clIdx) else null)
                            ?.takeIf { it.isNotBlank() }
                        ?: "part_$partId"

                    val isText = ct.startsWith("text/plain", ignoreCase = true)
                    val textBody = if (textIdx >= 0 && !cursor.isNull(textIdx)) cursor.getString(textIdx) else null
                    val dataB64 = if (!isText && includeBinaryData) {
                        val partUri = "content://mms/part/$partId".toUri()
                        val bytes = runCatching {
                            context.contentResolver.openInputStream(partUri)?.use { input ->
                                readStreamWithLimit(input, MAX_BINARY_PART_BYTES)
                            }
                        }.getOrNull()
                        if (bytes == null) {
                            skippedOversized++
                            null
                        } else {
                            Base64.encodeToString(bytes, Base64.NO_WRAP)
                        }
                    } else {
                        null
                    }

                    map.getOrPut(mid) { mutableListOf() }.add(
                        BackupMmsPart(
                            seq = seq,
                            contentType = ct.ifBlank { "application/octet-stream" },
                            fileName = fileName,
                            text = if (isText) textBody else null,
                            dataBase64 = dataB64
                        )
                    )
                }
            }
        }
        return map to skippedOversized
    }

    private fun readStreamWithLimit(input: java.io.InputStream, maxBytes: Long): ByteArray? {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(8192)
        var total = 0L
        while (true) {
            val read = input.read(buf)
            if (read <= 0) break
            total += read
            if (total > maxBytes) return null
            out.write(buf, 0, read)
        }
        return out.toByteArray()
    }
}
