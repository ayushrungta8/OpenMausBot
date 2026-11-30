package com.openmausbot.companion.ui

import android.os.Bundle
import android.app.DatePickerDialog
import android.app.TimePickerDialog
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.TextButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.openmausbot.companion.core.Message
import com.openmausbot.companion.core.Chat
import java.util.UUID
import java.time.LocalDate
import java.time.LocalTime
import kotlinx.coroutines.launch
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull

internal data class ChatWidgetNode(
    val type: String,
    val props: JsonObject,
    val children: List<ChatWidgetNode>,
) {
    fun text(key: String): String? =
        (props[key] as? JsonPrimitive)?.takeIf { it.isString }?.content
            ?.take(6_000)?.takeIf { it.isNotBlank() }

    val desktopOnly: Boolean
        get() = type !in readableTypes ||
            (type == "Button" && (props["submit"] as? JsonPrimitive)?.content != "true") ||
            ("onClickAction" in props && type != "Button") ||
            children.any { it.desktopOnly }
}

private val fieldTypes = setOf(
    "Input", "Textarea", "Checkbox", "Select", "RadioGroup", "DatePicker", "TimePicker", "DayPicker",
)

private val readableTypes = setOf(
    "Card", "ListView", "ListViewItem", "Box", "Row", "Col", "Form",
    "Table", "Table.Row", "Table.Cell", "Text", "Title", "Caption", "Label",
    "Markdown", "Badge", "Progress", "Divider", "Spacer", "Transition", "Chart", "Button",
) + fieldTypes

private val fieldName = Regex("[A-Za-z0-9_.:-]{1,64}")
private val weekdays = listOf("mon", "tue", "wed", "thu", "fri", "sat", "sun")

private fun ChatWidgetNode.fields(): List<ChatWidgetNode> = buildList {
    fun walk(node: ChatWidgetNode) {
        if (node.type in fieldTypes || node.type == "ListView") {
            if (node.text("name")?.matches(fieldName) == true) add(node)
        }
        node.children.forEach(::walk)
    }
    walk(this@fields)
}

private data class WidgetFields(
    val draft: Bundle,
    val enabled: Boolean,
    val edit: (String, String) -> Unit,
)

private val LocalWidgetFields = compositionLocalOf<WidgetFields?> { null }

private data class WidgetReply(val ref: String, val label: String, val scope: Set<String>)

private fun ChatWidgetNode.replies(): List<WidgetReply> = buildList {
    if (desktopOnly) return@buildList
    fun knownFields(node: ChatWidgetNode) = node.fields().mapNotNull { it.text("name") }.toSet()
    fun transmits(action: JsonElement?): Boolean {
        val type = (action as? JsonObject)?.string("type") ?: return false
        return type !in setOf("open_url", "open_thread", "open_phone_pairing")
    }
    for (ref in listOf("cancel", "confirm")) {
        val spec = props[ref] as? JsonObject ?: continue
        val label = spec.string("label")?.takeIf(String::isNotBlank) ?: continue
        if (transmits(spec["action"])) {
            add(WidgetReply(ref, label.take(80), if (ref == "cancel") emptySet() else knownFields(this@replies)))
        }
    }
    fun walk(node: ChatWidgetNode, form: ChatWidgetNode?) {
        val currentForm = if (node.type == "Form") node else form
        if (node.type == "Button" && currentForm != null &&
            (node.props["submit"] as? JsonPrimitive)?.content == "true" &&
            (node.props["disabled"] as? JsonPrimitive)?.content != "true"
        ) {
            val ref = node.text("id")
            val label = node.text("label")
            if (ref?.matches(Regex("n[1-9][0-9]{0,2}")) == true && label != null &&
                transmits(node.props["onClickAction"] ?: currentForm.props["onSubmitAction"])
            ) {
                add(WidgetReply(ref, label.take(80), knownFields(currentForm)))
            }
        }
        node.children.forEach { walk(it, currentForm) }
    }
    walk(this@replies, null)
}

