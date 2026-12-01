package fail.still.watch

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Bitmap
import android.os.Build
import android.os.Bundle
import android.speech.RecognizerIntent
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
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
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
import androidx.wear.compose.foundation.lazy.ScalingLazyColumn
import androidx.wear.compose.foundation.lazy.rememberScalingLazyListState
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.CircularProgressIndicator
import androidx.wear.compose.material.ListHeader
import androidx.wear.compose.material.MaterialTheme
import androidx.wear.compose.material.PositionIndicator
import androidx.wear.compose.material.Scaffold
import androidx.wear.compose.material.Text
import androidx.wear.compose.material.TimeText
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val Orange = Color(0xFFE5704A)
private val Amber = Color(0xFFF2B84B)
private val Bubble = Color(0xFF202124)
private val Mine = Color(0xFF3A2A22)

private sealed interface Screen {
    data object Login : Screen
    data object List : Screen
    data class Open(val chat: Chat) : Screen
    data class Write(val chat: Chat) : Screen
}

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 1)
        }
        val still = Still.of(this)
        // dial the stations while the list is drawn from what was kept
        if (still.store.signedIn) Thread { still.warm() }.start()
        setContent {
            MaterialTheme {
                var screen by remember { mutableStateOf<Screen>(if (still.store.signedIn) Screen.List else Screen.Login) }
                var chats by remember { mutableStateOf<kotlin.collections.List<Chat>?>(still.cached().ifEmpty { null }) }
                when (val s = screen) {
                    Screen.Login -> LoginScreen(still) {
                        Notify.schedule(this)
                        screen = Screen.List
                    }
                    Screen.List -> ListScreen(still, chats, { chats = it }, onOpen = { screen = Screen.Open(it) }, onSignOut = {
                        chats = null
                        screen = Screen.Login
                    })
                    is Screen.Open -> {
                        BackHandler { screen = Screen.List }
                        ChatScreen(still, s.chat, onWrite = { screen = Screen.Write(s.chat) }, onDone = { screen = Screen.List })
                    }
                    is Screen.Write -> {
                        BackHandler { screen = Screen.Open(s.chat) }
                        WriteScreen(still, s.chat, onSent = { screen = Screen.Open(s.chat) }, onCancel = { screen = Screen.Open(s.chat) })
                    }
                }
            }
        }
        if (still.store.signedIn) Notify.schedule(this)
    }
}

@Composable
private fun Page(
    state: androidx.wear.compose.foundation.lazy.ScalingLazyListState = rememberScalingLazyListState(),
    content: androidx.wear.compose.foundation.lazy.ScalingLazyListScope.() -> Unit,
) {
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

// --- sign-in: a QR of the device login, scanned with a phone signed in to still.fail ---

@Composable
private fun LoginScreen(still: Still, onIn: () -> Unit) {
    var qr by remember { mutableStateOf<Bitmap?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var attempt by remember { mutableStateOf(0) }
    LaunchedEffect(attempt) {
        error = null
        qr = null
        try {
            val login = withContext(Dispatchers.IO) { still.cloud.startLogin("still.fail 手表 (${Build.MODEL})") }
            qr = qrOf(login.uri, 320)
            while (System.currentTimeMillis() < login.expiresAt) {
                delay(3500)
                val done = withContext(Dispatchers.IO) { still.cloud.pollLogin(login) }
                if (done) {
                    withContext(Dispatchers.IO) { still.cloud.loadWorkspace() }
                    onIn()
                    return@LaunchedEffect
                }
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
        item { Note(error ?: "用已登录 still.fail 的手机扫码，在手机上确认登录", if (error != null) Amber else Color.LightGray) }
        if (error != null) item { Chip(onClick = { attempt++ }, label = { Text("重新生成") }, colors = ChipDefaults.primaryChipColors(backgroundColor = Orange)) }
    }
}

private fun qrOf(text: String, size: Int): Bitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 0))
    val bitmap = Bitmap.createBitmap(size, size, Bitmap.Config.RGB_565)
    for (x in 0 until size) for (y in 0 until size) bitmap.setPixel(x, y, if (m[x, y]) android.graphics.Color.BLACK else android.graphics.Color.WHITE)
    return bitmap
}

// --- the chats: waiting on you first ---

@Composable
private fun ListScreen(
    still: Still,
    chats: kotlin.collections.List<Chat>?,
    setChats: (kotlin.collections.List<Chat>) -> Unit,
    onOpen: (Chat) -> Unit,
    onSignOut: () -> Unit,
) {
    var failed by remember { mutableStateOf<kotlin.collections.List<String>>(emptyList()) }
    var loading by remember { mutableStateOf(false) }
    var tick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    LaunchedEffect(tick) {
        while (true) {
            loading = true
            try {
                val (list, bad) = withContext(Dispatchers.IO) { still.chats { setChats(it) } }
                setChats(list)
                failed = bad
                Notify.seen(still, list)
            } catch (e: Exception) {
                failed = listOf(e.message ?: "读取失败")
                if (!still.store.signedIn) {
                    onSignOut()
                    return@LaunchedEffect
                }
            }
            loading = false
            delay(20_000)
        }
    }
    Page {
        item { ListHeader { Text(still.store.workspaceName?.ifEmpty { null } ?: "still.fail") } }
        if (chats == null) item { CircularProgressIndicator() }
        val shown = chats.orEmpty().filter { it.waiting || it.unread || it.mine }.take(30)
        if (chats != null && shown.isEmpty()) item { Note("没有对话") }
        for (c in shown) item(key = c.key) { ChatChip(c) { onOpen(c) } }
        for (f in failed) item { Note(f, Amber) }
        item {
            Chip(
                onClick = { tick++ },
                label = { Text(if (loading) "刷新中…" else "刷新") },
                colors = ChipDefaults.secondaryChipColors(),
            )
        }
        item {
            Chip(
                onClick = {
                    scope.launch {
                        withContext(Dispatchers.IO) { still.signOut() }
                        onSignOut()
                    }
                },
                label = { Text("退出登录") },
                secondaryLabel = { Text(still.store.email.orEmpty(), maxLines = 1, overflow = TextOverflow.Ellipsis) },
                colors = ChipDefaults.childChipColors(),
            )
        }
    }
}

@Composable
private fun ChatChip(c: Chat, onClick: () -> Unit) {
    val line = when {
        c.waiting -> "待你处理 · ${c.ask.ifEmpty { c.last }}"
        c.working -> "进行中 · ${c.last}"
        else -> c.last
    }
    Chip(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth(),
        label = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (c.waiting || c.unread) Box(Modifier.size(7.dp).background(if (c.waiting) Amber else Orange, RoundedCornerShape(4.dp)))
                Text(c.title, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = if (c.waiting || c.unread) 5.dp else 0.dp))
            }
        },
        secondaryLabel = { Text(line, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) },
        colors = ChipDefaults.secondaryChipColors(),
    )
}

