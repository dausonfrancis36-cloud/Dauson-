package com.example.platform.mms

import android.Manifest
import android.app.Activity
import android.app.PendingIntent
import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.database.Cursor
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import android.os.Build
import android.provider.ContactsContract
import android.provider.Telephony
import android.telephony.SmsManager
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.core.net.toUri
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.AttachmentResolver
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsSyncBus
import com.example.domain.model.AttachmentKind
import com.example.domain.model.DeliveryStatus
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MessageProtocol
import com.example.domain.model.MessageType
import com.example.domain.model.MmsCompatibility
import com.example.domain.model.SmsMessage
import com.example.domain.model.formatByteSize
import com.example.platform.sms.DefaultSmsHelper
import com.example.platform.sms.SimAndNetworkHelper
import com.example.platform.sms.SmsDeliveryTracker
import com.example.platform.sms.SmsNotificationHelper
import com.example.platform.sms.SmsStatusReceiver
import java.io.ByteArrayOutputStream
import java.io.File
import java.util.Locale
import java.util.UUID

data class CarrierMmsLimits(
    val mmsEnabled: Boolean,
    val maxMessageSizeBytes: Long,
    val maxImageWidth: Int,
    val maxImageHeight: Int
)

object MmsController {

    private const val ADDRESS_TYPE_FROM = 137
    private const val ADDRESS_TYPE_TO = 151
    private const val CHARSET_UTF8 = 106
    private const val MAX_DIRECT_MMS_BYTES_FALLBACK = 1_024 * 1024L

    fun readCarrierLimits(context: Context, subscriptionId: Int? = null): CarrierMmsLimits {
        val smsManager = SimAndNetworkHelper.resolveSmsManager(context, subscriptionId)
        val bundle = runCatching { smsManager?.carrierConfigValues }.getOrNull()
        val enabled = bundle?.getBoolean(SmsManager.MMS_CONFIG_MMS_ENABLED, true) ?: true
        val rawMaxSize = bundle?.getInt(SmsManager.MMS_CONFIG_MAX_MESSAGE_SIZE, 0) ?: 0
        val maxSize = if (rawMaxSize > 64 * 1024) rawMaxSize.toLong() else MAX_DIRECT_MMS_BYTES_FALLBACK
        val maxWidth = (bundle?.getInt(SmsManager.MMS_CONFIG_MAX_IMAGE_WIDTH, 1280) ?: 1280).coerceAtLeast(480)
        val maxHeight = (bundle?.getInt(SmsManager.MMS_CONFIG_MAX_IMAGE_HEIGHT, 1280) ?: 1280).coerceAtLeast(480)
        return CarrierMmsLimits(
            mmsEnabled = enabled,
            maxMessageSizeBytes = maxSize,
            maxImageWidth = maxWidth,
            maxImageHeight = maxHeight
        )
    }

    fun sendMms(
        context: Context,
        address: String,
        body: String,
        attachments: List<MessageAttachment>,
        threadId: Long,
        subscriptionId: Int?
    ): Result<Unit> {
        val smsManager = SimAndNetworkHelper.resolveSmsManager(context, subscriptionId)
            ?: return Result.failure(IllegalStateException("MMS service is unavailable on this device."))

        val limits = readCarrierLimits(context, subscriptionId)
        if (!limits.mmsEnabled) {
            return Result.failure(IllegalStateException("MMS is disabled by your carrier or SIM configuration."))
        }

        val unsupported = attachments.firstOrNull { !it.canSendOverMms }
        if (unsupported != null) {
            return Result.failure(
                IllegalArgumentException(
                    unsupported.compatibilityNote
                        ?: "${unsupported.displayName} is not supported over carrier MMS."
                )
            )
        }

        val outgoingParts = buildOutgoingParts(context, body, attachments, limits)
            .getOrElse { return Result.failure(it) }

        if (outgoingParts.isEmpty()) {
            return Result.failure(IllegalArgumentException("Add text or a supported attachment before sending MMS."))
        }

        val totalPayloadBytes = outgoingParts.sumOf { it.data.size.toLong() }
        if (totalPayloadBytes > limits.maxMessageSizeBytes) {
            return Result.failure(
                IllegalArgumentException(
                    "Total MMS size (${formatByteSize(totalPayloadBytes)}) exceeds carrier limit (${formatByteSize(limits.maxMessageSizeBytes)})."
                )
            )
        }

        val now = System.currentTimeMillis()
        val transactionId = "dauson_${UUID.randomUUID().toString().replace("-", "").take(16)}"
        val pduBytes = MmsPduCodec.encodeSendRequest(
            transactionId = transactionId,
            recipientAddress = address,
            parts = outgoingParts
        )

        val pduDir = File(context.cacheDir, "mms_pdu").apply { mkdirs() }
        val pduFile = File(pduDir, "send_$transactionId.pdu")
        pduFile.writeBytes(pduBytes)

        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", pduFile)
        }.getOrElse { err ->
            pduFile.delete()
            return Result.failure(IllegalStateException("Unable to prepare MMS PDU file: ${err.message}"))
        }

