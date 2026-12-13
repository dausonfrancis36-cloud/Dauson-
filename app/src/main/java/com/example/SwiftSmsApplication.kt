package com.example

import android.app.Application
import com.example.di.AppContainer
import com.example.platform.sms.SmsDeliveryTracker

class SwiftSmsApplication : Application() {
    val appContainer: AppContainer by lazy {
        AppContainer(this)
    }

    override fun onCreate() {
        super.onCreate()
        SmsDeliveryTracker.initialize(this)
    }
}
