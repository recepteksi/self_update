package dev.recepteksi.self_update

import kotlin.concurrent.thread
import java.net.ServerSocket
import android.Manifest
import android.app.Activity
import android.app.Application
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.pm.ApplicationInfo
import android.content.pm.PackageInstaller
import android.os.UserManager
import android.provider.Settings
import com.google.android.gms.tasks.Tasks
import com.google.android.play.core.appupdate.AppUpdateManager
import com.google.android.play.core.appupdate.testing.FakeAppUpdateManager
import com.google.android.play.core.install.model.AppUpdateType
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import org.robolectric.shadows.ShadowLog
import org.robolectric.shadows.ShadowLooper
import java.io.File
import java.lang.reflect.Proxy

/** The answers Dart gets; Google Play is Google's own stand-in for tests. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [24, 26, 27, 28, 29, 30, 31, 33, 34, 35, 36], application = Application::class)
class SelfUpdatePluginTest {
    private val app: Application get() = RuntimeEnvironment.getApplication()
    private val packages get() = shadowOf(app.packageManager)
    private val plugin = SelfUpdatePlugin()
    private val dart by lazy { FlutterSide(app, plugin) }
    private val screen: Activity by lazy { Robolectric.buildActivity(Activity::class.java).setup().get() }
    private lateinit var play: FakeAppUpdateManager
    private val manifest = """{"versionCode": 9, "versionName": "2.0"}"""

    @Before
    fun aCopyFromPlay() {
        packages.getInternalMutablePackageInfo(app.packageName).run {
            @Suppress("DEPRECATION")
            versionCode = 5
            requestedPermissions = arrayOf()
        }
        play = FakeAppUpdateManager(app)
        PlayUpdate.manager = { play }
        PlayUpdate.forget()
    }

    @After
    fun aRealPlayAgain() {
        PlayUpdate.manager = PlayUpdate.google
    }

    private fun byApp() {
        packages.getInternalMutablePackageInfo(app.packageName).requestedPermissions =
            arrayOf(Manifest.permission.REQUEST_INSTALL_PACKAGES)
    }

    private fun attach() = plugin.onAttachedToActivity(dart.on(screen))

    private fun opened(): Intent? = shadowOf(app).nextStartedActivity

    private fun ask(read: Map<String, String>): Map<String, String> {
        val answers = mutableListOf<Map<String, String>>()
        PlayUpdate.check(app, read) { answers += it }
        ShadowLooper.idleMainLooper()
        return answers.single()
    }

    private val read = mapOf("result" to "none", "manifest" to manifest)

    @Test
    fun `who updates this copy, and whether it may`() {
        assertEquals(mapOf("byApp" to false, "canInstall" to false), dart.call("status"))
        byApp()
        packages.setCanRequestPackageInstalls(true)
        assertEquals(mapOf("byApp" to true, "canInstall" to true), dart.call("status"))
        assertEquals("not a store's copy", false, dart.call("openStore"))
        assertEquals(FlutterSide.NOTHING, dart.call("sing"))
    }

    private fun check(askStore: Boolean, url: String = "http://127.0.0.1:1/u", force: Boolean = false): Any? {
        val now = dart.call(
            "check",
            mapOf("url" to url, "force" to force, "askStore" to askStore, "agent" to "t"),
        )
        if (now != FlutterSide.LATER) return now
        for (i in 0 until 500) {
            ShadowLooper.idleMainLooper()
            if (dart.late.isNotEmpty()) break
            Thread.sleep(10)
        }
        return dart.late.single().also { dart.late.clear() }
    }

    @Test
    fun `a store's copy that may not ask the store is told none at once`() {
        assertEquals(mapOf("result" to "none"), check(askStore = false))
    }

    @Test
    fun `a store's copy asks Play, off the main thread`() {
        play.setUpdateAvailable(9)
        assertEquals("inStore", (check(askStore = true) as Map<*, *>)["result"])
    }

    @Test
    fun `a sideloaded copy asks the server, and an error is told and logged`() {
        byApp()
        assertEquals("error", (check(askStore = true) as Map<*, *>)["result"])
        assertTrue(ShadowLog.getLogsForTag("self_update").any { it.throwable != null })
        plugin.onDetachedFromEngine(dart.binding)
        assertNull(dart.handler)
    }

    @Test
    fun `Play names the newer version, by the manifest's name when it knows it`() {
        assertEquals("none", ask(read)["result"])
        play.setUpdateAvailable(9)
        assertEquals(mapOf("result" to "inStore", "version" to "2.0", "manifest" to manifest), ask(read))
        play.setUpdateAvailable(10)
        assertEquals("10", ask(read)["version"])
        assertEquals("a manifest that is no JSON", "10", ask(mapOf("manifest" to "<html>"))["version"])
    }

    @Test
    fun `without Play's word the manifest says it, and only without both it is an error`() {
        fun answer(e: Exception) = Proxy.newProxyInstance(
            javaClass.classLoader, arrayOf(AppUpdateManager::class.java),
        ) { _, _, _ -> Tasks.forException<Any>(e) } as AppUpdateManager
        PlayUpdate.manager = { answer(IllegalStateException("nobody signed in")) }
        assertEquals("inStore" to "2.0", ask(read).let { it["result"] to it["version"] })
        assertTrue(ShadowLog.getLogsForTag("self_update").any { "nobody signed in" in it.msg })
        val same = """{"versionCode": 5}"""
        assertEquals("none", ask(mapOf("result" to "none", "manifest" to same))["result"])
        assertEquals("IllegalStateException", ask(mapOf("result" to "none"))["why"])
        assertEquals("Timeout", ask(mapOf("result" to "error", "why" to "Timeout"))["why"])
        PlayUpdate.manager = { throw NoSuchElementException("no Play on this device") }
        assertEquals("inStore", ask(read)["result"])
    }

    @Test
    fun `Play's own update screen, else its page, else the web`() {
        assertEquals("no screen to open it from", false, dart.call("openStore"))
        attach()
        play.setUpdateAvailable(9, AppUpdateType.IMMEDIATE)
        ask(read)
        assertEquals(true, dart.call("openStore"))
        assertTrue(play.isImmediateFlowVisible)

        PlayUpdate.manager = { throw IllegalStateException("gone") }
        assertEquals(true, dart.call("openStore"))
        assertEquals("market", opened()!!.data!!.scheme)

        PlayUpdate.forget()
        assertEquals(true, dart.call("openStore"))
        assertEquals("market", opened()!!.data!!.scheme)
        shadowOf(app).checkActivities(true)
        assertEquals("no Play and no browser", false, dart.call("openStore"))
    }

    @Test
    fun `the page for unknown apps`() {
        assertEquals("no screen to open it from", false, dart.call("requestPermission"))
        attach()
        assertEquals(true, dart.call("requestPermission"))
        val wanted = if (RuntimeEnvironment.getApiLevel() >= 26) Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES
        else Settings.ACTION_SECURITY_SETTINGS
        assertEquals(wanted, opened()!!.action)
        shadowOf(app).checkActivities(true)
        assertEquals(false, dart.call("requestPermission"))
        plugin.onDetachedFromActivityForConfigChanges()
        plugin.onReattachedToActivityForConfigChanges(dart.on(screen))
        plugin.onDetachedFromActivity()
        assertEquals(false, dart.call("requestPermission"))
    }

    @Test
    fun `the installer's word`() {
        File(app.cacheDir, "update.apk").writeText("x")
        InstallReceiver().onReceive(
            app, Intent().putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_SUCCESS),
        )
        assertFalse(File(app.cacheDir, "update.apk").exists())
        val question = Intent()
            .putExtra(PackageInstaller.EXTRA_STATUS, PackageInstaller.STATUS_PENDING_USER_ACTION)
        InstallReceiver().onReceive(app, question)
        assertNull("a question without a screen", opened())
        InstallReceiver().onReceive(object : ContextWrapper(app) {
            override fun startActivity(i: Intent?) = throw SecurityException("refused")
        }, question.putExtra(Intent.EXTRA_INTENT, Intent("confirm")))
        assertTrue(ShadowLog.getLogsForTag("self_update").any { "installer's question" in it.msg })
        File(app.cacheDir, "update.apk").writeText("x")
        ReplacedReceiver().onReceive(app, Intent("something else"))
        assertTrue(File(app.cacheDir, "update.apk").exists())
    }

    @Test
    fun `an update Play already began is still one, and one it will not show opens the page`() {
        attach()
        play.setUpdateAvailable(9, AppUpdateType.FLEXIBLE)
        assertEquals("inStore", ask(read)["result"])
        assertEquals(true, dart.call("openStore"))
        assertFalse(play.isImmediateFlowVisible)
        assertEquals("market", opened()!!.data!!.scheme)

        play.setUpdateNotAvailable()
        assertEquals("none", ask(read)["result"])
        assertEquals(true, dart.call("openStore"))
        assertEquals("market", opened()!!.data!!.scheme)

        play.setUpdateAvailable(9, AppUpdateType.IMMEDIATE)
        ask(read)
        dart.call("openStore")
        play.userAcceptsUpdate()
        play.downloadStarts()
        assertEquals("inStore", ask(read)["result"])
    }

    /** A TV without the Play Store app, but with a browser. */
    class NoStore : Activity() {
        override fun startActivity(i: Intent) {
            if (i.data?.scheme == "market") throw android.content.ActivityNotFoundException()
            super.startActivity(i)
        }
    }

    @Test
    fun `without the Play Store app its web page opens`() {
        val a = Robolectric.buildActivity(NoStore::class.java).setup().get()
        assertTrue(PlayUpdate.open(a))
        assertEquals("play.google.com", opened()!!.data!!.host)
    }

    @Test
    fun `somebody who asked is not sent away for a permission, a timer is`() {
        byApp()
        packages.setCanRequestPackageInstalls(false)
        app.applicationInfo.flags = app.applicationInfo.flags or ApplicationInfo.FLAG_DEBUGGABLE
        ServerSocket(0).use { server ->
            thread(isDaemon = true) {
                while (!server.isClosed) try {
                    server.accept().use { s ->
                        val request = s.getInputStream().bufferedReader()
                        while (request.readLine().isNotEmpty()) Unit
                        s.getOutputStream().write(
                            "HTTP/1.1 200 OK\r\nContent-Length: ${manifest.length}\r\nConnection: close\r\n\r\n$manifest"
                                .toByteArray(),
                        )
                    }
                } catch (_: Exception) {}
            }
            val url = "http://127.0.0.1:${server.localPort}/u"
            fun result(force: Boolean) = (check(false, url, force) as Map<*, *>)["result"]
            // The manifest names no file: the one who goes on fails at that.
            assertEquals("error", result(force = true))
            val asks = RuntimeEnvironment.getApiLevel() >= 26
            assertEquals(if (asks) "needsPermission" else "error", result(force = false))
        }
    }
}
