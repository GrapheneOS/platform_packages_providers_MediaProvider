/*
 * Copyright 2024 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package com.android.photopicker.core.events

import android.media.ApplicationMediaCapabilities
import android.media.MediaFeature
import android.os.Build
import android.provider.MediaStore
import android.util.Log
import android.widget.photopicker.PhotoPickerSelectionParams
import android.widget.photopicker.PhotoPickerUiCustomizationParams
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.PrefetchResultKey
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.theme.AccentColorHelper
import com.android.photopicker.core.user.UserMonitor
import com.android.photopicker.core.user.UserProfile
import com.android.photopicker.data.DataService
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.extensions.getUserProfilesVisibleToPhotopicker
import com.android.photopicker.features.highlightmediaresults.model.HighlightQuery
import com.android.photopicker.features.highlightmediaresults.model.QueryResultsHighlightType
import com.android.photopicker.features.search.SearchFeature
import com.android.photopicker.features.search.model.GlobalSearchState
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/** Dispatches an event to log all details with which the photopicker launched */
fun dispatchReportPhotopickerApiInfoEvent(
    coroutineScope: CoroutineScope,
    lazyEvents: Lazy<Events>,
    photopickerConfiguration: PhotopickerConfiguration,
    pickerIntentAction: Telemetry.PickerIntentAction =
        Telemetry.PickerIntentAction.UNSET_PICKER_INTENT_ACTION,
    lazyFeatureManager: Lazy<FeatureManager>,
) {
    val dispatcherToken = FeatureToken.CORE.token
    val sessionId = photopickerConfiguration.sessionId
    // We always launch the picker in collapsed state. We track the state change as UI event.
    val pickerSize = Telemetry.PickerSize.COLLAPSED
    val mediaFilter = getTelemetryMediaType(photopickerConfiguration.mimeTypes)
    val maxPickedItemsCount = photopickerConfiguration.selectionLimit
    val selectedTab =
        when (photopickerConfiguration.startDestination) {
            PhotopickerDestinations.PHOTO_GRID -> Telemetry.SelectedTab.PHOTOS
            PhotopickerDestinations.CATEGORY_GRID -> Telemetry.SelectedTab.ALBUMS
            else -> Telemetry.SelectedTab.UNSET_SELECTED_TAB
        }
    val selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM
    val isOrderedSelectionSet = photopickerConfiguration.pickImagesInOrder
    // TODO(b/376822503): Creating a new instance of AccentColorHelper() to check color seems
    //  unnecessary. Fix later
    val isAccentColorSet =
        AccentColorHelper(inputColor = photopickerConfiguration.accentColor ?: -1)
            .isValidAccentColorSet()
    val isDefaultTabSet =
        photopickerConfiguration.startDestination != PhotopickerDestinations.DEFAULT
    val isCloudSearchEnabled = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
    // TODO(b/376822503): Update when search is added
    val isLocalSearchEnabled = false
    val isTranscodingRequested: Boolean =
        photopickerConfiguration.callingPackageMediaCapabilities != null
    val highlightQuery =
        if (
            photopickerConfiguration.highlightQueryResultsParams.queryResultsHighlightType !=
                QueryResultsHighlightType.UNSET_HIGHLIGHT_TYPE
        ) {
            when (photopickerConfiguration.highlightQueryResultsParams.queryResultsHighlightQuery) {
                is HighlightQuery.Search -> Telemetry.HighlightQuery.QUERY_SEARCH
                is HighlightQuery.Album -> Telemetry.HighlightQuery.QUERY_ALBUM
            }
        } else {
            Telemetry.HighlightQuery.QUERY_UNSET
        }

    val thumbnailAspectRatio =
        getThumbnailAspectRatioTelemetry(photopickerConfiguration.uiCustomizationParams)

    val isLocationMetadataRequested = photopickerConfiguration.locationMetadataAccessRequested

    val selectionParams = photopickerConfiguration.selectionParams

    val isSelectionBarVisibleInExpandedModeInEmbedded =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            photopickerConfiguration.getSelectionBarVisibilityInExpanded()
        } else {
            true
        }

    coroutineScope.launch {
        val eventBus = lazyEvents.get()
        eventBus.dispatch(
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = dispatcherToken,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = pickerSize,
                mediaFilter = mediaFilter,
                maxPickedItemsCount = maxPickedItemsCount,
                selectedTab = selectedTab,
                selectedAlbum = selectedAlbum,
                isOrderedSelectionSet = isOrderedSelectionSet,
                isAccentColorSet = isAccentColorSet,
                isDefaultTabSet = isDefaultTabSet,
                isCloudSearchEnabled = isCloudSearchEnabled,
                isLocalSearchEnabled = isLocalSearchEnabled,
                isTranscodingRequested = isTranscodingRequested,
                highlightQuery = highlightQuery,
                thumbnailAspectRatio = thumbnailAspectRatio,
                isCollapsedModeScrollingEnabledInEmbedded =
                    photopickerConfiguration.embeddedCollapsedModeScrollingEnabled,
                isSelectionBarVisibleInExpandedModeInEmbedded =
                    isSelectionBarVisibleInExpandedModeInEmbedded,
                isLocationMetadataRequested = isLocationMetadataRequested,
            )
        )
        if (selectionParams != null) {
            eventBus.dispatch(
                Event.ReportPhotopickerSelectionParams(
                    dispatcherToken = dispatcherToken,
                    sessionId = sessionId,
                    maxMediaItemSizeInBytes = selectionParams.maxMediaItemSizeInBytes,
                    maxVideoDurationNanos = selectionParams.maxVideoDurationNanos,
                    minVideoDurationNanos = selectionParams.minVideoDurationNanos,
                    maxMediaItemResolutionInPixels = selectionParams.maxMediaItemResolutionInPixels,
                    minMediaItemResolutionInPixels = selectionParams.minMediaItemResolutionInPixels,
                    mimeTypes = getTelemetryMediaType(selectionParams.mimeTypes),
                    maxSelectionBatchSizeInBytes = selectionParams.maxSelectionBatchSizeInBytes,
                )
            )
        }
    }
}

