package fail.still.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.wear.compose.foundation.lazy.ScalingLazyListScope
import androidx.wear.compose.material.Chip
import androidx.wear.compose.material.ChipDefaults
import androidx.wear.compose.material.CompactChip
import androidx.wear.compose.material.Text
import org.json.JSONObject

private const val LONG_TEXT_THRESHOLD = 280
private const val LONG_TEXT_PREVIEW = 240
private val CodeBg = Color(0xFF121316)

/** Renders message prose and collapsible fenced code blocks, folding long prose with an inline toggle. */
@Composable
internal fun EntryBlocksContent(seq: Long, blocks: List<TextBlock>, fallbackText: String) {
    if (blocks.isEmpty()) {
        if (fallbackText.isNotBlank()) {
            CollapsibleProse(key = "fb:$seq", text = fallbackText)
        }
        return
    }
    val totalProseChars = remember(blocks) {
        blocks.filterIsInstance<TextBlock.Prose>().sumOf { it.text.length }
    }
    val hasLongProse = totalProseChars > LONG_TEXT_THRESHOLD
    var expandedAll by remember(seq) { mutableStateOf(false) }

    if (hasLongProse && !expandedAll) {
        var remaining = LONG_TEXT_PREVIEW
        for ((idx, block) in blocks.withIndex()) {
            when (block) {
                is TextBlock.Prose -> {
                    if (remaining > 0) {
                        val shown = if (block.text.length > remaining) {
                            block.text.take(remaining).trimEnd() + "…"
                        } else {
                            block.text
                        }
                        remaining -= block.text.length
                        Text(
                            shown,
                            fontSize = 13.sp,
                            color = Color.White,
                            modifier = Modifier.padding(top = if (idx == 0) 0.dp else 4.dp),
                        )
                    }
                }
                is TextBlock.Code -> {
                    CollapsibleCodeBlock(seq = seq, idx = idx, block = block)
                }
            }
        }
        Text(
            "展开全文（共 $totalProseChars 字）",
            fontSize = 11.sp,
            color = Orange,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .padding(top = 5.dp)
                .clip(RoundedCornerShape(6.dp))
                .clickable { expandedAll = true }
                .padding(vertical = 2.dp),
        )
    } else {
        for ((idx, block) in blocks.withIndex()) {
            when (block) {
                is TextBlock.Prose -> Text(
                    block.text,
                    fontSize = 13.sp,
                    color = Color.White,
                    modifier = Modifier.padding(top = if (idx == 0) 0.dp else 4.dp),
                )
                is TextBlock.Code -> CollapsibleCodeBlock(seq = seq, idx = idx, block = block)
            }
        }
        if (hasLongProse) {
            Text(
                "收起全文",
                fontSize = 11.sp,
                color = Faint,
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { expandedAll = false }
                    .padding(vertical = 2.dp),
            )
        }
    }
}

@Composable
private fun CollapsibleProse(key: String, text: String) {
    val isLong = text.length > LONG_TEXT_THRESHOLD
    var expanded by remember(key) { mutableStateOf(false) }
    val shown = if (isLong && !expanded) text.take(LONG_TEXT_PREVIEW).trimEnd() + "…" else text
    Text(shown, fontSize = 13.sp, color = Color.White)
    if (isLong) {
        Text(
            if (expanded) "收起全文" else "展开全文（共 ${text.length} 字）",
            fontSize = 11.sp,
            color = if (expanded) Faint else Orange,
            fontWeight = FontWeight.Medium,
            modifier = Modifier
                .padding(top = 4.dp)
                .clickable { expanded = !expanded },
        )
    }
}

