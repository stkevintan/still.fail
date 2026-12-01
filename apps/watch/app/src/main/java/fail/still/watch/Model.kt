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
) {
    val key: String get() = "$station/$thread"
    val waiting: Boolean get() = tone == "wait"
    val working: Boolean get() = tone == "busy"
}

data class Entry(val seq: Long, val author: String, val agent: Boolean, val text: String)

data class Opened(
    val title: String,
    val messages: List<Entry>,
    val decisionSeq: Long,
    val options: List<Option>,
    /** The agent at work and since when (ms), else null. */
    val working: Pair<String, Long>?,
    val stateText: String,
    val more: Boolean,
    val newer: Boolean,
    val older: String,
    val olderFailed: String,
)

private fun JSONObject.str(k: String): String = optString(k).takeIf { has(k) && it != "null" }.orEmpty()

private fun JSONArray?.objects(): List<JSONObject> = if (this == null) emptyList() else (0 until length()).mapNotNull { optJSONObject(it) }

/** The `chats` topic's rows (ChatsView: its days, pinned ones first), as they come. */
fun chatsOf(value: Any?): List<Chat> {
    val v = value as? JSONObject ?: return emptyList()
    return v.optJSONArray("days").objects().flatMap { it.optJSONArray("items").objects() }.mapNotNull { r ->
        if (r.optBoolean("hidden")) return@mapNotNull null
        val thread = r.optLong("thread", 0)
        if (thread == 0L) return@mapNotNull null
        val last = r.optJSONObject("last")
        val line = r.str("stateText").ifEmpty { last?.str("preview").orEmpty() }.ifEmpty { last?.str("text").orEmpty() }
        Chat(r.str("station"), thread, r.str("title").ifEmpty { "对话 $thread" }, plain(line), r.str("tone"), r.optBoolean("unread"), r.optBoolean("pinned"))
    }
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
        if (cleaned.isBlank()) null else Entry(m.optLong("seq"), name, agent, cleaned)
    }
    val decision = v.optJSONObject("decision")?.takeIf { !it.optBoolean("dismissed") }
    val options = decision?.optJSONArray("options").objects().map { Option(it.str("label"), it.str("detail"), it.optBoolean("recommended")) }
    var working: Pair<String, Long>? = null
    for (a in v.optJSONArray("agents").objects()) {
        val since = a.optLong("since", 0)
        if (since > 0) working = a.optJSONObject("session")?.str("key").orEmpty() to since
    }
    return Opened(
        title = v.str("title"),
        messages = messages,
        decisionSeq = decision?.optLong("seq") ?: 0,
        options = options,
        working = working,
        stateText = plain(v.str("stateText")),
        more = v.optBoolean("more"),
        newer = v.optBoolean("newer"),
        older = v.str("older"),
        olderFailed = v.str("olderFailed"),
    )
}

/** The agent's current step, its card's line marked `now` (AgentCardView `latest`). */
fun doingOf(value: Any?): String? {
    val v = value as? JSONObject ?: return null
    return v.optJSONArray("latest").objects().lastOrNull { it.optBoolean("now") }?.str("text")?.ifEmpty { null }
}

/** Markdown made readable on a small face: marks taken off, links as their words. */
fun plain(md: String): String = md
    .replace(Regex("```[a-zA-Z0-9]*\\n?"), "")
    .replace(Regex("\\[([^\\]]+)]\\([^)]+\\)"), "$1")
    .replace(Regex("[*`]{1,3}"), "")
    .replace(Regex("(?<!\\w)_{1,3}|_{1,3}(?!\\w)"), "")
    .replace(Regex("^#{1,6}\\s*", RegexOption.MULTILINE), "")
    .replace(Regex("\\n{3,}"), "\n\n")
    .trim()
