package com.example

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.example.di.AppContainer
import com.example.platform.sms.SmsNotificationHelper
import com.example.ui.DeepLinkTarget
import com.example.ui.SwiftSmsApp

class MainActivity : ComponentActivity() {

    private lateinit var appContainer: AppContainer
    private var pendingDeepLink by mutableStateOf<DeepLinkTarget?>(null)

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()

        appContainer = AppContainer(applicationContext)
        SmsNotificationHelper.ensureChannel(applicationContext)
        pendingDeepLink = parseIntentToTarget(intent)

        setContent {
            SwiftSmsApp(
                appContainer = appContainer,
                deepLinkTarget = pendingDeepLink,
                onDeepLinkConsumed = { pendingDeepLink = null }
            )
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        parseIntentToTarget(intent)?.let { target ->
            pendingDeepLink = target
        }
    }

    private fun parseIntentToTarget(intent: Intent?): DeepLinkTarget? {
        if (intent == null) return null

        val notifAddress = intent.getStringExtra(SmsNotificationHelper.EXTRA_NAVIGATE_ADDRESS)
        if (!notifAddress.isNullOrBlank()) {
            val tid = intent.getLongExtra(SmsNotificationHelper.EXTRA_NAVIGATE_THREAD_ID, -1L)
            return DeepLinkTarget(address = notifAddress, threadId = tid)
        }

        val data = intent.data ?: return null
        val scheme = data.scheme?.lowercase()
        if (scheme in setOf("sms", "smsto", "mms", "mmsto")) {
            val recipient = data.schemeSpecificPart
                ?.substringBefore('?')
                ?.trim()
                .orEmpty()
            val body = intent.getStringExtra("sms_body")
                ?: intent.getStringExtra(Intent.EXTRA_TEXT)
            if (recipient.isNotBlank()) {
                return DeepLinkTarget(
                    address = recipient,
                    threadId = -1L,
                    draftBody = body
                )
            }
        }
        return null
    }
}
