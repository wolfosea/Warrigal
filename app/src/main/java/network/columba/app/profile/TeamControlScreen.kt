@file:Suppress("TooManyFunctions")

package network.columba.app.profile

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import network.columba.app.data.groups.TeamControl
import network.columba.app.data.groups.TeamMemberEntity
import network.columba.app.groups.BackTopBar
import network.columba.app.ui.components.ScrollableAlertDialog
import org.json.JSONObject
import java.text.DateFormat
import java.util.Date

/** Changes picked on screen and not yet sent. */
private data class Pending(
    val edits: Map<Long, TeamControl.Op.Edit> = emptyMap(),
    val removed: Set<Long> = emptySet(),
    val added: List<TeamControl.Op.Add> = emptyList(),
    val settings: Map<String, String> = emptyMap(),
) {
    val ops: List<TeamControl.Op>
        get() = removed.map { TeamControl.Op.Remove(it) } + edits.filterKeys { it !in removed }.values + added

    val count: Int get() = ops.size + settings.size
}

private fun choiceLabel(value: String): String = value.replace('_', ' ').lowercase().replaceFirstChar { it.uppercase() }

/** One member's interfaces and settings, as their phone last reported them. */
@Composable
internal fun MemberControl(
    member: TeamMemberEntity,
    onBack: () -> Unit,
    onAsk: () -> Unit,
    onSend: (List<TeamControl.Op>, Map<String, String>) -> Unit,
    onProblem: (String) -> Unit,
) {
    val report = remember(member.state) { TeamControl.parseReport(member.state) }
    // A new report replaces whatever was picked against the old one.
    var pending by remember(member.state) { mutableStateOf(Pending()) }
    var editing by remember { mutableStateOf<TeamControl.ReportedInterface?>(null) }
    var adding by remember { mutableStateOf(false) }

    Dialog(onDismissRequest = onBack, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(Modifier.fillMaxSize(), topBar = { BackTopBar(member.name, onBack) }) { padding ->
            Column(
                Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                OutlinedButton(onClick = onAsk) { Text("Get current settings") }
                if (report == null) {
                    Text("Nothing from their phone yet. Tap the button, then wait for it to answer.")
                    return@Column
                }
                Text(
                    "Reported " + DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(report.time)),
                    style = MaterialTheme.typography.bodySmall,
                )
                report.error?.let {
                    Text("Last change was not made: $it", color = MaterialTheme.colorScheme.error)
                }

                Text("Interfaces", style = MaterialTheme.typography.titleMedium)
                report.interfaces.forEach { iface ->
                    InterfaceCard(
                        iface = iface,
                        pending = pending,
                        onToggle = { on ->
                            val edit = pending.edits[iface.id] ?: TeamControl.Op.Edit(iface.id, null, null, emptyMap())
                            val next = edit.copy(enabled = on.takeIf { it != iface.enabled })
                            pending = pending.copy(edits = pending.edits.put(iface, next))
                        },
                        onEdit = { editing = iface },
                        onRemove = { remove ->
                            pending = pending.copy(removed = if (remove) pending.removed + iface.id else pending.removed - iface.id)
                        },
                    )
                }
                pending.added.forEachIndexed { index, add ->
                    Card(Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("New: ${add.name}", Modifier.weight(1f))
                            TextButton(
                                onClick = { pending = pending.copy(added = pending.added.filterIndexed { i, _ -> i != index }) },
                            ) { Text("Undo") }
                        }
                    }
                }
                OutlinedButton(onClick = { adding = true }) { Text("Add interface") }

                HorizontalDivider()
                Text("App settings", style = MaterialTheme.typography.titleMedium)
                TeamControl.SETTINGS.forEach { field ->
                    val current = report.settings[field.key] ?: return@forEach
                    FieldInput(field, pending.settings[field.key] ?: current) { value ->
                        pending =
                            pending.copy(
                                settings =
                                    if (value == current) pending.settings - field.key else pending.settings + (field.key to value),
                            )
                    }
                }

                Button(
                    enabled = pending.count > 0,
                    onClick = {
                        val problem = check(report, pending)
                        if (problem == null) {
                            onSend(pending.ops, pending.settings)
                            pending = Pending()
                        } else {
                            onProblem(problem)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) { Text("Send ${pending.count} change(s)") }
            }
        }
    }

    editing?.let { iface ->
        InterfaceEditor(
            type = TeamControl.type(iface.type),
            existing = iface,
            pending = pending.edits[iface.id],
            onDismiss = { editing = null },
            onSave = { name, values ->
                val old = pending.edits[iface.id]
                val edit = TeamControl.Op.Edit(iface.id, name.takeIf { it != iface.name }, old?.enabled, values)
                pending = pending.copy(edits = pending.edits.put(iface, edit))
                editing = null
            },
        )
    }
    if (adding) {
        AddInterface(
            onDismiss = { adding = false },
            onAdd = {
                pending = pending.copy(added = pending.added + it)
                adding = false
            },
        )
    }
}