/** Helper to convert a list of mime types to a summarized [Telemetry.MediaType] enum */
private fun getTelemetryMediaType(mimeTypes: List<String>): Telemetry.MediaType {
    if (mimeTypes.isEmpty()) return Telemetry.MediaType.UNSET_MEDIA_TYPE

    if (mimeTypes.size == 1 && mimeTypes.first().contains("gif")) {
        return Telemetry.MediaType.GIF
    }

    val hasImages = mimeTypes.any { it.startsWith("image/") }
    val hasVideos = mimeTypes.any { it.startsWith("video/") }

    return when {
        hasImages && hasVideos -> Telemetry.MediaType.PHOTO_VIDEO
        hasImages -> Telemetry.MediaType.PHOTO
        hasVideos -> Telemetry.MediaType.VIDEO
        else -> Telemetry.MediaType.OTHER
    }
}

/**
 * Helper method to ascertain the thumbnail aspect ratio for logging from
 * [Telemetry.ThumbnailAspectRatio]
 */
private fun getThumbnailAspectRatioTelemetry(
    uiCustomizationParams: PhotoPickerUiCustomizationParams?
): Telemetry.ThumbnailAspectRatio {
    if (uiCustomizationParams == null) {
        return Telemetry.ThumbnailAspectRatio.UNSET
    }
    when (uiCustomizationParams.aspectRatio) {
        PhotoPickerUiCustomizationParams.ASPECT_RATIO_SQUARE_1_1 ->
            return Telemetry.ThumbnailAspectRatio.SQUARE_1_1
        PhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16 ->
            return Telemetry.ThumbnailAspectRatio.PORTRAIT_9_16
        PhotoPickerUiCustomizationParams.ASPECT_RATIO_UNDEFINED ->
            return Telemetry.ThumbnailAspectRatio.UNSET
        else -> return Telemetry.ThumbnailAspectRatio.UNKNOWN
    }
}

