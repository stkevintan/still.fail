package fail.still.watch

import org.json.JSONArray
import org.json.JSONObject

/// What the watch shows of the core's topics (client/core-ts/src/shapes/schema.ts): a sidebar row (`ChatItem`), a chat's
/// messages (`ChatView`), its card (`RowDecision`).

data class Option(val label: String, val detail: String, val recommended: Boolean)

data class Chat(
    /** Its station's address, `<workspace>/<station>`. */
    val station: String,
    val thread: Long,
    val title: String,
    /** Its second line as the sidebar says it: what waits, what an agent needs, the last message. */
    val line: String,
    /** alert | wait | busy | done | … (ChatItem `tone`). */
    val tone: String,
    val unread: Boolean,
    val pinned: Boolean,
    val stationName: String = "",
    /** Non-empty when opening a freshly created chat before its real thread id arrives. */
    val session: String = "",
) {
    val key: String get() = if (thread > 0L) "$station/$thread" else "$station/$session"
    val waiting: Boolean get() = tone == "wait"
    val working: Boolean get() = tone == "busy"
}

data class Attachment(
    val name: String,
    val storedName: String,
    val size: Long,
    val width: Int,
    val height: Int,
    val owner: String,
    val isImage: Boolean,
)

data class Entry(
    val seq: Long,
    val author: String,
    val agent: Boolean,
    val text: String,
    val attachments: List<Attachment> = emptyList(),
    val sending: Boolean = false,
)

data class AgentInfo(val key: String, val model: String, val runtime: String, val effort: String)

data class Opened(
    val threadId: Long,
    val title: String,
    val messages: List<Entry>,
    val decisionSeq: Long,
    val options: List<Option>,
    /** The agent at work and since when (ms), else null. */
    val working: Pair<String, Long>?,
    val agent: AgentInfo?,
    val stateText: String,
    val pending: Boolean,
    val more: Boolean,
    val newer: Boolean,
    val older: String,
    val olderFailed: String,
)

data class StationChoice(
    val id: String,
    val station: String,
    val name: String,
    val online: Boolean,
)

data class NewChatInfo(
    val station: StationChoice?,
    val stations: List<StationChoice>,
    val autoStation: Boolean,
    val autoPoolCount: Int,
    val next: String,
    val modelName: String,
    val runtime: String,
    val effort: String,
    val showRuntime: Boolean,
    val waiting: Boolean,
    val problem: String,
    val presetModel: Boolean,
    val presetStations: Boolean,
)

data class PickOption(
    val model: String,
    val name: String,
    val shortName: String,
    val usualText: String,
    val liked: Boolean,
)

data class PickCombo(
    val model: String,
    val runtime: String,
    val effort: String,
    val name: String,
    val text: String,
    val selected: Boolean,
)

data class PickInfo(
    val options: List<PickOption>,
    val combos: List<PickCombo>,
    val runtimes: List<String>,
    val runtimeFixed: Boolean,
    val efforts: List<String>,
    val draftModel: String,
    val draftRuntime: String,
    val draftEffort: String,
    val modelText: String,
    val changed: Boolean,
    val saveText: String,
    val safeModeBlock: String,
)

private fun JSONObject.str(k: String): String = optString(k).takeIf { has(k) && it != "null" }.orEmpty()

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

private fun JSONArray?.strings(): List<String> = if (this == null) emptyList() else (0 until length()).mapNotNull { optString(it).takeIf { s -> s.isNotEmpty() && s != "null" } }

/** The `chats` topic's rows (ChatsView: its days, pinned ones first), as they come. */
fun chatsOf(value: Any?): List<Chat> {
    val v = value as? JSONObject ?: return emptyList()
    return v.optJSONArray("days").objects().flatMap { it.optJSONArray("items").objects() }.mapNotNull { r ->
        if (r.optBoolean("hidden")) return@mapNotNull null
        val thread = r.optLong("thread", 0)
        if (thread == 0L) return@mapNotNull null
        val last = r.optJSONObject("last")
        val line = r.str("stateText").ifEmpty { last?.str("preview").orEmpty() }.ifEmpty { last?.str("text").orEmpty() }
        Chat(
            station = r.str("station"),
            thread = thread,
            title = r.str("title").ifEmpty { "对话 $thread" },
            line = plain(line),
            tone = r.str("tone"),
            unread = r.optBoolean("unread"),
            pinned = r.optBoolean("pinned"),
            stationName = r.str("stationName"),
        )
    }
}

