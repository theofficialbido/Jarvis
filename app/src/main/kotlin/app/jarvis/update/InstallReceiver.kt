package app.jarvis.update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** Receives the installer's progress: opens the system confirmation screen, or reports a failure. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(ctx: Context, intent: Intent) {
        when (intent.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT)
                runCatching { ctx.startActivity(confirm!!.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) }
                    .onFailure { Updater.reportInstall(false, "Android's install screen could not be opened. Try the update again.") }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.reportInstall(true, null)
            PackageInstaller.STATUS_FAILURE_ABORTED -> Updater.reportInstall(false, "Installation was cancelled.")
            else -> Updater.reportInstall(false, intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)?.let { "Android could not install the update: $it" })
        }
    }
}
