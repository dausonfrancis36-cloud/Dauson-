package com.example.ui.util

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

object TimestampFormatter {

    fun formatConversationTime(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return ""
        val now = Calendar.getInstance()
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestampMillis }
        val diffMillis = now.timeInMillis - timestampMillis

        if (diffMillis in 0 until 60_000L) {
            return "Now"
        }

        val sameDay = now.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        if (sameDay) {
            return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMillis))
        }

        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val isYesterday = yesterday.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            yesterday.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        if (isYesterday) {
            return "Yesterday"
        }

        val sameWeek = now.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            now.get(Calendar.WEEK_OF_YEAR) == msgCal.get(Calendar.WEEK_OF_YEAR)
        if (sameWeek) {
            return SimpleDateFormat("EEE", Locale.getDefault()).format(Date(timestampMillis))
        }

        val sameYear = now.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR)
        val pattern = if (sameYear) "MMM d" else "MMM d, yyyy"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
    }

    fun formatMessageTime(timestampMillis: Long): String {
        if (timestampMillis <= 0L) return ""
        return SimpleDateFormat("h:mm a", Locale.getDefault()).format(Date(timestampMillis))
    }

    fun formatDayHeader(timestampMillis: Long): String {
        val now = Calendar.getInstance()
        val msgCal = Calendar.getInstance().apply { timeInMillis = timestampMillis }

        val sameDay = now.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            now.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        if (sameDay) return "Today"

        val yesterday = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -1) }
        val isYesterday = yesterday.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR) &&
            yesterday.get(Calendar.DAY_OF_YEAR) == msgCal.get(Calendar.DAY_OF_YEAR)
        if (isYesterday) return "Yesterday"

        val sameYear = now.get(Calendar.YEAR) == msgCal.get(Calendar.YEAR)
        val pattern = if (sameYear) "EEEE, MMM d" else "EEE, MMM d, yyyy"
        return SimpleDateFormat(pattern, Locale.getDefault()).format(Date(timestampMillis))
    }

    fun isSameCalendarDay(ts1: Long, ts2: Long): Boolean {
        val c1 = Calendar.getInstance().apply { timeInMillis = ts1 }
        val c2 = Calendar.getInstance().apply { timeInMillis = ts2 }
        return c1.get(Calendar.YEAR) == c2.get(Calendar.YEAR) &&
            c1.get(Calendar.DAY_OF_YEAR) == c2.get(Calendar.DAY_OF_YEAR)
    }
}
