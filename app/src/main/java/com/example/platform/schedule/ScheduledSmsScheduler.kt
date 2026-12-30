package com.example.platform.schedule

import android.Manifest
import android.app.AlarmManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.content.ContextCompat
import com.example.data.schedule.ScheduledMessageStore
import com.example.data.sms.SmsRepository
import com.example.domain.model.ScheduledMessage
import com.example.domain.model.ScheduledMessageStatus
import com.example.platform.sms.SmsNotificationHelper

data class AlarmScheduleResult(
    val scheduled: Boolean,
    val isExact: Boolean,
    val errorMessage: String? = null
)

class ScheduledSmsScheduler(
    private val context: Context,
    private val store: ScheduledMessageStore,
    private val smsRepository: SmsRepository
) {
    private val alarmManager: AlarmManager? =
        context.getSystemService(AlarmManager::class.java)

    fun canScheduleExactAlarms(): Boolean {
        val manager = alarmManager ?: return false
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            runCatching { manager.canScheduleExactAlarms() }.getOrDefault(false)
        } else {
            true
        }
    }

    fun scheduleAlarm(message: ScheduledMessage): AlarmScheduleResult {
        val manager = alarmManager
            ?: return AlarmScheduleResult(
                scheduled = false,
                isExact = false,
                errorMessage = "System alarm service is unavailable on this device."
            )

        val pendingIntent = buildPendingIntent(message.id)
        return try {
            val useExact = canScheduleExactAlarms()
            if (useExact) {
                manager.setExactAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    message.scheduledAtMillis,
                    pendingIntent
                )
            } else {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    message.scheduledAtMillis,
                    pendingIntent
                )
            }
            AlarmScheduleResult(scheduled = true, isExact = useExact)
        } catch (se: SecurityException) {
            runCatching {
                manager.setAndAllowWhileIdle(
                    AlarmManager.RTC_WAKEUP,
                    message.scheduledAtMillis,
                    pendingIntent
                )
                AlarmScheduleResult(scheduled = true, isExact = false)
            }.getOrElse {
                AlarmScheduleResult(
                    scheduled = false,
                    isExact = false,
                    errorMessage = se.message ?: "Unable to schedule alarm due to system restriction."
                )
            }
        } catch (ex: Exception) {
            AlarmScheduleResult(
                scheduled = false,
                isExact = false,
                errorMessage = ex.message ?: "Unable to schedule SMS alarm."
            )
        }
    }

    fun cancelAlarm(messageId: String) {
        val manager = alarmManager ?: return
        val intent = Intent(context, ScheduledSmsReceiver::class.java).apply {
            action = ACTION_SEND_SCHEDULED_SMS
            putExtra(EXTRA_SCHEDULED_MESSAGE_ID, messageId)
        }
        val existing = PendingIntent.getBroadcast(
            context,
            requestCodeFor(messageId),
            intent,
            PendingIntent.FLAG_NO_CREATE or PendingIntent.FLAG_IMMUTABLE
        )
        if (existing != null) {
            manager.cancel(existing)
            existing.cancel()
        }
    }

    suspend fun scheduleNew(message: ScheduledMessage): AlarmScheduleResult {
        store.upsert(message)
        val result = scheduleAlarm(message)
        if (!result.scheduled) {
            store.upsert(
                message.copy(
                    status = ScheduledMessageStatus.FAILED,
                    isExactAlarm = false,
                    lastError = result.errorMessage ?: "Could not schedule alarm."
                )
            )
        } else if (result.isExact != message.isExactAlarm) {
            store.updateAlarmMode(message.id, isExactAlarm = result.isExact)
        }
        return result
    }

    suspend fun cancelAndDelete(messageId: String) {
        cancelAlarm(messageId)
        store.delete(messageId)
    }

    /**
     * Atomically claims and dispatches a scheduled SMS.
     * Prevents duplicate sends even if an alarm fires twice or races with manual Send Now.
     */
    suspend fun dispatch(
        messageId: String,
        allowRetryFromFailed: Boolean = false
    ): Result<Unit> {
        val claimed = store.claimForSending(messageId, allowRetryFromFailed = allowRetryFromFailed)
            ?: return Result.success(Unit)
        val token = claimed.attemptToken.orEmpty()

        val hasSendSms = ContextCompat.checkSelfPermission(
            context,
            Manifest.permission.SEND_SMS
        ) == PackageManager.PERMISSION_GRANTED
        if (!hasSendSms) {
            val err = "SMS permission is required to send scheduled messages."
            store.markResult(claimed.id, token, ScheduledMessageStatus.FAILED, error = err)
            notifyFailure(claimed, err)
            return Result.failure(SecurityException(err))
        }

        smsRepository.refreshCellularStatus()
        val cellular = smsRepository.cellularStatus.value
        if (!cellular.canAttemptSend) {
            val err = cellular.statusMessage ?: "Cellular network unavailable at scheduled time."
            store.markResult(claimed.id, token, ScheduledMessageStatus.FAILED, error = err)
            notifyFailure(claimed, err)
            return Result.failure(IllegalStateException(err))
        }

        val sendResult = smsRepository.sendSms(
            address = claimed.address,
            body = claimed.body,
            existingThreadId = claimed.threadId,
            subscriptionId = claimed.subscriptionId
        )

        return sendResult.onSuccess {
            cancelAlarm(claimed.id)
            store.markResult(
                id = claimed.id,
                attemptToken = token,
                status = ScheduledMessageStatus.SENT,
                error = null,
                sentAtMillis = System.currentTimeMillis()
            )
        }.onFailure { err ->
            val msg = err.message ?: "Failed to send scheduled SMS."
            store.markResult(
                id = claimed.id,
                attemptToken = token,
                status = ScheduledMessageStatus.FAILED,
                error = msg
            )
            notifyFailure(claimed, msg)
        }
    }

    /**
     * Safely recovers from reboot, app update, or clock changes:
     * 1. Marks any interrupted SENDING items as FAILED (no blind retry -> no duplicates).
     * 2. Re-arms alarms for future SCHEDULED messages.
     * 3. Marks significantly overdue messages (>5 min late) as FAILED for explicit user review,
     *    and dispatches narrowly due messages (<=5 min late) once.
     */
    suspend fun rescheduleAllOnSystemEvent(nowMillis: Long = System.currentTimeMillis()) {
        store.recoverInterruptedSending()
        val pending = store.getAll().filter { it.status == ScheduledMessageStatus.SCHEDULED }
        for (msg in pending) {
            val overdueBy = nowMillis - msg.scheduledAtMillis
            when {
                overdueBy > OVERDUE_GRACE_MILLIS -> {
                    val err = "Scheduled time passed while device was offline or off. Tap Retry to send."
                    store.upsert(msg.copy(status = ScheduledMessageStatus.FAILED, lastError = err))
                    notifyFailure(msg, err)
                }
                overdueBy >= 0L -> {
                    dispatch(msg.id)
                }
                else -> {
                    val result = scheduleAlarm(msg)
                    if (!result.scheduled) {
                        store.upsert(
                            msg.copy(
                                status = ScheduledMessageStatus.FAILED,
                                isExactAlarm = false,
                                lastError = result.errorMessage ?: "Failed to re-arm alarm after restart."
                            )
                        )
                    } else if (result.isExact != msg.isExactAlarm) {
                        store.updateAlarmMode(msg.id, isExactAlarm = result.isExact)
                    }
                }
            }
        }
    }

    private fun notifyFailure(message: ScheduledMessage, reason: String) {
        runCatching {
            SmsNotificationHelper.showIncomingSmsNotification(
                context = context,
                senderTitle = "Scheduled SMS failed",
                address = message.address,
                threadId = message.threadId,
                body = "${reason}\n\"${message.body.take(80)}\""
            )
        }
    }

    private fun buildPendingIntent(messageId: String): PendingIntent {
        val intent = Intent(context, ScheduledSmsReceiver::class.java).apply {
            action = ACTION_SEND_SCHEDULED_SMS
            putExtra(EXTRA_SCHEDULED_MESSAGE_ID, messageId)
        }
        return PendingIntent.getBroadcast(
            context,
            requestCodeFor(messageId),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    companion object {
        const val ACTION_SEND_SCHEDULED_SMS = "com.example.action.SEND_SCHEDULED_SMS"
        const val EXTRA_SCHEDULED_MESSAGE_ID = "extra_scheduled_message_id"
        private const val OVERDUE_GRACE_MILLIS = 5 * 60_000L

        fun requestCodeFor(messageId: String): Int = messageId.hashCode() and 0x7FFFFFFF
    }
}