        grantMmsSystemPermissions(context, contentUri, Intent.FLAG_GRANT_READ_URI_PERMISSION)

        val isDefault = DefaultSmsHelper.isDefaultSmsApp(context)
        val insertedMmsUri = if (isDefault) {
            insertOutgoingMmsIntoTelephony(
                context = context,
                address = address,
                threadId = threadId,
                timestampMs = now,
                transactionId = transactionId,
                parts = outgoingParts
            )
        } else {
            null
        }

        val localTag = SmsDeliveryTracker.registerOutgoing(
            threadId = threadId,
            address = address,
            body = body,
            timestamp = now,
            protocol = MessageProtocol.MMS,
            attachments = attachments,
            expectedParts = 1
        )

        return try {
            val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                PendingIntent.FLAG_MUTABLE
            } else {
                0
            }
            val sentIntent = PendingIntent.getBroadcast(
                context,
                localTag.hashCode(),
                Intent(context, SmsStatusReceiver::class.java).apply {
                    action = SmsStatusReceiver.ACTION_MMS_SENT
                    putExtra(SmsStatusReceiver.EXTRA_LOCAL_TAG, localTag)
                    putExtra(SmsStatusReceiver.EXTRA_MESSAGE_URI, insertedMmsUri?.toString())
                    putExtra(SmsStatusReceiver.EXTRA_PDU_PATH, pduFile.absolutePath)
                },
                PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
            )

