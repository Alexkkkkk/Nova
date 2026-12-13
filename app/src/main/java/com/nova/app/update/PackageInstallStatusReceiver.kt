package com.nova.app.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build

/** Handles asynchronous PackageInstaller callbacks, including Android's confirmation screen. */
class PackageInstallStatusReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val sessionId = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        if (sessionId < 0) return

        val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)
        val statusMessage = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)

        if (status == PackageInstaller.STATUS_PENDING_USER_ACTION) {
            val confirmationIntent = intent.confirmationIntent()
            if (confirmationIntent == null) {
                AutoUpdater.publishInstallResult(
                    context,
                    sessionId,
                    PackageInstaller.STATUS_FAILURE,
                    "Android не передал экран подтверждения установки."
                )
                return
            }
            try {
                confirmationIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                context.startActivity(confirmationIntent)
            } catch (error: Exception) {
                AutoUpdater.publishInstallResult(
                    context,
                    sessionId,
                    PackageInstaller.STATUS_FAILURE,
                    error.message ?: "Не удалось открыть системное подтверждение установки."
                )
            }
            return
        }

        AutoUpdater.publishInstallResult(context, sessionId, status, statusMessage)
    }

    private fun Intent.confirmationIntent(): Intent? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
        } else {
            @Suppress("DEPRECATION")
            getParcelableExtra(Intent.EXTRA_INTENT)
        }
}
