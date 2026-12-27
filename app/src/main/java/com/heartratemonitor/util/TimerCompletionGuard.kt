package com.heartratemonitor.util

import java.util.concurrent.atomic.AtomicBoolean

class TimerCompletionGuard {
    private val completed = AtomicBoolean(false)

    fun tryComplete(): Boolean = completed.compareAndSet(false, true)

    fun reset() {
        completed.set(false)
    }

    fun isCompleted(): Boolean = completed.get()
}
