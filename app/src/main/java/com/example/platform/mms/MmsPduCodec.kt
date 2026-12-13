package com.example.platform.mms

import java.io.ByteArrayOutputStream
import java.nio.charset.StandardCharsets

data class MmsOutgoingPart(
    val contentType: String,
    val fileName: String,
    val data: ByteArray,
    val charsetMib: Int? = null
)

data class MmsNotificationInfo(
    val transactionId: String,
    val contentLocation: String,
    val fromAddress: String?,
    val messageSize: Long
)

data class ParsedMmsPart(
    val contentType: String,
    val fileName: String,
    val textContent: String?,
    val data: ByteArray
)

data class ParsedMmsMessage(
    val messageType: Int,
    val transactionId: String?,
    val messageId: String?,
    val responseStatus: Int,
    val fromAddress: String?,
    val toAddresses: List<String>,
    val subject: String?,
    val dateEpochSeconds: Long,
    val parts: List<ParsedMmsPart>
)

/**
 * Pure Kotlin OMA MMS Encapsulation (WAP-209) binary PDU codec supporting:
 * - M-Send.req (0x80) encoding with multipart/mixed parts
 * - M-Notification.ind (0x82) decoding from WAP_PUSH_DELIVER
 * - M-Retrieve.conf (0x84) / M-Send.conf (0x81) decoding
 */
object MmsPduCodec {

    const val PDU_TYPE_SEND_REQ = 0x80
    const val PDU_TYPE_SEND_CONF = 0x81
    const val PDU_TYPE_NOTIFICATION_IND = 0x82
    const val PDU_TYPE_RETRIEVE_CONF = 0x84
    const val RESPONSE_STATUS_OK = 0x80

    private const val HDR_BCC = 0x81
    private const val HDR_CC = 0x82
    private const val HDR_CONTENT_LOCATION = 0x83
    private const val HDR_CONTENT_TYPE = 0x84
    private const val HDR_DATE = 0x85
    private const val HDR_EXPIRY = 0x88
    private const val HDR_FROM = 0x89
    private const val HDR_MESSAGE_CLASS = 0x8A
    private const val HDR_MESSAGE_ID = 0x8B
    private const val HDR_MESSAGE_TYPE = 0x8C
    private const val HDR_MMS_VERSION = 0x8D
    private const val HDR_MESSAGE_SIZE = 0x8E
    private const val HDR_RESPONSE_STATUS = 0x92
    private const val HDR_SUBJECT = 0x96
    private const val HDR_TO = 0x97
    private const val HDR_TRANSACTION_ID = 0x98

    private const val WELL_KNOWN_MULTIPART_MIXED = 0x23
    private const val CHARSET_UTF8 = 106

    fun encodeSendRequest(
        transactionId: String,
        recipientAddress: String,
        parts: List<MmsOutgoingPart>,
        subject: String? = null
    ): ByteArray {
        val out = ByteArrayOutputStream()

        // X-Mms-Message-Type: m-send-req
        out.write(HDR_MESSAGE_TYPE)
        out.write(PDU_TYPE_SEND_REQ)

        // X-Mms-Transaction-Id
        out.write(HDR_TRANSACTION_ID)
        writeTextString(out, transactionId)

        // X-Mms-MMS-Version: 1.2 (major 1, minor 2 -> 0x92)
        out.write(HDR_MMS_VERSION)
        out.write(0x92)

        // Date (seconds)
        out.write(HDR_DATE)
        writeLongInteger(out, System.currentTimeMillis() / 1000L)

        // From: Insert-address-token (0x01, 0x81)
        out.write(HDR_FROM)
        out.write(0x01)
        out.write(0x81)

        // To: recipient/TYPE=PLMN
        out.write(HDR_TO)
        val formattedRecipient = formatPlmnAddress(recipientAddress)
        writeEncodedStringValue(out, formattedRecipient)

        if (!subject.isNullOrBlank()) {
            out.write(HDR_SUBJECT)
            writeEncodedStringValue(out, subject)
        }

        // X-Mms-Message-Class: Personal (0x80)
        out.write(HDR_MESSAGE_CLASS)
        out.write(0x80)

        // Content-Type: application/vnd.wap.multipart.mixed (short-integer 0x23 | 0x80 = 0xA3)
        out.write(HDR_CONTENT_TYPE)
        out.write(WELL_KNOWN_MULTIPART_MIXED or 0x80)

        // Multipart body: nEntries (uintvar) + parts
        writeUintvar(out, parts.size)
        parts.forEachIndexed { index, part ->
            val partHeaders = ByteArrayOutputStream()
            // Content-Type header inside part (no field tag; value-first per WAP-230)
            val ctBytes = part.contentType.toByteArray(StandardCharsets.US_ASCII)
            if (part.charsetMib != null) {
                // Content-Type general form: Value-length Content-type-value Parameters
                val ctValue = ByteArrayOutputStream()
                ctValue.write(ctBytes)
                ctValue.write(0x00)
                ctValue.write(0x81) // Well-known Charset parameter
                ctValue.write(part.charsetMib or 0x80)
                val ctArray = ctValue.toByteArray()
                writeValueLength(partHeaders, ctArray.size)
                partHeaders.write(ctArray)
            } else {
                partHeaders.write(ctBytes)
                partHeaders.write(0x00)
            }

            // Content-Location header (0x8E in WSP part headers) & Content-ID (0xC0)
            val name = part.fileName.ifBlank { "part_$index" }
            partHeaders.write(0x8E) // Content-Location
            writeTextString(partHeaders, name)

            val headerBytes = partHeaders.toByteArray()
            writeUintvar(out, headerBytes.size)
            writeUintvar(out, part.data.size)
            out.write(headerBytes)
            out.write(part.data)
        }

        return out.toByteArray()
    }