private val IMAGE_EXT = setOf("png", "jpg", "jpeg", "gif", "webp", "bmp", "ico", "heic", "heif", "avif", "svg")

private fun JSONArray?.attachments(): List<Attachment> = objects().mapNotNull { a ->
    val path = a.str("path")
    val fromPath = path.substringAfterLast('/').substringAfterLast('\\')
    val name = a.str("name").ifEmpty { fromPath }
    val storedName = fromPath.ifEmpty { name }
    if (name.isEmpty() && storedName.isEmpty()) return@mapNotNull null
    val ext = (name.ifEmpty { storedName }).substringAfterLast('.', "").lowercase()
    Attachment(
        name = name.ifEmpty { storedName },
        storedName = storedName,
        size = a.optLong("size", 0L),
        width = a.optInt("width", 0),
        height = a.optInt("height", 0),
        owner = a.str("owner"),
        isImage = ext in IMAGE_EXT,
    )
}

fun formatBytes(bytes: Long): String = when {
    bytes <= 0L -> ""
    bytes < 1024L -> "${bytes}B"
    bytes < 1024L * 1024L -> "${(bytes + 512L) / 1024L}KB"
    else -> "%.1fMB".format(bytes / (1024.0 * 1024.0))
}

/** The `chat` topic's value (ChatView). */
fun openedOf(value: Any?): Opened? {
    val v = value as? JSONObject ?: return null
    val messages = v.optJSONArray("messages").objects().mapNotNull { m ->
        val agent = m.str("authorKind") == "agent"
        val by = m.optJSONObject("by")
        val name = by?.str("name").orEmpty().ifEmpty { by?.str("agent").orEmpty() }
            .ifEmpty { if (agent) "agent" else m.str("author") }
        val text = if (m.optBoolean("system")) {
            m.optJSONObject("notice")?.str("words").orEmpty().ifEmpty { m.str("text") }
        } else {
            m.str("text")
        }
        val cleaned = plain(text)
        val atts = m.optJSONArray("attachments").attachments()
        if (cleaned.isBlank() && atts.isEmpty()) null else Entry(m.optLong("seq"), name, agent, cleaned, atts)
    }.toMutableList()
    for ((idx, o) in v.optJSONArray("outbox").objects().withIndex()) {
        val cleaned = plain(o.str("text"))
        val atts = o.optJSONArray("attachments").attachments()
        if (cleaned.isNotBlank() || atts.isNotEmpty()) {
            messages.add(Entry(-(idx + 1L), "我", false, cleaned, atts, sending = true))
        }
    }
    val decision = v.optJSONObject("decision")?.takeIf { !it.optBoolean("dismissed") }
    val options = decision?.optJSONArray("options").objects().map { Option(it.str("label"), it.str("detail"), it.optBoolean("recommended")) }
    var working: Pair<String, Long>? = null
    var firstAgent: AgentInfo? = null
    for (a in v.optJSONArray("agents").objects()) {
        val sess = a.optJSONObject("session")
        val key = sess?.str("key").orEmpty()
        if (firstAgent == null && key.isNotEmpty()) {
            firstAgent = AgentInfo(
                key = key,
                model = sess?.str("model").orEmpty(),
                runtime = sess?.str("runtime").orEmpty(),
                effort = sess?.str("effort").orEmpty(),
            )
        }
        val since = a.optLong("since", 0)
        if (since > 0) working = key to since
    }
    return Opened(
        threadId = v.optJSONObject("thread")?.optLong("id", 0L) ?: 0L,
        title = v.str("title"),
        messages = messages,
        decisionSeq = decision?.optLong("seq") ?: 0,
        options = options,
        working = working,
        agent = firstAgent,
        stateText = plain(v.str("stateText")),
        pending = v.optBoolean("pending"),
        more = v.optBoolean("more"),
        newer = v.optBoolean("newer"),
        older = v.str("older"),
        olderFailed = v.str("olderFailed"),
    )
}

