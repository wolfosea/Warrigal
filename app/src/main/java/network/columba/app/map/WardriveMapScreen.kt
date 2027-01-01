// SPDX-License-Identifier: MPL-2.0
package network.columba.app.map

import network.columba.app.ui.theme.onActionContainer
import network.columba.app.ui.theme.actionContainer
import androidx.compose.foundation.layout.statusBarsPadding
import network.columba.app.ui.theme.Ph
import android.Manifest
import android.annotation.SuppressLint
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationManager
import android.net.Uri
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.WebChromeClient
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebView
import android.webkit.WebViewClient
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.flow.Flow
import network.columba.app.ui.components.ContactLocationBottomSheet
import network.columba.app.ui.components.ShareLocationBottomSheet
import network.columba.app.ui.model.ContactMarker
import network.columba.app.ui.model.MarkerState
import network.columba.app.viewmodel.MapActions
import network.columba.app.viewmodel.MapUiState
import network.columba.app.viewmodel.UiMessage

private fun hasLocation(context: Context): Boolean =
    ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) ==
        PackageManager.PERMISSION_GRANTED

private const val WARDROBE = "addresses"

/** This phone's last known position, for the distance shown in someone's details. */
@SuppressLint("MissingPermission")
private fun lastKnown(context: Context): Location? {
    if (!hasLocation(context)) return null
    val manager = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    return manager.getProviders(true).mapNotNull { manager.getLastKnownLocation(it) }.maxByOrNull { it.time }
}

