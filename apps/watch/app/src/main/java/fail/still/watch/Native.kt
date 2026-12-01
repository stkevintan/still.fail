package fail.still.watch

import org.json.JSONObject

/** The Rust side (client/watch): the iroh endpoint and the station's admin protocol. Every call blocks: IO threads. */
object Native {
    init {
        System.loadLibrary("stillfail_watch")
    }

    /** Starts the endpoint once with the device's key; `relays` is `{"relays": [url…], "entries": [{entry, relay}…]}`. */
    @JvmStatic external fun start(key: ByteArray, relays: String): Boolean

    /** The device's id (its public key, hex): what a member credential is issued for. */
    @JvmStatic external fun publicKey(key: ByteArray): String

    /** One request; the answer is the reply's head JSON, `\n`, its body. Throws IOException. */
    @JvmStatic external fun request(
        station: String,
        credential: String,
        method: String,
        path: String,
        headers: String,
        body: ByteArray?,
    ): ByteArray

    /** Dials a station ahead of its first request. Throws IOException. */
    @JvmStatic external fun connect(station: String, credential: String)

    /** Drops every link (the network changed); the next request dials again. */
    @JvmStatic external fun reset()
}

class Reply(val status: Int, val headers: JSONObject, val body: ByteArray) {
    val text: String get() = String(body, Charsets.UTF_8)
}

fun Native.call(station: String, credential: String, method: String, path: String, body: String? = null): Reply {
    val headers = JSONObject()
        .put("content-type", "application/json")
        .put("stillfail-build", "0.1.${BuildConfig.VERSION_CODE}")
        .put("stillfail-lang", "zh-CN")
    if (method != "GET") headers.put("idempotency-key", randomHex(16))
    val out = request(station, credential, method, path, headers.toString(), body?.toByteArray())
    val nl = out.indexOf('\n'.code.toByte())
    val head = JSONObject(String(out, 0, nl, Charsets.UTF_8))
    return Reply(head.optInt("status"), head.optJSONObject("headers") ?: JSONObject(), out.copyOfRange(nl + 1, out.size))
}

