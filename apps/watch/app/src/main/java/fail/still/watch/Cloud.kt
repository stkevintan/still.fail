package fail.still.watch

import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest

class CloudError(val status: Int, val code: String, message: String) : IOException(message)

/**
 * still.fail cloud (docs/cloud.md), what the watch needs of it: the device login (a QR the person scans with a phone
 * already signed in; cloud/src/login.ts), refreshing the tokens, the workspace and its stations, and the member
 * credential for this device's key. Blocking: IO threads.
 */
class Cloud(private val store: Store, private val origin: String = "https://app.still.fail") {

    class Login(val id: String, val verifier: String, val uri: String, val expiresAt: Long)

    fun startLogin(name: String): Login {
        val id = base64Url(randomBytes(32))
        val verifier = base64Url(randomBytes(32))
        val challenge = base64Url(MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray()))
        val r = post("/v1/auth/device", JSONObject().put("id", id).put("code_challenge", challenge).put("name", name))
        return Login(id, verifier, r.getString("verification_uri"), r.optLong("expires_at") * 1000)
    }

    /** True once signed in; false while the person has not finished on the phone. */
    fun pollLogin(login: Login): Boolean {
        val (status, body) = send("POST", "/v1/auth/device/token", JSONObject().put("id", login.id).put("code_verifier", login.verifier), null)
        return when (status) {
            200 -> {
                keep(body)
                true
            }
            202, 429 -> false
            else -> throw error(status, body)
        }
    }

    fun cancelLogin(login: Login) {
        runCatching { send("POST", "/v1/auth/device/cancel", JSONObject().put("id", login.id).put("code_verifier", login.verifier), null) }
    }

    fun signOut() {
        val refresh = store.refreshToken ?: return
        runCatching { send("POST", "/v1/auth/logout", JSONObject().put("all", false), refresh) }
    }

    /** An access token good for a while yet, refreshed when it is not. */
    @Synchronized
    fun access(): String {
        val token = store.accessToken
        if (token != null && store.accessExpires > System.currentTimeMillis() + 30_000) return token
        val refresh = store.refreshToken ?: throw CloudError(401, "signed_out", "未登录")
        val (status, body) = send("POST", "/v1/auth/refresh", JSONObject().put("request_id", ulid()), refresh)
        if (status != 200) {
            if (status == 401 || status == 403) store.signOut()
            throw error(status, body)
        }
        keep(body)
        return store.accessToken!!
    }

    /** The first workspace (or the one kept) and its stations, kept in the store. */
    fun loadWorkspace() {
        val me = get("/v1/me")
        val list = me.getJSONArray("workspaces")
        if (list.length() == 0) throw CloudError(404, "no_workspace", "这个账号还没有 workspace")
        var ws = list.getJSONObject(0)
        for (i in 0 until list.length()) if (list.getJSONObject(i).getString("id") == store.workspace) ws = list.getJSONObject(i)
        store.workspace = ws.getString("id")
        store.workspaceName = ws.optString("name")
        val detail = get("/v1/workspaces/${ws.getString("id")}")
        val stations = JSONArray()
        val all = detail.getJSONArray("stations")
        for (i in 0 until all.length()) {
            val s = all.getJSONObject(i)
            stations.put(JSONObject().put("id", s.getString("id")).put("name", s.optString("name")))
        }
        store.stations = stations.toString()
    }

    /** The member credential for this device in the workspace, asked again after a day (as the core does). */
    @Synchronized
    fun credential(device: String, again: Boolean = false): String {
        val kept = store.credential
        if (!again && kept != null && System.currentTimeMillis() - store.credentialAt < 20 * 3600_000L) return kept
        val ws = store.workspace ?: run { loadWorkspace(); store.workspace!! }
        val r = post(
            "/v1/workspaces/$ws/credential",
            JSONObject().put("device", device).put("kind", "app").put("label", "still.fail watch"),
            access(),
        )
        val relays = JSONObject().put("relays", r.optJSONArray("relay_urls") ?: JSONArray())
        val entries = JSONArray()
        val targets = r.optJSONObject("relay_entry_targets")
        if (targets != null) for (entry in targets.keys()) entries.put(JSONObject().put("entry", entry).put("relay", targets.getString(entry)))
        relays.put("entries", entries)
        store.relays = relays.toString()
        store.credential = r.getString("credential")
        store.credentialAt = System.currentTimeMillis()
        return store.credential!!
    }

    private fun keep(tokens: String) {
        val t = JSONObject(tokens)
        store.accessToken = t.getString("access_token")
        store.refreshToken = t.getString("refresh_token")
        // expires_at is in seconds
        store.accessExpires = t.optLong("expires_at") * 1000
        store.email = t.optString("email")
    }

    private fun get(path: String): JSONObject {
        val (status, body) = send("GET", path, null, access())
        if (status != 200) throw error(status, body)
        return JSONObject(body)
    }

    private fun post(path: String, json: JSONObject, token: String? = null): JSONObject {
        val (status, body) = send("POST", path, json, token)
        if (status !in 200..299) throw error(status, body)
        return JSONObject(body)
    }

    private fun error(status: Int, body: String): CloudError {
        val code = runCatching { JSONObject(body).optString("error") }.getOrDefault("")
        return CloudError(status, code, "still.fail cloud: $status ${code.ifEmpty { body.take(120) }}")
    }

    private fun send(method: String, path: String, json: JSONObject?, token: String?): Pair<Int, String> {
        val c = URL(origin + path).openConnection() as HttpURLConnection
        try {
            c.requestMethod = method
            c.connectTimeout = 15_000
            c.readTimeout = 20_000
            c.setRequestProperty("accept", "application/json")
            if (token != null) c.setRequestProperty("authorization", "Bearer $token")
            if (json != null) {
                c.doOutput = true
                c.setRequestProperty("content-type", "application/json")
                c.outputStream.use { it.write(json.toString().toByteArray()) }
            }
            val status = c.responseCode
            val stream = if (status >= 400) c.errorStream else c.inputStream
            val body = stream?.use { String(it.readBytes(), Charsets.UTF_8) } ?: ""
            return status to body
        } finally {
            c.disconnect()
        }
    }

    companion object {
        private const val CROCKFORD = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"

        fun ulid(): String {
            val sb = StringBuilder()
            var t = System.currentTimeMillis()
            val time = CharArray(10)
            for (i in 9 downTo 0) {
                time[i] = CROCKFORD[(t % 32).toInt()]
                t /= 32
            }
            sb.append(time)
            val r = randomBytes(16)
            for (b in r) sb.append(CROCKFORD[(b.toInt() and 0xff) % 32])
            return sb.toString()
        }
    }
}
