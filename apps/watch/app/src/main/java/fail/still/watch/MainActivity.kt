package fail.still.watch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
import android.util.Log
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.rememberSwipeToDismissBoxState
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.foundation.lazy.ScalingLazyListState
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.SwipeToDismissBox
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import org.json.JSONArray
import org.json.JSONObject

private val Orange = Color(0xFFE5704A)
private val Amber = Color(0xFFF2B84B)
private val Red = Color(0xFFE8685A)
private val Bubble = Color(0xFF202124)
private val Mine = Color(0xFF3A2A22)
private val Line = Color(0xFF3C4043)
private val Faint = Color(0xFF9AA0A6)

private sealed interface Screen {
    data object List : Screen
    data class Open(val chat: Chat) : Screen
    data class Write(val chat: Chat) : Screen
}

/** A topic followed while the composable that asks for it is shown: its value and error. */
@Composable
private fun followState(topic: JSONObject?): Pair<Any?, String?> {
    val key = topic?.toString()
    val sub = remember(key) { topic?.let { Core.subscribe(it) } }
    DisposableEffect(key) { onDispose { sub?.close() } }
    return (sub?.value?.collectAsState()?.value) to (sub?.error?.collectAsState()?.value)
}

@Composable
private fun follow(topic: JSONObject?): Any? = followState(topic).first

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        Core.ensure(this)
        Notify.schedule(this)
        setContent {
            MaterialTheme {
                val accounts = follow(JSONObject().put("topic", "accounts")) as? JSONArray
                when {
                    accounts == null -> Page { item { CircularProgressIndicator() } }
                    accounts.length() == 0 -> LoginScreen()
                    else -> Signed(accounts.getJSONObject(0).optString("sub"))
                }
            }
        }
    }

    override fun onResume() {
        super.onResume()
        // back in view: its links looked at again (the core's wake: a watch's network sleeps with it)
        Core.fire("client.wake", JSONObject().put("away", 60_000).put("network", true).put("retry", false))
        Core.fire("client.focus", JSONObject().put("visible", true).put("focused", true))
    }

    override fun onPause() {
        super.onPause()
        Core.fire("client.focus", JSONObject().put("visible", false).put("focused", false))
    }
}

@Composable
private fun Signed(sub: String) {
    var screen by remember { mutableStateOf<Screen>(Screen.List) }
    var wsIndex by remember { mutableStateOf(0) }
    val workspaces = follow(JSONObject().put("topic", "workspaces")) as? JSONArray
    val mine = (0 until (workspaces?.length() ?: 0)).map { workspaces!!.getJSONObject(it) }.firstOrNull { it.optJSONObject("account")?.optString("sub") == sub }
    val wsArray = mine?.optJSONArray("workspaces")
    val wsCount = wsArray?.length() ?: 0
    val workspace = if (wsCount > 0) wsArray!!.optJSONObject(wsIndex % wsCount) else null
    if (workspace == null) {
        Page { item { CircularProgressIndicator() }; item { Note(if (mine != null && mine.optBoolean("loaded")) "这个账号还没有 workspace" else "正在读取 workspace…") } }
        return
    }
    val workspaceId = workspace.optString("id")
    val workspaceName = workspace.optString("name")
    val chatsState = followState(JSONObject().put("topic", "chats").put("scope", workspaceId).put("mine", false))
    key(workspaceId) {
        var limit by remember { mutableStateOf(30) }
        val listState = rememberScalingLazyListState()
        val renderList: @Composable (Boolean) -> Unit = { active ->
            ListScreen(
                sub = sub,
                workspace = workspaceId,
                name = workspaceName,
                wsCount = wsCount,
                wsIndex = wsIndex % wsCount,
                chatsState = chatsState,
                listState = listState,
                limit = limit,
                onLimit = { limit = it },
                active = active,
                onSwitchWs = {
                    wsIndex = (wsIndex + 1) % wsCount
                    screen = Screen.List
                },
                onOpen = { screen = Screen.Open(it) },
            )
        }
        when (val s = screen) {
            Screen.List -> renderList(true)
            is Screen.Open -> key(s.chat.key) {
                BackHandler { screen = Screen.List }
                SwipeToDismissBox(
                    state = rememberSwipeToDismissBoxState(),
                    backgroundKey = "list:$workspaceId",
                    contentKey = "open:${s.chat.key}",
                    onDismissed = { screen = Screen.List },
                ) { isBackground ->
                    if (isBackground) renderList(false)
                    else ChatScreen(s.chat, onWrite = { screen = Screen.Write(s.chat) }, onDone = { screen = Screen.List })
                }
            }
            is Screen.Write -> key("write:${s.chat.key}") {
                BackHandler { screen = Screen.Open(s.chat) }
                SwipeToDismissBox(
                    state = rememberSwipeToDismissBoxState(),
                    backgroundKey = "open:${s.chat.key}",
                    contentKey = "write:${s.chat.key}",
                    onDismissed = { screen = Screen.Open(s.chat) },
                ) { isBackground ->
                    if (isBackground) Box(Modifier.fillMaxSize().background(Color.Black))
                    else WriteScreen(s.chat, onDone = { screen = Screen.Open(s.chat) })
                }
            }
        }
    }
}

