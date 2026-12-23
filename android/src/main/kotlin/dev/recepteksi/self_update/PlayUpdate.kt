package dev.recepteksi.self_update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import com.google.android.play.core.appupdate.AppUpdateInfo
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.AppUpdateManagerFactory
import com.google.android.play.core.appupdate.AppUpdateOptions
import com.google.android.play.core.install.model.AppUpdateType
import com.google.android.play.core.install.model.UpdateAvailability
import org.json.JSONObject

/**
 * Updates of a copy that Google Play installed. The app downloads nothing here: it asks Play's
 * In-App Updates whether there is a newer version ([check]: "inStore"), and [open] shows Play's own
 * full-screen update, or the app's Play page when that is not possible.
 */
internal object PlayUpdate {
    private const val REQUEST = 4711
    private const val PLAY_STORE = "com.android.vending"

    /** Google's own; replaced in tests. */
    val google: (Context) -> AppUpdateManager = { AppUpdateManagerFactory.create(it) }
    var manager: (Context) -> AppUpdateManager = google

    /** The last answer from Play, used by [open]. */
    private var last: AppUpdateInfo? = null

    fun forget() {
        last = null
    }

    /** Main thread. [read] is what `Updater.check` answered; [done] gets it with Play's word. */
    fun check(c: Context, read: Map<String, String>, done: (Map<String, String>) -> Unit) {
        val keep = read.filterKeys { it == "manifest" }
        try {
            manager(c).appUpdateInfo
                .addOnSuccessListener { info ->
                    last = info
                    val state = info.updateAvailability()
                    val newer = state == UpdateAvailability.UPDATE_AVAILABLE ||
                        state == UpdateAvailability.DEVELOPER_TRIGGERED_UPDATE_IN_PROGRESS
                    if (!newer) {
                        done(mapOf("result" to "none") + keep)
                    } else {
                        val code = info.availableVersionCode().toLong()
                        val (known, name) = published(read)
                        done(inStore(if (known == code) name else code.toString()) + keep)
                    }
                }
                .addOnFailureListener { e -> done(fromManifest(c, read, e) + keep) }
        } catch (e: Exception) {
            done(fromManifest(c, read, e) + keep)
        }
    }

    /**
     * Play could not answer (nobody signed in, a copy Play does not own, an old Play Store): the
     * manifest says whether a newer version is published. An error only when that failed too.
     */
    fun fromManifest(c: Context, read: Map<String, String>, e: Exception): Map<String, String> {
        Log.w("self_update", "Play did not answer: $e")
        if (read["result"] == "error") return read
        if (read["manifest"] == null) return mapOf("result" to "error", "why" to e.javaClass.simpleName)
        val (code, name) = published(read)
        return if (code <= Updater.currentVersionCode(c)) mapOf("result" to "none") else inStore(name)
    }

    private fun inStore(version: String) = mapOf("result" to "inStore", "version" to version)

    private fun published(read: Map<String, String>): Pair<Long, String> = attempt("the manifest", 0L to "") {
        val m = JSONObject(read["manifest"].orEmpty())
        val code = m.optLong("versionCode", 0)
        code to m.optString("versionName", "").ifEmpty { code.toString() }
    }

    fun open(a: Activity): Boolean {
        val info = last
        if (info != null &&
            info.updateAvailability() != UpdateAvailability.UPDATE_NOT_AVAILABLE &&
            info.isUpdateTypeAllowed(AppUpdateType.IMMEDIATE)
        ) {
            val started = attempt("Play's update", false) {
                manager(a).startUpdateFlowForResult(
                    info, a, AppUpdateOptions.defaultOptions(AppUpdateType.IMMEDIATE), REQUEST,
                )
            }
            if (started) return true
        }
        return openPage(a)
    }

    private fun openPage(a: Activity): Boolean {
        val id = a.packageName
        return start(a, Intent(Intent.ACTION_VIEW, Uri.parse("market://details?id=$id")).setPackage(PLAY_STORE)) ||
            start(a, Intent(Intent.ACTION_VIEW, Uri.parse("https://play.google.com/store/apps/details?id=$id")))
    }

    private fun start(a: Activity, i: Intent): Boolean = attempt("nothing opens $i", false) {
        a.startActivity(i)
        true
    }
}
