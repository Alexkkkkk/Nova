package com.nova.app

import android.app.Application

class NovaApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        CrashReporter.install(this)
        CrashReporter.sendPending(this)
    }
}
