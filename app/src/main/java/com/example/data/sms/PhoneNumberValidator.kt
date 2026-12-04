package com.example.data.sms

import android.telephony.PhoneNumberUtils

sealed interface PhoneValidationResult {
    data class Valid(val sanitizedAddress: String) : PhoneValidationResult
    data class Invalid(val reason: String) : PhoneValidationResult
}

object PhoneNumberValidator {

    private val allowedCharsRegex = Regex("^[+0-9*#()\\s.-]+$")

    fun validate(rawInput: String): PhoneValidationResult {
        val trimmed = rawInput.trim()
        if (trimmed.isEmpty()) {
            return PhoneValidationResult.Invalid("Please enter a recipient phone number.")
        }
        if (!allowedCharsRegex.matches(trimmed)) {
            return PhoneValidationResult.Invalid("Phone number contains invalid characters.")
        }
        val digitsOnly = trimmed.filter { it.isDigit() }
        if (digitsOnly.length < 3) {
            return PhoneValidationResult.Invalid("Enter a valid phone number or short code (at least 3 digits).")
        }
        if (digitsOnly.length > 15) {
            return PhoneValidationResult.Invalid("Phone number is too long.")
        }

        val stripped = trimmed.filter { it.isDigit() || it == '+' || it == '*' || it == '#' }
        if (stripped.count { it == '+' } > 1 || (stripped.contains('+') && !stripped.startsWith('+'))) {
            return PhoneValidationResult.Invalid("Plus sign (+) may only appear at the start of a number.")
        }

        val wellFormed = runCatching {
            PhoneNumberUtils.isWellFormedSmsAddress(stripped)
        }.getOrDefault(true)

        if (!wellFormed) {
            return PhoneValidationResult.Invalid("This phone number format is not valid for SMS.")
        }

        return PhoneValidationResult.Valid(stripped)
    }

    fun isDialableCandidate(rawInput: String): Boolean = validate(rawInput) is PhoneValidationResult.Valid
}
