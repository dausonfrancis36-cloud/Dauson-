package com.example.data.sms

import android.content.Context
import android.net.Uri
import android.provider.ContactsContract
import android.provider.OpenableColumns
import android.webkit.MimeTypeMap
import androidx.core.content.FileProvider
import com.example.domain.model.AttachmentKind
import com.example.domain.model.MessageAttachment
import com.example.domain.model.MmsCompatibility
import com.example.domain.model.formatByteSize
import java.io.File
import java.util.Locale
import java.util.UUID

object AttachmentResolver {

    const val DEFAULT_CARRIER_MMS_MAX_BYTES = 1_024 * 1024L // 1 MB conservative default
    const val IMAGE_COMPRESS_THRESHOLD_BYTES = 450 * 1024L

    fun inspectPickedMedia(
        context: Context,
        uri: Uri,
        requestedKind: AttachmentKind? = null,
        carrierMaxBytes: Long = DEFAULT_CARRIER_MMS_MAX_BYTES
    ): MessageAttachment {
        val meta = queryUriMetadata(context, uri)
        val mime = meta.mimeType.ifBlank {
            when (requestedKind) {
                AttachmentKind.IMAGE -> "image/jpeg"
                AttachmentKind.VIDEO -> "video/mp4"
                AttachmentKind.AUDIO -> "audio/mpeg"
                AttachmentKind.VCARD -> "text/x-vcard"
                else -> "application/octet-stream"
            }
        }.lowercase(Locale.ROOT)

        val resolvedKind = requestedKind ?: classifyMime(mime, meta.displayName)
        return validateAttachment(
            id = UUID.randomUUID().toString(),
            kind = resolvedKind,
            uriString = uri.toString(),
            displayName = meta.displayName,
            mimeType = mime,
            sizeBytes = meta.sizeBytes,
            carrierMaxBytes = carrierMaxBytes
        )
    }

    fun validateAttachment(
        id: String = UUID.randomUUID().toString(),
        kind: AttachmentKind,
        uriString: String?,
        displayName: String,
        mimeType: String,
        sizeBytes: Long,
        carrierMaxBytes: Long = DEFAULT_CARRIER_MMS_MAX_BYTES,
        vCardPayload: String? = null,
        locationCoordinates: String? = null,
        locationLink: String? = null
    ): MessageAttachment {
        val safeLimit = carrierMaxBytes.coerceAtLeast(300 * 1024L)
        val normalizedMime = mimeType.lowercase(Locale.ROOT)

        val (compat, note) = when (kind) {
            AttachmentKind.IMAGE -> {
                if (sizeBytes > safeLimit || sizeBytes > IMAGE_COMPRESS_THRESHOLD_BYTES) {
                    MmsCompatibility.REQUIRES_COMPRESSION to
                        "Image (${formatByteSize(sizeBytes)}) will be resized for carrier MMS (${formatByteSize(safeLimit)} limit)."
                } else {
                    MmsCompatibility.COMPATIBLE to null
                }
            }

            AttachmentKind.VIDEO -> {
                if (sizeBytes <= 0L) {
                    MmsCompatibility.COMPATIBLE to "Video size unknown; carrier limit ~${formatByteSize(safeLimit)}."
                } else if (sizeBytes > safeLimit) {
                    MmsCompatibility.UNSUPPORTED_DIRECT_MMS to
                        "Video is ${formatByteSize(sizeBytes)}, exceeding MMS limit (${formatByteSize(safeLimit)}). Use Share via Apps instead."
                } else {
                    MmsCompatibility.COMPATIBLE to null
                }
            }

            AttachmentKind.AUDIO -> {
                if (sizeBytes > safeLimit) {
                    MmsCompatibility.UNSUPPORTED_DIRECT_MMS to
                        "Audio is ${formatByteSize(sizeBytes)}, exceeding MMS limit (${formatByteSize(safeLimit)}). Use Share via Apps instead."
                } else {
                    MmsCompatibility.COMPATIBLE to null
                }
            }

            AttachmentKind.DOCUMENT -> {
                MmsCompatibility.UNSUPPORTED_DIRECT_MMS to
                    "Carrier MMS does not reliably deliver PDF/DOCX files ($normalizedMime). Share directly via Email/Drive or another app."
            }

            AttachmentKind.VCARD -> MmsCompatibility.COMPATIBLE to null

            AttachmentKind.LOCATION -> MmsCompatibility.COMPATIBLE to
                "One-time static location link sent via SMS (no live tracking)."
        }

        return MessageAttachment(
            id = id,
            kind = kind,
            uriString = uriString,
            displayName = displayName,
            mimeType = normalizedMime,
            sizeBytes = sizeBytes,
            vCardPayload = vCardPayload,
            locationCoordinates = locationCoordinates,
            locationLink = locationLink,
            compatibility = compat,
            compatibilityNote = note
        )
    }

