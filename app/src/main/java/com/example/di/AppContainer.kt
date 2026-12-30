package com.example.di

import android.content.Context
import com.example.data.offline.OfflineGroupStore
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.schedule.ScheduledMessageStore
import com.example.data.sms.AndroidSmsRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsRepository
import com.example.platform.offline.WifiDirectGroupManager
import com.example.platform.schedule.ScheduledSmsScheduler
import com.example.platform.update.AppUpdateManager

class AppContainer(context: Context) {
    private val appContext = context.applicationContext

    val contactsDataSource: ContactsDataSource by lazy {
        ContactsDataSource(appContext)
    }

    val smsRepository: SmsRepository by lazy {
        AndroidSmsRepository(appContext, contactsDataSource)
    }

    val userPreferencesRepository: UserPreferencesRepository by lazy {
        UserPreferencesRepository(appContext)
    }

    val scheduledMessageStore: ScheduledMessageStore by lazy {
        ScheduledMessageStore(appContext)
    }

    val scheduledSmsScheduler: ScheduledSmsScheduler by lazy {
        ScheduledSmsScheduler(
            context = appContext,
            store = scheduledMessageStore,
            smsRepository = smsRepository
        )
    }

    val offlineGroupStore: OfflineGroupStore by lazy {
        OfflineGroupStore(appContext)
    }

    val wifiDirectGroupManager: WifiDirectGroupManager by lazy {
        WifiDirectGroupManager(
            context = appContext,
            store = offlineGroupStore
        )
    }

    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(context = appContext)
    }
}
