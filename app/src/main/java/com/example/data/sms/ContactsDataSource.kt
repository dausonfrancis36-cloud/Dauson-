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
            ContactsContract.CommonDataKinds.Phone.NUMBER,
            ContactsContract.CommonDataKinds.Phone.TYPE,
            ContactsContract.CommonDataKinds.Phone.LABEL,
            ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI
        )

        val sortOrder = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"

        try {
            context.contentResolver.query(
                ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
                projection,
                null,
                null,
                sortOrder
            )?.use { cursor ->
                val idIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.LABEL)
                val photoIdx = cursor.getColumnIndex(ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI)

                while (cursor.moveToNext()) {
                    val rawNumber = if (numIdx >= 0 && !cursor.isNull(numIdx)) {
                        cursor.getString(numIdx)?.trim().orEmpty()
                    } else {
                        ""
                    }
                    if (rawNumber.isBlank()) continue

                    val normalized = normalizePhoneKey(rawNumber)
                    val name = if (nameIdx >= 0 && !cursor.isNull(nameIdx)) {
                        cursor.getString(nameIdx)?.trim().orEmpty()
                    } else {
                        ""
                    }
                    val dedupeKey = "$name|$normalized"
                    if (!seenKeys.add(dedupeKey)) continue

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
                        cursor.getString(photoIdx)
                    } else {
                        null
                    }

                    contacts.add(
                        ContactInfo(
                            id = contactId,
                            displayName = name.ifBlank { formatDisplayNumber(rawNumber) },
                            phoneNumber = formatDisplayNumber(rawNumber),
                            normalizedNumber = normalized,
                            phoneTypeLabel = typeLabel,
                            photoUri = photoUri
                        )
                    )
                }
            }
        } catch (_: SecurityException) {
            return@withContext emptyList()
        } catch (_: Exception) {
            return@withContext emptyList()
        }

        contacts
    }

    companion object {
        fun normalizePhoneKey(raw: String): String {
            val normalized = runCatching { PhoneNumberUtils.normalizeNumber(raw) }.getOrNull() ?: raw
            val digitsOnly = normalized.filter { it.isDigit() }
            return if (digitsOnly.length > 10) {
                digitsOnly.takeLast(10)
            } else if (digitsOnly.isNotEmpty()) {
                digitsOnly
            } else {
                raw.trim().lowercase(Locale.ROOT)
            }
        }

        fun formatDisplayNumber(raw: String): String {
            if (raw.isBlank()) return ""
            if (raw.any { it.isLetter() } || raw.filter { it.isDigit() }.length <= 6) {
                return raw.trim()
            }
            return runCatching {
                PhoneNumberUtils.formatNumber(raw, Locale.getDefault().country)
            }.getOrNull() ?: raw.trim()
        }
    }
}
