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

package com.android.photopicker.tests.core.events

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.content.pm.UserProperties
import android.media.ApplicationMediaCapabilities
import android.media.MediaFeature.HdrType
import android.net.Uri
import android.os.Build
import android.os.Parcel
import android.os.UserHandle
import android.os.UserManager
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import android.widget.photopicker.EmbeddedPhotoPickerUiCustomizationParams
import android.widget.photopicker.PhotoPickerSelectionParams
import android.widget.photopicker.PhotoPickerUiCustomizationParams
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.filters.SmallTest
import androidx.test.platform.app.InstrumentationRegistry
import com.android.modules.utils.build.SdkLevel
import com.android.photopicker.R
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.events.dispatchPhotopickerExpansionStateChangedEvent
import com.android.photopicker.core.events.dispatchReportPhotopickerApiInfoEvent
import com.android.photopicker.core.events.dispatchReportPhotopickerMediaItemStatusEvent
import com.android.photopicker.core.events.dispatchReportPhotopickerSessionInfoEvent
import com.android.photopicker.core.events.dispatchReportPickerAppMediaCapabilities
import com.android.photopicker.core.events.dispatchReportPickerSearchBarStatus
import com.android.photopicker.core.events.generatePickerSessionId
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.selection.SelectionImpl
import com.android.photopicker.core.user.UserMonitor
import com.android.photopicker.data.DataService
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.features.highlightmediaresults.model.HighlightAlbum
import com.android.photopicker.features.highlightmediaresults.model.HighlightQuery
import com.android.photopicker.features.highlightmediaresults.model.HighlightQueryResultsParams
import com.android.photopicker.features.highlightmediaresults.model.QueryResultsHighlightType
import com.android.photopicker.features.search.SearchFeature
import com.android.photopicker.util.test.mockSystemService
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertThat
import dagger.Lazy
import java.time.Duration
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.mock

