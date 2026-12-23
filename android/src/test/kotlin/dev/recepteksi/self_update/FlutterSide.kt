package dev.recepteksi.self_update

import android.app.Activity
import android.content.Context
import io.flutter.embedding.engine.plugins.FlutterPlugin
import io.flutter.embedding.engine.plugins.activity.ActivityPluginBinding
import io.flutter.plugin.common.BinaryMessenger
import io.flutter.plugin.common.MethodCall
import io.flutter.plugin.common.StandardMessageCodec
import io.flutter.plugin.common.StandardMethodCodec
import java.lang.reflect.Proxy
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** What Flutter is for a plugin: calls go through the real codec, so the types are checked too. */
internal class FlutterSide(context: Context, plugin: FlutterPlugin) : BinaryMessenger {
    /** The methods the plugin called on the Dart side. */
    val told = mutableListOf<String>()

    /** What the plugin listens to on its activity. */
    val listeners = mutableListOf<Any>()

    /** Answers not given yet when [call] returned come here. */
    val late = mutableListOf<Any?>()
    var handler: BinaryMessenger.BinaryMessageHandler? = null
        private set
    private val codec = StandardMethodCodec.INSTANCE

    val binding: FlutterPlugin.FlutterPluginBinding = FlutterPlugin.FlutterPluginBinding::class.java
        .constructors.single().run {
            newInstance(*Array(parameterCount) { i ->
                when (parameterTypes[i]) {
                    Context::class.java -> context
                    BinaryMessenger::class.java -> this@FlutterSide
                    else -> null
                }
            })
        } as FlutterPlugin.FlutterPluginBinding

    init {
        plugin.onAttachedToEngine(binding)
    }

    override fun send(channel: String, message: ByteBuffer?) = send(channel, message, null)

    override fun send(channel: String, message: ByteBuffer?, callback: BinaryMessenger.BinaryReply?) {
        told += codec.decodeMethodCall(message!!.apply { flip() }).method
    }

    override fun setMessageHandler(channel: String, handler: BinaryMessenger.BinaryMessageHandler?) {
        this.handler = handler
    }

    /** The answer; [NOTHING] when the plugin does not know [method], [LATER] when it comes later. */
    fun call(method: String, arguments: Any? = null): Any? {
        var answer: Any? = LATER
        var returned = false
        handler!!.onMessage(codec.encodeMethodCall(MethodCall(method, arguments)).apply { flip() }) {
            val a = read(it?.apply { flip() })
            if (returned) late += a else answer = a
        }
        returned = true
        return answer
    }

    /** An exception inside the plugin comes as an error with a stack trace: shown, not swallowed. */
    private fun read(envelope: ByteBuffer?): Any? {
        if (envelope == null) return NOTHING
        val ok = envelope.get() == 0.toByte()
        envelope.order(ByteOrder.nativeOrder())
        fun next() = Values.read(envelope)
        if (ok) return next()
        val (code, message) = next() to next()
        next()
        if (envelope.hasRemaining()) throw AssertionError("the plugin threw: $message\n${next()}")
        return "error $code"
    }

    fun on(activity: Activity): ActivityPluginBinding = Proxy.newProxyInstance(
        javaClass.classLoader, arrayOf(ActivityPluginBinding::class.java),
    ) { _, method, args ->
        when {
            method.name == "getActivity" -> activity
            method.name.startsWith("add") -> listeners.add(args[0]).let { }
            method.name.startsWith("remove") -> listeners.remove(args[0]).let { }
            else -> null
        }
    } as ActivityPluginBinding

    companion object {
        const val NOTHING = "not implemented"
        const val LATER = "later"
    }
}

/** The codec reads one value after another only for its subclasses. */
private object Values : StandardMessageCodec() {
    fun read(from: ByteBuffer): Any? = readValue(from)
}