@Composable
private fun Page(state: ScalingLazyListState = rememberScalingLazyListState(), content: ScalingLazyListScope.() -> Unit) {
    Scaffold(
        modifier = Modifier.background(Color.Black),
        timeText = { TimeText() },
        positionIndicator = { PositionIndicator(scalingLazyListState = state) },
    ) {
        ScalingLazyColumn(
            modifier = Modifier.fillMaxSize(),
            state = state,
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            content = content,
        )
    }
}

@Composable
private fun Note(text: String, color: Color = Color.LightGray) {
    Text(text, color = color, fontSize = 12.sp, textAlign = TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp))
}

// --- sign-in: the core's device login (auth.device.*), a QR scanned with a phone signed in to still.fail ---

@Composable
private fun LoginScreen() {
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        qr = null
        try {
            if (attempt == 0) {
                // a login started before the app was closed may already be confirmed on the phone
                val existing = runCatching { Core.call("auth.device.poll") as? JSONObject }.getOrNull()
                if (existing?.has("account") == true) return@LaunchedEffect
            }
            val begun = Core.call("auth.device.begin", JSONObject().put("device_name", "still.fail 手表 · ${Build.MANUFACTURER} ${Build.MODEL}")) as JSONObject
            qr = qrOf(begun.getString("uri"), 320)
            // for a run on an emulator: `adb shell setprop log.tag.sfwatch DEBUG` says the address
            if (android.util.Log.isLoggable("sfwatch", android.util.Log.DEBUG)) android.util.Log.d("sfwatch", "login: ${begun.getString("uri")}")
            val interval = begun.optLong("interval", 3).coerceAtLeast(3) * 1000
            val until = begun.optLong("expires_at") * 1000
            while (until == 0L || System.currentTimeMillis() < until) {
                delay(interval)
                val polled = Core.call("auth.device.poll") as? JSONObject
                // signed in: the accounts topic takes the page from here
                if (polled?.has("account") == true) return@LaunchedEffect
            }
            error = "二维码过期了"
        } catch (e: Exception) {
            error = e.message ?: "登录失败"
        }
    }
    Page {
        item { ListHeader { Text("still.fail") } }
        item {
            val bitmap = qr
            if (bitmap != null) {
                Image(bitmap.asImageBitmap(), contentDescription = "登录二维码", modifier = Modifier.size(150.dp).background(Color.White, RoundedCornerShape(8.dp)).padding(6.dp))
            } else if (error == null) {
                CircularProgressIndicator()
            }
        }
        item { Note(error ?: "用手机相机或微信扫码，在手机上确认登录", if (error != null) Amber else Color.LightGray) }
        if (error != null) item { Chip(onClick = { attempt++ }, label = { Text("重新生成") }, colors = ChipDefaults.primaryChipColors(backgroundColor = Orange)) }
    }
}

private fun qrOf(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size) bitmap.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bitmap
}

// --- the chats: the core's sidebar for the workspace, waiting on you first ---

