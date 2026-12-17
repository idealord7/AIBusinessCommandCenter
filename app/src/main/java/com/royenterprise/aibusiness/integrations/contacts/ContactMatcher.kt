package com.royenterprise.aibusiness.integrations.contacts

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.provider.ContactsContract
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Matches customer names from the Due Ledger to device/Google-synced contacts.
 * Includes duplicate-name guardrail: if multiple contacts match, the UI must ask the user to choose.
 */
@Singleton
class ContactMatcher @Inject constructor(
    @ApplicationContext private val context: Context
) {

    data class ContactMatch(
        val contactId: String,
        val displayName: String,
        val phoneNumber: String
    )

    sealed class MatchResult {
        data class ExactOne(val match: ContactMatch) : MatchResult()
        data class Multiple(val matches: List<ContactMatch>) : MatchResult()
        data object NotFound : MatchResult()
        data class PermissionMissing(val message: String = "Contacts permission not granted") : MatchResult()
    }

    fun hasContactsPermission(): Boolean {
        return ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.READ_CONTACTS
        ) == PackageManager.PERMISSION_GRANTED
    }

    fun matchByName(customerName: String): MatchResult {
        if (!hasContactsPermission()) return MatchResult.PermissionMissing()
        val normalized = customerName.trim()
        if (normalized.isBlank()) return MatchResult.NotFound

        val matches = queryContactsByName(normalized)
        return when {
            matches.isEmpty() -> MatchResult.NotFound
            matches.size == 1 -> MatchResult.ExactOne(matches.first())
            else -> {
                // Duplicate name guardrail: caller must show selection UI before sending.
                MatchResult.Multiple(matches.distinctBy { "${it.contactId}:${it.phoneNumber}" })
            }
        }
    }

    fun search(query: String, limit: Int = 20): List<ContactMatch> {
        if (!hasContactsPermission() || query.isBlank()) return emptyList()
        return queryContactsByName(query).take(limit)
    }

    fun getPhoneNumbers(contactId: String): List<String> {
        if (!hasContactsPermission()) return emptyList()
        val numbers = mutableListOf<String>()
        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            arrayOf(ContactsContract.CommonDataKinds.Phone.NUMBER),
            "${ContactsContract.CommonDataKinds.Phone.CONTACT_ID} = ?",
            arrayOf(contactId),
            null
        )
        cursor?.use {
            val idx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (it.moveToNext()) {
                val num = if (idx >= 0) it.getString(idx).orEmpty() else ""
                if (num.isNotBlank()) numbers += normalizePhone(num)
            }
        }
        return numbers.distinct()
    }

    private fun queryContactsByName(name: String): List<ContactMatch> {
        val results = mutableListOf<ContactMatch>()
        val projection = arrayOf(
            ContactsContract.CommonDataKinds.Phone.CONTACT_ID,
            ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY,
            ContactsContract.CommonDataKinds.Phone.NUMBER
        )

        // Use LIKE for flexible matching; also check exact match first.
        val selection = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} LIKE ?"
        val selectionArgs = arrayOf("%$name%")
        val sortOrder = "${ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY} ASC"

        val cursor = context.contentResolver.query(
            ContactsContract.CommonDataKinds.Phone.CONTENT_URI,
            projection,
            selection,
            selectionArgs,
            sortOrder
        )

        cursor?.use {
            val idIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.CONTACT_ID)
            val nameIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.DISPLAY_NAME_PRIMARY)
            val phoneIdx = it.getColumnIndex(ContactsContract.CommonDataKinds.Phone.NUMBER)
            while (it.moveToNext()) {
                val contactId = if (idIdx >= 0) it.getString(idIdx).orEmpty() else ""
                val displayName = if (nameIdx >= 0) it.getString(nameIdx).orEmpty() else ""
                val phone = if (phoneIdx >= 0) it.getString(phoneIdx).orEmpty() else ""
                if (displayName.isNotBlank() && phone.isNotBlank()) {
                    results += ContactMatch(
                        contactId = contactId,
                        displayName = displayName,
                        phoneNumber = normalizePhone(phone)
                    )
                }
            }
        }

        // Prefer exact (case-insensitive) matches, but still return partials if no exacts.
        val exact = results.filter { it.displayName.equals(name, ignoreCase = true) }
        return if (exact.isNotEmpty()) exact else results
    }

    fun normalizePhone(raw: String): String {
        val trimmed = raw.trim()
        val hasPlus = trimmed.startsWith("+")
        val digits = trimmed.filter { it.isDigit() }
        return when {
            digits.isBlank() -> trimmed
            hasPlus -> "+$digits"
            else -> digits
        }
    }

    /**
     * Builds a WhatsApp deep-link phone number (digits only, no +) for wa.me.
     * Assumes Bangladesh (+880) when a local 01xxxxxxxxx number is provided and no country code exists.
     */
    fun toWhatsAppNumber(raw: String, defaultCountryCode: String = "880"): String {
        val normalized = normalizePhone(raw)
        val digits = normalized.filter { it.isDigit() }
        return when {
            digits.startsWith("880") -> digits
            digits.startsWith("0") && digits.length == 11 -> defaultCountryCode + digits.drop(1)
            normalized.startsWith("+") -> digits
            digits.length == 10 -> defaultCountryCode + digits
            else -> digits
        }
    }
}
