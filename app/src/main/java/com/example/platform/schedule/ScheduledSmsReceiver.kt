package com.example.platform.schedule

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import com.example.SwiftSmsApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch

class ScheduledSmsReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        if (intent.action != ScheduledSmsScheduler.ACTION_SEND_SCHEDULED_SMS) return
        val messageId = intent.getStringExtra(ScheduledSmsScheduler.EXTRA_SCHEDULED_MESSAGE_ID)
            ?.takeIf { it.isNotBlank() }
            ?: return
        val app = context.applicationContext as? SwiftSmsApplication ?: return
        val pendingResult = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try {
                app.appContainer.scheduledSmsScheduler.dispatch(messageId)
            } finally {
                pendingResult.finish()
            }
        }
    }
}