@Composable
private fun ListScreen(
    sub: String,
    workspace: String,
    name: String,
    wsCount: Int,
    wsIndex: Int,
    chatsState: Pair<Any?, String?>,
    listState: ScalingLazyListState,
    limit: Int,
    onLimit: (Int) -> Unit,
    active: Boolean,
    onSwitchWs: () -> Unit,
    onOpen: (Chat) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val (value, topicErr) = chatsState
    val all = chatsOf(value)
    val sorted = all.sortedWith(
        compareByDescending<Chat> { it.waiting }
            .thenByDescending { it.tone == "alert" }
            .thenByDescending { it.working }
            .thenByDescending { it.unread }
            .thenByDescending { it.pinned },
    )
    val chats = sorted.take(limit)
    val moreInCore = (value as? JSONObject)?.optLong("more", 0L) ?: 0L
    val hasMoreChats = sorted.size > limit || moreInCore > 0L
    if (active) {
        LaunchedEffect(workspace) { Core.fire("client.focus", JSONObject().put("visible", true).put("focused", true).put("chat", JSONObject.NULL).put("workspace", workspace)) }
    }
    Page(listState) {
        item { ListHeader { Text(name.ifEmpty { "still.fail" }, maxLines = 1, overflow = TextOverflow.Ellipsis) } }
        if (wsCount > 1) {
            item {
                CompactChip(
                    onClick = onSwitchWs,
                    label = { Text("切换空间 (${wsIndex + 1}/$wsCount)", fontSize = 11.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Faint),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Line),
                )
            }
        }
        if (topicErr != null) item { Note(topicErr, Amber) }
        else if (value == null) item { CircularProgressIndicator() }
        (value as? JSONObject)?.optJSONObject("trouble")?.optString("text")?.takeIf { it.isNotEmpty() }?.let { item { Note(it, Amber) } }
        if (value != null && chats.isEmpty()) item { Note("没有对话") }
        for (c in chats) item(key = c.key) { ChatChip(c) { onOpen(c) } }
        if (hasMoreChats) {
            item {
                CompactChip(
                    onClick = {
                        val next = limit + 30
                        onLimit(next)
                        if (next > all.size && moreInCore > 0L) {
                            scope.launch {
                                runCatching {
                                    Core.call("chats.window", JSONObject().put("scope", workspace).put("mine", false).put("rows", next))
                                }.onFailure { Log.w("sfwatch", "chats.window: $it") }
                            }
                        }
                    },
                    label = { Text("加载更多对话", fontSize = 12.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Color.White),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Line),
                )
            }
        }
        item {
            CompactChip(
                onClick = { scope.launch { runCatching { Core.call("auth.signOut", JSONObject().put("account", sub)) }.onFailure { Log.w("sfwatch", "signOut: $it") } } },
                label = { Text("退出登录", fontSize = 12.sp) },
                colors = ChipDefaults.childChipColors(contentColor = Faint),
            )
        }
    }
}

@Composable
private fun ChatChip(c: Chat, onClick: () -> Unit) {
    val dot = when {
        c.tone == "alert" -> Red
        c.waiting -> Amber
        c.working -> Orange
        c.unread -> Orange
        else -> null
    }
    Chip(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (dot != null) Box(Modifier.size(7.dp).background(dot, RoundedCornerShape(4.dp)))
                Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = if (dot != null) 5.dp else 0.dp))
            }
        },
        secondaryLabel = { Text(c.line, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) },
        colors = ChipDefaults.secondaryChipColors(),
    )
}

// --- one chat: the core's `chat` topic, what its agent is doing (`agentCard`), its card, quick replies ---

private val QUICK = listOf("行", "还是不行")

