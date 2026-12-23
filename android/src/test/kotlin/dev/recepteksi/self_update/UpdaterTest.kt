package dev.recepteksi.self_update

import android.Manifest
import android.app.Application
import android.content.Context
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.content.pm.PackageInstaller
import android.os.Build
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.io.File
import java.net.ServerSocket
import java.security.MessageDigest
import kotlin.concurrent.thread

/** Android 7 (oldest supported), 11 and 14, against a small server on this computer. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 30, 34, 35], application = Application::class)
class UpdaterTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val packages get() = shadowOf(app.packageManager)
    private val server = ServerSocket(0)
    private val pages = mutableMapOf<String, String>()
    private val asked = mutableListOf<String>()
    private val site = "http://127.0.0.1:${server.localPort}"
    private val apk = "the new version"

    @Before
    fun anInstalledApp() {
        thread(isDaemon = true) {
            while (!server.isClosed) try {
                server.accept().use { s ->
                    val path = s.getInputStream().bufferedReader().readLine().split(" ")[1]
                    asked += path
                    val page = pages[path]
                    val head = when {
                        page == null -> "404 No\r\n"
                        page.startsWith("-> ") -> "302 Go\r\nLocation: ${page.drop(3)}\r\n"
                        else -> "200 OK\r\n"
                    }
                    val body = page?.takeUnless { it.startsWith("-> ") }.orEmpty()
                    s.getOutputStream().write(
                        "HTTP/1.1 ${head}Content-Length: ${body.length}\r\nConnection: close\r\n\r\n$body".toByteArray(),
                    )
                }
            } catch (_: Exception) {}
        }
        packages.getInternalMutablePackageInfo(app.packageName).run {
            @Suppress("DEPRECATION")
            versionCode = 5
            requestedPermissions = arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES)
        }
        packages.setCanRequestPackageInstalls(true)
        debuggable(true)
    }

    @After
    fun close() = server.close()

    private fun debuggable(on: Boolean) = app.applicationInfo.run {
        flags = if (on) flags or ApplicationInfo.FLAG_DEBUGGABLE
        else flags and ApplicationInfo.FLAG_DEBUGGABLE.inv()
    }

    private fun publish(code: Int, sum: String = sha(apk)) {
        pages["/u.json"] =
            """{"versionCode": $code, "versionName": "2.0", "apk": "$site/a.apk", "sha256": "$sum", "rule": "x"}"""
        pages["/a.apk"] = apk
        packages.setPackageArchiveInfo(
            File(app.cacheDir, "update.apk").path,
            PackageInfo().apply {
                packageName = app.packageName
                @Suppress("DEPRECATION")
                versionCode = code
            },
        )
    }

    private fun sha(s: String) = MessageDigest.getInstance("SHA-256").digest(s.toByteArray())
        .joinToString("") { "%02x".format(it) }

    private fun check(force: Boolean = false) = Updater.check(app, "$site/u.json", force, "test")

    private fun updating() =
        app.getSharedPreferences("self_update", Context.MODE_PRIVATE).getBoolean("updating", false)

    private fun leftovers() = app.cacheDir.listFiles().orEmpty().map { it.name }

    @Test
    fun `the newest version has nothing to do, and the manifest comes back`() {
        publish(5)
        val r = check()
        assertEquals("none", r["result"])
        assertTrue(r["manifest"]!!.contains("\"rule\""))
        assertEquals(listOf("/u.json"), asked)
    }

    @Test
    fun `a newer version is downloaded, checked and handed to the installer`() {
        publish(6)
        val r = check()
        assertEquals("installing", r["result"])
        assertEquals("2.0", r["version"])
        assertTrue("the new version knows that it was an update", updating())
        ReplacedReceiver().onReceive(app, Intent(Intent.ACTION_MY_PACKAGE_REPLACED))
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `a file with another checksum is never installed`() {
        publish(6, sum = sha("something else"))
        val r = check()
        assertEquals("error" to "checksum", r["result"] to r["why"])
        assertFalse(updating())
        assertEquals(emptyList<String>(), leftovers())
    }

    @Test
    fun `an APK of another app is never installed`() {
        publish(6)
        packages.setPackageArchiveInfo(
            File(app.cacheDir, "update.apk").path,
            PackageInfo().apply { packageName = "com.example.other" },
        )
        assertEquals("wrong APK", check()["why"])
        assertFalse(updating())
    }

    @Test
    fun `plain http is refused outside development, a redirect to it too`() {
        publish(6)
        debuggable(false)
        assertEquals("error", check(force = true)["result"])
        assertEquals("not even asked", emptyList<String>(), asked)
    }

    @Test
    fun `redirects are followed, a missing page is an error`() {
        publish(5)
        pages["/moved"] = "-> /u.json"
        assertEquals("none", Updater.check(app, "$site/moved", false, "test")["result"])
        assertEquals("error", Updater.check(app, "$site/nowhere", false, "test")["result"])
    }

    @Test
    @Config(sdk = [30, 34])
    fun `without the permission it says so, and a check by hand tries all the same`() {
        publish(6)
        packages.setCanRequestPackageInstalls(false)
        assertEquals("needsPermission", check()["result"])
        assertFalse(asked.contains("/a.apk"))
        assertEquals("installing", check(force = true)["result"])
    }

    @Test
    fun `a build without the install permission is Google Play's to update`() {
        publish(6)
        packages.getInternalMutablePackageInfo(app.packageName).requestedPermissions = arrayOf()
        assertFalse(Updater.byApp(app))
        assertFalse(Updater.canInstall(app))
        val r = check(force = true)
        assertEquals("none", r["result"])
        assertFalse(asked.contains("/a.apk"))
        // Play itself does not answer: the manifest does.
        val fallback = PlayUpdate.fromManifest(app, r, IllegalStateException())
        assertEquals("inStore" to "2.0", fallback["result"] to fallback["version"])
    }

    @Test
    fun `a copy that Play installed is Play's to update`() {
        assertTrue(Updater.byApp(app))
        val play = "com.android.vending"
        if (Build.VERSION.SDK_INT >= 30) packages.setInstallSourceInfo(app.packageName, play, play)
        else app.packageManager.setInstallerPackageName(app.packageName, play)
        assertFalse(Updater.byApp(app))
    }

    @Test
    fun `a cancelled install is forgotten, a question of the system is shown`() {
        Updater.setUpdating(app, true)
        val ask = Intent("confirm")
        InstallReceiver().onReceive(
            app,
            Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
                .putExtra(Intent.EXTRA_INTENT, ask),
        )
        assertEquals("confirm", shadowOf(app).nextStartedActivity.action)
        assertTrue(updating())
        InstallReceiver().onReceive(app, Intent())
        assertFalse(updating())
        assertNull(shadowOf(app).nextStartedActivity)
    }
}
