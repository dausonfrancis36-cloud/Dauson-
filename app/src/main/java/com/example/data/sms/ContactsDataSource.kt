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
                val idIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
                val nameIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
                val numIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.NUMBER)
                val typeIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.TYPE)
                val labelIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.LABEL)
                val photoIdx = cursor.getColumnIndexOrThrow(ContactsContract.CommonDataKinds.Phone.PHOTO_THUMBNAIL_URI)

                while (cursor.moveToNext()) {
                    val rawNumber = cursor.getString(numIdx)?.trim().orEmpty()
                    if (rawNumber.isBlank()) continue
                    val normalized = normalizePhoneKey(rawNumber)
                    val name = cursor.getString(nameIdx)?.trim().orEmpty()
                    val dedupeKey = "$name|$normalized"
                    if (!seenKeys.add(dedupeKey)) continue

                    val typeInt = cursor.getInt(typeIdx)
                    val customLabel = cursor.getString(labelIdx)
                    val typeLabel = ContactsContract.CommonDataKinds.Phone.getTypeLabel(
                        context.resources,
                        typeInt,
                        customLabel
                    ).toString()

                    contacts.add(
                        ContactInfo(
                            id = cursor.getLong(idIdx),
                            displayName = name.ifBlank { formatDisplayNumber(rawNumber) },
                            phoneNumber = formatDisplayNumber(rawNumber),
                            normalizedNumber = normalized,
                            phoneTypeLabel = typeLabel,
                            photoUri = cursor.getString(photoIdx)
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
            val normalized = PhoneNumberUtils.normalizeNumber(raw) ?: raw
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
            // Preserve short codes or alphanumeric sender IDs cleanly
            if (raw.any { it.isLetter() } || raw.filter { it.isDigit() }.length <= 6) {
                return raw.trim()
            }
            return PhoneNumberUtils.formatNumber(raw, Locale.getDefault().country) ?: raw.trim()
        }
    }
}
