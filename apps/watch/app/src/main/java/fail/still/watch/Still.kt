package fail.still.watch

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.IOException

data class Station(val id: String, val name: String)

data class Option(val label: String, val detail: String, val close: Boolean, val recommended: Boolean)

/** A chat as a station's `GET /chats` row has it (station/src/read/views.ts), what the watch shows of it. */
data class Chat(
    val station: Station,
    val thread: Long,
    val title: String,
    val last: String,
    val lastAuthor: String,
    val lastSeq: Long,
    val at: Long,
    val unread: Boolean,
    val mine: Boolean,
    /** Waiting on a person: a card, or an agent's need. */
    val waiting: Boolean,
    val ask: String,
    val cardSeq: Long,
    val cardMessage: JSONObject?,
    val options: List<Option>,
    val working: Boolean,
    /** The working agent's session (its execution history), and since when it has been at it (ms; 0 unknown). */
    val workingSession: String = "",
    val workingSince: Long = 0,
) {
    val key: String get() = "${station.id}/$thread"
}

data class Entry(val n: Long, val author: String, val agent: Boolean, val text: String, val at: Long)

/** The app's state of the account and its stations; every call blocks (IO threads). */
class Still(context: Context) {
    val store = Store(context)
    private val files = context.filesDir
    val cloud = Cloud(store)
    private val device: String by lazy { Native.publicKey(store.deviceKey) }