internal fun readChatWidget(raw: JsonElement?): ChatWidgetNode? {
    val payload = raw as? JsonObject ?: return null
    if ((payload["v"] as? JsonPrimitive)?.intOrNull != 1) return null
    var budget = 250
    fun read(value: JsonElement?, depth: Int): ChatWidgetNode? {
        if (depth > 10 || --budget < 0) return null
        val node = value as? JsonObject ?: return null
        val type = (node["type"] as? JsonPrimitive)?.takeIf { it.isString }?.content ?: return null
        val children = when (val list = node["children"]) {
            null -> emptyList()
            is JsonArray -> list.map { read(it, depth + 1) ?: return null }
            else -> return null
        }
        return ChatWidgetNode(type, node, children)
    }
    return read(payload["root"], 0)?.takeIf { it.type == "Card" || it.type == "ListView" }
}

@Composable
internal fun ChatWidget(chat: Chat, message: Message, openLink: ((String, Message) -> Unit)?) {
    val root = remember(message.widget) { readChatWidget(message.widget) }
    val openWidgetLink: (String) -> Unit = { url -> openLink?.invoke(url, message) }
    Column(
        modifier = Modifier.fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainer, RoundedCornerShape(20.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (root == null) {
            Text(message.text?.takeIf { it.isNotBlank() } ?: "Open this widget on your computer.")
        } else {
            root.text("title")?.let { Text(it, style = MaterialTheme.typography.titleMedium) }
            root.text("caption")?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = secondaryTint) }
            val payload = message.widget as? JsonObject
            val settled = payload?.get("settled") as? JsonObject
            val answer = settled?.let { it.string("label")?.takeIf(String::isNotBlank) ?: "Responded" }
            val revision = (payload?.get("rev") as? JsonPrimitive)?.intOrNull ?: 0
            val replies = remember(chat is Chat.BotChat, root, revision) {
                if (chat is Chat.BotChat && revision >= 0) root.replies() else emptyList()
            }
            var draft by rememberSaveable(chat.threadId, message.id, revision) { mutableStateOf(Bundle()) }
            var locked by remember(chat.threadId, message.id, revision) { mutableStateOf(false) }
            val fields = remember(root) { root.fields() }
            val fieldState = WidgetFields(draft, replies.isNotEmpty() && answer == null && !locked) { name, value ->
                draft = Bundle(draft).apply { putString(name, value) }
            }
            CompositionLocalProvider(LocalWidgetFields provides fieldState) {
                WidgetNode(root, openWidgetLink)
            }
            if (chat is Chat.BotChat && replies.isNotEmpty()) {
                val values = buildJsonObject {
                    fields.forEach { field ->
                        val name = field.text("name") ?: return@forEach
                        val value = draft.getString(name) ?: return@forEach
                        if (field.type == "Checkbox") put(name, value == "true") else put(name, value)
                    }
                }
                WidgetReplies(chat, message.id, revision, replies, answer, values) { locked = it }
            } else if (answer != null) {
                Text(answer.take(80), style = MaterialTheme.typography.labelMedium, color = secondaryTint)
            } else if (root.desktopOnly || fields.isNotEmpty() || "confirm" in root.props || "cancel" in root.props) {
                message.text?.takeIf { it.isNotBlank() }?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = secondaryTint)
                }
                Text("Open on your computer to use the rest of this widget.", style = MaterialTheme.typography.labelMedium)
            }
        }
    }
}

internal fun JsonObject.string(key: String): String? =
    (get(key) as? JsonPrimitive)?.takeIf { it.isString }?.content

