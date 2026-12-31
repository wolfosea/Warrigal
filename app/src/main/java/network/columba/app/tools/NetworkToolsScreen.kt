// SPDX-License-Identifier: MPL-2.0
package network.columba.app.tools

import android.text.format.DateUtils
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.data.repository.Announce
import network.columba.app.groups.GroupAirtime

/** Who is near, and how well a test reaches one of them. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun NetworkToolsScreen(
    target: String?,
    onBack: () -> Unit,
    viewModel: NetworkToolsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val heard by viewModel.heard.collectAsStateWithLifecycle()
    val filter by viewModel.filter.collectAsStateWithLifecycle()
    LaunchedEffect(target) {
        viewModel.loadInterfaces()
        if (!target.isNullOrEmpty()) viewModel.setAddress(target)
    }
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Network tools") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back") }
                },
            )
        },
    ) { padding ->
        LazyColumn(
            modifier = Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item { TestCard(state, viewModel) }
            item { Text("Heard on your network", style = MaterialTheme.typography.titleMedium) }
            item { Filters(filter, heard.heardOn, viewModel::setFilter) }
            if (heard.shown.isEmpty()) {
                item { Text("Nothing yet. Others show here after they announce themselves.") }
            }
            items(heard.shown, key = { it.destinationHash }) { announce -> HeardCard(announce, viewModel) }
        }
    }
}

@Composable
private fun TestCard(
    state: ToolsState,
    viewModel: NetworkToolsViewModel,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Test a link", style = MaterialTheme.typography.titleMedium)
            OutlinedTextField(
                value = state.address,
                onValueChange = viewModel::setAddress,
                label = { Text("Address") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            Text("Send it over")
            ChipRow {
                FilterChip(selected = state.via == null, onClick = { viewModel.setVia(null) }, label = { Text("Automatic") })
                state.interfaces.forEach { name ->
                    FilterChip(selected = state.via == name, onClick = { viewModel.setVia(name) }, label = { Text(name) })
                }
            }
            if (state.via != null) {
                Text(
                    "Choosing one changes the route to this address until it is next announced.",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
            Button(onClick = { viewModel.test() }, enabled = state.test?.done != false) { Text("Test") }
            state.test?.lines()?.forEach { Text(it) }
            state.message?.let { Text(it) }
        }
    }
}

@Composable
private fun Filters(
    filter: NeighbourFilter,
    heardOn: List<String>,
    onChange: (NeighbourFilter) -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = filter.search,
            onValueChange = { onChange(filter.copy(search = it)) },
            label = { Text("Search by name or address") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        ChipRow {
            FilterChip(
                selected = filter.neighboursOnly,
                onClick = { onChange(filter.copy(neighboursOnly = !filter.neighboursOnly)) },
                label = { Text("Neighbours only") },
            )
            heardOn.forEach { name ->
                FilterChip(
                    selected = filter.heardOn == name,
                    onClick = { onChange(filter.copy(heardOn = name.takeIf { it != filter.heardOn })) },
                    label = { Text(name) },
                )
            }
        }
    }
}

@Composable
private fun ChipRow(content: @Composable () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) { content() }
}

@Composable
private fun HeardCard(
    announce: Announce,
    viewModel: NetworkToolsViewModel,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp)) {
            Text(announce.peerName, style = MaterialTheme.typography.titleMedium)
            Text(announce.destinationHash, style = MaterialTheme.typography.bodySmall)
            val ago = DateUtils.getRelativeTimeSpanString(announce.lastSeenTimestamp).toString()
            Text(
                listOfNotNull(GroupAirtime.hopText(announce.hops), ago, announce.receivingInterface).joinToString(" · "),
                style = MaterialTheme.typography.bodySmall,
            )
            Row {
                TextButton(onClick = { viewModel.test(announce.destinationHash) }) { Text("Test") }
                if (announce.aspect == "lxmf.delivery") {
                    TextButton(onClick = { viewModel.addContact(announce) }) { Text("Add contact") }
                }
            }
        }
    }
}
