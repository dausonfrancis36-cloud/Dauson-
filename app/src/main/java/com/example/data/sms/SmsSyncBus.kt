package com.example.data.sms

import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.asSharedFlow

object SmsSyncBus {
    private val _events = MutableSharedFlow<Long>(extraBufferCapacity = 16)
    val events = _events.asSharedFlow()

    fun notifyChanged(delayMs: Long = 0L) {
        _events.tryEmit(delayMs)
    }
}