/** Drops an edit that no longer changes anything. */
private fun Map<Long, TeamControl.Op.Edit>.put(
    iface: TeamControl.ReportedInterface,
    edit: TeamControl.Op.Edit,
): Map<Long, TeamControl.Op.Edit> =
    if (edit.name == null && edit.enabled == null && edit.values.isEmpty()) this - iface.id else this + (iface.id to edit)

/** Runs the member phone's own checks first, so mistakes show up here. */
private fun check(report: TeamControl.Report, pending: Pending): String? {
    val current =
        report.interfaces.map {
            TeamControl.Iface(it.id, it.type, it.name, it.enabled, JSONObject(it.values).toString())
        }
    return TeamControl.settingsProblem(pending.settings)
        ?: runCatching { TeamControl.plan(current, pending.ops) }.exceptionOrNull()?.message
}

@Composable
private fun InterfaceCard(
    iface: TeamControl.ReportedInterface,
    pending: Pending,
    onToggle: (Boolean) -> Unit,
    onEdit: () -> Unit,
    onRemove: (Boolean) -> Unit,
) {
    val edit = pending.edits[iface.id]
    val going = iface.id in pending.removed
    val type = TeamControl.type(iface.type)
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(edit?.name ?: iface.name, style = MaterialTheme.typography.titleSmall)
                    Text(type?.label ?: iface.type, style = MaterialTheme.typography.bodySmall)
                }
                Switch(checked = edit?.enabled ?: iface.enabled, onCheckedChange = onToggle, enabled = !going)
            }
            val host = iface.values["target_host"]
            if (host != null) Text("$host:${iface.values["target_port"].orEmpty()}", style = MaterialTheme.typography.bodySmall)
            iface.values["frequency"]?.let {
                Text("$it Hz, SF ${iface.values["spreading_factor"].orEmpty()}", style = MaterialTheme.typography.bodySmall)
            }
            when {
                going -> Text("Will be removed", color = MaterialTheme.colorScheme.error)
                edit != null -> Text("Changed, not sent yet", color = MaterialTheme.colorScheme.primary)
            }
            Row {
                if (type != null) TextButton(onClick = onEdit, enabled = !going) { Text("Edit") }
                TextButton(onClick = { onRemove(!going) }) { Text(if (going) "Keep" else "Remove") }
            }
        }
    }
}