private val PhotoPickerSelectionParams.maxVideoDurationNanos: Long
    get() = this.maxVideoDuration?.toNanos() ?: -1L

private val PhotoPickerSelectionParams.minVideoDurationNanos: Long
    get() = this.minVideoDuration?.toNanos() ?: -1L

/** Dispatches an event to log App transcoding media capabilities if advertised by the app */
fun dispatchReportPickerAppMediaCapabilities(
    coroutineScope: CoroutineScope,
    lazyEvents: Lazy<Events>,
    photopickerConfiguration: PhotopickerConfiguration,
) {
    val dispatcherToken = FeatureToken.CORE.token
    val sessionId = photopickerConfiguration.sessionId
    val appMediaCapabilities: ApplicationMediaCapabilities? =
        photopickerConfiguration.callingPackageMediaCapabilities
    if (appMediaCapabilities != null) {
        with(appMediaCapabilities) {
            val supportedHdrTypes: IntArray = getEnumsForTypes(true, getSupportedHdrTypes())
            val unsupportedHdrTypes: IntArray = getEnumsForTypes(false, getUnsupportedHdrTypes())
            coroutineScope.launch {
                lazyEvents
                    .get()
                    .dispatch(
                        Event.ReportPickerAppMediaCapabilities(
                            dispatcherToken = dispatcherToken,
                            sessionId = sessionId,
                            supportedHdrTypes = supportedHdrTypes,
                            unsupportedHdrTypes = unsupportedHdrTypes,
                        )
                    )
            }
        }
    }
}

/** Dispatches an event to log Search bar status */
@OptIn(ExperimentalCoroutinesApi::class)
fun dispatchReportPickerSearchBarStatus(
    coroutineScope: CoroutineScope,
    lazyEvents: Lazy<Events>,
    photopickerConfiguration: PhotopickerConfiguration,
    lazyFeatureManager: Lazy<FeatureManager>,
) {
    val dispatcherToken = FeatureToken.CORE.token
    val sessionId = photopickerConfiguration.sessionId
    val searchStatus: Any? =
        try {
            lazyFeatureManager
                .get()
                .deferredPrefetchResult[PrefetchResultKey.SEARCH_STATE]
                ?.getCompleted()
        } catch (exception: IllegalStateException) {
            Log.e("PickerDispatchers", "Exception while getting search state " + exception)
            null
        }
    if (searchStatus != null && searchStatus is GlobalSearchState) {
        coroutineScope.launch {
            lazyEvents
                .get()
                .dispatch(
                    Event.ReportSearchBarStatus(
                        dispatcherToken = dispatcherToken,
                        sessionId = sessionId,
                        searchStatus =
                            when (searchStatus) {
                                GlobalSearchState.UNKNOWN -> Telemetry.SearchBarState.UNKNOWN
                                GlobalSearchState.ENABLED -> Telemetry.SearchBarState.ENABLED
                                GlobalSearchState.ENABLED_IN_OTHER_PROFILES_ONLY ->
                                    Telemetry.SearchBarState.ENABLED_IN_OTHER_PROFILES
                                GlobalSearchState.DISABLED -> Telemetry.SearchBarState.DISABLED
                            },
                    )
                )
        }
    }
}

