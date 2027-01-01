package network.columba.app.navigation

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import network.columba.app.map.MapChoiceViewModel
import network.columba.app.map.WardriveMapScreen
import network.columba.app.ui.screens.FocusInterfaceDetails
import network.columba.app.ui.screens.MapScreen
import network.columba.app.viewmodel.MapActions
import network.columba.app.viewmodel.MapUiState
import network.columba.app.viewmodel.MapViewModel
import network.columba.app.viewmodel.UiMessage

/**
 * :app-resident binding for the Map destination: collects the [MapViewModel]
 * into the hoisted [MapUiState]/[MapActions] bundles and wires [MapScreen]'s
 * full seam, exposing one bundled call.
 */
@Composable
@Suppress("LongParameterList") // mirrors the VM surface the state+callbacks seam hoisted
internal fun MapBinding(
    mapViewModel: MapViewModel,
    onNavigateToConversation: (destinationHash: String) -> Unit,
    onNavigateToOfflineMaps: () -> Unit,
    onNavigateToRNodeWizardWithParams: (
        frequency: Long?,
        bandwidth: Int?,
        spreadingFactor: Int?,
        codingRate: Int?,
    ) -> Unit,
    focusLatitude: Double? = null,
    focusLongitude: Double? = null,
    focusLabel: String? = null,
    focusInterfaceDetails: FocusInterfaceDetails? = null,
    permissionSheetDismissed: Boolean,
    onPermissionSheetDismissed: () -> Unit,
    permissionCardDismissed: Boolean,
    onPermissionCardDismissed: () -> Unit,
    // Set for a group's map, address to name: only these people are shown, under those names.
    groupMembers: Map<String, String>? = null,
    onTestLink: ((destinationHash: String) -> Unit)? = null,
) {
    val choiceViewModel: MapChoiceViewModel = hiltViewModel()
    val choice by choiceViewModel.choice.collectAsStateWithLifecycle()
    val mapState by mapViewModel.state.collectAsStateWithLifecycle()
    val contacts by mapViewModel.contacts.collectAsStateWithLifecycle()
    val filteredInterfaceMarkers by mapViewModel.filteredInterfaceMarkers.collectAsStateWithLifecycle()
    val pendingFocusContact by mapViewModel.pendingFocusContact.collectAsStateWithLifecycle()
    val mapStylePreference by mapViewModel.mapStylePreference.collectAsStateWithLifecycle()

    val state =
    MapUiState(
        userLocation = mapState.userLocation,
        hasLocationPermission = mapState.hasLocationPermission,
        contactMarkers =
            if (groupMembers == null) {
                mapState.contactMarkers
            } else {
                // A member who is not a contact still shows under the name the group knows.
                mapState.contactMarkers.mapNotNull { marker ->
                    groupMembers[marker.destinationHash.lowercase()]?.let { name ->
                        if (name.isEmpty()) marker else marker.copy(displayName = UiMessage.Raw(name))
                    }
                }
            },
        isLoading = mapState.isLoading,
        contactMarkersReady = mapState.contactMarkersReady,
        isSharing = mapState.isSharing,
        activeSessions = mapState.activeSessions,
        mapStyleResult = mapState.mapStyleResult,
        collectorAddress = mapState.collectorAddress,
        isTelemetrySendEnabled = mapState.isTelemetrySendEnabled,
        isTelemetryRequestEnabled = mapState.isTelemetryRequestEnabled,
        isSendingTelemetry = mapState.isSendingTelemetry,
        isRequestingTelemetry = mapState.isRequestingTelemetry,
        mapMarkerDeclutterEnabled = mapState.mapMarkerDeclutterEnabled,
        defaultRegionCenter = mapState.defaultRegionCenter,
        defaultRegionLoaded = mapState.defaultRegionLoaded,
        lastCameraPosition = mapState.lastCameraPosition,
        interfaceMarkers = if (groupMembers == null) mapState.interfaceMarkers else emptyList(),
        interfaceFilterEnabled = mapState.interfaceFilterEnabled,
        contacts = contacts,
        filteredInterfaceMarkers = if (groupMembers == null) filteredInterfaceMarkers else emptyList(),
        pendingFocusContact = pendingFocusContact,
        mapStylePreference = mapStylePreference,
    )
    val actions =
    MapActions(
        setPollingOwnerResumed = mapViewModel::setPollingOwnerResumed,
        onPermissionResult = mapViewModel::onPermissionResult,
        updateUserLocation = mapViewModel::updateUserLocation,
        refreshDefaultRegion = mapViewModel::refreshDefaultRegion,
        saveCameraPosition = { latitude, longitude, zoom ->
            if (groupMembers == null) mapViewModel.saveCameraPosition(latitude, longitude, zoom)
        },
        clearCameraPosition = mapViewModel::clearCameraPosition,
        consumePendingFocus = mapViewModel::consumePendingFocus,
        startSharing = mapViewModel::startSharing,
        stopSharing = { mapViewModel.stopSharing() },
        sendTelemetryNow = mapViewModel::sendTelemetryNow,
        requestTelemetryNow = mapViewModel::requestTelemetryNow,
        deleteMarker = mapViewModel::deleteMarker,
        enableHttp = mapViewModel::enableHttp,
        dismissPermissionCard = mapViewModel::dismissPermissionCard,
        dismissLocationPermissionSheet = mapViewModel::dismissLocationPermissionSheet,
        toggleInterfaceFilter = mapViewModel::toggleInterfaceFilter,
        setMapStylePreference = mapViewModel::setMapStylePreference,
    )

    // Null while the setting loads. Showing one exact place still uses Columba's own map.
    val wardrive = choice ?: return
    if (wardrive.showWardrive && focusLatitude == null) {
        WardriveMapScreen(
            state = state,
            actions = actions,
            locationSharingMessage = mapViewModel.locationSharingMessage,
            onNavigateToConversation = onNavigateToConversation,
            onTestLink = onTestLink,
        )
        return
    }

    MapScreen(
        state = state,
        actions = actions,
        onNavigateToConversation = onNavigateToConversation,
        onTestLink = onTestLink,
        onNavigateToOfflineMaps = onNavigateToOfflineMaps,
        onNavigateToRNodeWizardWithParams = onNavigateToRNodeWizardWithParams,
        focusLatitude = focusLatitude,
        focusLongitude = focusLongitude,
        focusLabel = focusLabel,
        focusInterfaceDetails = focusInterfaceDetails,
        permissionSheetDismissed = permissionSheetDismissed,
        onPermissionSheetDismissed = onPermissionSheetDismissed,
        permissionCardDismissed = permissionCardDismissed,
        onPermissionCardDismissed = onPermissionCardDismissed,
        locationSharingMessage = mapViewModel.locationSharingMessage,
        groupView = groupMembers != null,
    )
}