/** Unit tests for the telemetry event dispatchers */
@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class DispatchersTest {
    @get:Rule var setFlagsRule = SetFlagsRule()
    private val sessionId = generatePickerSessionId()
    private val packageUid = 12345

    private val photopickerConfiguration =
        TestPhotopickerConfiguration.build {
            action(value = "")
            sessionId(value = sessionId)
            callingPackageUid(value = packageUid)
            runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
            mimeTypes(arrayListOf("image/jpeg"))
        }
    private val mediaItemAlbum =
        Group.Album(
            id = "",
            pickerId = 0L,
            authority = "",
            dateTakenMillisLong = 0L,
            displayName = "",
            coverUri = Uri.EMPTY,
            coverMediaSource = MediaSource.LOCAL,
        )
    private val mediaItem =
        Media.Image(
            mediaId = "",
            pickerId = 0L,
            index = 9999,
            authority = "",
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri = Uri.EMPTY,
            glideLoadableUri = Uri.EMPTY,
            dateTakenMillisLong = 0L,
            sizeInBytes = 0,
            mimeType = "image/jpeg",
            standardMimeTypeExtension = 0,
            width = 512,
            height = 512,
            selectionSource = Telemetry.MediaLocation.MAIN_GRID,
            mediaItemAlbum = mediaItemAlbum,
        )

    private val lazyDataService: Lazy<DataService> = Lazy { TestDataServiceImpl() }

    private lateinit var lazyEvents: Lazy<Events>
    private lateinit var eventsDispatched: MutableList<Event>
    private lateinit var lazyUserMonitor: Lazy<UserMonitor>
    private lateinit var lazyMediaSelection: Lazy<Selection<Media>>
    private lateinit var lazyFeatureManager: Lazy<FeatureManager>

    private fun setup(testScope: TestScope) {
        val backgroundScope = testScope.backgroundScope
        val testScheduler = testScope.testScheduler

        val photopickerConfigurationStateFlow =
            provideTestConfigurationFlow(
                scope = backgroundScope,
                defaultConfiguration = photopickerConfiguration,
            )
        val featureManager =
            FeatureManager(
                configuration = photopickerConfigurationStateFlow,
                scope = backgroundScope,
                prefetchDataService = TestPrefetchDataService(),
            )
        lazyFeatureManager = Lazy { featureManager }

        val events =
            Events(
                scope = backgroundScope,
                configuration = photopickerConfigurationStateFlow,
                featureManager = featureManager,
            )
        lazyEvents = Lazy { events }

        eventsDispatched = mutableListOf()
        backgroundScope.launch { events.flow.toList(eventsDispatched) }

        val mockContext = mock(Context::class.java)

        val mockUserManager = mock(UserManager::class.java)
        mockSystemService(mockContext, UserManager::class.java) { mockUserManager }

        if (SdkLevel.isAtLeastV()) {
            whenever(
                mockUserManager.getUserProperties(any(UserHandle::class.java))
            ) @JvmSerializableLambda { UserProperties.Builder().build() }
            whenever(mockUserManager.getUserBadge()) {
                InstrumentationRegistry.getInstrumentation()
                    .context
                    .resources
                    .getDrawable(R.drawable.android, /* theme= */ null)
            }
            whenever(mockUserManager.getProfileLabel()) { "label" }
        }

        whenever(mockContext.packageManager) { mock(PackageManager::class.java) }
        whenever(mockContext.packageName) { "" }
        whenever(mockContext.contentResolver) { mock(ContentResolver::class.java) }
        whenever(mockContext.createPackageContextAsUser(any(), anyInt(), any())) { mockContext }
        whenever(mockContext.createContextAsUser(any(UserHandle::class.java), anyInt())) {
            mockContext
        }

        // Get primaryUserHandle: UserHandle
        val parcel1 = Parcel.obtain()
        parcel1.writeInt(/* primary user id */ 0)
        parcel1.setDataPosition(0)
        val primaryUserHandle = UserHandle(parcel1)
        parcel1.recycle()

        val userMonitor =
            UserMonitor(
                context = mockContext,
                configuration = photopickerConfigurationStateFlow,
                scope = backgroundScope,
                dispatcher = StandardTestDispatcher(testScheduler),
                processOwnerUserHandle = primaryUserHandle,
            )
        lazyUserMonitor = Lazy { userMonitor }

        val selection =
            SelectionImpl(
                scope = backgroundScope,
                configuration = photopickerConfigurationStateFlow,
                preSelectedMedia = lazyDataService.get().preSelectionMediaData,
            )
        lazyMediaSelection = Lazy { selection }
    }

    @Test
    fun testDispatchPhotopickerExpansionStateChangedEvent_isExpanded() = runTest {
        // Setup
        setup(testScope = this)

        val expectedEvent =
            Event.LogPhotopickerUIEvent(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                packageUid = packageUid,
                uiEvent = Telemetry.UiEvent.EXPAND_PICKER,
            )

        // Action
        dispatchPhotopickerExpansionStateChangedEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            isExpanded = true,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    fun testDispatchPhotopickerExpansionStateChangedEvent_isCollapsed() = runTest {
        // Setup
        setup(testScope = this)

        val expectedEvent =
            Event.LogPhotopickerUIEvent(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                packageUid = packageUid,
                uiEvent = Telemetry.UiEvent.COLLAPSE_PICKER,
            )

        // Action
        dispatchPhotopickerExpansionStateChangedEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            isExpanded = false,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    fun testDispatchReportPhotopickerMediaItemStatusEvent_selected() = runTest {
        // Setup
        setup(testScope = this)

        val expectedEvent =
            Event.ReportPhotopickerMediaItemStatus(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                mediaStatus = Telemetry.MediaStatus.SELECTED,
                selectionSource = Telemetry.MediaLocation.MAIN_GRID,
                itemPosition = 9999,
                selectedAlbum = mediaItemAlbum,
                mediaType = Telemetry.MediaType.PHOTO,
                cloudOnly = false,
                pickerSize = Telemetry.PickerSize.UNSET_PICKER_SIZE,
            )

        // Action
        dispatchReportPhotopickerMediaItemStatusEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            mediaItem = mediaItem,
            mediaStatus = Telemetry.MediaStatus.SELECTED,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    fun testDispatchReportPhotopickerMediaItemStatusEvent_unselected() = runTest {
        // Setup
        setup(testScope = this)

        val expectedEvent =
            Event.ReportPhotopickerMediaItemStatus(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                mediaStatus = Telemetry.MediaStatus.UNSELECTED,
                selectionSource = Telemetry.MediaLocation.MAIN_GRID,
                itemPosition = 9999,
                selectedAlbum = mediaItemAlbum,
                mediaType = Telemetry.MediaType.PHOTO,
                cloudOnly = false,
                pickerSize = Telemetry.PickerSize.UNSET_PICKER_SIZE,
            )

        // Action
        dispatchReportPhotopickerMediaItemStatusEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            mediaItem = mediaItem,
            mediaStatus = Telemetry.MediaStatus.UNSELECTED,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    fun testDispatchReportPhotopickerSessionInfoEvent() = runTest {
        // Setup
        setup(testScope = this)

        val pickerStatus = Telemetry.PickerStatus.OPENED
        val pickerCloseMethod = Telemetry.PickerCloseMethod.SWIPE_DOWN

        val expectedEvent =
            Event.ReportPhotopickerSessionInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                packageUid = packageUid,
                pickerSelection = Telemetry.PickerSelection.SINGLE,
                cloudProviderUid = -1,
                userProfile = Telemetry.UserProfile.PERSONAL,
                pickerStatus = pickerStatus,
                pickedItemsCount = 0,
                pickedItemsSize = 0,
                profileSwitchButtonVisible = false,
                pickerMode = Telemetry.PickerMode.EMBEDDED_PICKER,
                pickerCloseMethod = pickerCloseMethod,
                locationButtonInitialState =
                    Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNSPECIFIED,
                locationButtonFinalState =
                    Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNSPECIFIED,
            )

        // Action
        dispatchReportPhotopickerSessionInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            lazyDataService = lazyDataService,
            lazyUserMonitor = lazyUserMonitor,
            lazyMediaSelection = lazyMediaSelection,
            pickerStatus = pickerStatus,
            pickerCloseMethod = pickerCloseMethod,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    fun testDispatchReportPhotopickerSessionInfoEvent_withLocationSharingState() = runTest {
        // Setup
        setup(testScope = this)

        val pickerStatus = Telemetry.PickerStatus.OPENED
        val pickerCloseMethod = Telemetry.PickerCloseMethod.SWIPE_DOWN
        val initialLocationState = Telemetry.LocationSharingState.LOCATION_SHARING_STATE_NO_STATE
        val finalLocationState = Telemetry.LocationSharingState.LOCATION_SHARING_STATE_OFF

        val expectedEvent =
            Event.ReportPhotopickerSessionInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                packageUid = packageUid,
                pickerSelection = Telemetry.PickerSelection.SINGLE,
                cloudProviderUid = -1,
                userProfile = Telemetry.UserProfile.PERSONAL,
                pickerStatus = pickerStatus,
                pickedItemsCount = 0,
                pickedItemsSize = 0,
                profileSwitchButtonVisible = false,
                pickerMode = Telemetry.PickerMode.EMBEDDED_PICKER,
                pickerCloseMethod = pickerCloseMethod,
                locationButtonInitialState = initialLocationState,
                locationButtonFinalState = finalLocationState,
            )

        // Action
        dispatchReportPhotopickerSessionInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            lazyDataService = lazyDataService,
            lazyUserMonitor = lazyUserMonitor,
            lazyMediaSelection = lazyMediaSelection,
            pickerStatus = pickerStatus,
            pickerCloseMethod = pickerCloseMethod,
            locationButtonInitialState = initialLocationState,
            locationButtonFinalState = finalLocationState,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithPhotoMimeType() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("image/jpg")
        val telemetryMimeTypeMapping = Telemetry.MediaType.PHOTO

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.mediaFilter).isEqualTo(telemetryMimeTypeMapping)
    }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithLocationMetadataRequestedForActionPickImages() =
        runTest {
            // Setup
            setup(testScope = this)

            val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
            val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
            val photopickerConfiguration =
                TestPhotopickerConfiguration.build {
                    action(value = MediaStore.ACTION_PICK_IMAGES)
                    sessionId(value = sessionId)
                    callingPackageUid(value = packageUid)
                    runtimeEnv(value = PhotopickerRuntimeEnv.ACTIVITY)
                    locationMetadataAccessRequested(value = true)
                }

            val expectedEvent =
                Event.ReportPhotopickerApiInfo(
                    dispatcherToken = FeatureToken.CORE.token,
                    sessionId = sessionId,
                    pickerIntentAction = pickerIntentAction,
                    pickerSize = Telemetry.PickerSize.COLLAPSED,
                    mediaFilter = Telemetry.MediaType.PHOTO_VIDEO, // Default
                    maxPickedItemsCount = 1,
                    selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                    selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                    isOrderedSelectionSet = false,
                    isAccentColorSet = false,
                    isDefaultTabSet = false,
                    isCloudSearchEnabled = cloudSearch,
                    isLocalSearchEnabled = false,
                    isTranscodingRequested = false,
                    highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                    thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                    isCollapsedModeScrollingEnabledInEmbedded = false,
                    isSelectionBarVisibleInExpandedModeInEmbedded = true,
                    isLocationMetadataRequested = true,
                )

            // Action
            dispatchReportPhotopickerApiInfoEvent(
                coroutineScope = backgroundScope,
                lazyEvents = lazyEvents,
                photopickerConfiguration = photopickerConfiguration,
                pickerIntentAction = pickerIntentAction,
                lazyFeatureManager = lazyFeatureManager,
            )
            advanceTimeBy(delayTimeMillis = 50)

            // Assert
            assertEventDispatched(expectedEvent)
        }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithLocationMetadataRequestedForEmbedded() =
        runTest {
            // Setup
            setup(testScope = this)

            val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
            val photopickerConfiguration =
                TestPhotopickerConfiguration.build {
                    action(value = "")
                    sessionId(value = sessionId)
                    callingPackageUid(value = packageUid)
                    runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                    locationMetadataAccessRequested(value = true)
                }

            val expectedEvent =
                Event.ReportPhotopickerApiInfo(
                    dispatcherToken = FeatureToken.CORE.token,
                    sessionId = sessionId,
                    pickerIntentAction = Telemetry.PickerIntentAction.UNSET_PICKER_INTENT_ACTION,
                    pickerSize = Telemetry.PickerSize.COLLAPSED,
                    mediaFilter = Telemetry.MediaType.PHOTO_VIDEO, // Default
                    maxPickedItemsCount = 1,
                    selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                    selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                    isOrderedSelectionSet = false,
                    isAccentColorSet = false,
                    isDefaultTabSet = false,
                    isCloudSearchEnabled = cloudSearch,
                    isLocalSearchEnabled = false,
                    isTranscodingRequested = false,
                    highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                    thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                    isCollapsedModeScrollingEnabledInEmbedded = false,
                    isSelectionBarVisibleInExpandedModeInEmbedded = true,
                    isLocationMetadataRequested = true,
                )

            // Action
            dispatchReportPhotopickerApiInfoEvent(
                coroutineScope = backgroundScope,
                lazyEvents = lazyEvents,
                photopickerConfiguration = photopickerConfiguration,
                // Do not pass pickerIntentAction to simulate embedded default
                lazyFeatureManager = lazyFeatureManager,
            )
            advanceTimeBy(delayTimeMillis = 50)

            // Assert
            assertEventDispatched(expectedEvent)
        }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithVideoMimeType() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("video/jpg")
        val telemetryMimeTypeMapping = Telemetry.MediaType.VIDEO

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.mediaFilter).isEqualTo(telemetryMimeTypeMapping)
    }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithBothPhotoAndVideoMimeType() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("image/jpg", "video/mp4")
        val telemetryMimeTypeMapping = Telemetry.MediaType.PHOTO_VIDEO

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.mediaFilter).isEqualTo(telemetryMimeTypeMapping)
    }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithDefaultPhotoAndVideoMimeType() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("image/*", "video/*")
        val telemetryMimeTypeMapping = Telemetry.MediaType.PHOTO_VIDEO

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.mediaFilter).isEqualTo(telemetryMimeTypeMapping)
    }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
    @Test
    fun testDispatchReportPickerAppMediaCapabilities() = runTest {
        // Setup
        setup(testScope = this)

        val capabilities =
            ApplicationMediaCapabilities.Builder().addUnsupportedHdrType(HdrType.HDR10).build()

        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                appMediaCapabilities(capabilities)
            }

        val expectedEvent =
            Event.ReportPickerAppMediaCapabilities(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                supportedHdrTypes = intArrayOf(),
                unsupportedHdrTypes = intArrayOf(Telemetry.HdrTypes.HDR10_UNSUPPORTED.type),
            )

        // Action
        dispatchReportPickerAppMediaCapabilities(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @EnableFlags(
        Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS,
        Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER,
    )
    fun testDispatchReportPhotopickerApiInfoEventWithSearchQueryHighlight() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("image/jpg")
        val telemetryMimeTypeMapping = Telemetry.MediaType.PHOTO

        val highlightParams =
            HighlightQueryResultsParams(
                queryResultsHighlightType = QueryResultsHighlightType.HIGHLIGHT_MEDIA_SECTION,
                queryResultsHighlightQuery = HighlightQuery.Search("testQuery"),
            )

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
                highlightQueryResultsParams(highlightParams)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_SEARCH,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.highlightQuery).isEqualTo(Telemetry.HighlightQuery.QUERY_SEARCH)
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @EnableFlags(
        Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS,
        Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER,
    )
    fun testDispatchReportPhotopickerApiInfoEventWithAlbumHighlight() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("image/jpg")
        val telemetryMimeTypeMapping = Telemetry.MediaType.PHOTO

        val highlightParams =
            HighlightQueryResultsParams(
                queryResultsHighlightType = QueryResultsHighlightType.HIGHLIGHT_MEDIA_SECTION,
                queryResultsHighlightQuery =
                    HighlightQuery.Album(album = HighlightAlbum.HIGHLIGHT_ALBUM_CAMERA),
            )

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
                highlightQueryResultsParams(highlightParams)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_ALBUM,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.highlightQuery).isEqualTo(Telemetry.HighlightQuery.QUERY_ALBUM)
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @EnableFlags(
        Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS,
        Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER,
    )
    fun testDispatchReportPhotopickerApiInfoEventWithoutHighlight() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypeList = arrayListOf("image/jpg")
        val telemetryMimeTypeMapping = Telemetry.MediaType.PHOTO

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                mimeTypes(mimeTypeList)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = telemetryMimeTypeMapping,
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.highlightQuery).isEqualTo(Telemetry.HighlightQuery.QUERY_UNSET)
    }

    @Test
    fun testReportPickerSearchBarState() = runTest {
        // Setup
        setup(testScope = this)

        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
            }

        val expectedEvent =
            Event.ReportSearchBarStatus(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                searchStatus = Telemetry.SearchBarState.ENABLED,
            )

        // Action
        dispatchReportPickerSearchBarStatus(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_UI_CUSTOMIZATION_PARAMS_API,
        Flags.FLAG_ENABLE_PHOTOPICKER_UI_CUSTOMIZATION_PARAMS_USAGE,
    )
    fun testDispatchReportPhotopickerApiInfoEventWithThumbnailAspectRatio() = runTest {
        // Setup
        setup(testScope = this)

        val uiParams =
            PhotoPickerUiCustomizationParams.Builder()
                .setAspectRatio(PhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16)
                .build()

        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                uiCustomizationParams(uiParams)
            }

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = Telemetry.MediaType.PHOTO_VIDEO, // Default
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.UNSET_SELECTED_TAB,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = false,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.PORTRAIT_9_16,
                isCollapsedModeScrollingEnabledInEmbedded = false,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
        assertThat(expectedEvent.thumbnailAspectRatio)
            .isEqualTo(Telemetry.ThumbnailAspectRatio.PORTRAIT_9_16)
    }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_SELECTION_PARAMS_API,
        Flags.FLAG_ENABLE_PHOTOPICKER_SELECTION_PARAMS_USAGE,
    )
    fun testDispatchReportPhotopickerApiInfoEventWithSelectionParams() = runTest {
        // Setup
        setup(testScope = this)

        val mimeTypes = listOf("image/jpeg", "video/mp4", "image/gif")
        val selectionParams =
            PhotoPickerSelectionParams.Builder()
                .setMaxMediaItemSizeInBytes(5000L)
                .setMaxVideoDuration(Duration.ofSeconds(10))
                .setMinVideoDuration(Duration.ofSeconds(1))
                .setMaxMediaItemResolutionInPixels(4000L)
                .setMinMediaItemResolutionInPixels(1000L)
                .setMimeTypes(mimeTypes)
                .setMaxSelectionBatchSizeInBytes(10000L)
                .build()

        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                selectionParams(selectionParams)
            }

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES

        val expectedSelectionParamsEvent =
            Event.ReportPhotopickerSelectionParams(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                maxMediaItemSizeInBytes = 5000L,
                maxVideoDurationNanos = 10_000_000_000L,
                minVideoDurationNanos = 1_000_000_000L,
                maxMediaItemResolutionInPixels = 4000L,
                minMediaItemResolutionInPixels = 1000L,
                mimeTypes = Telemetry.MediaType.PHOTO_VIDEO,
                maxSelectionBatchSizeInBytes = 10000L,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedSelectionParamsEvent)
    }

    @Test
    fun testDispatchReportPhotopickerApiInfoEventWithEmbeddedV2Params() = runTest {
        // Setup
        setup(testScope = this)

        val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
        val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
        val photopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action(value = "")
                sessionId(value = sessionId)
                callingPackageUid(value = packageUid)
                runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                embeddedCollapsedModeScrollingEnabled(true)
                startDestination(PhotopickerDestinations.CATEGORY_GRID)
            }

        val expectedEvent =
            Event.ReportPhotopickerApiInfo(
                dispatcherToken = FeatureToken.CORE.token,
                sessionId = sessionId,
                pickerIntentAction = pickerIntentAction,
                pickerSize = Telemetry.PickerSize.COLLAPSED,
                mediaFilter = Telemetry.MediaType.PHOTO_VIDEO, // Default
                maxPickedItemsCount = 1,
                selectedTab = Telemetry.SelectedTab.ALBUMS,
                selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                isOrderedSelectionSet = false,
                isAccentColorSet = false,
                isDefaultTabSet = true,
                isCloudSearchEnabled = cloudSearch,
                isLocalSearchEnabled = false,
                isTranscodingRequested = false,
                highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                isCollapsedModeScrollingEnabledInEmbedded = true,
                isSelectionBarVisibleInExpandedModeInEmbedded = true,
                isLocationMetadataRequested = false,
            )

        // Action
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = backgroundScope,
            lazyEvents = lazyEvents,
            photopickerConfiguration = photopickerConfiguration,
            pickerIntentAction = pickerIntentAction,
            lazyFeatureManager = lazyFeatureManager,
        )
        advanceTimeBy(delayTimeMillis = 50)

        // Assert
        assertEventDispatched(expectedEvent)
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun testDispatchReportPhotopickerApiInfoEventWithEmbeddedV2Params_selectionBarHidden() =
        runTest {
            // Setup
            setup(testScope = this)

            val uiParams =
                EmbeddedPhotoPickerUiCustomizationParams.Builder()
                    .setSelectionBarVisibleInExpandedMode(false)
                    .build()

            val pickerIntentAction = Telemetry.PickerIntentAction.ACTION_PICK_IMAGES
            val cloudSearch = lazyFeatureManager.get().isFeatureEnabled(SearchFeature::class.java)
            val photopickerConfiguration =
                TestPhotopickerConfiguration.build {
                    action(value = "")
                    sessionId(value = sessionId)
                    callingPackageUid(value = packageUid)
                    runtimeEnv(value = PhotopickerRuntimeEnv.EMBEDDED)
                    embeddedCollapsedModeScrollingEnabled(true)
                    startDestination(PhotopickerDestinations.CATEGORY_GRID)
                    embeddedUiCustomizationParams(uiParams)
                }

            val expectedEvent =
                Event.ReportPhotopickerApiInfo(
                    dispatcherToken = FeatureToken.CORE.token,
                    sessionId = sessionId,
                    pickerIntentAction = pickerIntentAction,
                    pickerSize = Telemetry.PickerSize.COLLAPSED,
                    mediaFilter = Telemetry.MediaType.PHOTO_VIDEO, // Default
                    maxPickedItemsCount = 1,
                    selectedTab = Telemetry.SelectedTab.ALBUMS,
                    selectedAlbum = Telemetry.SelectedAlbum.UNSET_SELECTED_ALBUM,
                    isOrderedSelectionSet = false,
                    isAccentColorSet = false,
                    isDefaultTabSet = true,
                    isCloudSearchEnabled = cloudSearch,
                    isLocalSearchEnabled = false,
                    isTranscodingRequested = false,
                    highlightQuery = Telemetry.HighlightQuery.QUERY_UNSET,
                    thumbnailAspectRatio = Telemetry.ThumbnailAspectRatio.UNSET,
                    isCollapsedModeScrollingEnabledInEmbedded = true,
                    isSelectionBarVisibleInExpandedModeInEmbedded = false,
                    isLocationMetadataRequested = false,
                )

            // Action
            dispatchReportPhotopickerApiInfoEvent(
                coroutineScope = backgroundScope,
                lazyEvents = lazyEvents,
                photopickerConfiguration = photopickerConfiguration,
                pickerIntentAction = pickerIntentAction,
                lazyFeatureManager = lazyFeatureManager,
            )
            advanceTimeBy(delayTimeMillis = 50)

            // Assert
            assertEventDispatched(expectedEvent)
        }

    /**
     * Helper function to assert that an event was dispatched. Uses toString() comparison to handle
     * content equality for events with array properties.
     */
    private fun assertEventDispatched(expectedEvent: Event) {
        val eventsAsString = eventsDispatched.map { it.toString() }
        assertThat(eventsAsString).contains(expectedEvent.toString())
    }
}