@Composable
private fun ChatScreen(chat: Chat, onWrite: () -> Unit, onDone: () -> Unit) {
    val (chatVal, chatErr) = followState(JSONObject().put("topic", "chat").put("station", chat.station).put("thread", chat.thread))
    val opened = openedOf(chatVal)
    val working = opened?.working
    val doing = doingOf(follow(working?.let { JSONObject().put("topic", "agentCard").put("station", chat.station).put("key", it.first) }))
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var loadingOlder by remember(chat.key) { mutableStateOf(false) }
    var loadingNewer by remember(chat.key) { mutableStateOf(false) }
    var olderErr by remember(chat.key) { mutableStateOf<String?>(null) }
    var seenMaxSeq by remember(chat.key) { mutableStateOf<Long?>(null) }
    var scrollToEnd by remember(chat.key) { mutableStateOf(true) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    val scope = rememberCoroutineScope()
    val list = rememberScalingLazyListState()
    val lastSeq = opened?.messages?.lastOrNull()?.seq
    val atEnd = opened?.newer != true
    val olderErrorText = olderErr ?: opened?.olderFailed?.takeIf { it.isNotEmpty() && opened.older == "failed" }
    // shown, its end in view: the core reads it as read, and keeps it current first
    LaunchedEffect(chat.key, lastSeq, atEnd, scrollToEnd) {
        val focus = JSONObject().put("station", chat.station).put("thread", chat.thread).put("end", atEnd)
        if (atEnd && lastSeq != null) focus.put("seen", lastSeq)
        Core.fire("client.focus", JSONObject().put("visible", true).put("focused", true).put("chat", focus))
        if (opened != null && opened.messages.isNotEmpty() && atEnd && lastSeq != null) {
            val shouldScroll = scrollToEnd || (seenMaxSeq != null && lastSeq > seenMaxSeq!!)
            if (shouldScroll) {
                val offset = 1 + (if (opened.more) 1 else 0) + (if (olderErrorText != null) 1 else 0)
                list.scrollToItem(offset + opened.messages.size - 1)
                scrollToEnd = false
            }
            if (seenMaxSeq == null || lastSeq > seenMaxSeq!!) seenMaxSeq = lastSeq
        }
    }
    DisposableEffect(chat.key) {
        onDispose { Core.fire("client.focus", JSONObject().put("left", JSONObject().put("station", chat.station).put("thread", chat.thread))) }
    }
    LaunchedEffect(working != null) {
        while (working != null) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    fun act(what: String, name: String, params: JSONObject) {
        busy = what
        scope.launch {
            error = try {
                Core.call(name, params)
                null
            } catch (e: Exception) {
                e.message
            }
            busy = null
        }
    }
    Page(list) {
        item { ListHeader { Text(opened?.title?.ifEmpty { null } ?: chat.title, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) } }
        if (opened?.more == true) {
            val reading = loadingOlder || opened.older == "reading"
            item(key = "older") {
                CompactChip(
                    onClick = {
                        loadingOlder = true
                        olderErr = null
                        scope.launch {
                            try {
                                Core.call("chat.older", JSONObject().put("station", chat.station).put("thread", chat.thread))
                            } catch (e: Exception) {
                                olderErr = e.message ?: "加载失败"
                            }
                            loadingOlder = false
                        }
                    },
                    enabled = !reading,
                    label = { Text(if (reading) "加载中…" else "加载更早消息", fontSize = 12.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Color.White),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Line),
                )
            }
        }
        if (olderErrorText != null) item(key = "olderErr") { Note(olderErrorText, Amber) }
        if (chatErr != null) item { Note(chatErr, Amber) }
        else if (opened == null) item { CircularProgressIndicator() }
        for (e in opened?.messages.orEmpty()) item(key = "e${e.seq}") { EntryBubble(e) }
        if (opened?.newer == true) {
            item(key = "latest") {
                CompactChip(
                    onClick = {
                        loadingNewer = true
                        scope.launch {
                            try {
                                Core.call("chat.latest", JSONObject().put("station", chat.station).put("thread", chat.thread))
                                scrollToEnd = true
                            } catch (e: Exception) {
                                error = e.message ?: "跳转失败"
                            }
                            loadingNewer = false
                        }
                    },
                    enabled = !loadingNewer,
                    label = { Text(if (loadingNewer) "跳转中…" else "回到最新消息", fontSize = 12.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Orange),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Orange),
                )
            }
        }
        if (working != null) item(key = "working") { Working(((now - working.second).coerceAtLeast(0)) / 1000, doing) }
        else if (!opened?.stateText.isNullOrEmpty() && opened?.options.isNullOrEmpty()) item { Note(opened!!.stateText, Faint) }
        error?.let { item { Note(it, Amber) } }
        busy?.let { item { Note("发送中：$it") } }
        if (opened != null && opened.options.isNotEmpty()) {
            item { Section("等你选择", Amber) }
            for (o in opened.options.sortedBy { it.recommended }) item {
                Chip(
                    onClick = { act(o.label, "decision.answer", JSONObject().put("station", chat.station).put("thread", chat.thread).put("seq", opened.decisionSeq).put("option", o.label)) },
                    enabled = busy == null,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text(o.label, maxLines = 2) },
                    secondaryLabel = if (o.detail.isNotEmpty()) ({ Text(o.detail, maxLines = 2, fontSize = 11.sp) }) else null,
                    colors = if (o.recommended) ChipDefaults.primaryChipColors(backgroundColor = Amber, contentColor = Color.Black, secondaryContentColor = Color.Black)
                    else ChipDefaults.outlinedChipColors(contentColor = Color.White),
                    border = if (o.recommended) ChipDefaults.chipBorder() else ChipDefaults.outlinedChipBorder(borderColor = Amber),
                )
            }
        }
        item { Section("回复", Faint) }
        item {
            Chip(
                onClick = onWrite,
                enabled = busy == null,
                label = { Text("写回复…") },
                secondaryLabel = { Text("键盘或语音", fontSize = 11.sp) },
                colors = ChipDefaults.primaryChipColors(backgroundColor = Orange),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        for (pair in QUICK.chunked(2)) item {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                for (q in pair) CompactChip(
                    onClick = { act(q, "chat.send", JSONObject().put("station", chat.station).put("thread", chat.thread).put("text", q)) },
                    enabled = busy == null,
                    label = { Text(q, maxLines = 1, fontSize = 12.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Color.White),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Line),
                    modifier = Modifier.weight(1f),
                )
            }
        }
        item { CompactChip(onClick = onDone, label = { Text("返回列表", fontSize = 12.sp) }, colors = ChipDefaults.childChipColors(contentColor = Faint)) }
    }
}

/** A line across with a label in its middle: where the conversation ends and what can be done begins. */
@Composable
private fun Section(label: String, color: Color) {
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth().padding(top = 8.dp, start = 14.dp, end = 14.dp)) {
        Box(Modifier.weight(1f).height(1.dp).background(Line))
        Text(label, color = color, fontSize = 11.sp, modifier = Modifier.padding(horizontal = 8.dp))
        Box(Modifier.weight(1f).height(1.dp).background(Line))
    }
}

/** The working agent: how long it has been at it, and its latest step (its card's line marked now). */
@Composable
private fun Working(seconds: Long, doing: String?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).border(1.dp, Orange, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, indicatorColor = Orange)
            Text("agent 正在处理 · %d:%02d".format(seconds / 60, seconds % 60), color = Orange, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
        }
        if (!doing.isNullOrBlank()) {
            Text(doing, color = Faint, fontSize = 11.sp, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
        }
    }
}