@Composable
private fun FieldInput(field: TeamControl.Field, value: String, onChange: (String) -> Unit) {
    when (field.kind) {
        TeamControl.Kind.SWITCH ->
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(field.label, Modifier.weight(1f))
                Switch(checked = value == "true", onCheckedChange = { onChange(it.toString()) })
            }
        TeamControl.Kind.CHOICE -> {
            var open by remember { mutableStateOf(false) }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(field.label, Modifier.weight(1f))
                Box {
                    TextButton(onClick = { open = true }) { Text(if (value.isEmpty()) "Choose" else choiceLabel(value)) }
                    DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
                        field.choices.forEach { choice ->
                            DropdownMenuItem(
                                text = { Text(choiceLabel(choice)) },
                                onClick = {
                                    open = false
                                    onChange(choice)
                                },
                            )
                        }
                    }
                }
            }
        }
        else ->
            OutlinedTextField(
                value = value,
                // Radio and group names may contain spaces, so those are trimmed on saving instead.
                onValueChange = { onChange(if (field.kind in setOf(TeamControl.Kind.TEXT, TeamControl.Kind.SECRET)) it else it.trim()) },
                label = { Text(field.label) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
    }
}

@Composable
private fun AddInterface(onDismiss: () -> Unit, onAdd: (TeamControl.Op.Add) -> Unit) {
    var type by remember { mutableStateOf<TeamControl.InterfaceType?>(null) }
    val chosen = type
    if (chosen == null) {
        ScrollableAlertDialog(
            onDismissRequest = onDismiss,
            title = { Text("Add interface") },
            text = {
                Column {
                    TeamControl.INTERFACE_TYPES.forEach {
                        TextButton(onClick = { type = it }) { Text(it.label) }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
        )
    } else {
        InterfaceEditor(chosen, null, null, onDismiss) { name, values ->
            onAdd(TeamControl.Op.Add(chosen.type, name, true, values))
        }
    }
}

/** Saves only the boxes that differ from what the phone reported. */
@Composable
@Suppress("LongMethod")
private fun InterfaceEditor(
    type: TeamControl.InterfaceType?,
    existing: TeamControl.ReportedInterface?,
    pending: TeamControl.Op.Edit?,
    onDismiss: () -> Unit,
    onSave: (name: String, values: Map<String, String>) -> Unit,
) {
    if (type == null) return
    // What each box starts from: the phone's value, or the default for a new one.
    val start =
        remember(type, existing) {
            type.fields.associate {
                it.key to if (existing == null) it.default.orEmpty() else existing.values[it.key].orEmpty()
            }
        }
    var name by remember { mutableStateOf(pending?.name ?: existing?.name ?: type.label) }
    var values by remember { mutableStateOf(start + pending?.values.orEmpty()) }
    var dropSecret by remember { mutableStateOf(pending?.values?.get("passphrase") == "") }
    var problem by remember { mutableStateOf<String?>(null) }
    val hasSecret = existing?.secretsSet?.contains("passphrase") == true

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(type.label) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(value = name, onValueChange = { name = it }, label = { Text("Name") }, singleLine = true)
                type.fields.forEach { field ->
                    val label =
                        if (field.kind == TeamControl.Kind.SECRET && hasSecret) {
                            field.copy(label = "${field.label} (set; empty keeps it)")
                        } else {
                            field
                        }
                    FieldInput(label, values[field.key].orEmpty()) { values = values + (field.key to it) }
                }
                if (hasSecret) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Switch(checked = dropSecret, onCheckedChange = { dropSecret = it })
                        Text("Remove the passphrase", Modifier.padding(start = 12.dp))
                    }
                }
                problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
            }
        },
        confirmButton = {
            TextButton(
                onClick = {
                    val typed = values.mapValues { it.value.trim() }
                    val changed = typed.filter { (key, value) -> value != start[key] }.toMutableMap()
                    // A new interface is sent complete.
                    if (existing == null) changed.putAll(typed.filterValues { it.isNotEmpty() })
                    if (dropSecret) changed["passphrase"] = ""
                    problem =
                        if (name.isBlank()) {
                            "It needs a name"
                        } else {
                            type.fields.firstNotNullOfOrNull { field ->
                                val value = changed[field.key]
                                when {
                                    value != null -> TeamControl.problem(field, value)
                                    existing == null && field.required -> "${field.label} is needed"
                                    else -> null
                                }
                            }
                        }
                    if (problem == null) onSave(name.trim(), changed)
                },
            ) { Text("OK") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
