package com.example.data.sms

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import android.telephony.PhoneNumberUtils
import androidx.core.content.ContextCompat
import com.example.domain.model.ContactInfo
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

class ContactsDataSource(private val context: Context) {

    fun hasContactsPermission(): Boolean =
        ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED

    suspend fun loadAllContacts(): List<ContactInfo> = withContext(Dispatchers.IO) {
        if (!hasContactsPermission()) return@withContext emptyList()

        val contacts = mutableListOf<ContactInfo>()
        val seenKeys = HashSet<String>()

        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_ALTERNATIVE,
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
        )

        val sortOrder = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"

        try {
            val bestByPersonNumber = linkedMapOf<String, RankedContact>()
            val namedNormalizedKeys = HashSet<String>()
            val usedRowIds = HashSet<String>()

            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val altNameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_ALTERNATIVE)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val e164Idx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NORMALIZED_NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)
                val photoIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI)

                while (cursor.moveToNext()) {
                    val rawNumber = if (numIdx >= 0 && !cursor.isNull(numIdx)) {
                        cursor.getString(numIdx)?.trim().orEmpty()
                    } else {
                        ""
                    }
                    val e164Number = if (e164Idx >= 0 && !cursor.isNull(e164Idx)) {
                        cursor.getString(e164Idx)?.trim().orEmpty()
                    } else {
                        ""
                    }
                    val bestRaw = rawNumber.ifBlank { e164Number }
                    if (bestRaw.isBlank()) continue

                    val rawNormalized = normalizePhoneKey(bestRaw)
                    val e164Normalized = normalizePhoneKey(e164Number)
                    val hasExplicitPlus = sanitizeRawPhone(bestRaw).trimStart('(', ' ', '\t').startsWith("+")
                    val normalized = if (hasExplicitPlus) {
                        rawNormalized.ifBlank { e164Normalized }
                    } else {
                        e164Normalized.ifBlank { rawNormalized }
                    }
                    if (normalized.isBlank()) continue

                    val rawPrimaryName = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        cursor.getString(nameIdx)?.trim().orEmpty().takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val rawAltName = if (altNameIdx >= 0 && !cursor.isNull(altNameIdx)) {
                        cursor.getString(altNameIdx)?.trim().orEmpty().takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val explicitName = rawPrimaryName?.takeIf { isActualContactName(it, normalized) }
                        ?: rawAltName?.takeIf { isActualContactName(it, normalized) }
                    if (explicitName != null) {
                        namedNormalizedKeys.add(normalized)
                    }

                    val typeInt = if (typeIdx >= 0 && !cursor.isNull(typeIdx)) {
                        cursor.getInt(typeIdx)
                    } else {
                        ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE
                    }
                    val customLabel = if (labelIdx >= 0 && !cursor.isNull(labelIdx)) {
                        cursor.getString(labelIdx)
                    } else {
                        null
                    }
                    val typeLabel = runCatching {
                        ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                            context.resources,
                            typeInt,
                            customLabel
                        ).toString()
                    }.getOrDefault("Phone")

                    val contactId = if (idIdx >= 0 && !cursor.isNull(idIdx)) {
                        cursor.getLong(idIdx)
                    } else {
                        normalized.hashCode().toLong()
                    }

                    val photoUri = if (photoIdx >= 0 && !cursor.isNull(photoIdx)) {
                        cursor.getString(photoIdx)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }

                    val displayNumber = formatDisplayNumber(bestRaw)
                    val info = ContactInfo(
                        id = contactId,
                        displayName = explicitName ?: displayNumber,
                        phoneNumber = displayNumber,
                        normalizedNumber = normalized,
                        phoneTypeLabel = typeLabel,
                        photoUri = photoUri
                    )

                    val dedupeKey = if (explicitName != null) {
                        "${explicitName.lowercase(Locale.ROOT)}|$normalized"
                    } else {
                        "__unnamed__|$contactId|$normalized"
                    }
                    val score = scoreCandidate(
                        hasExplicitName = explicitName != null,
                        hasPhoto = photoUri != null,
                        rawNumber = bestRaw,
                        typeInt = typeInt
                    )
                    val candidate = RankedContact(
                        info = info,
                        hasExplicitName = explicitName != null,
                        score = score
                    )
                    val existing = bestByPersonNumber[dedupeKey]
                    if (existing == null || candidate.score > existing.score) {
                        bestByPersonNumber[dedupeKey] = candidate
                    }
                }
            }

            bestByPersonNumber.values
                .asSequence()
                .filter { entry ->
                    entry.hasExplicitName || entry.info.normalizedNumber !in namedNormalizedKeys
                }
                .sortedWith(compareBy<RankedContact> { !it.hasExplicitName }.thenBy { it.info.displayName.lowercase(Locale.ROOT) })
                .forEach { entry ->
                    val uniquePair = "${entry.info.id}_${entry.info.normalizedNumber}"
                    if (usedRowIds.add(uniquePair)) {
                        contacts.add(entry.info)
                    }
                }
        } catch (_: SecurityException) {
            return@withContext emptyList()
        } catch (_: Exception) {
            return@withContext emptyList()
        }

        contacts
    }

    suspend fun lookupContactByPhoneLookup(address: String): ContactInfo? = withContext(Dispatchers.IO) {
        if (!hasContactsPermission() || address.isBlank()) return@withContext null
        val normalized = normalizePhoneKey(address)
        val candidates = buildLookupCandidates(address, normalized)
        for (candidate in candidates) {
            val found = queryPhoneLookupSingle(candidate, normalized)
            if (found != null) return@withContext found
        }
        null
    }

    private fun queryPhoneLookupSingle(candidate: String, canonicalKey: String): ContactInfo? {
        return try {
            val lookupUri = android.net.Uri.withAppendedPath(
                ContactsContract.PhoneLookup.CONTENT_FILTER_URI,
                android.net.Uri.encode(candidate)
            )
            context.contentResolver.query(
                lookupUri,
                arrayOf(
                    ContactsContract.PhoneLookup.CONTACT_ID,
                    ContactsContract.PhoneLookup._ID,
                    ContactsContract.PhoneLookup.DISPLAY_NAME,
                    ContactsContract.PhoneLookup.NUMBER,
                    ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI
                ),
                null,
                null,
                null
            )?.use { cursor ->
                val contactIdIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.CONTACT_ID)
                val rowIdIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup._ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.DISPLAY_NAME)
                val numIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.NUMBER)
                val photoIdx = cursor.getColumnIndex(ContactsContract.PhoneLookup.PHOTO_THUMBNAIL_URI)

                var fallbackMatch: ContactInfo? = null
                // Scan all matching rows so an unnamed/raw-number row first in cursor does not hide a real saved contact
                while (cursor.moveToNext()) {
                    val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        cursor.getString(nameIdx)?.trim().orEmpty()
                    } else {
                        ""
                    }
                    val rawNum = if (numIdx >= 0 && !cursor.isNull(numIdx)) {
                        cursor.getString(numIdx)?.trim().orEmpty().ifBlank { candidate }
                    } else {
                        candidate
                    }
                    val effectiveNormalized = canonicalKey.ifBlank { normalizePhoneKey(rawNum) }
                    if (!isActualContactName(name, effectiveNormalized)) continue

                    val contactId = when {
                        contactIdIdx >= 0 && !cursor.isNull(contactIdIdx) -> cursor.getLong(contactIdIdx)
                        rowIdIdx >= 0 && !cursor.isNull(rowIdIdx) -> cursor.getLong(rowIdIdx)
                        else -> effectiveNormalized.hashCode().toLong()
                    }
                    val photoUri = if (photoIdx >= 0 && !cursor.isNull(photoIdx)) {
                        cursor.getString(photoIdx)?.takeIf { it.isNotBlank() }
                    } else {
                        null
                    }
                    val match = ContactInfo(
                        id = contactId,
                        displayName = name,
                        phoneNumber = formatDisplayNumber(rawNum),
                        normalizedNumber = effectiveNormalized,
                        phoneTypeLabel = "Phone",
                        photoUri = photoUri
                    )
                    if (photoUri != null) return match
                    if (fallbackMatch == null) fallbackMatch = match
                }
                fallbackMatch
            }
        } catch (_: SecurityException) {
            null
        } catch (_: Exception) {
            null
        }
    }

    private data class RankedContact(
        val info: ContactInfo,
        val hasExplicitName: Boolean,
        val score: Int
    )

    private fun scoreCandidate(
        hasExplicitName: Boolean,
        hasPhoto: Boolean,
        rawNumber: String,
        typeInt: Int
    ): Int {
        var score = 0
        if (hasExplicitName) score += 100
        if (hasPhoto) score += 20
        if (rawNumber.trim().startsWith("+")) score += 10
        if (typeInt == ContactsContract.CommonDataKinds.Phone.TYPE_MOBILE) score += 5
        return score
    }

    companion object {
        private val FORMAT_CHARS_REGEX = Regex("\\p{Cf}")
        private val SCHEME_PREFIX_REGEX = Regex("^(?:tel|sms|smsto):", RegexOption.IGNORE_CASE)
        private val CARRIER_TYPE_SUFFIX_REGEX = Regex("/TYPE=[A-Z0-9_-]+$", RegexOption.IGNORE_CASE)

        fun sanitizeRawPhone(raw: String): String {
            val cleaned = raw.replace(FORMAT_CHARS_REGEX, "")
                .trim()
                .replace(SCHEME_PREFIX_REGEX, "")
                .replace(CARRIER_TYPE_SUFFIX_REGEX, "")
                .trim()
            val delimIdx = cleaned.indexOfFirst { it == ';' || it == ',' }
            if (delimIdx > 0) {
                val base = cleaned.substring(0, delimIdx).trim()
                if (base.none { it.isLetter() } && base.count { it.isDigit() } >= 5) {
                    return base
                }
            }
            return cleaned
        }

        fun isActualContactName(candidateName: String?, canonicalKey: String): Boolean {
            val trimmed = candidateName?.trim().orEmpty()
            if (trimmed.isBlank()) return false
            if (trimmed.any { it.isLetter() }) return true
            val nameKey = normalizePhoneKey(trimmed)
            return nameKey.isNotBlank() && nameKey != canonicalKey
        }

        private fun isTanzanianSubscriberNumber(digits: String): Boolean =
            digits.length == 9 && (digits[0] == '7' || digits[0] == '6' || digits[0] == '2')

        fun normalizePhoneKey(raw: String): String {
            val trimmed = sanitizeRawPhone(raw)
            if (trimmed.isEmpty()) return ""
            // Alphanumeric sender IDs (e.g., M-PESA, TIGO4G) must never collapse into digits
            if (trimmed.any { it.isLetter() }) {
                return trimmed.lowercase(Locale.ROOT)
            }

            val normalized = runCatching { PhoneNumberUtils.normalizeNumber(trimmed) }.getOrNull() ?: trimmed
            val hadPlus = trimmed.trimStart('(', ' ', '\t').startsWith("+") || normalized.startsWith("+")
            val digitsOnly = normalized.filter { it.isDigit() }
            if (digitsOnly.isEmpty()) {
                return trimmed.lowercase(Locale.ROOT)
            }

            // Strip international direct dial "00" prefix when present on international numbers
            val internationalDigits = if (!hadPlus && digitsOnly.startsWith("00") && digitsOnly.length > 8) {
                digitsOnly.substring(2)
            } else {
                digitsOnly
            }

            // 1. Explicit Tanzanian country code formats: +255712345678, 255712345678, 00255712345678, +2550712345678
            if (internationalDigits.startsWith("255")) {
                val afterCode = internationalDigits.substring(3)
                if (afterCode.length == 9 && afterCode[0] in '1'..'9') {
                    return "255$afterCode"
                }
                if (afterCode.length == 10 && afterCode.startsWith("0") && afterCode[1] in '1'..'9') {
                    return "255${afterCode.substring(1)}"
                }
            }

            // 2. Local Tanzanian trunk-zero (0712345678) and bare 9-digit (712345678) formats
            if (!hadPlus) {
                if (digitsOnly.length == 10 && digitsOnly.startsWith("0") &&
                    isTanzanianSubscriberNumber(digitsOnly.substring(1))
                ) {
                    return "255${digitsOnly.substring(1)}"
                }
                if (digitsOnly.length == 9 && isTanzanianSubscriberNumber(digitsOnly)) {
                    return "255$digitsOnly"
                }
            }

            // 3. NANP / North America 11-digit format (+1 / 1 + 10 digits with NXX [2-9])
            if (internationalDigits.length == 11 &&
                internationalDigits.startsWith("1") &&
                internationalDigits[1] in '2'..'9'
            ) {
                return internationalDigits.substring(1)
            }

            // Preserve full canonical digits for other international numbers & short codes so different country codes never collide
            return internationalDigits
        }

        fun numbersMatch(first: String, second: String): Boolean {
            val k1 = normalizePhoneKey(first)
            val k2 = normalizePhoneKey(second)
            return k1.isNotBlank() && k1 == k2
        }

        fun buildLookupCandidates(rawAddress: String, canonicalKey: String = normalizePhoneKey(rawAddress)): List<String> {
            return buildList {
                val clean = sanitizeRawPhone(rawAddress)
                if (clean.isNotBlank()) add(clean)
                if (canonicalKey.startsWith("255") && canonicalKey.length == 12) {
                    val nsn = canonicalKey.substring(3)
                    add("+$canonicalKey")
                    add("0$nsn")
                    add(nsn)
                    add(canonicalKey)
                } else if (canonicalKey.isNotBlank() && canonicalKey != clean) {
                    if (canonicalKey.all { it.isDigit() } && canonicalKey.length >= 7) {
                        add("+$canonicalKey")
                    }
                    add(canonicalKey)
                } else if (canonicalKey.all { it.isDigit() } && canonicalKey.length >= 7) {
                    add("+$canonicalKey")
                }
            }.distinct()
        }

        fun matchesContactQuery(contact: ContactInfo, rawQuery: String): Boolean {
            val trimmed = sanitizeRawPhone(rawQuery)
            if (trimmed.isEmpty()) return true
            if (contact.displayName.contains(trimmed, ignoreCase = true) ||
                contact.phoneNumber.contains(trimmed, ignoreCase = true)
            ) {
                return true
            }
            val queryDigits = trimmed.filter { it.isDigit() }
            if (queryDigits.length < 2) return false

            val contactCanonical = normalizePhoneKey(contact.normalizedNumber.ifBlank { contact.phoneNumber })
            if (contact.normalizedNumber.contains(queryDigits) || contactCanonical.contains(queryDigits)) {
                return true
            }
            if (queryDigits.startsWith("0") && queryDigits.length >= 3) {
                val withoutZero = queryDigits.substring(1)
                if (contactCanonical.contains(withoutZero) || contact.normalizedNumber.contains(withoutZero)) {
                    return true
                }
            }
            if (queryDigits.length >= 6) {
                val queryCanonical = normalizePhoneKey(trimmed)
                if (queryCanonical.isNotBlank() && queryCanonical == contactCanonical) {
                    return true
                }
            }
            return false
        }

        fun formatDisplayNumber(raw: String): String {
            val clean = sanitizeRawPhone(raw)
            if (clean.isBlank()) return ""
            if (clean.any { it.isLetter() } || clean.filter { it.isDigit() }.length <= 6) {
                return clean
            }
            return runCatching {
                PhoneNumberUtils.formatNumber(clean, Locale.getDefault().country)
            }.getOrNull() ?: clean
        }
    }
}