    fun buildContactVCardAttachment(context: Context, contactUri: Uri): MessageAttachment? {
        val cr = context.contentResolver
        var displayName = "Contact"
        var lookupKey: String? = null
        var contactId = -1L

        runCatching {
            cr.query(
                contactUri,
                arrayOf(
                    ContactsContract.Contacts._ID,
                    ContactsContract.Contacts.DISPLAY_NAME_PRIMARY,
                    ContactsContract.Contacts.LOOKUP_KEY
                ),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idIdx = cursor.getColumnIndex(ContactsContract.Contacts._ID)
                    val nameIdx = cursor.getColumnIndex(ContactsContract.Contacts.DISPLAY_NAME_PRIMARY)
                    val lookupIdx = cursor.getColumnIndex(ContactsContract.Contacts.LOOKUP_KEY)
                    if (idIdx >= 0 && !cursor.isNull(idIdx)) contactId = cursor.getLong(idIdx)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        displayName = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: displayName
                    }
                    if (lookupIdx >= 0 && !cursor.isNull(lookupIdx)) lookupKey = cursor.getString(lookupIdx)
                }
            }
        }

        val vcardTextFromSystem = lookupKey?.let { key ->
            runCatching {
                val vcardUri = Uri.withAppendedPath(ContactsContract.Contacts.CONTENT_VCARD_URI, key)
                cr.openInputStream(vcardUri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()
        }?.takeIf { it.contains("BEGIN:VCARD", ignoreCase = true) }

        val finalVCard = vcardTextFromSystem ?: buildFallbackVCard(context, contactId, displayName)
        if (finalVCard.isBlank()) return null

        val safeFileName = "${displayName.replace(Regex("[^A-Za-z0-9_-]"), "_").ifBlank { "contact" }}.vcf"
        val dir = File(context.cacheDir, "attachments").apply { mkdirs() }
        val file = File(dir, "${System.currentTimeMillis()}_$safeFileName")
        file.writeText(finalVCard, Charsets.UTF_8)

        val contentUri = runCatching {
            FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", file)
        }.getOrNull()

        return MessageAttachment(
            id = UUID.randomUUID().toString(),
            kind = AttachmentKind.VCARD,
            uriString = contentUri?.toString(),
            displayName = safeFileName,
            mimeType = "text/x-vcard",
            sizeBytes = file.length(),
            vCardPayload = finalVCard,
            compatibility = MmsCompatibility.COMPATIBLE,
            compatibilityNote = "vCard (.vcf) ready for MMS, or formatted contact text via SMS."
        )
    }

    fun buildStaticLocationAttachment(
        latitude: Double,
        longitude: Double,
        label: String? = null
    ): MessageAttachment {
        val latRounded = String.format(Locale.US, "%.6f", latitude)
        val lngRounded = String.format(Locale.US, "%.6f", longitude)
        val coords = "$latRounded, $lngRounded"
        val mapsLink = "https://maps.google.com/?q=$latRounded,$lngRounded"
        val title = label?.takeIf { it.isNotBlank() } ?: "Location ($coords)"

        return MessageAttachment(
            id = UUID.randomUUID().toString(),
            kind = AttachmentKind.LOCATION,
            uriString = null,
            displayName = title,
            mimeType = "text/plain",
            sizeBytes = 0L,
            locationCoordinates = coords,
            locationLink = mapsLink,
            compatibility = MmsCompatibility.COMPATIBLE,
            compatibilityNote = "Static location link sent over SMS (no live location tracking)."
        )
    }

    fun buildManualLocationAttachment(placeText: String): MessageAttachment {
        val clean = placeText.trim()
        val encoded = Uri.encode(clean)
        val mapsLink = "https://maps.google.com/?q=$encoded"
        return MessageAttachment(
            id = UUID.randomUUID().toString(),
            kind = AttachmentKind.LOCATION,
            uriString = null,
            displayName = clean,
            mimeType = "text/plain",
            sizeBytes = 0L,
            locationCoordinates = clean,
            locationLink = mapsLink,
            compatibility = MmsCompatibility.COMPATIBLE,
            compatibilityNote = "Static place link sent over SMS."
        )
    }

    private fun buildFallbackVCard(context: Context, contactId: Long, displayName: String): String {
        val phones = mutableListOf<String>()
        if (contactId > 0L) {
            runCatching {
                context.contentResolver.query(
                    ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                    arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
                    "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
                    arrayOf(contactId.toString()),
                    null
                )?.use { cursor ->
                    val idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                    while (cursor.moveToNext()) {
                        if (idx >= 0 && !cursor.isNull(idx)) {
                            cursor.getString(idx)?.takeIf { it.isNotBlank() }?.let { phones.add(it.trim()) }
                        }
                    }
                }
            }
        }
        return buildString {
            appendLine("BEGIN:VCARD")
            appendLine("VERSION:3.0")
            appendLine("FN:$displayName")
            phones.distinct().forEach { num ->
                appendLine("TEL;TYPE=CELL:$num")
            }
            appendLine("END:VCARD")
        }
    }

    fun classifyMime(mimeType: String, fileName: String): AttachmentKind {
        val lower = mimeType.lowercase(Locale.ROOT)
        return when {
            lower.startsWith("image/") -> AttachmentKind.IMAGE
            lower.startsWith("video/") -> AttachmentKind.VIDEO
            lower.startsWith("audio/") -> AttachmentKind.AUDIO
            lower.contains("vcard") || fileName.endsWith(".vcf", ignoreCase = true) -> AttachmentKind.VCARD
            else -> AttachmentKind.DOCUMENT
        }
    }

    private data class UriMeta(
        val displayName: String,
        val sizeBytes: Long,
        val mimeType: String
    )

    private fun queryUriMetadata(context: Context, uri: Uri): UriMeta {
        val cr = context.contentResolver
        var name = "attachment"
        var size = 0L
        runCatching {
            cr.query(
                uri,
                arrayOf(OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE),
                null,
                null,
                null
            )?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val nameIdx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    val sizeIdx = cursor.getColumnIndex(OpenableColumns.SIZE)
                    if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        name = cursor.getString(nameIdx)?.takeIf { it.isNotBlank() } ?: name
                    }
                    if (sizeIdx >= 0 && !cursor.isNull(sizeIdx)) {
                        size = cursor.getLong(sizeIdx).coerceAtLeast(0L)
                    }
                }
            }
        }
        if (size <= 0L) {
            runCatching {
                cr.openAssetFileDescriptor(uri, "r")?.use { afd ->
                    if (afd.length > 0L) size = afd.length
                }
            }
        }
        val type = cr.getType(uri) ?: run {
            val ext = MimeTypeMap.getFileExtensionFromUrl(name)
            MimeTypeMap.getSingleton().getMimeTypeFromExtension(ext.lowercase(Locale.ROOT)).orEmpty()
        }
        return UriMeta(displayName = name, sizeBytes = size, mimeType = type)
    }
}
