package dev.recepteksi.self_update

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller

/** The installer's answer: shows the system's question when Android wants one. */
class InstallReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        when (i.getIntExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_FAILURE)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                @Suppress("DEPRECATION")
                val confirm = i.getParcelableExtra<Intent>(Intent.EXTRA_INTENT) ?: return
                attempt("the installer's question", Unit) {
                    c.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }
            }
            PackageInstaller.STATUS_SUCCESS -> Updater.deleteDownloads(c)
            else -> {
                // Failed or cancelled: nothing changed; the next check tries again.
                Updater.setUpdating(c, false)
                Updater.deleteDownloads(c)
            }
        }
    }
}

/** The new version runs: the file it came from is not needed any more. */
class ReplacedReceiver : BroadcastReceiver() {
    override fun onReceive(c: Context, i: Intent) {
        if (i.action == Intent.ACTION_MY_PACKAGE_REPLACED) Updater.deleteDownloads(c)
    }
}