    fun parseNotificationInd(data: ByteArray): MmsNotificationInfo? {
        if (data.isEmpty()) return null
        val reader = ByteReader(data)
        var msgType = -1
        var transactionId = ""
        var contentLocation = ""
        var fromAddress: String? = null
        var msgSize = 0L

        while (reader.hasRemaining()) {
            val header = reader.readByte()
            when (header) {
                HDR_MESSAGE_TYPE -> msgType = reader.readByte()
                HDR_TRANSACTION_ID -> transactionId = reader.readTextString()
                HDR_MMS_VERSION -> reader.readByte()
                HDR_CONTENT_LOCATION -> contentLocation = reader.readTextString()
                HDR_FROM -> fromAddress = reader.readFromValue()
                HDR_MESSAGE_SIZE -> msgSize = reader.readLongInteger()
                HDR_EXPIRY -> reader.skipValueLengthOrToken()
                HDR_MESSAGE_CLASS -> reader.skipShortIntOrText()
                HDR_SUBJECT -> reader.readEncodedString()
                HDR_CONTENT_TYPE -> break
                else -> {
                    if (header >= 0x80) {
                        reader.skipGenericHeaderValue()
                    } else {
                        break
                    }
                }
            }
        }

        if (msgType != PDU_TYPE_NOTIFICATION_IND || contentLocation.isBlank()) {
            return null
        }
        return MmsNotificationInfo(
            transactionId = transactionId.ifBlank { "tx_${System.currentTimeMillis()}" },
            contentLocation = contentLocation,
            fromAddress = fromAddress,
            messageSize = msgSize
        )
    }

    fun parseRetrieveConf(data: ByteArray): ParsedMmsMessage? {
        if (data.isEmpty()) return null
        val reader = ByteReader(data)
        var msgType = -1
        var transactionId: String? = null
        var messageId: String? = null
        var responseStatus = RESPONSE_STATUS_OK
        var fromAddress: String? = null
        val toAddresses = mutableListOf<String>()
        var subject: String? = null
        var dateSeconds = System.currentTimeMillis() / 1000L
        var contentTypePresent = false

        while (reader.hasRemaining()) {
            val header = reader.readByte()
            when (header) {
                HDR_MESSAGE_TYPE -> msgType = reader.readByte()
                HDR_TRANSACTION_ID -> transactionId = reader.readTextString()
                HDR_MESSAGE_ID -> messageId = reader.readTextString()
                HDR_MMS_VERSION -> reader.readByte()
                HDR_DATE -> dateSeconds = reader.readLongInteger()
                HDR_FROM -> fromAddress = reader.readFromValue()
                HDR_TO, HDR_CC, HDR_BCC -> {
                    val addr = reader.readEncodedString().substringBefore("/TYPE=").trim()
                    if (addr.isNotBlank() && header == HDR_TO) {
                        toAddresses.add(addr)
                    }
                }
                HDR_SUBJECT -> subject = reader.readEncodedString()
                HDR_RESPONSE_STATUS -> responseStatus = reader.readByte()
                HDR_MESSAGE_CLASS -> reader.skipShortIntOrText()
                HDR_MESSAGE_SIZE -> reader.readLongInteger()
                HDR_CONTENT_TYPE -> {
                    reader.skipContentTypeValue()
                    contentTypePresent = true
                    break
                }
                else -> {
                    if (header >= 0x80) {
                        reader.skipGenericHeaderValue()
                    } else {
                        break
                    }
                }
            }
        }

        if (msgType == -1) return null

        val parts = mutableListOf<ParsedMmsPart>()
        if (contentTypePresent && reader.hasRemaining()) {
            val partCount = reader.readUintvar().coerceIn(0, 32)
            repeat(partCount) { index ->
                if (!reader.hasRemaining()) return@repeat
                val headersLen = reader.readUintvar().coerceAtLeast(0)
                val dataLen = reader.readUintvar().coerceAtLeast(0)
                val headersEnd = (reader.position + headersLen).coerceAtMost(data.size)

                val partMeta = reader.readPartHeaders(headersEnd)
                reader.position = headersEnd

                val safeDataEnd = (reader.position + dataLen).coerceAtMost(data.size)
                val partBytes = if (safeDataEnd > reader.position) {
                    data.copyOfRange(reader.position, safeDataEnd)
                } else {
                    ByteArray(0)
                }
                reader.position = safeDataEnd

                val mime = partMeta.contentType.ifBlank { "application/octet-stream" }
                if (!mime.equals("application/smil", ignoreCase = true)) {
                    val text = if (mime.startsWith("text/", ignoreCase = true) &&
                        !mime.contains("vcard", ignoreCase = true)
                    ) {
                        String(partBytes, StandardCharsets.UTF_8)
                    } else {
                        null
                    }
                    parts.add(
                        ParsedMmsPart(
                            contentType = mime,
                            fileName = partMeta.fileName.ifBlank { "part_$index" },
                            textContent = text,
                            data = partBytes
                        )
                    )
                }
            }
        }

        return ParsedMmsMessage(
            messageType = msgType,
            transactionId = transactionId,
            messageId = messageId,
            responseStatus = responseStatus,
            fromAddress = fromAddress?.substringBefore("/TYPE=")?.trim(),
            toAddresses = toAddresses,
            subject = subject,
            dateEpochSeconds = dateSeconds,
            parts = parts
        )
    }