@Composable
private fun WidgetReplies(
    chat: Chat.BotChat,
    messageId: String,
    revision: Int,
    replies: List<WidgetReply>,
    answer: String?,
    values: JsonObject,
    onLockChanged: (Boolean) -> Unit,
) {
    val session = LocalCompanion.current.session
    val scope = rememberCoroutineScope()
    var pending by remember(chat.threadId, messageId, revision) { mutableStateOf(false) }
    var error by rememberSaveable(chat.threadId, messageId, revision) { mutableStateOf<String?>(null) }
    var previousRef by rememberSaveable(chat.threadId, messageId, revision) { mutableStateOf<String?>(null) }
    var previousValues by rememberSaveable(chat.threadId, messageId, revision) { mutableStateOf<String?>(null) }
    var previousSendId by rememberSaveable(chat.threadId, messageId, revision) { mutableStateOf<String?>(null) }
    var accepted by rememberSaveable(chat.threadId, messageId, revision) { mutableStateOf<String?>(null) }
    LaunchedEffect(answer, pending) {
        if (answer != null && !pending) {
            accepted = null
            previousRef = null
            previousValues = null
            previousSendId = null
        }
    }
    LaunchedEffect(answer, pending, accepted) { onLockChanged(pending || accepted != null) }
    fun respond(reply: WidgetReply) {
        if (pending || accepted != null || answer != null) return
        val ref = reply.ref
        val submittedValues = JsonObject(values.filterKeys { it in reply.scope })
        val encodedValues = submittedValues.toString()
        val sendId = previousSendId?.takeIf { previousRef == ref && previousValues == encodedValues }
            ?: UUID.randomUUID().toString()
        previousRef = ref
        previousValues = encodedValues
        previousSendId = sendId
        pending = true
        error = null
        scope.launch {
            try {
                error = session.sendWidgetReply(chat, messageId, ref, revision, sendId, submittedValues)
                if (error == null) accepted = reply.label
            } finally {
                pending = false
            }
        }
    }
    val submitted = answer?.take(80) ?: accepted
    if (submitted != null) {
        Text(submitted, style = MaterialTheme.typography.labelMedium, color = secondaryTint)
    } else {
        error?.let { Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            replies.forEach { reply ->
                if (reply.ref != "cancel") {
                    Button(onClick = { respond(reply) }, enabled = !pending, modifier = Modifier.fillMaxWidth()) {
                        Text(reply.label)
                    }
                } else {
                    TextButton(onClick = { respond(reply) }, enabled = !pending, modifier = Modifier.fillMaxWidth()) {
                        Text(reply.label)
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetNode(node: ChatWidgetNode, openLink: (String) -> Unit) {
    val typography = MaterialTheme.typography
    when (node.type) {
        "Text", "Label", "Title", "Caption", "Badge" -> {
            val text = node.text(if (node.type == "Badge") "label" else "value") ?: return
            val style = when (node.type) {
                "Title" -> typography.titleMedium
                "Caption", "Badge" -> typography.labelMedium
                else -> typography.bodyMedium
            }
            Text(text = text, style = style)
        }
        "Markdown" -> node.text("value")?.let { MarkdownText(it, openLink = openLink) }
        "Divider" -> HorizontalDivider()
        "Progress" -> {
            node.text("label")?.let { Text(it, style = typography.labelMedium) }
            val value = (node.props["value"] as? JsonPrimitive)?.floatOrNull
            if (value?.isFinite() == true) LinearProgressIndicator(progress = { value.coerceIn(0f, 1f) })
        }
        "Table" -> WidgetTable(node, openLink)
        "Chart" -> WidgetChart(node)
        in fieldTypes -> WidgetField(node)
        "Row" -> Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            node.children.forEach { child -> Box(Modifier.weight(1f)) { WidgetNode(child, openLink) } }
        }
        "Card", "ListView", "ListViewItem", "Box", "Col", "Form", "Table.Cell", "Transition" ->
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                node.children.forEachIndexed { index, child ->
                    if (node.type == "ListView" && index > 0) HorizontalDivider()
                    val name = node.text("name").takeIf { node.type == "ListView" }
                    val value = child.text("value").takeIf { child.type == "ListViewItem" }
                    val state = LocalWidgetFields.current
                    if (name != null && value != null && state != null) {
                        val selected = (state.draft.getString(name) ?: node.text("defaultValue")) == value
                        Row(
                            Modifier.fillMaxWidth().clickable(enabled = state.enabled) { state.edit(name, value) },
                        ) {
                            androidx.compose.material3.RadioButton(selected, onClick = null, enabled = state.enabled)
                            Column(Modifier.weight(1f).padding(8.dp)) { WidgetNode(child, openLink) }
                        }
                    } else {
                        WidgetNode(child, openLink)
                    }
                }
            }
    }
}

@Composable
private fun WidgetField(node: ChatWidgetNode) {
    val state = LocalWidgetFields.current ?: return
    val name = node.text("name")?.takeIf { it.matches(fieldName) } ?: return
    val label = node.text("label") ?: name
    val enabled = state.enabled && (node.props["disabled"] as? JsonPrimitive)?.content != "true"
    val default = if (node.type == "Checkbox") {
        ((node.props["defaultChecked"] as? JsonPrimitive)?.content == "true").toString()
    } else {
        node.text("defaultValue").orEmpty()
    }
    val value = state.draft.getString(name) ?: default
    val update: (String) -> Unit = { state.edit(name, it) }
    when (node.type) {
        "Input", "Textarea" -> OutlinedTextField(
            value = value,
            onValueChange = { update(it.take(2_000)) },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(label) },
            enabled = enabled,
            singleLine = node.type == "Input",
            maxLines = if (node.type == "Input") 1 else 5,
        )
        "Checkbox" -> SwitchRow(label, value == "true", enabled) { update(it.toString()) }
        "Select", "RadioGroup" -> {
            var open by remember { mutableStateOf(false) }
            val options = (node.props["options"] as? JsonArray).orEmpty().take(40).mapNotNull {
                val option = it as? JsonObject ?: return@mapNotNull null
                (option.string("value") ?: return@mapNotNull null) to (option.string("label") ?: return@mapNotNull null)
            }
            Box {
                OutlinedButton(onClick = { open = true }, enabled = enabled) {
                    Text(options.firstOrNull { it.first == value }?.second ?: label)
                }
                CompanionDropdownMenu(expanded = open && enabled, onDismissRequest = { open = false }) {
                    options.forEach { (key, title) ->
                        DropdownMenuItem(text = { Text(title) }, onClick = { update(key); open = false })
                    }
                }
            }
        }
        "DatePicker", "TimePicker" -> {
            val context = LocalContext.current
            OutlinedButton(enabled = enabled, onClick = {
                if (node.type == "DatePicker") {
                    val date = runCatching { LocalDate.parse(value) }.getOrElse { LocalDate.now() }
                    DatePickerDialog(context, { _, year, month, day ->
                        update(LocalDate.of(year, month + 1, day).toString())
                    }, date.year, date.monthValue - 1, date.dayOfMonth).show()
                } else {
                    val time = runCatching { LocalTime.parse(value) }.getOrElse { LocalTime.now() }
                    TimePickerDialog(context, { _, hour, minute ->
                        update(LocalTime.of(hour, minute).toString())
                    }, time.hour, time.minute, true).show()
                }
            }) { Text(if (value.isBlank()) label else "$label · $value") }
        }
        "DayPicker" -> {
            val selected = value.split(',').toSet()
            Text(label, style = MaterialTheme.typography.labelMedium)
            Column {
                weekdays.chunked(4).forEach { group ->
                    Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        group.forEach { day ->
                            FilterChip(
                                selected = day in selected,
                                enabled = enabled,
                                onClick = {
                                    val next = if (day in selected) selected - day else selected + day
                                    update(weekdays.filter { it in next }.joinToString(","))
                                },
                                label = { Text(day.replaceFirstChar { it.uppercaseChar() }) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun WidgetTable(node: ChatWidgetNode, openLink: (String) -> Unit) {
    Column(Modifier.horizontalScroll(rememberScrollState())) {
        node.children.filter { it.type == "Table.Row" }.forEach { row ->
            Row {
                row.children.filter { it.type == "Table.Cell" }.forEach { cell ->
                    val header = (row.props["header"] as? JsonPrimitive)?.content == "true"
                    val tint = if (header) MaterialTheme.colorScheme.surfaceContainerHighest
                        else MaterialTheme.colorScheme.surfaceContainerHigh
                    Column(
                        modifier = Modifier.width(132.dp).background(tint).padding(8.dp),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        cell.children.forEach { child ->
                            if (header && child.type == "Text" && child.text("value") != null) {
                                Text(child.text("value").orEmpty(), fontWeight = FontWeight.SemiBold)
                            } else {
                                WidgetNode(child, openLink)
                            }
                        }
                    }
                }
            }
            HorizontalDivider()
        }
    }
}