            smsManager.sendMultimediaMessage(
                context,
                contentUri,
                null,
                null,
                sentIntent
            )
            SmsSyncBus.notifyChanged(delayMs = 0L)
            Result.success(Unit)
        } catch (e: Exception) {
            pduFile.delete()
            val reason = e.localizedMessage ?: "Unable to hand off MMS to carrier"
            SmsDeliveryTracker.markSent(localTag, success = false, failureReason = reason)
            if (insertedMmsUri != null && isDefault) {
                markTelephonyMmsFailed(context, insertedMmsUri, reason)
                SmsDeliveryTracker.removeByTag(localTag)
            }
            SmsSyncBus.notifyChanged(delayMs = 0L)
            Result.failure(e)
        }
    }

    fun handleIncomingWapPush(context: Context, intent: Intent) {
        val rawPdu = intent.getByteArrayExtra("data") ?: return
        val notification = MmsPduCodec.parseNotificationInd(rawPdu) ?: return

        val subId = intent.getIntExtra("subscription", -1).takeIf { it >= 0 }
        val smsManager = SimAndNetworkHelper.resolveSmsManager(context, subId) ?: return

        val safeTx = notification.transactionId.replace(Regex("[^A-Za-z0-9_-]"), "_")
            .ifBlank { System.currentTimeMillis().toString() }
        val pduDir = File(context.cacheDir, "mms_pdu").apply { mkdirs() }
        val destFile = File(pduDir, "recv_$safeTx.pdu")

        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", destFile)
        }.getOrNull() ?: return

        grantMmsSystemPermissions(
            context,
            contentUri,
            Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        )

        val mutableFlag = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            PendingIntent.FLAG_MUTABLE
        } else {
            0
        }
        val downloadedIntent = PendingIntent.getBroadcast(
            context,
            safeTx.hashCode(),
            Intent(context, SmsStatusReceiver::class.java).apply {
                action = SmsStatusReceiver.ACTION_MMS_DOWNLOADED
                putExtra(SmsStatusReceiver.EXTRA_PDU_PATH, destFile.absolutePath)
                putExtra(SmsStatusReceiver.EXTRA_FROM_ADDRESS, notification.fromAddress)
                putExtra(SmsStatusReceiver.EXTRA_TRANSACTION_ID, notification.transactionId)
            },
            PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag
        )

        runCatching {
            smsManager.downloadMultimediaMessage(
                context,
                notification.contentLocation,
                contentUri,
                null,
                downloadedIntent
            )
        }.onFailure {
            destFile.delete()
        }
    }

    suspend fun completeMmsDownload(context: Context, intent: Intent, resultCode: Int) {
        val pduPath = intent.getStringExtra(SmsStatusReceiver.EXTRA_PDU_PATH)
        val pduFile = pduPath?.let { File(it) }
        try {
            if (resultCode != Activity.RESULT_OK || pduFile == null || !pduFile.exists()) {
                return
            }
            val bytes = pduFile.readBytes()
            val parsed = MmsPduCodec.parseRetrieveConf(bytes) ?: return

            val sender = parsed.fromAddress?.takeIf { it.isNotBlank() }
                ?: intent.getStringExtra(SmsStatusReceiver.EXTRA_FROM_ADDRESS)?.takeIf { it.isNotBlank() }
                ?: "Unknown"

            val threadId = runCatching {
                Telephony.Threads.getOrCreateThreadId(context, sender)
            }.getOrDefault(-1L)

            val savedText = parsed.parts.firstNotNullOfOrNull { it.textContent?.trim()?.takeIf { t -> t.isNotEmpty() } }
                ?: parsed.subject.orEmpty()

            if (DefaultSmsHelper.isDefaultSmsApp(context)) {
                insertIncomingMmsIntoTelephony(
                    context = context,
                    sender = sender,
                    threadId = threadId,
                    dateEpochSeconds = parsed.dateEpochSeconds,
                    transactionId = parsed.transactionId,
                    parts = parsed.parts
                )
            } else {
                // Persist non-default media parts locally so notification summary still works gracefully
                saveMediaPartsLocally(context, parsed.parts)
            }

            val isMuted = runCatching {
                UserPreferencesRepository(context.applicationContext)
                    .onIncomingMessageForConversation(sender, threadId)
            }.getOrDefault(false)

            if (!isMuted) {
                val previewBody = savedText.ifBlank {
                    summarizeAttachmentTypes(parsed.parts.map { AttachmentResolver.classifyMime(it.contentType, it.fileName) })
                }
                val senderTitle = resolveSenderName(context, sender)
                    ?: ContactsDataSource.formatDisplayNumber(sender)

                SmsNotificationHelper.showIncomingSmsNotification(
                    context = context,
                    senderTitle = senderTitle,
                    address = sender,
                    threadId = threadId,
                    body = previewBody
                )
            }
            SmsSyncBus.notifyChanged(delayMs = 0L)
        } finally {
            pduFile?.delete()
        }
    }

    fun markTelephonyMmsFailed(context: Context, mmsUri: Uri, reason: String) {
        val values = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_FAILED)
        }
        val updated = runCatching {
            context.contentResolver.update(mmsUri, values, null, null)
        }.getOrDefault(0)
        if (updated > 0) {
            runCatching { ContentUris.parseId(mmsUri) }
                .getOrNull()
                ?.let { id -> SmsDeliveryTracker.recordFailureReasonForId(id, reason, MessageProtocol.MMS) }
        }
    }

    fun markTelephonyMmsSent(context: Context, mmsUri: Uri) {
        val values = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_SENT)
        }
        runCatching { context.contentResolver.update(mmsUri, values, null, null) }
    }

    fun queryAllMmsMessages(context: Context): List<SmsMessage> {
        val cr = context.contentResolver
        val mmsUri = Telephony.Mms.CONTENT_URI
        val addrMap = queryAllMmsAddresses(context)
        val partMap = queryAllMmsParts(context)

        val result = mutableListOf<SmsMessage>()
        val projection = arrayOf(
            Telephony.Mms._ID,
            Telephony.Mms.THREAD_ID,
            Telephony.Mms.DATE,
            Telephony.Mms.MESSAGE_BOX,
            Telephony.Mms.READ,
            Telephony.Mms.SUBJECT
        )

        runCatching {
            cr.query(
                mmsUri,
                projection,
                null,
                null,
                "${Telephony.Mms.DATE} DESC"
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(Telephony.Mms._ID)
                val threadIdx = cursor.getColumnIndex(Telephony.Mms.THREAD_ID)
                val dateIdx = cursor.getColumnIndex(Telephony.Mms.DATE)
                val boxIdx = cursor.getColumnIndex(Telephony.Mms.MESSAGE_BOX)
                val readIdx = cursor.getColumnIndex(Telephony.Mms.READ)
                val subIdx = cursor.getColumnIndex(Telephony.Mms.SUBJECT)

                while (cursor.moveToNext()) {
                    val id = cursor.safeLong(idIdx, -1L)
                    if (id < 0L) continue
                    val box = cursor.safeInt(boxIdx, Telephony.Mms.MESSAGE_BOX_INBOX)
                    val type = mapMmsBoxToMessageType(box)
                    val addresses = addrMap[id].orEmpty()
                    val resolvedAddress = if (type == MessageType.INBOX) {
                        addresses.firstOrNull { it.first == ADDRESS_TYPE_FROM }?.second
                            ?: addresses.firstOrNull()?.second
                    } else {
                        addresses.firstOrNull { it.first == ADDRESS_TYPE_TO }?.second
                            ?: addresses.firstOrNull()?.second
                    }.orEmpty().trim()
                    if (resolvedAddress.isBlank()) continue

                    val parts = partMap[id].orEmpty()
                    val textParts = parts.filter { it.mimeType.startsWith("text/plain", ignoreCase = true) }
                    val mediaAttachments = parts.filterNot { it.mimeType.startsWith("text/plain", ignoreCase = true) }
                        .map { it.attachment }
                    val subject = cursor.safeString(subIdx)?.takeIf { it.isNotBlank() }
                    val bodyText = textParts.joinToString("\n") { it.textBody.orEmpty() }
                        .trim()
                        .ifBlank { subject.orEmpty() }

                    val status = when (type) {
                        MessageType.INBOX, MessageType.DRAFT -> DeliveryStatus.NONE
                        MessageType.OUTBOX, MessageType.QUEUED -> DeliveryStatus.SENDING
                        MessageType.FAILED -> DeliveryStatus.FAILED
                        MessageType.SENT -> DeliveryStatus.SENT
                    }
                    val failureReason = if (status == DeliveryStatus.FAILED) {
                        SmsDeliveryTracker.getFailureReasonForId(id, MessageProtocol.MMS)
                            ?: "Carrier failed to send MMS"
                    } else {
                        null
                    }

                    // Note: Telephony.Mms.DATE is stored in seconds since epoch!
                    val dateSec = cursor.safeLong(dateIdx, System.currentTimeMillis() / 1000L)
                    val timestampMs = if (dateSec < 10_000_000_000L) dateSec * 1000L else dateSec

                    result.add(
                        SmsMessage(
                            id = id,
                            threadId = cursor.safeLong(threadIdx, -1L),
                            address = resolvedAddress,
                            body = bodyText,
                            timestamp = timestampMs,
                            type = type,
                            deliveryStatus = status,
                            isRead = cursor.safeInt(readIdx, 1) == 1,
                            failureReason = failureReason,
                            protocol = MessageProtocol.MMS,
                            attachments = mediaAttachments
                        )
                    )
                }
            }
        }
        return result
    }

    fun summarizeAttachmentTypes(kinds: List<AttachmentKind>): String {
        val first = kinds.firstOrNull() ?: return "MMS Attachment"
        return when (first) {
            AttachmentKind.IMAGE -> "📷 Photo"
            AttachmentKind.VIDEO -> "🎥 Video"
            AttachmentKind.AUDIO -> "🎵 Audio"
            AttachmentKind.VCARD -> "👤 Contact Card"
            AttachmentKind.DOCUMENT -> "📄 Attachment"
            AttachmentKind.LOCATION -> "📍 Location"
        }
    }

    private fun buildOutgoingParts(
        context: Context,
        body: String,
        attachments: List<MessageAttachment>,
        limits: CarrierMmsLimits
    ): Result<List<MmsOutgoingPart>> {
        val parts = mutableListOf<MmsOutgoingPart>()
        if (body.isNotBlank()) {
            parts.add(
                MmsOutgoingPart(
                    contentType = "text/plain",
                    fileName = "text_0.txt",
                    data = body.toByteArray(Charsets.UTF_8),
                    charsetMib = CHARSET_UTF8
                )
            )
        }

        val mediaCount = attachments.count { it.kind != AttachmentKind.LOCATION }.coerceAtLeast(1)
        val perPartBudget = ((limits.maxMessageSizeBytes - 16_384L) / mediaCount).coerceAtLeast(64 * 1024L)

        for ((index, att) in attachments.withIndex()) {
            when (att.kind) {
                AttachmentKind.IMAGE -> {
                    val uri = att.uriString?.let { runCatching { it.toUri() }.getOrNull() }
                        ?: return Result.failure(IllegalArgumentException("Missing photo URI for ${att.displayName}"))
                    val compressed = compressImageForMms(
                        context = context,
                        uri = uri,
                        maxWidth = limits.maxImageWidth,
                        maxHeight = limits.maxImageHeight,
                        maxBytes = perPartBudget.toInt()
                    ) ?: return Result.failure(IllegalStateException("Unable to read image ${att.displayName}"))
                    val safeName = att.displayName.substringBeforeLast(".")
                        .ifBlank { "photo_$index" } + ".jpg"
                    parts.add(
                        MmsOutgoingPart(
                            contentType = "image/jpeg",
                            fileName = safeName,
                            data = compressed
                        )
                    )
                }

                AttachmentKind.VIDEO, AttachmentKind.AUDIO -> {
                    val uri = att.uriString?.let { runCatching { it.toUri() }.getOrNull() }
                        ?: return Result.failure(IllegalArgumentException("Missing file URI for ${att.displayName}"))
                    val bytes = readStreamWithLimit(context, uri, limits.maxMessageSizeBytes)
                        ?: return Result.failure(
                            IllegalArgumentException(
                                "${att.displayName} exceeds carrier MMS size limit (${formatByteSize(limits.maxMessageSizeBytes)}) or cannot be read."
                            )
                        )
                    parts.add(
                        MmsOutgoingPart(
                            contentType = att.mimeType.ifBlank {
                                if (att.kind == AttachmentKind.VIDEO) "video/mp4" else "audio/mpeg"
                            },
                            fileName = att.displayName.ifBlank { "media_$index" },
                            data = bytes
                        )
                    )
                }

                AttachmentKind.VCARD -> {
                    val bytes = att.vCardPayload?.toByteArray(Charsets.UTF_8)
                        ?: att.uriString?.let { runCatching { it.toUri() }.getOrNull() }?.let {
                            readStreamWithLimit(context, it, limits.maxMessageSizeBytes)
                        }
                        ?: return Result.failure(IllegalStateException("Unable to read contact card ${att.displayName}"))
                    parts.add(
                        MmsOutgoingPart(
                            contentType = "text/x-vcard",
                            fileName = att.displayName.ifBlank { "contact_$index.vcf" },
                            data = bytes,
                            charsetMib = CHARSET_UTF8
                        )
                    )
                }

                AttachmentKind.LOCATION -> {
                    val locText = buildString {
                        append(att.displayName)
                        att.locationLink?.let { append(" - ").append(it) }
                    }.toByteArray(Charsets.UTF_8)
                    parts.add(
                        MmsOutgoingPart(
                            contentType = "text/plain",
                            fileName = "location_$index.txt",
                            data = locText,
                            charsetMib = CHARSET_UTF8
                        )
                    )
                }

                AttachmentKind.DOCUMENT -> {
                    return Result.failure(
                        IllegalArgumentException("Carrier MMS cannot deliver ${att.displayName}. Use Share via Another App.")
                    )
                }
            }
        }
        return Result.success(parts)
    }

    private fun compressImageForMms(
        context: Context,
        uri: Uri,
        maxWidth: Int,
        maxHeight: Int,
        maxBytes: Int
    ): ByteArray? {
        val cr = context.contentResolver
        val boundsOpts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, boundsOpts) }
        if (boundsOpts.outWidth <= 0 || boundsOpts.outHeight <= 0) {
            return cr.openInputStream(uri)?.use { it.readBytes() }
        }

        var sampleSize = 1
        while ((boundsOpts.outWidth / sampleSize) > maxWidth * 2 ||
            (boundsOpts.outHeight / sampleSize) > maxHeight * 2
        ) {
            sampleSize *= 2
        }

        val decodeOpts = BitmapFactory.Options().apply { inSampleSize = sampleSize }
        val decoded = cr.openInputStream(uri)?.use { BitmapFactory.decodeStream(it, null, decodeOpts) }
            ?: return null

        val ratio = minOf(
            1f,
            maxWidth.toFloat() / decoded.width.toFloat(),
            maxHeight.toFloat() / decoded.height.toFloat()
        )
        val scaled = if (ratio < 0.99f) {
            val targetW = (decoded.width * ratio).toInt().coerceAtLeast(1)
            val targetH = (decoded.height * ratio).toInt().coerceAtLeast(1)
            Bitmap.createScaledBitmap(decoded, targetW, targetH, true).also {
                if (it != decoded) decoded.recycle()
            }
        } else {
            decoded
        }

        return try {
            var quality = 88
            var outputBytes: ByteArray
            do {
                val baos = ByteArrayOutputStream()
                scaled.compress(Bitmap.CompressFormat.JPEG, quality, baos)
                outputBytes = baos.toByteArray()
                quality -= 14
            } while (outputBytes.size > maxBytes && quality >= 35)
            outputBytes
        } finally {
            scaled.recycle()
        }
    }

    private fun readStreamWithLimit(context: Context, uri: Uri, maxBytes: Long): ByteArray? {
        return runCatching {
            context.contentResolver.openInputStream(uri)?.use { input ->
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
                out.toByteArray()
            }
        }.getOrNull()
    }

    private fun insertOutgoingMmsIntoTelephony(
        context: Context,
        address: String,
        threadId: Long,
        timestampMs: Long,
        transactionId: String,
        parts: List<MmsOutgoingPart>
    ): Uri? {
        val cr = context.contentResolver
        val mmsValues = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_OUTBOX)
            put(Telephony.Mms.MESSAGE_TYPE, MmsPduCodec.PDU_TYPE_SEND_REQ)
            put(Telephony.Mms.DATE, timestampMs / 1000L)
            put(Telephony.Mms.READ, 1)
            put(Telephony.Mms.SEEN, 1)
            put(Telephony.Mms.TRANSACTION_ID, transactionId)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.mixed")
            if (threadId > 0L) put(Telephony.Mms.THREAD_ID, threadId)
        }
        val msgUri = runCatching { cr.insert(Telephony.Mms.Outbox.CONTENT_URI, mmsValues) }.getOrNull()
            ?: return null
        val mmsId = runCatching { ContentUris.parseId(msgUri) }.getOrNull() ?: return msgUri

        runCatching {
            val addrUri = "content://mms/$mmsId/addr".toUri()
            cr.insert(
                addrUri,
                ContentValues().apply {
                    put(Telephony.Mms.Addr.ADDRESS, address)
                    put(Telephony.Mms.Addr.TYPE, ADDRESS_TYPE_TO)
                    put(Telephony.Mms.Addr.CHARSET, CHARSET_UTF8)
                }
            )
        }

        val partUriBase = "content://mms/$mmsId/part".toUri()
        parts.forEachIndexed { idx, part ->
            runCatching {
                val partValues = ContentValues().apply {
                    put(Telephony.Mms.Part.SEQ, idx)
                    put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                    put(Telephony.Mms.Part.NAME, part.fileName)
                    put(Telephony.Mms.Part.CONTENT_LOCATION, part.fileName)
                    if (part.contentType.startsWith("text/plain", ignoreCase = true)) {
                        put(Telephony.Mms.Part.TEXT, String(part.data, Charsets.UTF_8))
                        put(Telephony.Mms.Part.CHARSET, CHARSET_UTF8)
                    }
                }
                val insertedPart = cr.insert(partUriBase, partValues)
                if (insertedPart != null && !part.contentType.startsWith("text/plain", ignoreCase = true)) {
                    cr.openOutputStream(insertedPart)?.use { out ->
                        out.write(part.data)
                    }
                }
            }
        }
        return msgUri
    }

    private fun insertIncomingMmsIntoTelephony(
        context: Context,
        sender: String,
        threadId: Long,
        dateEpochSeconds: Long,
        transactionId: String?,
        parts: List<ParsedMmsPart>
    ): Uri? {
        val cr = context.contentResolver
        val mmsValues = ContentValues().apply {
            put(Telephony.Mms.MESSAGE_BOX, Telephony.Mms.MESSAGE_BOX_INBOX)
            put(Telephony.Mms.MESSAGE_TYPE, MmsPduCodec.PDU_TYPE_RETRIEVE_CONF)
            put(Telephony.Mms.DATE, dateEpochSeconds)
            put(Telephony.Mms.READ, 0)
            put(Telephony.Mms.SEEN, 0)
            put(Telephony.Mms.CONTENT_TYPE, "application/vnd.wap.multipart.mixed")
            if (!transactionId.isNullOrBlank()) put(Telephony.Mms.TRANSACTION_ID, transactionId)
            if (threadId > 0L) put(Telephony.Mms.THREAD_ID, threadId)
        }
        val msgUri = runCatching { cr.insert(Telephony.Mms.Inbox.CONTENT_URI, mmsValues) }.getOrNull()
            ?: return null
        val mmsId = runCatching { ContentUris.parseId(msgUri) }.getOrNull() ?: return msgUri

        runCatching {
            val addrUri = "content://mms/$mmsId/addr".toUri()
            cr.insert(
                addrUri,
                ContentValues().apply {
                    put(Telephony.Mms.Addr.ADDRESS, sender)
                    put(Telephony.Mms.Addr.TYPE, ADDRESS_TYPE_FROM)
                    put(Telephony.Mms.Addr.CHARSET, CHARSET_UTF8)
                }
            )
        }

        val partUriBase = "content://mms/$mmsId/part".toUri()
        parts.forEachIndexed { idx, part ->
            runCatching {
                val partValues = ContentValues().apply {
                    put(Telephony.Mms.Part.SEQ, idx)
                    put(Telephony.Mms.Part.CONTENT_TYPE, part.contentType)
                    put(Telephony.Mms.Part.NAME, part.fileName)
                    put(Telephony.Mms.Part.CONTENT_LOCATION, part.fileName)
                    if (part.textContent != null && part.contentType.startsWith("text/plain", ignoreCase = true)) {
                        put(Telephony.Mms.Part.TEXT, part.textContent)
                        put(Telephony.Mms.Part.CHARSET, CHARSET_UTF8)
                    }
                }
                val insertedPart = cr.insert(partUriBase, partValues)
                if (insertedPart != null &&
                    !part.contentType.startsWith("text/plain", ignoreCase = true) &&
                    part.data.isNotEmpty()
                ) {
                    cr.openOutputStream(insertedPart)?.use { out ->
                        out.write(part.data)
                    }
                }
            }
        }
        return msgUri
    }

    private fun saveMediaPartsLocally(context: Context, parts: List<ParsedMmsPart>) {
        val dir = File(context.filesDir, "mms_media").apply { mkdirs() }
        parts.forEachIndexed { idx, part ->
            if (!part.contentType.startsWith("text/plain", ignoreCase = true) && part.data.isNotEmpty()) {
                val cleanName = part.fileName.replace(Regex("[^A-Za-z0-9._-]"), "_")
                    .ifBlank { "mms_${System.currentTimeMillis()}_$idx" }
                runCatching { File(dir, cleanName).writeBytes(part.data) }
            }
        }
    }

    private data class QueriedPart(
        val mimeType: String,
        val textBody: String?,
        val attachment: MessageAttachment
    )

    private fun queryAllMmsAddresses(context: Context): Map<Long, List<Pair<Int, String>>> {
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
                    val mid = cursor.safeLong(msgIdx, -1L)
                    val addrType = cursor.safeInt(typeIdx, 0)
                    val rawAddr = cursor.safeString(addrIdx).orEmpty()
                    val addr = ContactsDataSource.sanitizeRawPhone(rawAddr)
                    if (mid > 0L && addr.isNotBlank() && addr != "insert-address-token") {
                        map.getOrPut(mid) { mutableListOf() }.add(addrType to addr)
                    }
                }
            }
        }
        return map
    }

    private fun queryAllMmsParts(context: Context): Map<Long, List<QueriedPart>> {
        val map = hashMapOf<Long, MutableList<QueriedPart>>()
        runCatching {
            context.contentResolver.query(
                "content://mms/part".toUri(),
                arrayOf(
                    Telephony.Mms.Part._ID,
                    Telephony.Mms.Part.MSG_ID,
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
                val ctIdx = cursor.getColumnIndex(Telephony.Mms.Part.CONTENT_TYPE)
                val nameIdx = cursor.getColumnIndex(Telephony.Mms.Part.NAME)
                val clIdx = cursor.getColumnIndex(Telephony.Mms.Part.CONTENT_LOCATION)
                val textIdx = cursor.getColumnIndex(Telephony.Mms.Part.TEXT)

                while (cursor.moveToNext()) {
                    val partId = cursor.safeLong(idIdx, -1L)
                    val mid = cursor.safeLong(midIdx, -1L)
                    val ct = cursor.safeString(ctIdx)?.lowercase(Locale.ROOT).orEmpty()
                    if (partId < 0L || mid <= 0L || ct == "application/smil") continue

                    val fileName = cursor.safeString(nameIdx)?.takeIf { it.isNotBlank() }
                        ?: cursor.safeString(clIdx)?.takeIf { it.isNotBlank() }
                        ?: "part_$partId"
                    val textBody = cursor.safeString(textIdx)
                    val kind = AttachmentResolver.classifyMime(ct, fileName)
                    val partContentUri = "content://mms/part/$partId"
                    val attachment = MessageAttachment(
                        id = "mms_part_$partId",
                        kind = kind,
                        uriString = partContentUri,
                        displayName = fileName,
                        mimeType = ct.ifBlank { "application/octet-stream" },
                        sizeBytes = 0L,
                        compatibility = MmsCompatibility.COMPATIBLE
                    )
                    map.getOrPut(mid) { mutableListOf() }.add(
                        QueriedPart(
                            mimeType = ct,
                            textBody = textBody,
                            attachment = attachment
                        )
                    )
                }
            }
        }
        return map
    }

    private fun mapMmsBoxToMessageType(box: Int): MessageType = when (box) {
        Telephony.Mms.MESSAGE_BOX_INBOX -> MessageType.INBOX
        Telephony.Mms.MESSAGE_BOX_SENT -> MessageType.SENT
        Telephony.Mms.MESSAGE_BOX_DRAFTS -> MessageType.DRAFT
        Telephony.Mms.MESSAGE_BOX_OUTBOX -> MessageType.OUTBOX
        Telephony.Mms.MESSAGE_BOX_FAILED -> MessageType.FAILED
        else -> MessageType.INBOX
    }

    private fun grantMmsSystemPermissions(context: Context, uri: Uri, flags: Int) {
        listOf("com.android.mms.service", "com.android.phone").forEach { pkg ->
            runCatching { context.grantUriPermission(pkg, uri, flags) }
        }
    }

    private fun resolveSenderName(context: Context, address: String): String? {
        val hasContacts = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasContacts) return null

        val candidates = ContactsDataSource.buildLookupCandidates(address)
        for (candidate in candidates) {
            val found = runCatching {
                val lookupUri = Uri.withAppendedPath(
                    ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                    Uri.encode(candidate)
                )
                context.contentResolver.query(
                    lookupUri,
                    arrayOf(ContactsContract.PhoneLookup.DISPLAY_NAME),
                    null,
                    null,
                    null
                )?.use { cursor ->
                    if (cursor.moveToFirst()) {
                        cursor.getString(0)?.trim()?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                }
            }.getOrNull()
            if (found != null) return found
        }
        return null
    }

    private fun Cursor.safeString(index: Int): String? =
        if (index >= 0 && !isNull(index)) getString(index) else null

    private fun Cursor.safeLong(index: Int, fallback: Long): Long =
        if (index >= 0 && !isNull(index)) getLong(index) else fallback

    private fun Cursor.safeInt(index: Int, fallback: Int): Int =
        if (index >= 0 && !isNull(index)) getInt(index) else fallback
}
