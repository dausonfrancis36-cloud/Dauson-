package com.example.di

import android.content.Context
import com.example.data.preferences.UserPreferencesRepository
import com.example.data.sms.AndroidSmsRepository
import com.example.data.sms.ContactsDataSource
import com.example.data.sms.SmsRepository
import com.example.data.update.GitHubUpdateClient
import com.example.data.update.UpdateClient
import com.example.platform.update.ApkUpdateInstaller
import com.example.platform.update.UpdateInstaller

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

    val updateClient: UpdateClient by lazy {
        GitHubUpdateClient(appContext)
    }

    val updateInstaller: UpdateInstaller by lazy {
        ApkUpdateInstaller(appContext)
    }
}