@Composable
private fun CollapsibleCodeBlock(seq: Long, idx: Int, block: TextBlock.Code) {
    var expanded by remember(seq, idx) { mutableStateOf(false) }
    val langTag = block.lang.ifEmpty { "代码" }
    Column(
        modifier = Modifier
            .padding(top = 5.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(8.dp))
            .background(CodeBg)
            .border(1.dp, if (expanded) Orange.copy(alpha = 0.6f) else Line, RoundedCornerShape(8.dp))
            .clickable { expanded = !expanded }
            .padding(horizontal = 8.dp, vertical = 6.dp),
    ) {
        Text(
            if (expanded) "</> $langTag · ${block.lineCount} 行 · 点此收起"
            else "</> $langTag · ${block.lineCount} 行 · 点此展开",
            fontSize = 10.sp,
            color = if (expanded) Orange else Amber,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (expanded) {
            Text(
                block.code,
                fontSize = 11.sp,
                lineHeight = 14.sp,
                fontFamily = FontFamily.Monospace,
                color = Color(0xFFE6EDF3),
                modifier = Modifier.padding(top = 4.dp),
            )
        } else {
            val firstLine = block.code.lineSequence().firstOrNull { it.isNotBlank() }?.trim().orEmpty()
            if (firstLine.isNotEmpty()) {
                Text(
                    firstLine,
                    fontSize = 10.sp,
                    fontFamily = FontFamily.Monospace,
                    color = Faint,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.padding(top = 2.dp),
                )
            }
        }
    }
}

/** Outgoing message bubble with live status, error text, retry and cancel actions. */
@Composable
internal fun OutboxBubble(
    item: OutboxItem,
    busy: Boolean,
    onRetry: () -> Unit,
    onDiscard: () -> Unit,
) {
    val failed = item.state == "failed"
    val statusText = when {
        failed -> "发送失败"
        item.waits.isNotEmpty() -> item.waits
        item.state == "sent" -> "已送达，同步中…"
        else -> "发送中…"
    }
    val statusColor = when {
        failed -> Red
        item.waits.isNotEmpty() -> Amber
        else -> Faint
    }
    val borderColor = if (failed) Red.copy(alpha = 0.8f) else if (item.waits.isNotEmpty()) Amber.copy(alpha = 0.6f) else Line
    val canRetry = failed && !item.finalFail && item.id.isNotEmpty()
    val canDiscard = ((failed && !item.unsure) || item.held) && item.id.isNotEmpty()

    Column(
        Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .background(Mine, RoundedCornerShape(12.dp))
            .border(1.dp, borderColor, RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 6.dp),
    ) {
        Text(
            "我 · $statusText",
            fontSize = 10.sp,
            color = statusColor,
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        if (item.blocks.isNotEmpty() || item.text.isNotBlank()) {
            EntryBlocksContent(seq = -(item.id.hashCode().toLong()), blocks = item.blocks, fallbackText = item.text)
        }
        for (att in item.attachments) {
            val meta = formatBytes(att.size)
            val label = if (meta.isNotEmpty()) "📎 ${att.name} ($meta)" else "📎 ${att.name}"
            Text(
                label,
                fontSize = 11.sp,
                color = Faint,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (failed && item.error.isNotEmpty()) {
            Text(
                item.error,
                fontSize = 10.sp,
                color = Amber,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.padding(top = 3.dp),
            )
        }
        if (item.unsure && failed) {
            Text(
                "请求超时，对方可能已收到，请重试确认",
                fontSize = 10.sp,
                color = Faint,
                modifier = Modifier.padding(top = 2.dp),
            )
        }
        if (canRetry || canDiscard) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
            ) {
                if (canRetry) {
                    CompactChip(
                        onClick = onRetry,
                        enabled = !busy,
                        label = { Text("重试", fontSize = 11.sp) },
                        colors = ChipDefaults.primaryChipColors(backgroundColor = Orange),
                        modifier = Modifier.weight(1f),
                    )
                }
                if (canDiscard) {
                    CompactChip(
                        onClick = onDiscard,
                        enabled = !busy,
                        label = { Text("取消", fontSize = 11.sp) },
                        colors = ChipDefaults.outlinedChipColors(contentColor = Color.White),
                        border = ChipDefaults.outlinedChipBorder(borderColor = Line),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

/** Appends decision cards (options / text reply / approvals / dismiss) to ChatScreen's ScalingLazyColumn. */
internal fun ScalingLazyListScope.addDecisionAndAskItems(
    workspace: String,
    station: String,
    effectiveThread: Long,
    opened: Opened,
    busy: String?,
    onAct: (what: String, callName: String, params: JSONObject) -> Unit,
    onReplyCard: (seq: Long, placeholder: String) -> Unit,
) {
    val card = opened.decisionCard
    if (card != null && effectiveThread > 0L) {
        when {
            card.isSpecialAsk -> addApprovalCardItems(
                prefix = "dec",
                workspace = workspace,
                station = station,
                effectiveThread = effectiveThread,
                card = card,
                allowDismiss = true,
                busy = busy,
                onAct = onAct,
            )
            card.options.isNotEmpty() -> {
                item(key = "sec_opt") { Section(card.assigneeText.ifEmpty { "等你选择" }, Amber) }
                for ((idx, o) in card.options.sortedBy { it.recommended }.withIndex()) {
                    item(key = "opt:${card.seq}:$idx") {
                        val callName = if (o.closes) "decision.close" else "decision.answer"
                        Chip(
                            onClick = {
                                onAct(
                                    o.label,
                                    callName,
                                    JSONObject()
                                        .put("station", station)
                                        .put("thread", effectiveThread)
                                        .put("seq", card.seq)
                                        .put("option", o.label),
                                )
                            },
                            enabled = busy == null,
                            modifier = Modifier.fillMaxWidth(),
                            label = { Text(o.label, maxLines = 2) },
                            secondaryLabel = if (o.detail.isNotEmpty()) ({ Text(o.detail, maxLines = 2, fontSize = 11.sp) }) else null,
                            colors = if (o.recommended) ChipDefaults.primaryChipColors(
                                backgroundColor = Amber,
                                contentColor = Color.Black,
                                secondaryContentColor = Color.Black,
                            ) else ChipDefaults.outlinedChipColors(contentColor = Color.White),
                            border = if (o.recommended) ChipDefaults.chipBorder() else ChipDefaults.outlinedChipBorder(borderColor = Amber),
                        )
                    }
                }
                item(key = "dismiss_opt:${card.seq}") {
                    CompactChip(
                        onClick = {
                            onAct(
                                "忽略卡片",
                                "decision.dismiss",
                                JSONObject().put("station", station).put("thread", effectiveThread).put("seq", card.seq),
                            )
                        },
                        enabled = busy == null,
                        label = { Text("暂时忽略", fontSize = 11.sp) },
                        colors = ChipDefaults.childChipColors(contentColor = Faint),
                    )
                }
            }
            card.type == "text" -> {
                item(key = "sec_txt") { Section(card.assigneeText.ifEmpty { "等你输入" }, Amber) }
                item(key = "txt_reply:${card.seq}") {
                    Chip(
                        onClick = { onReplyCard(card.seq, card.placeholder) },
                        enabled = busy == null,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text("填写回答…", maxLines = 1) },
                        secondaryLabel = if (card.placeholder.isNotEmpty()) {
                            { Text(card.placeholder, maxLines = 2, overflow = TextOverflow.Ellipsis, fontSize = 11.sp) }
                        } else {
                            { Text("回答卡片问题", fontSize = 11.sp) }
                        },
                        colors = ChipDefaults.primaryChipColors(
                            backgroundColor = Amber,
                            contentColor = Color.Black,
                            secondaryContentColor = Color.Black,
                        ),
                    )
                }
                item(key = "dismiss_txt:${card.seq}") {
                    CompactChip(
                        onClick = {
                            onAct(
                                "忽略卡片",
                                "decision.dismiss",
                                JSONObject().put("station", station).put("thread", effectiveThread).put("seq", card.seq),
                            )
                        },
                        enabled = busy == null,
                        label = { Text("暂时忽略", fontSize = 11.sp) },
                        colors = ChipDefaults.childChipColors(contentColor = Faint),
                    )
                }
            }
        }
    } else if (opened.stateAsk > 0L && effectiveThread > 0L) {
        item(key = "dismiss_state:${opened.stateAsk}") {
            CompactChip(
                onClick = {
                    onAct(
                        "忽略提醒",
                        "decision.dismiss",
                        JSONObject().put("station", station).put("thread", effectiveThread).put("seq", opened.stateAsk),
                    )
                },
                enabled = busy == null,
                label = { Text("忽略「需处理」提醒", fontSize = 11.sp) },
                colors = ChipDefaults.outlinedChipColors(contentColor = Faint),
                border = ChipDefaults.outlinedChipBorder(borderColor = Line),
            )
        }
    }

    // Extra open approval cards embedded in messages (e.g. concurrent rig/phone/vault/password asks)
    for (ask in opened.pendingAsks) {
        addApprovalCardItems(
            prefix = "ask_${ask.seq}",
            workspace = workspace,
            station = station,
            effectiveThread = effectiveThread,
            card = ask,
            allowDismiss = false,
            busy = busy,
            onAct = onAct,
        )
    }
}

private fun ScalingLazyListScope.addApprovalCardItems(
    prefix: String,
    workspace: String,
    station: String,
    effectiveThread: Long,
    card: PendingCard,
    allowDismiss: Boolean,
    busy: String?,
    onAct: (what: String, callName: String, params: JSONObject) -> Unit,
) {
    card.rigAsk?.let { rig ->
        val pending = rig.status.isEmpty()
        val target = if (rig.deviceName.isNotEmpty()) "${rig.name} · ${rig.deviceName}" else rig.name
        val duration = formatDuration(rig.timeoutSeconds, rig.timeoutKind)
        val summary = rig.reason.ifEmpty { rig.why }.ifEmpty { "请求借用 ${target.ifEmpty { "机器" }}" }
        val details = buildList {
            if (target.isNotEmpty()) add("目标" to target)
            if (duration.isNotEmpty()) add("时长" to duration)
            if (rig.why.isNotEmpty() && rig.why != summary) add("说明" to rig.why)
            if (rig.reason.length > 42) add("完整理由" to rig.reason)
        }
        item(key = "$prefix:rig_card") {
            CompactApprovalCard(
                cardKey = "$prefix:rig",
                badge = if (pending) "设备/机器审批" else "审批：${rig.status}",
                pending = pending,
                summary = if (target.isNotEmpty() && !summary.contains(target)) "$target：$summary" else summary,
                hint = if (duration.isNotEmpty() && details.size <= 1) "时长：$duration" else "",
                details = details,
                detailToggleLabel = "查看详情",
                command = "",
                primaryLabel = if (pending && rig.request.isNotEmpty()) "允许" else null,
                secondaryLabel = if (pending && rig.request.isNotEmpty()) "拒绝" else null,
                busy = busy != null,
                onPrimary = {
                    val p = JSONObject()
                        .put("station", station)
                        .put("request", rig.request)
                        .put("allow", true)
                        .put("timeoutKind", rig.timeoutKind)
                        .put("timeoutSeconds", rig.timeoutSeconds)
                        .put("ask", JSONObject(rig.rawJson))
                    onAct("允许借用", "rig.decide", p)
                },
                onSecondary = {
                    val p = JSONObject()
                        .put("station", station)
                        .put("request", rig.request)
                        .put("allow", false)
                        .put("ask", JSONObject(rig.rawJson))
                    onAct("拒绝借用", "rig.decide", p)
                },
            )
        }
        return
    }

    card.phoneAsk?.let { phone ->
        val pending = phone.status.isEmpty()
        val scopeLabel = if (phone.lasts == "chat") "本对话" else "1 小时"
        val summary = phone.reason.ifEmpty { "请求连接手机 ADB" }
        val details = buildList {
            add("授权范围" to scopeLabel)
            if (phone.reason.length > 42) add("完整理由" to phone.reason)
        }
        item(key = "$prefix:phone_card") {
            CompactApprovalCard(
                cardKey = "$prefix:phone",
                badge = if (pending) "手机调试审批" else "手机审批：${phone.status}",
                pending = pending,
                summary = summary,
                hint = "",
                details = details,
                detailToggleLabel = "查看详情",
                command = "",
                primaryLabel = if (pending && phone.request.isNotEmpty()) "允许" else null,
                secondaryLabel = if (pending && phone.request.isNotEmpty()) "拒绝" else null,
                busy = busy != null,
                onPrimary = {
                    val scopeVal = if (phone.lasts == "chat") "chat" else "hour"
                    onAct(
                        "允许连接",
                        "adb.decide",
                        JSONObject().put("station", station).put("request", phone.request).put("scope", scopeVal),
                    )
                },
                onSecondary = {
                    onAct(
                        "拒绝连接",
                        "adb.decide",
                        JSONObject().put("station", station).put("request", phone.request),
                    )
                },
            )
        }
        return
    }

    card.vaultAsk?.let { v ->
        val pending = v.status.isEmpty() && v.answer != "decided"
        val label = v.name.ifEmpty { "密钥请求" }
        val summary = v.reason.ifEmpty { "请求使用密钥「$label」" }
        val details = buildList {
            add("密钥" to label)
            if (v.mode.isNotEmpty()) add("方式" to v.mode)
            if (v.howText.isNotEmpty()) add("说明" to v.howText)
            if (v.reason.length > 42) add("完整理由" to v.reason)
        }
        item(key = "$prefix:vault_card") {
            CompactApprovalCard(
                cardKey = "$prefix:vault",
                badge = if (pending) "密钥库审批" else "密钥：${v.status.ifEmpty { "已处理" }}",
                pending = pending,
                summary = summary,
                hint = if (pending) "批准需在手机/电脑端完成" else "",
                details = details,
                detailToggleLabel = if (v.command.isNotEmpty()) "查看详情（命令与方式）" else "查看详情",
                command = v.command,
                primaryLabel = null,
                secondaryLabel = if (pending && v.request.isNotEmpty() && workspace.isNotEmpty()) "拒绝请求" else null,
                secondaryDestructive = true,
                busy = busy != null,
                onPrimary = {},
                onSecondary = {
                    onAct(
                        "拒绝密钥",
                        "vault.deny",
                        JSONObject().put("workspace", workspace).put("request", v.request),
                    )
                },
            )
        }
        return
    }

    card.passwordAsk?.let { p ->
        val pending = p.status.isEmpty() && p.answer != "decided"
        val label = p.query.ifEmpty { p.uri }.ifEmpty { "密码库请求" }
        val summary = p.reason.ifEmpty { "请求使用「$label」" }
        val details = buildList {
            add("条目" to label)
            if (p.uri.isNotEmpty() && p.uri != label) add("地址" to p.uri)
            if (p.howText.isNotEmpty()) add("说明" to p.howText)
            if (p.reason.length > 42) add("完整理由" to p.reason)
        }
        item(key = "$prefix:pw_card") {
            CompactApprovalCard(
                cardKey = "$prefix:pw",
                badge = if (pending) "密码管理器审批" else "密码：${p.status.ifEmpty { "已处理" }}",
                pending = pending,
                summary = summary,
                hint = if (pending) "批准需在手机/电脑端完成" else "",
                details = details,
                detailToggleLabel = if (p.command.isNotEmpty()) "查看详情（命令与条目）" else "查看详情",
                command = p.command,
                primaryLabel = null,
                secondaryLabel = if (pending && p.request.isNotEmpty() && workspace.isNotEmpty()) "拒绝请求" else null,
                secondaryDestructive = true,
                busy = busy != null,
                onPrimary = {},
                onSecondary = {
                    onAct(
                        "拒绝密码请求",
                        "password.deny",
                        JSONObject().put("workspace", workspace).put("request", p.request),
                    )
                },
            )
        }
        return
    }

    card.signInAsk?.let { s ->
        val pending = s.status.isEmpty()
        val site = s.site.ifEmpty { "浏览器登录" }
        val summary = s.reason.ifEmpty { "请求登录 $site" }
        val details = buildList {
            if (s.site.isNotEmpty()) add("站点" to s.site)
            if (s.reason.length > 42) add("完整理由" to s.reason)
        }
        item(key = "$prefix:si_card") {
            CompactApprovalCard(
                cardKey = "$prefix:si",
                badge = if (pending) "网站登录请求" else "登录：${s.status}",
                pending = pending,
                summary = summary,
                hint = if (pending) "请在手机/电脑端完成登录" else "",
                details = details,
                detailToggleLabel = "查看详情",
                command = "",
                primaryLabel = null,
                secondaryLabel = if (pending && s.id.isNotEmpty()) "拒绝请求" else null,
                secondaryDestructive = true,
                busy = busy != null,
                onPrimary = {},
                onSecondary = {
                    onAct(
                        "拒绝登录",
                        "signin.deny",
                        JSONObject().put("station", station).put("id", s.id),
                    )
                },
            )
        }
        return
    }

    if (card.loginId.isNotEmpty()) {
        item(key = "$prefix:login_card") {
            CompactApprovalCard(
                cardKey = "$prefix:login",
                badge = "命令行登录",
                pending = true,
                summary = "需要浏览器授权登录",
                hint = "请在手机或电脑客户端打开该卡片完成登录",
                details = emptyList(),
                detailToggleLabel = "",
                command = "",
                primaryLabel = null,
                secondaryLabel = if (allowDismiss && effectiveThread > 0L) "暂时忽略" else null,
                busy = busy != null,
                onPrimary = {},
                onSecondary = {
                    onAct(
                        "忽略卡片",
                        "decision.dismiss",
                        JSONObject().put("station", station).put("thread", effectiveThread).put("seq", card.seq),
                    )
                },
            )
        }
    }
}

@Composable
private fun CompactApprovalCard(
    cardKey: String,
    badge: String,
    pending: Boolean,
    summary: String,
    hint: String,
    details: List<Pair<String, String>>,
    detailToggleLabel: String,
    command: String,
    primaryLabel: String?,
    secondaryLabel: String?,
    secondaryDestructive: Boolean = false,
    busy: Boolean,
    onPrimary: () -> Unit,
    onSecondary: () -> Unit,
) {
    var expanded by remember(cardKey) { mutableStateOf(false) }
    val hasDetails = details.isNotEmpty() || command.isNotEmpty()
    val cardBg = if (pending) PendingBg else CardBg
    val borderColor = if (pending) Amber.copy(alpha = 0.52f) else CardBorder

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(cardBg)
            .border(1.dp, borderColor, RoundedCornerShape(18.dp))
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Text(
            badge,
            fontSize = 11.sp,
            color = if (pending) Amber else Faint,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            summary,
            fontSize = 13.sp,
            lineHeight = 17.sp,
            color = Color.White,
            fontWeight = FontWeight.Medium,
            maxLines = if (expanded) 12 else 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (hint.isNotEmpty()) {
            Text(
                hint,
                fontSize = 10.5.sp,
                color = Faint,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (hasDetails && detailToggleLabel.isNotEmpty()) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(Color(0xFF232732))
                    .border(1.dp, Color(0xFF333947), RoundedCornerShape(999.dp))
                    .clickable { expanded = !expanded }
                    .padding(horizontal = 10.dp, vertical = 4.dp),
            ) {
                Text(
                    if (expanded) "收起详情 ▴" else "$detailToggleLabel ▾",
                    fontSize = 11.sp,
                    color = Color(0xFFB5BDCB),
                    maxLines = 1,
                )
            }
        }
        if (expanded && hasDetails) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(Color(0xFF101217))
                    .border(1.dp, Color(0xFF252A36), RoundedCornerShape(12.dp))
                    .padding(horizontal = 9.dp, vertical = 7.dp),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                for ((k, v) in details) {
                    Text(
                        "$k：$v",
                        fontSize = 11.sp,
                        lineHeight = 14.sp,
                        color = Color(0xFFD5DAE2),
                    )
                }
                if (command.isNotEmpty()) {
                    Text(
                        command,
                        fontSize = 10.5.sp,
                        lineHeight = 14.sp,
                        fontFamily = FontFamily.Monospace,
                        color = Color(0xFFE6EDF3),
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .background(CodeBg)
                            .padding(horizontal = 7.dp, vertical = 5.dp),
                    )
                }
            }
        }
        if (primaryLabel != null || secondaryLabel != null) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(7.dp),
                modifier = Modifier.fillMaxWidth().padding(top = 1.dp),
            ) {
                if (secondaryLabel != null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(if (secondaryDestructive) Color(0xFF2B1C1B) else Color(0xFF242833))
                            .border(
                                1.dp,
                                if (secondaryDestructive) Red.copy(alpha = 0.55f) else Color(0xFF343A48),
                                RoundedCornerShape(18.dp),
                            )
                            .clickable(enabled = !busy, onClick = onSecondary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            secondaryLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.Medium,
                            color = if (secondaryDestructive) Red else Color(0xFFD5DAE2),
                            maxLines = 1,
                        )
                    }
                }
                if (primaryLabel != null) {
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(36.dp)
                            .clip(RoundedCornerShape(18.dp))
                            .background(Orange)
                            .clickable(enabled = !busy, onClick = onPrimary),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            primaryLabel,
                            fontSize = 12.5.sp,
                            fontWeight = FontWeight.SemiBold,
                            color = Color.White,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

private fun formatDuration(seconds: Long, kind: String): String {
    if (seconds <= 0L) return ""
    val base = when {
        seconds >= 86400L -> "${seconds / 86400L} 天"
        seconds >= 3600L -> "${seconds / 3600L} 小时"
        else -> "${(seconds / 60L).coerceAtLeast(1L)} 分钟"
    }
    return if (kind == "fixed") "固定 $base" else "空闲 $base"
}
