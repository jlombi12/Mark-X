package com.example.mark2

import android.app.Application
import com.example.mark2.llm.RuntimeHygieneMonitor

/**
 * Process-wide Application entry point ensuring [RuntimeHygieneMonitor] stays registered
 * for background WorkManager jobs after [com.example.mark2.ui.MainActivity] is destroyed.
 */
class MarkApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RuntimeHygieneMonitor.register(this)
    }
}
