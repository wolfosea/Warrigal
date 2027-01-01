// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.text.format.DateUtils
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRow
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.groups.GroupAirtime

/** Pick a radio, repeater or person, test the way to it, and see how that has changed. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkToolsScreen(
    target: String?,
    onBack: () -> Unit,
    viewModel: NetworkToolsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val list = rememberLazyListState()
    LaunchedEffect(target) {
        viewModel.refresh()
        if (!target.isNullOrEmpty()) viewModel.setAddress(target)
    }
    // A node picked further down the list is tested at the top, so go there.
    LaunchedEffect(state.address) { if (state.address.isNotEmpty()) list.animateScrollToItem(0) }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Network tools") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
                actions = {
                    IconButton(onClick = { viewModel.refresh() }) { Icon(Icons.Default.Refresh, contentDescription = "Refresh") }
                },
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            TabRow(selectedTabIndex = if (state.showingHistory) 1 else 0) {
                Tab(selected = !state.showingHistory, onClick = { viewModel.showHistory(false) }, text = { Text("Test") })
                Tab(selected = state.showingHistory, onClick = { viewModel.showHistory(true) }, text = { Text("History") })
            }
            LazyColumn(
                state = list,
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (state.showingHistory) historyTab(state, viewModel) else testTab(state, viewModel)
            }
        }
    }
}

private fun LazyListScope.testTab(
    state: ToolsState,
    viewModel: NetworkToolsViewModel,
) {
    item { TestCard(state, viewModel) }
    state.test?.takeIf { it.hops != null }?.let { test -> item { ResultCard(test) } }
    if (state.history.isNotEmpty()) item { HistoryCard(state, viewModel::setRange, viewModel::clearHistory) }
    item { Filters(state, viewModel::setFilter) }
    if (state.shown.isEmpty()) item { NothingFound() }
    items(state.shown, key = { it.address }) { node -> NodeCard(node, viewModel) }
}

/** Saved tests, readable without testing anything: what is pinging, each node, then its graphs and log. */
private fun LazyListScope.historyTab(
    state: ToolsState,
    viewModel: NetworkToolsViewModel,
) {
    items(state.watches.values.toList(), key = { "watch" + it.address }) { watch -> WatchCard(watch, viewModel::stopPinging) }
    if (state.history.isNotEmpty()) {
        item { HistoryCard(state, viewModel::setRange, viewModel::clearHistory) }
        item { LogCard(state) }
    }
    item { Text("Saved nodes", style = MaterialTheme.typography.titleMedium) }
    if (state.logs.isEmpty()) item { Text("No saved tests yet. Every test you run is kept here.") }
    items(state.logs, key = { "log" + it.address }) { log ->
        Card(onClick = { viewModel.setAddress(log.address) }, modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(log.name ?: "Unnamed", style = MaterialTheme.typography.titleMedium)
                Hint(log.address)
                Hint("${log.count} tests · last ${DateUtils.getRelativeTimeSpanString(log.lastAt)}")
            }
        }
    }
}

