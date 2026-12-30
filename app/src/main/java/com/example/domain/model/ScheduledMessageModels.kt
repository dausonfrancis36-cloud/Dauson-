package com.example.domain.model

import com.example.data.sms.PhoneNumberValidator
import com.example.data.sms.PhoneValidationResult

enum class ScheduledMessageStatus {
    SCHEDULED,
    SENDING,
    SENT,
    FAILED;

    companion object {
        fun fromName(raw: String?): ScheduledMessageStatus {
            if (raw.isNullOrBlank()) return SCHEDULED
            return entries.firstOrNull { it.name.equals(raw.trim(), ignoreCase = true) } ?: SCHEDULED
        }
    }
}

data class ScheduledMessage(
    val id: String,
    val conversationKey: String,
    val threadId: Long,
    val address: String,
    val body: String,
    val scheduledAtMillis: Long,
    val subscriptionId: Int? = null,
    val status: ScheduledMessageStatus = ScheduledMessageStatus.SCHEDULED,
    val createdAtMillis: Long = System.currentTimeMillis(),
    val lastError: String? = null,
    val isExactAlarm: Boolean = true,
    val sentAtMillis: Long? = null,
    val attemptToken: String? = null
)

sealed interface ScheduleValidationResult {
    data object Valid : ScheduleValidationResult
    data class Invalid(val message: String) : ScheduleValidationResult
}

object ScheduledMessageValidator {
    const val MIN_LEAD_TIME_MILLIS = 30_000L

    fun validate(
        address: String,
        body: String,
        scheduledAtMillis: Long,
        nowMillis: Long = System.currentTimeMillis()
    ): ScheduleValidationResult {
        val phoneCheck = PhoneNumberValidator.validate(address)
        if (phoneCheck is PhoneValidationResult.Invalid) {
            return ScheduleValidationResult.Invalid(phoneCheck.reason)
        }
        if (body.trim().isEmpty()) {
            return ScheduleValidationResult.Invalid("Enter a message to schedule.")
        }
        if (scheduledAtMillis <= nowMillis + MIN_LEAD_TIME_MILLIS) {
            return ScheduleValidationResult.Invalid("Choose a time at least 1 minute in the future.")
        }
        return ScheduleValidationResult.Valid
    }
}