// --- one chat: its latest messages, what its agent is doing, its card's options, quick replies ---

private val QUICK = listOf("继续", "好的", "还是不行")
private val Line = Color(0xFF3C4043)
private val Faint = Color(0xFF9AA0A6)

@Composable
private fun ChatScreen(still: Still, start: Chat, onWrite: () -> Unit, onDone: () -> Unit) {
    var chat by remember { mutableStateOf(start) }
    var entries by remember { mutableStateOf<kotlin.collections.List<Entry>?>(null) }
    var error by remember { mutableStateOf<String?>(null) }
    var busy by remember { mutableStateOf<String?>(null) }
    var doing by remember { mutableStateOf<String?>(null) }
    var seenWorking by remember { mutableStateOf(0L) }
    var now by remember { mutableStateOf(System.currentTimeMillis()) }
    var tick by remember { mutableStateOf(0) }
    val scope = rememberCoroutineScope()
    val list = rememberScalingLazyListState()
    LaunchedEffect(tick) {
        while (true) {
            try {
                val got = withContext(Dispatchers.IO) { still.entries(chat) }
                val grew = got.lastOrNull()?.n != entries?.lastOrNull()?.n
                entries = got
                // the latest message in view: what came last is what is read on a watch
                if (grew && got.isNotEmpty()) list.scrollToItem(got.size)
                withContext(Dispatchers.IO) {
                    still.chat(chat)?.let { chat = it }
                    still.markRead(chat)
                }
                if (chat.working) {
                    if (seenWorking == 0L) seenWorking = System.currentTimeMillis()
                    doing = runCatching { withContext(Dispatchers.IO) { still.doing(chat) } }.getOrNull()
                } else {
                    seenWorking = 0L
                    doing = null
                }
                error = null
            } catch (e: Exception) {
                error = e.message
            }
            delay(if (chat.working) 4_000 else 10_000)
        }
    }
    // the working agent's clock, a second at a time
    LaunchedEffect(chat.working) {
        while (chat.working) {
            now = System.currentTimeMillis()
            delay(1_000)
        }
    }
    fun act(what: String, block: () -> Unit) {
        busy = what
        scope.launch {
            try {
                withContext(Dispatchers.IO) { block() }
                error = null
                tick++
            } catch (e: Exception) {
                error = e.message
            }
            busy = null
        }
    }
    Page(list) {
        item { ListHeader { Text(chat.title, maxLines = 2, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center) } }
        if (entries == null && error == null) item { CircularProgressIndicator() }
        for (e in entries.orEmpty()) item(key = "e${e.n}") { EntryBubble(e) }
        if (chat.working) item(key = "working") {
            val since = chat.workingSince.takeIf { it > 0 } ?: seenWorking
            Working(if (since > 0) (now - since).coerceAtLeast(0) / 1000 else null, doing)
        }
        error?.let { item { Note(it, Amber) } }
        busy?.let { item { Note("发送中：$it") } }
        if (chat.waiting && chat.options.isNotEmpty()) {
            item { Section("等你选择", Amber) }
            for (o in chat.options) item {
                Chip(
                    onClick = { act(o.label) { still.answer(chat, o) } },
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
                    onClick = { act(q) { still.send(chat, q) } },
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

/** The working agent: how long it has been at it, and its latest step (a command, a thought). */
@Composable
private fun Working(seconds: Long?, doing: String?) {
    Column(
        Modifier.fillMaxWidth().padding(horizontal = 4.dp).border(1.dp, Orange, RoundedCornerShape(12.dp)).padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            CircularProgressIndicator(modifier = Modifier.size(12.dp), strokeWidth = 2.dp, indicatorColor = Orange)
            val clock = seconds?.let { " · %d:%02d".format(it / 60, it % 60) }.orEmpty()
            Text("agent 正在处理$clock", color = Orange, fontSize = 12.sp, modifier = Modifier.padding(start = 6.dp))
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
private fun WriteScreen(still: Still, chat: Chat, onSent: () -> Unit, onCancel: () -> Unit) {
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
                withContext(Dispatchers.IO) { still.send(chat, t) }
                onSent()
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
        item { CompactChip(onClick = onCancel, label = { Text("取消", fontSize = 12.sp) }, colors = ChipDefaults.childChipColors(contentColor = Faint)) }
    }
}
