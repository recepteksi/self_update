package dev.recepteksi.self_update

import android.app.AppOpsManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.content.pm.PackageManager
import android.os.Build
import android.os.Process
import android.os.UserManager
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

/**
 * The app updates itself. A small JSON file on the web says which version is newest (README). When
 * it is newer than this one the APK is downloaded, checked (SHA-256, package name, version) and
 * handed to Android's installer, which refuses an APK signed with another key.
 *
 * Android 12+ lets an app update itself without a question once it may "install unknown apps";
 * older versions, or a firmware that insists, show the system's own dialog.
 */
internal object Updater {
    private const val PREFS = "self_update"
    private const val KEY_UPDATING = "updating"

    /** Plain http only while an app is being developed: whoever changes the manifest on its way
     *  also changes its checksum. */
    private fun allowed(c: Context, u: URL) = u.protocol == "https" ||
        c.applicationInfo.flags and ApplicationInfo.FLAG_DEBUGGABLE != 0

    /**
     * Blocking: not on the main thread. "result" is none, installing, needsPermission, blocked or
     * error; "manifest" is the file as it was read.
     *
     * [force] (somebody asked for the check): try even when Android says the permission is missing.
     * A TV was seen whose settings show it as given while canRequestPackageInstalls() stays false;
     * Android's installer then asks, or refuses, itself.
     */
    fun check(c: Context, manifestUrl: String, force: Boolean, agent: String): Map<String, String> {
        deleteDownloads(c) // a previous download is never reused
        try {
            val text = httpText(c, manifestUrl, agent).trim()
            if (text.isEmpty()) return mapOf("result" to "none") // placeholder file, nothing published yet
            val m = JSONObject(text)
            val extra = mapOf("manifest" to text)
            if (!byApp(c)) return mapOf("result" to "none") + extra
            if (!m.has("versionCode")) return mapOf("result" to "none") + extra
            val code = m.getLong("versionCode")
            val name = m.optString("versionName", code.toString())
            if (code <= currentVersionCode(c)) return mapOf("result" to "none") + extra
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && !c.packageManager.canRequestPackageInstalls()) {
                val why = permissionDiagnosis(c)
                if (why == "restricted") return mapOf("result" to "blocked", "version" to name, "why" to why) + extra
                if (!force) return mapOf("result" to "needsPermission", "version" to name, "why" to why) + extra
            }
            val apk = File(c.cacheDir, "update.apk")
            download(c, m.getString("apk"), apk, agent)
            val want = m.optString("sha256", "").lowercase()
            if (want.isNotEmpty() && sha256(apk) != want) return fail(apk, "checksum", extra)
            @Suppress("DEPRECATION")
            val info = c.packageManager.getPackageArchiveInfo(apk.path, 0) ?: return fail(apk, "not an APK", extra)
            @Suppress("DEPRECATION")
            val apkCode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
            if (info.packageName != c.packageName || apkCode <= currentVersionCode(c)) return fail(apk, "wrong APK", extra)
            install(c, apk)
            return mapOf("result" to "installing", "version" to name) + extra
        } catch (e: Exception) {
            deleteDownloads(c)
            return mapOf("result" to "error", "why" to e.javaClass.simpleName)
        }
    }

    /**
     * False for a copy that Google Play installed, and for a build without the install permission
     * (one made for Play, whose policy forbids an app to update itself): Play updates those.
     */
    fun byApp(c: Context): Boolean = declared(c) && installer(c) != PLAY_STORE

    /** Whether the app may install now. Android throws, not answers, without the declaration. */
    fun canInstall(c: Context): Boolean = declared(c) &&
        (Build.VERSION.SDK_INT < Build.VERSION_CODES.O || c.packageManager.canRequestPackageInstalls())

    private fun declared(c: Context): Boolean = try {
        c.packageManager.getPackageInfo(c.packageName, PackageManager.GET_PERMISSIONS)
            .requestedPermissions?.contains(android.Manifest.permission.REQUEST_INSTALL_PACKAGES) == true
    } catch (_: Exception) {
        false
    }

    private const val PLAY_STORE = "com.android.vending"

    private fun installer(c: Context): String? = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R)
            c.packageManager.getInstallSourceInfo(c.packageName).installingPackageName
        else @Suppress("DEPRECATION") c.packageManager.getInstallerPackageName(c.packageName)
    } catch (e: Exception) {
        null
    }

    /**
     * Why the app may not install, as a short code to show, for devices nobody can attach a
     * computer to: "restricted" (firmware/admin forbids it for good),
     * "notDeclared", or "op=<mode>" (0 allowed, 1 ignored, 2 errored, 3 default).
     */
    private fun permissionDiagnosis(c: Context): String = try {
        val um = c.getSystemService(UserManager::class.java)
        val restricted = um.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES) ||
            (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
                um.hasUserRestriction(UserManager.DISALLOW_INSTALL_UNKNOWN_SOURCES_GLOBALLY))
        when {
            restricted -> "restricted"
            !declared(c) -> "notDeclared"
            else -> {
                val ops = c.getSystemService(AppOpsManager::class.java)
                val op = "android:request_install_packages" // AppOpsManager's constant is hidden
                @Suppress("DEPRECATION")
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q)
                    ops.unsafeCheckOpNoThrow(op, Process.myUid(), c.packageName)
                else ops.checkOpNoThrow(op, Process.myUid(), c.packageName)
                "op=$mode"
            }
        }
    } catch (e: Exception) {
        "?" + e.javaClass.simpleName
    }

    private fun fail(apk: File, why: String, extra: Map<String, String>): Map<String, String> {
        apk.delete()
        return mapOf("result" to "error", "why" to why) + extra
    }

    /** The APK is only needed until Android has copied it; never keep it around. */
    fun deleteDownloads(c: Context) {
        File(c.cacheDir, "update.apk").delete()
        File(c.cacheDir, "update.apk.part").delete()
    }

    fun currentVersionCode(c: Context): Long {
        val info = c.packageManager.getPackageInfo(c.packageName, 0)
        @Suppress("DEPRECATION")
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) info.longVersionCode else info.versionCode.toLong()
    }

    /**
     * Set just before installing. The new version finds it in its MY_PACKAGE_REPLACED receiver and
     * knows that the app was on screen (`open_on_wake` reads it: "self_update/updating").
     */
    fun setUpdating(c: Context, on: Boolean) {
        // commit: Android ends this process in a moment.
        c.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putBoolean(KEY_UPDATING, on).commit()
    }

    private fun install(c: Context, apk: File) {
        val installer = c.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL).apply {
            setAppPackageName(c.packageName)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_NOT_REQUIRED)
            }
        }
        val id = installer.createSession(params)
        installer.openSession(id).use { s ->
            s.openWrite("app.apk", 0, apk.length()).use { out ->
                apk.inputStream().use { it.copyTo(out) }
                s.fsync(out)
            }
            setUpdating(c, true)
            val flags = PendingIntent.FLAG_UPDATE_CURRENT or
                (if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) PendingIntent.FLAG_MUTABLE else 0)
            val pi = PendingIntent.getBroadcast(c, id, Intent(c, InstallReceiver::class.java), flags)
            s.commit(pi.intentSender)
        }
    }

    private fun open(c: Context, url: String, timeoutMs: Int, agent: String): HttpURLConnection {
        var u = URL(url)
        // Redirects by hand: file hosts send you to another host, and never to plain http.
        repeat(6) {
            if (!allowed(c, u)) throw IllegalStateException("not https")
            val conn = (u.openConnection() as HttpURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = timeoutMs
                instanceFollowRedirects = false
                setRequestProperty("User-Agent", agent)
            }
            val code = conn.responseCode
            if (code in 300..399) {
                val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("redirect")
                conn.disconnect()
                u = URL(u, loc)
            } else if (code == 200) {
                return conn
            } else {
                conn.disconnect()
                throw IllegalStateException("HTTP $code")
            }
        }
        throw IllegalStateException("too many redirects")
    }

    private fun httpText(c: Context, url: String, agent: String): String {
        val conn = open(c, url, 20_000, agent)
        try {
            return conn.inputStream.bufferedReader().use { it.readText() }
        } finally {
            conn.disconnect()
        }
    }

    private fun download(c: Context, url: String, to: File, agent: String) {
        val conn = open(c, url, 60_000, agent)
        try {
            val tmp = File(to.path + ".part")
            conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            if (!tmp.renameTo(to)) throw IllegalStateException("rename")
        } finally {
            conn.disconnect()
        }
    }

    private fun sha256(f: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        f.inputStream().use { input ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                md.update(buf, 0, n)
            }
        }
        return md.digest().joinToString("") { "%02x".format(it) }
    }
}
