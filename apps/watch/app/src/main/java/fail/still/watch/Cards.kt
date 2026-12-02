package fail.still.watch

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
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
        item(key = "$prefix:rig_hdr") { Section(if (pending) "设备/机器审批" else "审批：${rig.status}", Amber) }
        item(key = "$prefix:rig_box") {
            ApprovalSummaryBox(
                title = target.ifEmpty { "借用机器" },
                subtitle = rig.reason.ifEmpty { rig.why },
                meta = if (duration.isNotEmpty()) "时长：$duration" else "",
            )
        }
        if (pending && rig.request.isNotEmpty()) {
            item(key = "$prefix:rig_act") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    CompactChip(
                        onClick = {
                            val p = JSONObject()
                                .put("station", station)
                                .put("request", rig.request)
                                .put("allow", true)
                                .put("timeoutKind", rig.timeoutKind)
                                .put("timeoutSeconds", rig.timeoutSeconds)
                                .put("ask", JSONObject(rig.rawJson))
                            onAct("允许借用", "rig.decide", p)
                        },
                        enabled = busy == null,
                        label = { Text("允许", fontSize = 11.sp) },
                        colors = ChipDefaults.primaryChipColors(backgroundColor = Amber, contentColor = Color.Black),
                        modifier = Modifier.weight(1f),
                    )
                    CompactChip(
                        onClick = {
                            val p = JSONObject()
                                .put("station", station)
                                .put("request", rig.request)
                                .put("allow", false)
                                .put("ask", JSONObject(rig.rawJson))
                            onAct("拒绝借用", "rig.decide", p)
                        },
                        enabled = busy == null,
                        label = { Text("拒绝", fontSize = 11.sp) },
                        colors = ChipDefaults.outlinedChipColors(contentColor = Red),
                        border = ChipDefaults.outlinedChipBorder(borderColor = Red),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        return
    }

    card.phoneAsk?.let { phone ->
        val pending = phone.status.isEmpty()
        item(key = "$prefix:phone_hdr") { Section(if (pending) "手机调试审批" else "手机审批：${phone.status}", Amber) }
        item(key = "$prefix:phone_box") {
            ApprovalSummaryBox(
                title = "请求连接手机 ADB",
                subtitle = phone.reason,
                meta = if (phone.lasts == "chat") "范围：本对话" else "范围：1 小时",
            )
        }
        if (pending && phone.request.isNotEmpty()) {
            item(key = "$prefix:phone_act") {
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp), modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
                    CompactChip(
                        onClick = {
                            val scopeVal = if (phone.lasts == "chat") "chat" else "hour"
                            onAct(
                                "允许连接",
                                "adb.decide",
                                JSONObject().put("station", station).put("request", phone.request).put("scope", scopeVal),
                            )
                        },
                        enabled = busy == null,
                        label = { Text("允许", fontSize = 11.sp) },
                        colors = ChipDefaults.primaryChipColors(backgroundColor = Amber, contentColor = Color.Black),
                        modifier = Modifier.weight(1f),
                    )
                    CompactChip(
                        onClick = {
                            onAct(
                                "拒绝连接",
                                "adb.decide",
                                JSONObject().put("station", station).put("request", phone.request),
                            )
                        },
                        enabled = busy == null,
                        label = { Text("拒绝", fontSize = 11.sp) },
                        colors = ChipDefaults.outlinedChipColors(contentColor = Red),
                        border = ChipDefaults.outlinedChipBorder(borderColor = Red),
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
        return
    }

    card.vaultAsk?.let { v ->
        val pending = v.status.isEmpty() && v.answer != "decided"
        item(key = "$prefix:vault_hdr") { Section(if (pending) "密钥库审批" else "密钥：${v.status.ifEmpty { "已处理" }}", Amber) }
        item(key = "$prefix:vault_box") {
            ApprovalSummaryBox(
                title = v.name.ifEmpty { "密钥请求" },
                subtitle = listOf(v.reason, v.command).filter { it.isNotEmpty() }.joinToString("\n"),
                meta = v.howText.ifEmpty { if (pending) "请在手机/电脑客户端批准" else "" },
            )
        }
        if (pending && v.request.isNotEmpty() && workspace.isNotEmpty()) {
            item(key = "$prefix:vault_deny") {
                CompactChip(
                    onClick = {
                        onAct(
                            "拒绝密钥",
                            "vault.deny",
                            JSONObject().put("workspace", workspace).put("request", v.request),
                        )
                    },
                    enabled = busy == null,
                    label = { Text("拒绝请求", fontSize = 11.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Red),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Red),
                )
            }
        }
        return
    }

    card.passwordAsk?.let { p ->
        val pending = p.status.isEmpty() && p.answer != "decided"
        val label = p.query.ifEmpty { p.uri }.ifEmpty { "密码库请求" }
        item(key = "$prefix:pw_hdr") { Section(if (pending) "密码管理器审批" else "密码：${p.status.ifEmpty { "已处理" }}", Amber) }
        item(key = "$prefix:pw_box") {
            ApprovalSummaryBox(
                title = label,
                subtitle = listOf(p.reason, p.command).filter { it.isNotEmpty() }.joinToString("\n"),
                meta = p.howText.ifEmpty { if (pending) "请在手机/电脑客户端批准" else "" },
            )
        }
        if (pending && p.request.isNotEmpty() && workspace.isNotEmpty()) {
            item(key = "$prefix:pw_deny") {
                CompactChip(
                    onClick = {
                        onAct(
                            "拒绝密码请求",
                            "password.deny",
                            JSONObject().put("workspace", workspace).put("request", p.request),
                        )
                    },
                    enabled = busy == null,
                    label = { Text("拒绝请求", fontSize = 11.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Red),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Red),
                )
            }
        }
        return
    }

    card.signInAsk?.let { s ->
        val pending = s.status.isEmpty()
        item(key = "$prefix:si_hdr") { Section(if (pending) "网站登录请求" else "登录：${s.status}", Amber) }
        item(key = "$prefix:si_box") {
            ApprovalSummaryBox(
                title = s.site.ifEmpty { "浏览器登录" },
                subtitle = s.reason,
                meta = if (pending) "请在手机/电脑客户端完成登录" else "",
            )
        }
        if (pending && s.id.isNotEmpty()) {
            item(key = "$prefix:si_deny") {
                CompactChip(
                    onClick = {
                        onAct(
                            "拒绝登录",
                            "signin.deny",
                            JSONObject().put("station", station).put("id", s.id),
                        )
                    },
                    enabled = busy == null,
                    label = { Text("拒绝请求", fontSize = 11.sp) },
                    colors = ChipDefaults.outlinedChipColors(contentColor = Red),
                    border = ChipDefaults.outlinedChipBorder(borderColor = Red),
                )
            }
        }
        return
    }

    if (card.loginId.isNotEmpty()) {
        item(key = "$prefix:login_hdr") { Section("命令行登录", Amber) }
        item(key = "$prefix:login_box") {
            ApprovalSummaryBox(
                title = "需要浏览器授权登录",
                subtitle = "请在手机或电脑客户端打开该卡片完成登录。",
                meta = "",
            )
        }
        if (allowDismiss && effectiveThread > 0L) {
            item(key = "$prefix:login_dismiss") {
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
}

@Composable
private fun ApprovalSummaryBox(title: String, subtitle: String, meta: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 4.dp)
            .background(Bubble, RoundedCornerShape(12.dp))
            .border(1.dp, Amber.copy(alpha = 0.7f), RoundedCornerShape(12.dp))
            .padding(horizontal = 10.dp, vertical = 7.dp),
    ) {
        Text(title, fontSize = 12.sp, color = Amber, fontWeight = FontWeight.Medium, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (subtitle.isNotEmpty()) {
            Text(subtitle, fontSize = 11.sp, color = Color.White, maxLines = 4, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
        }
        if (meta.isNotEmpty()) {
            Text(meta, fontSize = 10.sp, color = Faint, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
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