    /** The stations as last read, without asking still.fail cloud (no network: the main thread may call it). */
    private fun kept(): List<Station> {
        val a = JSONArray(store.stations ?: "[]")
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Station(it.getString("id"), it.optString("name")) }
    }

    fun stations(): List<Station> {
        // read again now and then: a station added to the workspace shows up
        if (store.stations == null || System.currentTimeMillis() - store.stationsAt > 3 * 3600_000L) {
            runCatching { cloud.loadWorkspace() }.onSuccess { store.stationsAt = System.currentTimeMillis() }
                .onFailure { if (store.stations == null) throw it }
        }
        val a = JSONArray(store.stations ?: "[]")
        return (0 until a.length()).map { a.getJSONObject(it) }.map { Station(it.getString("id"), it.optString("name")) }
    }

    private fun ready(): String {
        val credential = cloud.credential(device)
        Native.start(store.deviceKey, store.relays ?: "{}")
        return credential
    }

    /** A request to a station, its credential renewed once if the station refuses it. */
    private fun call(station: Station, method: String, path: String, body: JSONObject? = null): Reply {
        var credential = ready()
        val reply = try {
            Native.call(station.id, credential, method, "/admin/api$path", body?.toString())
        } catch (e: IOException) {
            if (e.message?.contains("credential refused") != true) throw IOException("${station.name}: ${e.message}")
            credential = cloud.credential(device, again = true)
            Native.reset()
            Native.call(station.id, credential, method, "/admin/api$path", body?.toString())
        }
        if (reply.status !in 200..299) {
            val why = runCatching { JSONObject(reply.text).optString("error") }.getOrNull().orEmpty()
            throw IOException("${station.name}: ${reply.status} ${why.ifEmpty { reply.text.take(100) }}")
        }
        return reply
    }

    /** Every station's chats: waiting on a person first, then unread, then the latest. Stations not reached are left out. */
    /// The stations are asked side by side (a station slow to reach holds up no other); `partial` is told each time one
    /// answers, with what has come so far.
    fun chats(partial: ((List<Chat>) -> Unit)? = null): Pair<List<Chat>, List<String>> {
        val out = mutableListOf<Chat>()
        val failed = mutableListOf<String>()
        ready()
        val threads = stations().map { s ->
            Thread {
                try {
                    val t = System.currentTimeMillis()
                    val text = call(s, "GET", "/chats").text
                    Log.i(TAG, "${s.name}: chats in ${System.currentTimeMillis() - t} ms")
                    runCatching { java.io.File(files, "chats-${s.id}.json").writeText(text) }
                    val rows = JSONArray(text)
                    val got = (0 until rows.length()).mapNotNull { chatOf(s, rows.getJSONObject(it)) }
                    val now = synchronized(out) {
                        out += got
                        sorted(out)
                    }
                    partial?.invoke(now)
                } catch (e: Exception) {
                    synchronized(out) { failed += e.message ?: s.name }
                }
            }.apply { start() }
        }
        threads.forEach { it.join() }
        return synchronized(out) { sorted(out) to failed.toList() }
    }

    /** What the stations said last time, kept on the watch: shown at once as the app opens, while they are asked again. */
    fun cached(): List<Chat> {
        if (store.stations == null) return emptyList()
        val out = mutableListOf<Chat>()
        for (s in kept()) {
            val f = java.io.File(files, "chats-${s.id}.json")
            if (!f.isFile) continue
            runCatching {
                val rows = JSONArray(f.readText())
                for (i in 0 until rows.length()) chatOf(s, rows.getJSONObject(i))?.let(out::add)
            }
        }
        return sorted(out)
    }

    /** The endpoint up and every station dialled, before anything is asked of them (the app starting). */
    fun warm() {
        val t = System.currentTimeMillis()
        val credential = runCatching { ready() }.onFailure { Log.w(TAG, "warm: $it") }.getOrNull() ?: return
        Log.i(TAG, "endpoint ready in ${System.currentTimeMillis() - t} ms")
        for (s in kept()) Thread {
            val d = System.currentTimeMillis()
            runCatching { Native.connect(s.id, credential) }
                .onSuccess { Log.i(TAG, "${s.name}: linked in ${System.currentTimeMillis() - d} ms") }
                .onFailure { Log.w(TAG, "${s.name}: $it") }
        }.start()
    }

    private fun sorted(chats: List<Chat>) =
        chats.sortedWith(compareByDescending<Chat> { it.waiting }.thenByDescending { it.unread }.thenByDescending { it.at })

    /** The chat as its station has it now (its own station alone is asked). */
    fun chat(chat: Chat): Chat? {
        val rows = JSONArray(call(chat.station, "GET", "/chats").text)
        for (i in 0 until rows.length()) {
            val r = rows.getJSONObject(i)
            if (r.optLong("thread") == chat.thread) return chatOf(chat.station, r)
        }
        return null
    }

    /** The chat's latest messages (its latest entries, what is not a message left out), oldest first. */
    fun entries(chat: Chat, limit: Int = 30): List<Entry> {
        val j = JSONObject(call(chat.station, "GET", "/threads/${chat.thread}/entries?limit=$limit").text)
        val a = j.getJSONArray("entries")
        return (0 until a.length()).map { a.getJSONObject(it) }
            .filter { it.optString("kind") == "message" && it.optString("text").isNotBlank() }
            .map {
                val agent = it.optString("authorKind") == "agent"
                val name = it.optString("authorName").takeIf { n -> n.isNotEmpty() && n != "null" }
                    ?: if (agent) agentName(it.optJSONObject("agentIdentity")) else it.optString("author")
                Entry(it.optLong("n"), name, agent, plain(it.optString("text")), it.optLong("at"))
            }
    }

    /**
     * What the working agent is doing now, in a line: its execution history's latest step
     * (`GET /sessions/:key/timeline`, brief), a command as "Bash · git status", a thought as itself. Null when it says nothing.
     */
    fun doing(chat: Chat): String? {
        if (chat.workingSession.isEmpty()) return null
        val key = java.net.URLEncoder.encode(chat.workingSession, "UTF-8").replace("+", "%20")
        val j = JSONObject(call(chat.station, "GET", "/sessions/$key/timeline?before=1000000000000000&limit=6&brief=1").text)
        val a = j.optJSONArray("entries") ?: return null
        for (i in a.length() - 1 downTo 0) {
            val e = a.optJSONObject(i) ?: continue
            val text = e.optString("text").lineSequence().map { it.trim() }.firstOrNull { it.isNotEmpty() }.orEmpty()
            when (e.optString("kind")) {
                "tool_call" -> return listOf(e.optString("tool"), stepText(text)).filter { it.isNotEmpty() }.joinToString(" · ")
                "thinking" -> return "思考 · ${plain(text)}"
                "assistant" -> return plain(text)
                "tool_result" -> continue
                else -> continue
            }
        }
        return null
    }

    fun send(chat: Chat, text: String) {
        call(chat.station, "POST", "/threads/${chat.thread}/messages", JSONObject().put("text", text).put("attachments", JSONObject.NULL).put("quotes", JSONObject.NULL).put("client", CLIENT))
    }

    /** Answers the chat's options card as the core's decision.answer does (client/core-ts/src/views/calls.ts). */
    fun answer(chat: Chat, option: Option) {
        if (option.close) {
            call(chat.station, "PUT", "/threads/${chat.thread}/closed-card", JSONObject().put("n", chat.cardSeq).put("option", option.label))
            return
        }
        val m = chat.cardMessage ?: JSONObject()
        val quote = JSONObject()
            .put("author", m.optString("authorName").takeIf { it.isNotEmpty() && it != "null" } ?: "agent")
            .put("text", m.optString("text"))
            .put("comment", "")
            .put("role", "agent")
            .put("ts", m.optString("ts"))
        call(chat.station, "POST", "/threads/${chat.thread}/messages", JSONObject().put("text", option.label).put("attachments", JSONObject.NULL).put("quotes", JSONArray().put(quote)).put("client", CLIENT))
    }

    fun markRead(chat: Chat) {
        runCatching { call(chat.station, "PUT", "/threads/${chat.thread}/read", JSONObject().put("n", chat.lastSeq)) }
    }

    fun signOut() {
        files.listFiles()?.filter { it.name.startsWith("chats-") }?.forEach { it.delete() }
        cloud.signOut()
        store.signOut()
        runCatching { Native.reset() }
    }

    private fun chatOf(station: Station, r: JSONObject): Chat? {
        if (r.has("archived") || r.optLong("thread", 0) == 0L) return null
        val last = r.optJSONObject("last")
        val card = r.optJSONObject("card")?.takeIf { !it.optBoolean("dismissed") }
        val need = r.optJSONObject("need")?.takeIf { !it.optBoolean("dismissed") }
        val asking = card ?: need
        val options = mutableListOf<Option>()
        val decision = r.optJSONObject("decision")
        val opts = decision?.optJSONArray("options")
        if (card != null && opts != null) for (i in 0 until opts.length()) {
            val o = opts.optJSONObject(i) ?: continue
            val label = o.optString("label")
            if (label.isNotEmpty()) options += Option(label, o.optString("detail"), o.optString("action") == "close", o.optBoolean("recommended"))
        }
        options.sortBy { it.recommended }
        val agents = r.optJSONArray("agents")
        var working = false
        var workingSession = ""
        var workingSince = 0L
        if (agents != null) for (i in 0 until agents.length()) {
            val agent = agents.optJSONObject(i) ?: continue
            if (agent.optString("process") != "running") continue
            working = true
            workingSession = agent.optString("key")
            // the turn under way: its own start when the last turn is it (not ended yet)
            val turn = agent.optJSONObject("lastTurn")
            if (turn != null && turn.isNull("endedAt")) workingSince = turn.optLong("startedAt")
        }
        val lastText = plain(last?.optString("text").orEmpty())
        // The sidebar's title: the chat's own, else the one made for it, else its first words.
        val named = r.optJSONObject("named")
        val t = named?.optJSONObject("thread")
        fun text(o: JSONObject?, k: String) = o?.optString(k)?.takeIf { it.isNotBlank() && it != "null" }
        val title = text(r, "title") ?: text(t, "title") ?: text(t, "autoTitle") ?: text(named, "firstText")?.take(24)
            ?: lastText.take(24).ifBlank { "对话 ${r.optLong("thread")}" }
        val lastAuthor = if (last?.optString("authorKind") == "agent") agentName(last.optJSONObject("agentIdentity")) else last?.optString("authorName").orEmpty()
        return Chat(
            station = station,
            thread = r.optLong("thread"),
            title = title,
            last = lastText,
            lastAuthor = lastAuthor,
            lastSeq = last?.optLong("seq") ?: 0,
            at = r.optLong("lastActiveAt"),
            unread = r.optBoolean("unread"),
            mine = r.optBoolean("mine"),
            waiting = asking != null,
            ask = plain(asking?.optJSONObject("message")?.optString("text").orEmpty()),
            cardSeq = card?.optLong("seq") ?: 0,
            cardMessage = card?.optJSONObject("message"),
            options = options,
            working = working,
            workingSession = workingSession,
            workingSince = workingSince,
        )
    }

    companion object {
        const val TAG = "sfwatch"
        /** What a message says it was sent from: the app, its version and the watch's ABI (a 32-bit watch says armeabi-v7a). */
        val CLIENT = "watch ${BuildConfig.VERSION_NAME} ${android.os.Build.SUPPORTED_ABIS.firstOrNull().orEmpty()}".trim()
        @Volatile private var one: Still? = null
        fun of(context: Context): Still = one ?: synchronized(this) { one ?: Still(context.applicationContext).also { one = it } }

        /** A command's brief as one short line: a JSON input's `command` or first value, else the text. */
        fun stepText(text: String): String {
            val t = text.trim()
            if (t.startsWith("{")) runCatching {
                val o = JSONObject(t)
                for (k in listOf("command", "description", "path", "file_path", "pattern", "query", "url", "text")) {
                    val v = o.optString(k)
                    if (v.isNotBlank()) return v.lines().first().take(120)
                }
            }
            return t.take(120)
        }

        fun agentName(identity: JSONObject?): String {
            val model = identity?.optString("model").orEmpty()
            return if (model.isEmpty() || model == "null") "agent" else model
        }

        /** Markdown made readable on a small face: marks taken off, links as their words, whitespace collapsed a bit. */
        fun plain(md: String): String = md
            .replace(Regex("```[a-zA-Z0-9]*\\n?"), "")
            .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
            .replace(Regex("[*_`]{1,3}"), "")
            .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
            .replace(Regex("\\n{3,}"), "\n\n")
            .trim()
    }
}
