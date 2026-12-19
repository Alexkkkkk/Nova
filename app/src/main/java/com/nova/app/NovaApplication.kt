package com.nova.app

import android.app.Application

class NovaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        RuntimeDiagnostics.mark(this, "app-start", "process started")
        CrashReporter.install(this)
        CrashReporter.sendPending(this)
    }
}
