package com.nova.app

import android.app.Application
import com.nova.app.ai.MemoryPressureState
import com.nova.app.learning.SelfDevelopmentWorker

class NovaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RuntimeDiagnostics.mark(this, "app-start", "process started")
        CrashReporter.install(this)
        CrashReporter.sendPending(this)
        SelfDevelopmentWorker.schedule(this)
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        MemoryPressureState.onTrimMemory(level)
        RuntimeDiagnostics.mark(this, "memory-trim", "Android trim level=$level")
    }

    override fun onLowMemory() {
        super.onLowMemory()
        MemoryPressureState.onLowMemory()
        RuntimeDiagnostics.mark(this, "memory-low", "Android low-memory callback")
    }
}