@Composable
private fun EntryBubble(e: Entry) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).background(if (e.agent) Bubble else Mine, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(e.author, fontSize = 10.sp, color = if (e.agent) Orange else Amber, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(e.text.take(800), fontSize = 13.sp, color = Color.White)
    }
}

// --- writing a reply: the system's keyboard, or speech where the watch has a recognizer ---

@Composable
private fun WriteScreen(chat: Chat, onDone: () -> Unit) {
    var text by remember { mutableStateOf("") }
    var error by remember { mutableStateOf<String?>(null) }
    var sending by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    val focus = remember { FocusRequester() }
    val context = androidx.compose.ui.platform.LocalContext.current
    val speech = remember {
        Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, "zh-CN")
    }
    val canSpeak = remember { speech.resolveActivity(context.packageManager) != null }
    val listen = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) { r ->
        val said = r.data?.getStringArrayListExtra(RecognizerIntent.EXTRA_RESULTS)?.firstOrNull()
        if (!said.isNullOrBlank()) text = if (text.isEmpty()) said else "$text $said"
    }
    fun send() {
        val t = text.trim()
        if (t.isEmpty() || sending) return
        sending = true
        scope.launch {
            try {
                Core.call("chat.send", JSONObject().put("station", chat.station).put("thread", chat.thread).put("text", t))
                onDone()
            } catch (e: Exception) {
                error = e.message
            }
            sending = false
        }
    }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Page {
        item { ListHeader { Text("回复", maxLines = 1) } }
        item {
            BasicTextField(
                value = text,
                onValueChange = { text = it },
                textStyle = TextStyle(color = Color.White, fontSize = 15.sp),
                cursorBrush = SolidColor(Orange),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send),
                keyboardActions = KeyboardActions(onSend = { send() }),
                modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp).background(Bubble, RoundedCornerShape(12.dp)).padding(10.dp).focusRequester(focus),
            )
        }
        if (canSpeak) item { Chip(onClick = { listen.launch(speech) }, label = { Text("语音输入") }, colors = ChipDefaults.secondaryChipColors(), modifier = Modifier.fillMaxWidth()) }
        error?.let { item { Note(it, Amber) } }
        item {
            Chip(
                onClick = { send() },
                enabled = text.isNotBlank() && !sending,
                label = { Text(if (sending) "发送中…" else "发送") },
                colors = ChipDefaults.primaryChipColors(backgroundColor = Orange),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        item { CompactChip(onClick = onDone, label = { Text("取消", fontSize = 12.sp) }, colors = ChipDefaults.childChipColors(contentColor = Faint)) }
    }
}