/** The Wardrive Reticulum map, with the team drawn on it and Columba's location sharing. */
@OptIn(ExperimentalMaterial3Api::class)
@SuppressLint("SetJavaScriptEnabled")
@Composable
fun WardriveMapScreen(
    state: MapUiState,
    actions: MapActions,
    locationSharingMessage: Flow<UiMessage>,
    onNavigateToConversation: (String) -> Unit,
    onTestLink: ((String) -> Unit)?,
) {
    val context = LocalContext.current
    var view by remember { mutableStateOf<WebView?>(null) }
    var loaded by remember { mutableStateOf(false) }
    var failed by remember { mutableStateOf(false) }
    var selected by remember { mutableStateOf<ContactMarker?>(null) }
    var sharing by remember { mutableStateOf(false) }

    // Contact locations are only refreshed while a map says it is showing.
    val owner = LocalLifecycleOwner.current
    DisposableEffect(owner) {
        val id = Any()
        val observer =
            LifecycleEventObserver { _, _ ->
                actions.setPollingOwnerResumed(id, owner.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED))
            }
        owner.lifecycle.addObserver(observer)
        onDispose {
            owner.lifecycle.removeObserver(observer)
            actions.setPollingOwnerResumed(id, false)
        }
    }
    LaunchedEffect(Unit) {
        locationSharingMessage.collect {
            android.widget.Toast.makeText(context, it.resolve(context), android.widget.Toast.LENGTH_LONG).show()
        }
    }

    val colours = remember { context.getSharedPreferences("team_colours", Context.MODE_PRIVATE) }
    val wardrobe =
        remember(state.contactMarkers) {
            val known = colours.getString(WARDROBE, "").orEmpty().split(",").filter { it.isNotEmpty() }
            WardriveMap
                .wardrobe(known, state.contactMarkers.map { it.destinationHash.lowercase() })
                .also { colours.edit().putString(WARDROBE, it.joinToString(",")).apply() }
        }
    val pins =
        state.contactMarkers.map {
            TeamPin(
                address = it.destinationHash.lowercase(),
                name = it.displayName.resolve(context),
                latitude = it.latitude,
                longitude = it.longitude,
                stale = it.state != MarkerState.FRESH,
                colour = WardriveMap.colour(it.destinationHash.lowercase(), wardrobe),
            )
        }
    LaunchedEffect(loaded, pins) { if (loaded) view?.evaluateJavascript(WardriveMap.script(pins), null) }
    LaunchedEffect(loaded, state.pendingFocusContact, pins) {
        val wanted = state.pendingFocusContact?.lowercase() ?: return@LaunchedEffect
        val pin = pins.firstOrNull { it.address == wanted } ?: return@LaunchedEffect
        if (loaded) {
            view?.evaluateJavascript("map.setView([${pin.latitude}, ${pin.longitude}], 15);", null)
            actions.consumePendingFocus()
        }
    }

    val askLocation =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            actions.onPermissionResult(granted)
            if (granted) sharing = true
        }

    // Below the clock: the page puts its own title right at its top edge.
    Box(Modifier.fillMaxSize().statusBarsPadding()) {
        AndroidView(
            modifier = Modifier.fillMaxSize(),
            factory = { viewContext ->
                WebView(viewContext).apply {
                    // Without a size the page has no height, and the map in it draws nothing.
                    layoutParams =
                        ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
                    settings.javaScriptEnabled = true
                    settings.domStorageEnabled = true
                    settings.setGeolocationEnabled(true)
                    settings.allowFileAccess = false
                    settings.allowContentAccess = false
                    webViewClient =
                        MapClient(
                            onLoaded = { loaded = true },
                            onFailed = { failed = true },
                            onContact = { address ->
                                lastKnown(viewContext)?.let(actions.updateUserLocation)
                                selected =
                                    currentMarkers().firstOrNull { it.destinationHash.lowercase() == address }
                            },
                        )
                    webChromeClient =
                        object : WebChromeClient() {
                            override fun onGeolocationPermissionsShowPrompt(
                                origin: String,
                                callback: GeolocationPermissions.Callback,
                            ) {
                                val ours = Uri.parse(origin).host == WardriveMap.HOST
                                callback.invoke(origin, ours && hasLocation(viewContext), false)
                            }
                        }
                    loadUrl(WardriveMap.URL)
                    view = this
                }
            },
            update = { (it.webViewClient as MapClient).markers = state.contactMarkers },
        )

        if (failed) {
            Surface(Modifier.fillMaxSize()) {
                Column(
                    Modifier.padding(32.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp, Alignment.CenterVertically),
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    Text("The Warrigal map needs internet.", style = MaterialTheme.typography.titleMedium)
                    Text("For offline maps, turn on Standard map in Settings, Map.")
                    Button(onClick = {
                        failed = false
                        view?.loadUrl(WardriveMap.URL)
                    }) { Text("Try again") }
                }
            }
        }

        ExtendedFloatingActionButton(
            onClick = {
                when {
                    state.isSharing -> actions.stopSharing()
                    hasLocation(context) -> sharing = true
                    else -> askLocation.launch(Manifest.permission.ACCESS_FINE_LOCATION)
                }
            },
            containerColor = MaterialTheme.colorScheme.actionContainer,
            contentColor = MaterialTheme.colorScheme.onActionContainer,
            icon = {
                Icon(if (state.isSharing) Ph.LocationOff else Ph.ShareLocation, contentDescription = null)
            },
            text = { Text(if (state.isSharing) "Stop sharing" else "Share location") },
            // Under the page's sound button, clear of its filter box at the bottom.
            modifier = Modifier.align(Alignment.TopEnd).padding(top = 176.dp, end = 12.dp),
        )
    }

    if (sharing) {
        ShareLocationBottomSheet(
            contacts = state.contacts,
            onDismiss = { sharing = false },
            onStartSharing = { contacts, duration ->
                actions.startSharing(contacts, duration)
                sharing = false
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        )
    }
    selected?.let { marker ->
        ContactLocationBottomSheet(
            marker = marker,
            userLocation = state.userLocation,
            onDismiss = { selected = null },
            onSendMessage = {
                selected = null
                onNavigateToConversation(marker.destinationHash)
            },
            onRemoveMarker = {
                selected = null
                actions.deleteMarker(marker.destinationHash)
            },
            sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
            onTestLink =
                onTestLink?.let { test ->
                    {
                        selected = null
                        test(marker.destinationHash)
                    }
                },
        )
    }
}

/** Keeps the view on the map's own page; other links open in the browser. */
private class MapClient(
    private val onLoaded: () -> Unit,
    private val onFailed: () -> Unit,
    private val onContact: MapClient.(String) -> Unit,
) : WebViewClient() {
    var markers: List<ContactMarker> = emptyList()

    fun currentMarkers(): List<ContactMarker> = markers

    override fun shouldOverrideUrlLoading(
        view: WebView,
        request: WebResourceRequest,
    ): Boolean {
        val url = request.url
        when {
            url.scheme == WardriveMap.CONTACT_SCHEME -> onContact(url.host.orEmpty())
            url.scheme == "https" && url.host == WardriveMap.HOST -> return false
            url.scheme == "https" ->
                runCatching { view.context.startActivity(Intent(Intent.ACTION_VIEW, url)) }
        }
        return true
    }

    override fun onPageFinished(
        view: WebView,
        url: String,
    ) {
        if (Uri.parse(url).host != WardriveMap.HOST) return
        view.evaluateJavascript(WardriveMap.START_PLAIN, null)
        onLoaded()
    }

    override fun onReceivedError(
        view: WebView,
        request: WebResourceRequest,
        error: WebResourceError,
    ) {
        if (request.isForMainFrame) onFailed()
    }
}