@Composable
private fun WatchCard(
    watch: Watch,
    onStop: (String) -> Unit,
) {
    Section("Pinging " + (watch.name ?: watch.address.take(SHORT_ADDRESS))) {
        Text("Every ${watch.every.label}, " + until(watch.endsAt))
        OutlinedButton(onClick = { onStop(watch.address) }, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
    }
}

@Composable
private fun until(endsAt: Long?): String {
    val context = LocalContext.current
    return endsAt?.let { "until " + DateUtils.formatDateTime(context, it, DateUtils.FORMAT_SHOW_TIME) } ?: "until you stop it"
}

@Composable
private fun PingControls(
    state: ToolsState,
    viewModel: NetworkToolsViewModel,
) {
    val watch = state.watches[state.address]
    if (watch != null) {
        Text("Pinging every ${watch.every.label}, " + until(watch.endsAt))
        OutlinedButton(onClick = { viewModel.stopPinging(watch.address) }, modifier = Modifier.fillMaxWidth()) { Text("Stop") }
        return
    }
    Text("Keep pinging", style = MaterialTheme.typography.labelLarge)
    ChipRow {
        PingEvery.entries.forEach {
            FilterChip(selected = state.every == it, onClick = { viewModel.setEvery(it) }, label = { Text("Every " + it.label) })
        }
    }
    ChipRow {
        PingFor.entries.forEach {
            FilterChip(selected = state.length == it, onClick = { viewModel.setLength(it) }, label = { Text(it.label) })
        }
    }
    Hint("Pings share the radio channel with everyone. Every minute stops after 1 hour. Closing the app stops pinging.")
    OutlinedButton(onClick = { viewModel.startPinging() }, modifier = Modifier.fillMaxWidth()) { Text("Start pinging") }
}

/** The newest tests, one to a line. */
@Composable
private fun LogCard(state: ToolsState) {
    val context = LocalContext.current
    Section("Log") {
        state.history.takeLast(LOG_ROWS).asReversed().forEach { sample ->
            val time =
                DateUtils.formatDateTime(context, sample.at, DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME)
            val figures =
                listOfNotNull(
                    sample.rssi?.let { "RSSI $it" },
                    sample.snr?.let { "SNR $it" },
                    sample.roundTripSeconds?.let { "%.1f s".format(it) },
                    "no answer".takeUnless { sample.answered },
                )
            Column {
                Text(time, style = MaterialTheme.typography.labelMedium)
                Hint(figures.joinToString("   "))
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

private const val LOG_ROWS = 50
private const val SHORT_ADDRESS = 12

@Composable
private fun TestCard(
    state: ToolsState,
    viewModel: NetworkToolsViewModel,
) {
    Section("Test a link") {
        state.selected?.let { Text(it.name ?: it.kind.label, style = MaterialTheme.typography.titleLarge) }
        OutlinedTextField(
            value = state.address,
            onValueChange = viewModel::setAddress,
            label = { Text("Address, or pick one below") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Text("Send it over", style = MaterialTheme.typography.labelLarge)
        ChipRow {
            FilterChip(selected = state.via == null, onClick = { viewModel.setVia(null) }, label = { Text("Automatic") })
            state.interfaces.forEach { name ->
                FilterChip(selected = state.via == name, onClick = { viewModel.setVia(name) }, label = { Text(shortInterfaceName(name)) })
            }
        }
        if (state.via != null) {
            Hint("Choosing one changes the route to this address until it is next announced.")
        }
        Button(onClick = { viewModel.test() }, enabled = !state.testing, modifier = Modifier.fillMaxWidth()) {
            Text(if (state.testing) "Testing…" else "Test")
        }
        if (state.testing) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Hint(state.test?.stage.orEmpty())
        }
        state.test?.problem?.let { Text(it, color = MaterialTheme.colorScheme.error) }
        state.message?.let { Text(it) }
        PingControls(state, viewModel)
    }
}

@Composable
private fun ResultCard(test: LinkTest) {
    Section("Result") {
        if (test.roundTripSeconds != null) {
            Table("Signal", test.signalRows())
            if (test.rssi != null) {
                Hint("Signal is the last radio hop into your phone's radio" + if ((test.hops ?: 1) > 1) ", not the far end." else ".")
            } else {
                Hint("Only an RNode connected to this phone reports signal.")
            }
        }
        Table("Time", test.timeRows())
        Table("Route", test.routeRows())
    }
}

/** Label on the left, figure on the right, one to a line. */
@Composable
private fun Table(
    title: String,
    rows: List<Pair<String, String>>,
) {
    if (rows.isEmpty()) return
    Column {
        Text(title, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
        rows.forEach { (label, value) ->
            Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), Arrangement.SpaceBetween) {
                Text(label, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(value, fontWeight = FontWeight.SemiBold)
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        }
    }
}

@Composable
private fun HistoryCard(
    state: ToolsState,
    onRange: (HistoryRange) -> Unit,
    onClear: (everything: Boolean) -> Unit,
) {
    var asking by remember { mutableStateOf(false) }
    val now = System.currentTimeMillis()
    val inRange = state.history.filter { it.at >= now - state.range.millis }
    Section("History from this phone") {
        ChipRow {
            HistoryRange.entries.forEach {
                FilterChip(selected = state.range == it, onClick = { onRange(it) }, label = { Text(it.label) })
            }
        }
        Hint("${inRange.size} tests, ${inRange.count { !it.answered }} with no answer")
        HistoryChart("RSSI", "dBm", chartPoints(inRange, state.range, now) { it.rssi?.toDouble() }, state.range)
        HistoryChart("SNR", "dB", chartPoints(inRange, state.range, now) { it.snr }, state.range, MaterialTheme.colorScheme.tertiary)
        HistoryChart(
            "There and back",
            "s",
            chartPoints(inRange, state.range, now) { it.roundTripSeconds },
            state.range,
            MaterialTheme.colorScheme.secondary,
        )
        TextButton(onClick = { asking = true }) { Text("Clear history") }
    }
    if (asking) {
        AlertDialog(
            onDismissRequest = { asking = false },
            title = { Text("Clear history?") },
            text = { Text("This cannot be undone. Clear the tests of this node, or of every node?") },
            confirmButton = {
                TextButton(onClick = { asking = false.also { onClear(false) } }) { Text("This node") }
            },
            dismissButton = {
                Row {
                    TextButton(onClick = { asking = false }) { Text("Cancel") }
                    TextButton(onClick = { asking = false.also { onClear(true) } }) { Text("Every node") }
                }
            },
        )
    }
}

@Composable
private fun Filters(
    state: ToolsState,
    onChange: (NodeFilter) -> Unit,
) {
    val filter = state.filter
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text("On your network (${state.shown.size})", style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            value = filter.search,
            onValueChange = { onChange(filter.copy(search = it)) },
            label = { Text("Search by name or address") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ChipRow {
            NodeKind.entries.filter { kind -> state.nodes.any { it.kind == kind } }.forEach { kind ->
                FilterChip(
                    selected = filter.kind == kind,
                    onClick = { onChange(filter.copy(kind = kind.takeIf { it != filter.kind })) },
                    label = { Text(kind.label) },
                )
            }
        }
        ChipRow {
            LinkType.entries.filter { type -> state.nodes.any { it.linkType == type } }.forEach { type ->
                FilterChip(
                    selected = filter.linkType == type,
                    onClick = { onChange(filter.copy(linkType = type.takeIf { it != filter.linkType })) },
                    label = { Text(type.label) },
                )
            }
            FilterChip(
                selected = filter.neighboursOnly,
                onClick = { onChange(filter.copy(neighboursOnly = !filter.neighboursOnly)) },
                label = { Text("Neighbours only") },
            )
        }
    }
}

@Composable
private fun NothingFound() {
    Section("Nothing here yet") {
        Text("A radio or repeater shows once it has announced itself and this phone has heard it. Then tap refresh.")
        Text("• It must run Reticulum itself. A plain RNode is only a modem.")
        Text("• Frequency, bandwidth, spreading factor and coding rate must match.")
        Text("• To test it, turn on probe replies: respond_to_probes = yes on a server.")
    }
}

@Composable
private fun NodeCard(
    node: MeshNode,
    viewModel: NetworkToolsViewModel,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(node.name ?: "Unnamed", style = MaterialTheme.typography.titleMedium)
            Text(node.kind.label, style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Hint(node.address)
            val ago = DateUtils.getRelativeTimeSpanString(node.heardAt).toString()
            Hint(listOf(GroupAirtime.hopText(node.hops), shortInterfaceName(node.via), ago).joinToString(" · "))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedButton(onClick = { viewModel.test(node.address) }) { Text("Test") }
                if (viewModel.canAddContact(node)) {
                    TextButton(onClick = { viewModel.addContact(node) }) { Text("Add contact") }
                }
            }
        }
    }
}

@Composable
private fun Section(
    title: String,
    content: @Composable () -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, style = MaterialTheme.typography.titleMedium)
            content()
        }
    }
}

@Composable
private fun Hint(text: String) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    // Wraps, so every choice is on screen rather than off the side of it.
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) { content() }
}
