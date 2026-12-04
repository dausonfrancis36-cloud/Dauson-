package com.example.data.sms

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object SmsSyncBus {
    private val _events = MutableSharedFlow<Unit>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun notifyChanged() {
        _events.tryEmit(Unit)
    }
}