/** The `newChat` topic's value (NewChatView). */
fun newChatOf(value: Any?): NewChatInfo? {
    val v = value as? JSONObject ?: return null
    fun stationOf(o: JSONObject?): StationChoice? {
        if (o == null) return null
        val id = o.str("id")
        val addr = o.str("station")
        if (id.isEmpty() && addr.isEmpty()) return null
        return StationChoice(id = id, station = addr, name = o.str("name").ifEmpty { id }, online = o.optBoolean("online", true))
    }
    val pick = v.optJSONObject("pick")
    val pickVal = pick?.optJSONObject("value")
    val pickOpt = pick?.optJSONObject("valueOption")
    val modelName = pickOpt?.str("shortName").orEmpty()
        .ifEmpty { pickOpt?.str("name").orEmpty() }
        .ifEmpty { pickVal?.str("model").orEmpty() }
    val runtime = pickVal?.str("runtime").orEmpty().ifEmpty { v.str("runtime") }
    val effort = pickVal?.str("effort").orEmpty().ifEmpty { v.str("effort") }
    return NewChatInfo(
        station = stationOf(v.optJSONObject("station")),
        stations = v.optJSONArray("stations").objects().mapNotNull { stationOf(it) },
        autoStation = v.optBoolean("autoStation"),
        autoPoolCount = v.optInt("autoPoolCount", 0),
        next = v.str("next"),
        modelName = modelName,
        runtime = runtime,
        effort = effort,
        showRuntime = pick?.optBoolean("showRuntime") == true,
        waiting = v.optBoolean("waiting"),
        problem = v.str("problem"),
        presetModel = v.optBoolean("presetModel"),
        presetStations = v.optBoolean("presetStations"),
    )
}

/** The `pick` topic's value (PickView). */
fun pickOf(value: Any?): PickInfo? {
    val v = value as? JSONObject ?: return null
    val options = v.optJSONArray("options").objects().mapNotNull { o ->
        if (o.str("availability") == "borrowable") return@mapNotNull null
        val model = o.str("model")
        if (model.isEmpty()) return@mapNotNull null
        PickOption(
            model = model,
            name = o.str("name").ifEmpty { model },
            shortName = o.str("shortName").ifEmpty { o.str("name").ifEmpty { model } },
            usualText = o.str("usualText"),
            liked = o.optBoolean("liked"),
        )
    }
    val combos = v.optJSONArray("combos").objects().mapNotNull { c ->
        val model = c.str("model")
        if (model.isEmpty()) return@mapNotNull null
        PickCombo(
            model = model,
            runtime = c.str("runtime"),
            effort = c.str("effort"),
            name = c.str("name").ifEmpty { model },
            text = c.str("text"),
            selected = c.optBoolean("selected"),
        )
    }
    val draft = v.optJSONObject("draft")
    return PickInfo(
        options = options,
        combos = combos,
        runtimes = v.optJSONArray("runtimes").strings(),
        runtimeFixed = v.optBoolean("runtimeFixed"),
        efforts = v.optJSONArray("efforts").strings(),
        draftModel = draft?.str("model").orEmpty(),
        draftRuntime = draft?.str("runtime").orEmpty(),
        draftEffort = draft?.str("effort").orEmpty(),
        modelText = v.str("modelShort").ifEmpty { v.str("modelText") },
        changed = v.optBoolean("changed"),
        saveText = v.str("saveText"),
        safeModeBlock = v.str("safeModeBlock"),
    )
}

fun runtimeLabel(rt: String): String = when (rt) {
    "claude" -> "Claude"
    "codex" -> "Codex"
    "copilot" -> "Copilot"
    "cursor" -> "Cursor"
    "devin" -> "Devin"
    "grok" -> "Grok"
    "dsh" -> "DeepSeek"
    "hermes" -> "Hermes"
    "agy" -> "Agy"
    "pi" -> "Pi"
    "kiro" -> "Kiro"
    else -> rt
}

/** The agent's current step, its card's line marked `now` (AgentCardView `latest`). */
fun doingOf(value: Any?): String? {
    val v = value as? JSONObject ?: return null
    return v.optJSONArray("latest").objects().lastOrNull { it.optBoolean("now") }?.str("text")?.ifEmpty { null }
}

/** Markdown made readable on a small face: marks taken off, links as their words. */
fun plain(md: String): String = md
    .replace(Regex("```[a-zA-Z0-9]*\\n?"), "")
    .replace(Regex("!\\[([^\\]]*)]\\([^)]+\\)")) { m ->
        val alt = m.groupValues[1].trim()
        if (alt.isEmpty()) "" else "[图片: $alt]"
    }
    .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
    .replace(Regex("[*`]{1,3}"), "")
    .replace(Regex("(?<!\\w)_{1,3}|_{1,3}(?!\\w)"), "")
    .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()
