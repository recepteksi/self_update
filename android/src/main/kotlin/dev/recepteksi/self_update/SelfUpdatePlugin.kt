package dev.recepteksi.self_update

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.provider.Settings
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityAware
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.MethodChannel
import java.util.concurrent.Executors

/** The channel to Dart. Checks run one after another, off the main thread. */
class SelfUpdatePlugin : FlutterPlugin, MethodChannel.MethodCallHandler, ActivityAware {
    private lateinit var channel: MethodChannel
    private lateinit var app: Context
    private var activity: Activity? = null
    private val worker = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    override fun onAttachedToEngine(b: FlutterPlugin.FlutterPluginBinding) {
        app = b.applicationContext
        channel = MethodChannel(b.binaryMessenger, "self_update")
        channel.setMethodCallHandler(this)
    }

    override fun onDetachedFromEngine(b: FlutterPlugin.FlutterPluginBinding) {
        channel.setMethodCallHandler(null)
        worker.shutdown()
    }

    override fun onAttachedToActivity(b: ActivityPluginBinding) {
        activity = b.activity
    }

    override fun onDetachedFromActivity() {
        activity = null
    }

    override fun onReattachedToActivityForConfigChanges(b: ActivityPluginBinding) =
        onAttachedToActivity(b)

    override fun onDetachedFromActivityForConfigChanges() = onDetachedFromActivity()

    override fun onMethodCall(call: MethodCall, result: MethodChannel.Result) {
        when (call.method) {
            "status" -> result.success(
                mapOf("byApp" to Updater.byApp(app), "canInstall" to Updater.canInstall(app)),
            )
            "check" -> check(call, result)
            "openStore" -> result.success(
                !Updater.byApp(app) && activity?.let { PlayUpdate.open(it) } == true,
            )
            "requestPermission" -> result.success(ask())
            else -> result.notImplemented()
        }
    }

    private fun check(call: MethodCall, result: MethodChannel.Result) {
        val url = call.argument<String>("url")!!
        val force = call.argument<Boolean>("force") == true
        val agent = call.argument<String>("agent")!!
        val store = !Updater.byApp(app)
        val askStore = store && call.argument<Boolean>("askStore") == true
        if (store && !askStore) return result.success(mapOf("result" to "none"))
        worker.execute {
            val read = Updater.check(app, url, force, agent)
            main.post {
                if (askStore) PlayUpdate.check(app, read) { result.success(it) }
                else result.success(read)
            }
        }
    }

    private fun ask(): Boolean {
        val a = activity ?: return false
        val mine = Uri.parse("package:${a.packageName}")
        val pages = buildList {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                // The list first: Android TV shows "no apps" on the page of a single app.
                add(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES))
                add(Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, mine))
            }
            add(Intent(Settings.ACTION_SECURITY_SETTINGS))
            add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, mine))
        }
        return pages.any {
            try {
                a.startActivity(it.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                true
            } catch (_: Exception) {
                false
            }
        }
    }
}