private fun getEnumsForTypes(supported: Boolean, hdrTypesList: List<String>): IntArray {
    var array: MutableList<Int> = mutableListOf()
    for (type in hdrTypesList) {
        when (type) {
            MediaFeature.HdrType.DOLBY_VISION -> {
                if (supported) array.add(Telemetry.HdrTypes.DOLBY_SUPPORTED.type)
                else array.add(Telemetry.HdrTypes.DOLBY_UNSUPPORTED.type)
            }
            MediaFeature.HdrType.HDR10 -> {
                if (supported) array.add(Telemetry.HdrTypes.HDR10_SUPPORTED.type)
                else array.add(Telemetry.HdrTypes.HDR10_UNSUPPORTED.type)
            }
            MediaFeature.HdrType.HDR10_PLUS -> {
                if (supported) array.add(Telemetry.HdrTypes.HDR10PLUS_SUPPORTED.type)
                else array.add(Telemetry.HdrTypes.HDR10PLUS_UNSUPPORTED.type)
            }
            MediaFeature.HdrType.HLG -> {
                if (supported) array.add(Telemetry.HdrTypes.HLG_SUPPORTED.type)
                else array.add(Telemetry.HdrTypes.HLG_UNSUPPORTED.type)
            }
        }
    }
    return array.toIntArray()
}

/** Dispatches an event to log all the final state details of the picker */
fun dispatchReportPhotopickerSessionInfoEvent(
    coroutineScope: CoroutineScope,
    lazyEvents: Lazy<Events>,
    photopickerConfiguration: PhotopickerConfiguration,
    lazyDataService: Lazy<DataService>,
    lazyUserMonitor: Lazy<UserMonitor>,
    lazyMediaSelection: Lazy<Selection<Media>>,
    pickerStatus: Telemetry.PickerStatus = Telemetry.PickerStatus.UNSET_PICKER_STATUS,
    pickerCloseMethod: Telemetry.PickerCloseMethod =
        Telemetry.PickerCloseMethod.UNSET_PICKER_CLOSE_METHOD,
    locationButtonInitialState: Telemetry.LocationSharingState =
        Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNSPECIFIED,
    locationButtonFinalState: Telemetry.LocationSharingState =
        Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNSPECIFIED,
) {
    val dispatcherToken = FeatureToken.CORE.token
    val sessionId = photopickerConfiguration.sessionId
    val packageUid = photopickerConfiguration.callingPackageUid ?: -1
    val pickerSelection =
        if (photopickerConfiguration.selectionLimit == 1) {
            Telemetry.PickerSelection.SINGLE
        } else {
            Telemetry.PickerSelection.MULTIPLE
        }
    val cloudProviderUid =
        lazyDataService
            .get()
            .availableProviders
            .value
            .firstOrNull { provider -> provider.mediaSource == MediaSource.REMOTE }
            ?.uid ?: -1
    val userProfile =
        when (lazyUserMonitor.get().userStatus.value.activeUserProfile.profileType) {
            UserProfile.ProfileType.PRIMARY -> Telemetry.UserProfile.PERSONAL
            UserProfile.ProfileType.MANAGED -> Telemetry.UserProfile.WORK
            else -> Telemetry.UserProfile.UNKNOWN
        }
    val pickedMediaItemsSet = lazyMediaSelection.get().flow.value
    val pickedItemsCount = pickedMediaItemsSet.size
    val pickedItemsSize = pickedMediaItemsSet.sumOf { it.sizeInBytes.toInt() }
    val pickerMode =
        when {
            photopickerConfiguration.action == MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP ->
                Telemetry.PickerMode.PERMISSION_MODE_PICKER
            photopickerConfiguration.runtimeEnv == PhotopickerRuntimeEnv.ACTIVITY ->
                Telemetry.PickerMode.REGULAR_PICKER
            photopickerConfiguration.runtimeEnv == PhotopickerRuntimeEnv.EMBEDDED ->
                Telemetry.PickerMode.EMBEDDED_PICKER
            else -> Telemetry.PickerMode.UNSET_PICKER_MODE
        }

    coroutineScope.launch {
        val profileSwitchButtonVisible =
            lazyUserMonitor.get().userStatus.getUserProfilesVisibleToPhotopicker().first().size > 1
        lazyEvents
            .get()
            .dispatch(
                Event.ReportPhotopickerSessionInfo(
                    dispatcherToken = dispatcherToken,
                    sessionId = sessionId,
                    packageUid = packageUid,
                    pickerSelection = pickerSelection,
                    cloudProviderUid = cloudProviderUid,
                    userProfile = userProfile,
                    pickerStatus = pickerStatus,
                    pickedItemsCount = pickedItemsCount,
                    pickedItemsSize = pickedItemsSize,
                    profileSwitchButtonVisible = profileSwitchButtonVisible,
                    pickerMode = pickerMode,
                    pickerCloseMethod = pickerCloseMethod,
                    locationButtonInitialState = locationButtonInitialState,
                    locationButtonFinalState = locationButtonFinalState,
                )
            )
    }
}

