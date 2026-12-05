package com.pennywiseai.tracker.data.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent

/**
 * The installer's answer for an update session. When Android wants the user to confirm
 * (the first self-update, or "install unknown apps" not yet allowed), its own prompt is
 * shown; a failure or a cancel puts the update back on offer.
 */
class UpdateInstallReceiver : BroadcastReceiver() {

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface Deps { fun appUpdates(): AppUpdates }

    override fun onReceive(context: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                val confirm = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    intent.getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)
                } else {
                    @Suppress("DEPRECATION") intent.getParcelableExtra(Intent.EXTRA_INTENT)
                }
                confirm?.let { context.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
            }
            PackageInstaller.STATUS_SUCCESS -> Unit // the app restarts as the new version
            else -> EntryPointAccessors.fromApplication(context, Deps::class.java).appUpdates().installFailed()
        }
    }
}

/** [AppUpdates] for places outside a Hilt ViewModel (the Settings footer). */
@EntryPoint
@InstallIn(SingletonComponent::class)
interface AppUpdatesEntryPoint { fun appUpdates(): AppUpdates }
