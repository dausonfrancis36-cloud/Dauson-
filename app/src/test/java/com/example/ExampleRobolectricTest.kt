package com.example

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.example.data.sms.ContactsDataSource
import com.example.ui.util.TimestampFormatter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ExampleRobolectricTest {

    @Test
    fun `read app name string from context`() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val appName = context.getString(R.string.app_name)
        assertEquals("Dauson SMS", appName)
    }

    @Test
    fun `normalize phone numbers consistently across formats`() {
        assertEquals(
            ContactsDataSource.normalizePhoneKey("+1 (555) 234-5678"),
            ContactsDataSource.normalizePhoneKey("5552345678")
        )
        assertEquals(
            "5551234567",
            ContactsDataSource.normalizePhoneKey("1-555-123-4567")
        )
    }

    @Test
    fun `timestamp formatter formats recent messages as Now`() {
        val now = System.currentTimeMillis()
        assertEquals("Now", TimestampFormatter.formatConversationTime(now - 5_000L))
        assertTrue(TimestampFormatter.isSameCalendarDay(now, now - 1_000L))
    }
}
