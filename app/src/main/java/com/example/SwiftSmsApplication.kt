package com.example

import android.app.Application
import com.example.di.AppContainer
import com.example.platform.sms.SmsDeliveryTracker
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class SwiftSmsApplication : Application() {
    val appContainer: AppContainer by lazy {
        AppContainer(this)
    }

    private val appScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    override fun onCreate() {
        super.onCreate()
        SmsDeliveryTracker.initialize(this)
        appScope.launch {
            runCatching { appContainer.scheduledSmsScheduler.rescheduleAllOnSystemEvent() }
        }
    }
}