    private fun formatPlmnAddress(raw: String): String {
        val cleaned = raw.trim()
        return if (cleaned.contains("/TYPE=", ignoreCase = true) || cleaned.contains("@")) {
            cleaned
        } else {
            "$cleaned/TYPE=PLMN"
        }
    }

    private fun writeTextString(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        if (bytes.isNotEmpty() && (bytes[0].toInt() and 0xFF) >= 0x80) {
            out.write(0x7F)
        }
        out.write(bytes)
        out.write(0x00)
    }

    private fun writeEncodedStringValue(out: ByteArrayOutputStream, text: String) {
        val bytes = text.toByteArray(StandardCharsets.UTF_8)
        val hasNonAscii = bytes.any { (it.toInt() and 0x80) != 0 }
        if (!hasNonAscii) {
            writeTextString(out, text)
        } else {
            val inner = ByteArrayOutputStream()
            inner.write(CHARSET_UTF8 or 0x80)
            inner.write(bytes)
            inner.write(0x00)
            val arr = inner.toByteArray()
            writeValueLength(out, arr.size)
            out.write(arr)
        }
    }

    private fun writeLongInteger(out: ByteArrayOutputStream, value: Long) {
        val temp = ByteArray(8)
        var v = value
        var count = 0
        do {
            temp[7 - count] = (v and 0xFF).toByte()
            v = v ushr 8
            count++
        } while (v != 0L && count < 8)
        out.write(count)
        out.write(temp, 8 - count, count)
    }

    private fun writeValueLength(out: ByteArrayOutputStream, length: Int) {
        if (length <= 30) {
            out.write(length)
        } else {
            out.write(31)
            writeUintvar(out, length)
        }
    }

    private fun writeUintvar(out: ByteArrayOutputStream, value: Int) {
        var v = value
        val buf = IntArray(5)
        var idx = 0
        buf[idx++] = v and 0x7F
        v = v ushr 7
        while (v > 0 && idx < 5) {
            buf[idx++] = (v and 0x7F) or 0x80
            v = v ushr 7
        }
        for (i in idx - 1 downTo 0) {
            out.write(buf[i])
        }
    }

    private data class PartHeaderMeta(
        val contentType: String,
        val fileName: String
    )

    private class ByteReader(private val data: ByteArray) {
        var position: Int = 0

        fun hasRemaining(): Boolean = position < data.size

        fun peek(): Int = if (position < data.size) data[position].toInt() and 0xFF else -1

        fun readByte(): Int = if (position < data.size) data[position++].toInt() and 0xFF else 0

        fun readUintvar(): Int {
            var result = 0
            var count = 0
            while (hasRemaining() && count < 5) {
                val b = readByte()
                result = (result shl 7) or (b and 0x7F)
                count++
                if ((b and 0x80) == 0) break
            }
            return result
        }

        fun readValueLength(): Int {
            val first = readByte()
            return if (first < 31) first else readUintvar()
        }

        fun readTextString(): String {
            if (!hasRemaining()) return ""
            if (peek() == 0x7F) readByte()
            val start = position
            while (hasRemaining() && (data[position].toInt() and 0xFF) != 0) {
                position++
            }
            val result = String(data, start, position - start, StandardCharsets.UTF_8)
            if (hasRemaining() && data[position].toInt() == 0) position++
            return result
        }