/** Dispatches an event to log media item status as selected / unselected */
fun dispatchReportPhotopickerMediaItemStatusEvent(
    coroutineScope: CoroutineScope,
    lazyEvents: Lazy<Events>,
    photopickerConfiguration: PhotopickerConfiguration,
    mediaItem: Media,
    mediaStatus: Telemetry.MediaStatus,
    pickerSize: Telemetry.PickerSize = Telemetry.PickerSize.UNSET_PICKER_SIZE,
) {
    val dispatcherToken = FeatureToken.CORE.token
    val sessionId = photopickerConfiguration.sessionId
    val selectionSource = mediaItem.selectionSource ?: Telemetry.MediaLocation.UNSET_MEDIA_LOCATION
    val itemPosition = mediaItem.index ?: -1
    val selectedAlbum = mediaItem.mediaItemAlbum
    val mimeType = mediaItem.mimeType
    // TODO(b/376822503): find live photo format
    val mediaType =
        if (mimeType.startsWith("image/")) {
            if (mimeType.contains("gif")) {
                Telemetry.MediaType.GIF
            } else {
                Telemetry.MediaType.PHOTO
            }
        } else if (mimeType.startsWith("video/")) {
            Telemetry.MediaType.VIDEO
        } else {
            Telemetry.MediaType.OTHER
        }
    val cloudOnly = mediaItem.mediaSource == MediaSource.REMOTE
    coroutineScope.launch {
        lazyEvents
            .get()
            .dispatch(
                Event.ReportPhotopickerMediaItemStatus(
                    dispatcherToken = dispatcherToken,
                    sessionId = sessionId,
                    mediaStatus = mediaStatus,
                    selectionSource = selectionSource,
                    itemPosition = itemPosition,
                    selectedAlbum = selectedAlbum,
                    mediaType = mediaType,
                    cloudOnly = cloudOnly,
                    pickerSize = pickerSize,
                )
            )
    }
}

/**
 * Dispatches an event to log the expansion state change event in picker. If [isExpanded], logs
 * [Telemetry.UiEvent.EXPAND_PICKER], else logs [Telemetry.UiEvent.COLLAPSE_PICKER].
 */
fun dispatchPhotopickerExpansionStateChangedEvent(
    coroutineScope: CoroutineScope,
    lazyEvents: Lazy<Events>,
    photopickerConfiguration: PhotopickerConfiguration,
    isExpanded: Boolean,
) {
    val dispatcherToken = FeatureToken.CORE.token
    val sessionId = photopickerConfiguration.sessionId
    val packageUid = photopickerConfiguration.callingPackageUid ?: -1
    val uiEvent =
        if (isExpanded) Telemetry.UiEvent.EXPAND_PICKER else Telemetry.UiEvent.COLLAPSE_PICKER
    coroutineScope.launch {
        lazyEvents
            .get()
            .dispatch(
                Event.LogPhotopickerUIEvent(
                    dispatcherToken = dispatcherToken,
                    sessionId = sessionId,
                    packageUid = packageUid,
                    uiEvent = uiEvent,
                )
            )
    }
}
