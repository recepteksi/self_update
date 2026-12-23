package dev.recepteksi.self_update

import android.util.Log

/** Does [work]. When the system refuses, the log says what and why, and the answer is [otherwise]. */
internal fun <T> attempt(what: String, otherwise: T, work: () -> T): T = try {
    work()
} catch (e: Exception) {
    Log.w("self_update", "$what: $e")
    otherwise
}