        fun readEncodedString(): String {
            if (!hasRemaining()) return ""
            val first = peek()
            return if (first <= 31) {
                val len = readValueLength()
                val end = (position + len).coerceAtMost(data.size)
                if (position < end) {
                    val charsetPeek = peek()
                    if (charsetPeek >= 0x80) readByte() else if (charsetPeek <= 31) readLongInteger()
                    val textEnd = if (end > position && data[end - 1].toInt() == 0) end - 1 else end
                    val s = String(data, position, (textEnd - position).coerceAtLeast(0), StandardCharsets.UTF_8)
                    position = end
                    s
                } else {
                    ""
                }
            } else {
                readTextString()
            }
        }

        fun readLongInteger(): Long {
            val len = readByte().coerceIn(0, 8)
            var result = 0L
            repeat(len) {
                result = (result shl 8) or readByte().toLong()
            }
            return result
        }

        fun readFromValue(): String? {
            val len = readValueLength()
            val end = (position + len).coerceAtMost(data.size)
            if (!hasRemaining()) return null
            val token = readByte()
            val addr = if (token == 0x80 && position < end) {
                val raw = readEncodedString()
                raw.substringBefore("/TYPE=").trim()
            } else {
                null
            }
            position = end
            return addr
        }

        fun skipShortIntOrText() {
            val p = peek()
            if (p >= 0x80) {
                readByte()
            } else {
                readTextString()
            }
        }

        fun skipValueLengthOrToken() {
            val p = peek()
            if (p <= 31) {
                val len = readValueLength()
                position = (position + len).coerceAtMost(data.size)
            } else {
                readByte()
            }
        }

        fun skipContentTypeValue() {
            val p = peek()
            when {
                p <= 31 -> {
                    val len = readValueLength()
                    position = (position + len).coerceAtMost(data.size)
                }
                p >= 0x80 -> readByte()
                else -> readTextString()
            }
        }

        fun skipGenericHeaderValue() {
            val p = peek()
            when {
                p < 0 -> return
                p <= 30 -> {
                    val len = readByte()
                    position = (position + len).coerceAtMost(data.size)
                }
                p == 31 -> {
                    readByte()
                    val len = readUintvar()
                    position = (position + len).coerceAtMost(data.size)
                }
                p >= 0x80 -> readByte()
                else -> readTextString()
            }
        }

        fun readPartHeaders(headersEnd: Int): PartHeaderMeta {
            if (position >= headersEnd) return PartHeaderMeta("application/octet-stream", "")
            var contentType = "application/octet-stream"
            var fileName = ""

            // First item in WSP part headers is Content-Type
            val first = peek()
            contentType = when {
                first in 0..31 -> {
                    val len = readValueLength()
                    val ctEnd = (position + len).coerceAtMost(headersEnd)
                    val parsed = if (peek() >= 0x80) {
                        wellKnownMime(readByte() and 0x7F)
                    } else {
                        readTextString()
                    }
                    // Look for name parameter inside Content-Type params if present
                    while (position < ctEnd) {
                        val param = readByte()
                        if (param == 0x85 || param == 0x99) { // name / filename
                            fileName = readTextString()
                        } else if (param >= 0x80) {
                            if (peek() >= 0x80) readByte() else if (peek() > 0 && peek() <= 31) skipValueLengthOrToken() else readTextString()
                        } else {
                            position = ctEnd
                        }
                    }
                    position = ctEnd
                    parsed
                }
                first >= 0x80 -> wellKnownMime(readByte() and 0x7F)
                else -> readTextString()
            }

            while (position < headersEnd) {
                val hdr = readByte()
                val rawTag = hdr and 0x7F
                when (hdr) {
                    0x8E -> fileName = readTextString() // Content-Location
                    0xC0 -> readTextString() // Content-ID
                    0xAE -> { // Content-Disposition
                        val len = readValueLength()
                        position = (position + len).coerceAtMost(headersEnd)
                    }
                    else -> {
                        if (rawTag == 0x0E) {
                            fileName = readTextString()
                        } else if (peek() <= 31) {
                            skipValueLengthOrToken()
                        } else if (peek() >= 0x80) {
                            readByte()
                        } else {
                            readTextString()
                        }
                    }
                }
            }

            return PartHeaderMeta(contentType = contentType, fileName = fileName)
        }

        private fun wellKnownMime(code: Int): String = when (code) {
            0x03 -> "text/plain"
            0x07 -> "text/x-vCalendar"
            0x08 -> "text/x-vCard"
            0x1D -> "image/gif"
            0x1E -> "image/jpeg"
            0x20 -> "image/png"
            0x23 -> "application/vnd.wap.multipart.mixed"
            0x33 -> "application/vnd.wap.multipart.related"
            else -> "application/octet-stream"
        }
    }
}
