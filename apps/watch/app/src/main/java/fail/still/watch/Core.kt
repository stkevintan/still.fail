package fail.still.watch

import android.content.Context
import android.os.Build
import android.util.Log
import com.facebook.soloader.nativeloader.NativeLoader
import com.facebook.soloader.nativeloader.SystemDelegate
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

class CoreError(val code: String, message: String) : IOException(message)

/**
 * The still.fail client core on the watch (client/core-ts, docs/client-core.md), its watch profile (core.ts Profile):
 * the engine under cpp/watch_core.c, one client, the protocol's messages (client/core-ts/src/protocol.ts): calls answered
 * once, topics followed, their values set whole or changed by delta ops (delta.ts), as dev.mbui.AdbCore follows them.
 */
object Core {
    private const val TAG = "sfwatch"
    private val next = AtomicLong(1)
    private val calls = ConcurrentHashMap<Long, CompletableDeferred<Any?>>()
    private val topics = ConcurrentHashMap<Long, Topic>()
    @Volatile private var started = false

    class Topic internal constructor(val id: Long) {
        internal val flow = MutableStateFlow<Any?>(null)
        /** The topic's value as the core last said it (JSONObject / JSONArray), null until it has one. */
        val value: StateFlow<Any?> get() = flow
        internal var current: Any? = null

        fun close() {
            if (topics.remove(id) != null) runCatching { send(JSONObject().put("id", id).put("unsubscribe", true)) }
        }
    }

    @JvmStatic private external fun start(script: ByteArray, dir: String, cloud: String, beta: Boolean): Boolean
    @JvmStatic private external fun send(json: ByteArray)

    /** The core running, once a process: its bytecode from the APK's assets, its files in the app's own. */
    @Synchronized
    fun ensure(context: Context) {
        if (started) return
        // Hermes answers String's normalize, Intl and the rest in Java, through fbjni (as dev.mbui.CoreHost sets it up)
        if (!NativeLoader.isInitialized()) NativeLoader.init(SystemDelegate())
        System.loadLibrary("fbjni")
        System.loadLibrary("watch_core")
        val c = context.applicationContext
        val script = c.assets.open("core.hbc").use { it.readBytes() }
        val dir = java.io.File(c.filesDir, "core").apply { mkdirs() }
        if (!start(script, dir.absolutePath, "https://app.still.fail", false)) throw IOException("the core did not start")
        started = true
        // what this device is, for the names it is known by (prefs.ts device: an Android app)
        val device = JSONObject()
            .put("app", "android")
            .put("build", "0.1.${BuildConfig.VERSION_CODE}")
            .put("model", "${Build.MANUFACTURER} ${Build.MODEL}")
            .put("client", "still.fail watch")
            .put("locale", java.util.Locale.getDefault().toLanguageTag())
        fire("client.device", device)
    }

    /** A call, answered once: its `ok`, or a CoreError. */
    suspend fun call(name: String, params: JSONObject = JSONObject()): Any? {
        val id = next.getAndIncrement()
        val answer = CompletableDeferred<Any?>()
        calls[id] = answer
        send(JSONObject().put("id", id).put("call", name).put("params", params))
        return answer.await()
    }

    /** A call whose answer no one waits on. */
    fun fire(name: String, params: JSONObject = JSONObject()) {
        send(JSONObject().put("id", next.getAndIncrement()).put("call", name).put("params", params))
    }

    /** `topic` (`{topic, …params}`) followed until the Topic is closed. */
    fun subscribe(topic: JSONObject): Topic {
        val t = Topic(next.getAndIncrement())
        topics[t.id] = t
        Log.d(TAG, "sub ${t.id}: $topic")
        send(JSONObject().put("id", t.id).put("subscribe", topic))
        return t
    }

    private fun send(m: JSONObject) = send(m.toString().toByteArray(Charsets.UTF_8))

    /** What the core says, on its thread (watch_core.c). */
    @JvmStatic
    fun said(json: ByteArray) {
        val m = try {
            JSONObject(String(json, Charsets.UTF_8))
        } catch (e: Exception) {
            Log.w(TAG, "bad json (${json.size}B): $e")
            return
        }
        if (m.has("fatal")) {
            Log.e(TAG, "core: ${m.opt("fatal")}")
            return
        }
        val id = m.optLong("id", -1)
        calls.remove(id)?.let { a ->
            val error = m.optJSONObject("error")
            if (error != null) {
                Log.w(TAG, "call $id: $error")
                a.completeExceptionally(CoreError(error.optString("code"), error.optString("message", error.toString())))
            }
            else a.complete(m.opt("ok"))
            return
        }
        val t = topics[id] ?: run {
            Log.d(TAG, "unmatched $id (${json.size}B): ${m.opt("error") ?: ""}")
            return
        }
        synchronized(t) {
            when {
                m.has("value") -> {
                    Log.d(TAG, "topic $id value (${json.size}B)")
                    t.current = m.opt("value")
                }
                m.has("delta") -> {
                    val ops = m.optJSONArray("delta") ?: return
                    Log.d(TAG, "topic $id delta (${ops.length()} ops)")
                    // a copy changed, so what was handed out before stays as it was
                    var v = copy(t.current)
                    for (i in 0 until ops.length()) v = apply(v, ops.optJSONObject(i))
                    t.current = v
                }
                m.has("error") -> {
                    Log.w(TAG, "topic $id error: ${m.opt("error")}")
                    t.current = null
                }
                else -> {
                    Log.d(TAG, "topic $id other: ${String(json, Charsets.UTF_8).take(200)}")
                    return
                }
            }
            t.flow.value = t.current
        }
    }

    private fun copy(v: Any?): Any? = when (v) {
        is JSONObject -> JSONObject(v.toString())
        is JSONArray -> JSONArray(v.toString())
        else -> v
    }

    /** One delta op (delta.ts: set, append, remove at a path) applied to `value`. */
    private fun apply(value: Any?, op: JSONObject?): Any? {
        if (op == null) return value
        val path = op.optJSONArray("path")
        val n = path?.length() ?: 0
        if (n == 0) {
            if (op.has("set")) return op.opt("set")
            if (op.has("append") && value is JSONArray) {
                val more = op.optJSONArray("append")
                for (i in 0 until (more?.length() ?: 0)) value.put(more!!.opt(i))
            }
            return if (op.has("remove")) null else value
        }
        var at = value
        for (i in 0 until n - 1) at = step(at, path!!.opt(i))
        val last = path!!.opt(n - 1)
        try {
            when {
                op.has("set") -> when (at) {
                    is JSONObject -> at.put(last.toString(), op.opt("set"))
                    is JSONArray -> at.put((last as Number).toInt(), op.opt("set"))
                }
                op.has("append") -> {
                    val arr = step(at, last)
                    val more = op.optJSONArray("append")
                    if (arr is JSONArray) for (i in 0 until (more?.length() ?: 0)) arr.put(more!!.opt(i))
                }
                op.has("remove") -> when (at) {
                    is JSONObject -> at.remove(last.toString())
                    is JSONArray -> at.remove((last as Number).toInt())
                }
            }
        } catch (e: Exception) {
            Log.w(TAG, "a delta not applied: $e")
        }
        return value
    }

    private fun step(at: Any?, key: Any?): Any? = when {
        at is JSONObject -> at.opt(key.toString())
        at is JSONArray && key is Number -> at.opt(key.toInt())
        else -> null
    }
}
