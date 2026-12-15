package com.example.di

import android.content.Context
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.AndroidSmsRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsRepository
import com.example.data.update.AppUpdateManager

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

    val appUpdateManager: AppUpdateManager by lazy {
        AppUpdateManager(
            context = appContext,
            preferencesRepository = userPreferencesRepository
        )
    }
}
