/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.photopicker.features.preview

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.CloudMediaProvider.CloudMediaSurfaceStateChangedCallback.PLAYBACK_STATE_ERROR_PERMANENT_FAILURE
import android.provider.CloudMediaProvider.CloudMediaSurfaceStateChangedCallback.PLAYBACK_STATE_ERROR_RETRIABLE_FAILURE
import android.provider.CloudMediaProvider.CloudMediaSurfaceStateChangedCallback.PLAYBACK_STATE_PAUSED
import android.provider.CloudMediaProvider.CloudMediaSurfaceStateChangedCallback.PLAYBACK_STATE_READY
import android.provider.CloudMediaProvider.CloudMediaSurfaceStateChangedCallback.PLAYBACK_STATE_STARTED
import android.provider.CloudMediaProviderContract.EXTRA_LOOPING_PLAYBACK_ENABLED
import android.provider.CloudMediaProviderContract.EXTRA_SURFACE_CONTROLLER
import android.provider.CloudMediaProviderContract.EXTRA_SURFACE_CONTROLLER_AUDIO_MUTE_ENABLED
import android.provider.CloudMediaProviderContract.EXTRA_SURFACE_STATE_CALLBACK
import android.provider.CloudMediaProviderContract.METHOD_CREATE_SURFACE_CONTROLLER
import android.provider.ICloudMediaSurfaceController
import android.provider.ICloudMediaSurfaceStateChangedCallback
import android.provider.MediaStore
import android.test.mock.MockContentResolver
import android.view.Surface
import android.widget.photopicker.PhotoPickerSelectionParams
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isFocused
import androidx.compose.ui.test.junit4.StateRestorationTester
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.pinch
import androidx.compose.ui.unit.dp
import androidx.core.os.bundleOf
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.test.filters.SdkSuppress
import com.android.photopicker.R
import com.android.photopicker.core.ActivityModule
import com.android.photopicker.core.ApplicationModule
import com.android.photopicker.core.ApplicationOwned
import com.android.photopicker.core.Background
import com.android.photopicker.core.ConcurrencyModule
import com.android.photopicker.core.EmbeddedServiceModule
import com.android.photopicker.core.Main
import com.android.photopicker.core.PhotopickerMain
import com.android.photopicker.core.ViewModelModule
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.glide.GlideTestRule
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.selection.GrantsAwareSelectionImpl
import com.android.photopicker.core.selection.LocalSelection
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.theme.PhotopickerTheme
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.extensions.navigateToPreviewMedia
import com.android.photopicker.extensions.navigateToPreviewSelection
import com.android.photopicker.features.PhotopickerFeatureBaseTest
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.tests.HiltTestActivity
import com.android.photopicker.util.test.MockContentProviderWrapper
import com.android.photopicker.util.test.capture
import com.android.photopicker.util.test.mockSystemService
import com.android.photopicker.util.test.nonNullableEq
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertWithMessage
import dagger.Lazy
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import java.time.LocalDateTime
import java.time.ZoneOffset
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Captor
import org.mockito.Mock
import org.mockito.Mockito.any
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.anyString
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.isNull
import org.mockito.Mockito.verify
import org.mockito.MockitoAnnotations

@UninstallModules(
    ActivityModule::class,
    ApplicationModule::class,
    ConcurrencyModule::class,
    EmbeddedServiceModule::class,
    ViewModelModule::class,
)
@HiltAndroidTest
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
// TODO(b/340770526) Fix tests that can't access [ICloudMediaSurfaceController] on R & S.
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class PreviewFeatureTest : PhotopickerFeatureBaseTest() {

    /* Hilt's rule needs to come first to ensure the DI container is setup for the test. */
    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)
    @get:Rule(order = 1)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)
    @get:Rule(order = 2) val glideRule = GlideTestRule()
    @get:Rule(order = 3) var setFlagsRule = SetFlagsRule()

    /* Setup dependencies for the UninstallModules for the test class. */
    @Module @InstallIn(SingletonComponent::class) class TestModule : PhotopickerTestModule()

    val testDispatcher = StandardTestDispatcher()

    /* Overrides for ActivityModule */
    val testScope: TestScope = TestScope(testDispatcher)
    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope

    /* Overrides for ViewModelModule */
    @BindValue val viewModelScopeOverride: CoroutineScope? = testScope.backgroundScope

    /* Overrides for the ConcurrencyModule */
    @BindValue @Main val mainDispatcher: CoroutineDispatcher = testDispatcher
    @BindValue @Background val backgroundDispatcher: CoroutineDispatcher = testDispatcher

    /**
     * Preview uses Glide for loading images, so we have to mock out the dependencies for Glide
     * Replace the injected ContentResolver binding in [ApplicationModule] with this test value.
     */
    @BindValue @ApplicationOwned lateinit var contentResolver: ContentResolver
    private lateinit var provider: MockContentProviderWrapper
    @Mock lateinit var mockContentProvider: ContentProvider

    // Needed for UserMonitor in PreviewViewModel
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager
    @Mock lateinit var mockConnectivityManager: ConnectivityManager

    // Needed for Preview
    lateinit var controllerProxy: ICloudMediaSurfaceController.Stub
    @Mock lateinit var mockCloudMediaSurfaceController: ICloudMediaSurfaceController.Stub
    @Captor lateinit var controllerBundle: ArgumentCaptor<Bundle>

    @Inject lateinit var mockContext: Context
    @Inject lateinit var selection: Selection<Media>
    @Inject lateinit var featureManager: FeatureManager
    @Inject lateinit var events: Events
    @Inject override lateinit var configurationManager: Lazy<ConfigurationManager>

    val TEST_MEDIA_IMAGE =
        Media.Image(
            mediaId = "image_id",
            pickerId = 123456789L,
            authority = MockContentProviderWrapper.AUTHORITY,
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("media")
                        path("picker")
                        path("a")
                        path("image_id")
                    }
                    .build(),
            glideLoadableUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("a")
                        path("image_id")
                    }
                    .build(),
            dateTakenMillisLong = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC) * 1000,
            sizeInBytes = 1000L,
            mimeType = "image/png",
            standardMimeTypeExtension = 0,
            width = 512,
            height = 512,
        )

    val TEST_MEDIA_HEIF =
        Media.Image(
            mediaId = "heif_id",
            pickerId = 111222333L,
            authority = MockContentProviderWrapper.AUTHORITY,
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("media")
                        path("picker")
                        path("a")
                        path("heif_id")
                    }
                    .build(),
            glideLoadableUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("a")
                        path("heif_id")
                    }
                    .build(),
            dateTakenMillisLong = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC) * 1000,
            sizeInBytes = 1000L,
            mimeType = "image/heif",
            standardMimeTypeExtension = 0,
            width = 512,
            height = 512,
        )

    private val OVERFLOW_MENU_DESC = R.string.photopicker_preview_overflow_menu_description

    val TEST_MEDIA_VIDEO =
        Media.Video(
            mediaId = "video_id",
            pickerId = 987654321L,
            authority = MockContentProviderWrapper.AUTHORITY,
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("a")
                        path("video_id")
                    }
                    .build(),
            glideLoadableUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("a")
                        path("video_id")
                    }
                    .build(),
            dateTakenMillisLong = LocalDateTime.now().toEpochSecond(ZoneOffset.UTC) * 1000,
            sizeInBytes = 1000L,
            mimeType = "video/mp4",
            standardMimeTypeExtension = 1,
            duration = 10000,
            width = 512,
            height = 512,
        )

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)

        hiltRule.inject()

        // Stub for MockContentResolver constructor
        whenever(mockContext.getApplicationInfo()) { getTestableContext().getApplicationInfo() }

        // Stub out the content resolver for Glide
        val mockContentResolver = MockContentResolver(mockContext)
        provider = MockContentProviderWrapper(mockContentProvider)
        mockContentResolver.addProvider(MockContentProviderWrapper.AUTHORITY, provider)
        contentResolver = mockContentResolver

        // Return a resource png so that glide actually has something to load
        whenever(mockContentProvider.openTypedAssetFile(any(), any(), any(), any())) {
            getTestableContext().getResources().openRawResourceFd(R.drawable.android)
        }
        setupTestForUserMonitor(mockContext, mockUserManager, contentResolver, mockPackageManager)
        mockSystemService(mockContext, ConnectivityManager::class.java) { mockConnectivityManager }

        // Setup a proxy to call the mocked controller, since IBinder uses onTransact under the hood
        // and that is more complicated to verify.
        controllerProxy =
            object : ICloudMediaSurfaceController.Stub() {

                override fun onSurfaceCreated(surfaceId: Int, surface: Surface, mediaId: String) {
                    mockCloudMediaSurfaceController.onSurfaceCreated(surfaceId, surface, mediaId)
                }

                override fun onSurfaceChanged(
                    surfaceId: Int,
                    format: Int,
                    width: Int,
                    height: Int,
                ) {
                    mockCloudMediaSurfaceController.onSurfaceChanged(
                        surfaceId,
                        format,
                        width,
                        height,
                    )
                }

                override fun onSurfaceDestroyed(surfaceId: Int) {
                    mockCloudMediaSurfaceController.onSurfaceDestroyed(surfaceId)
                }

                override fun onMediaPlay(surfaceId: Int) {
                    mockCloudMediaSurfaceController.onMediaPlay(surfaceId)
                }

                override fun onMediaPause(surfaceId: Int) {
                    mockCloudMediaSurfaceController.onMediaPause(surfaceId)
                }

                override fun onMediaSeekTo(surfaceId: Int, timestampMillis: Long) {
                    mockCloudMediaSurfaceController.onMediaSeekTo(surfaceId, timestampMillis)
                }

                override fun onConfigChange(bundle: Bundle) {
                    mockCloudMediaSurfaceController.onConfigChange(bundle)
                }

                override fun onDestroy() {
                    mockCloudMediaSurfaceController.onDestroy()
                }

                override fun onPlayerCreate() {
                    mockCloudMediaSurfaceController.onPlayerCreate()
                }

                override fun onPlayerRelease() {
                    mockCloudMediaSurfaceController.onPlayerRelease()
                }
            }

        whenever(
            mockContentProvider.call(
                /*authority= */ nonNullableEq(MockContentProviderWrapper.AUTHORITY),
                /*method=*/ nonNullableEq(METHOD_CREATE_SURFACE_CONTROLLER),
                /*arg=*/ isNull(),
                /*extras=*/ capture(controllerBundle),
            )
        ) {
            bundleOf(EXTRA_SURFACE_CONTROLLER to controllerProxy)
        }
    }

    /** Ensures that the PreviewMedia route can be navigated to with an Image payload. */
    @Test
    fun testNavigateToPreviewImage() =
        testScope.runTest {
            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_IMAGE)
            })

            assertWithMessage("Expected route to be preview/media")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_MEDIA.route)

            val previewMedia: Media? =
                navController.currentBackStackEntry
                    ?.savedStateHandle
                    ?.get(PreviewFeature.PREVIEW_MEDIA_KEY)

            assertWithMessage("Expected backstack entry to have a media item")
                .that(previewMedia)
                .isNotNull()

            assertWithMessage("Expected media to be the selected media")
                .that(previewMedia)
                .isEqualTo(TEST_MEDIA_IMAGE)
        }

    /** Ensures that the PreviewMedia route navigate back button. */
    @Test
    fun testNavigateBack() =
        testScope.runTest {
            val resources = getTestableContext().getResources()

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("Unable to find initial route").that(initialRoute).isNotNull()

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_IMAGE)
            })

            assertWithMessage("Expected route to be preview/media")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_MEDIA.route)

            composeTestRule
                .onNode(
                    hasContentDescription(resources.getString(R.string.photopicker_back_option))
                )
                .assert(hasClickAction())
                .performClick()
            composeTestRule.waitForIdle()

            assertWithMessage("Expected route to be initial route")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(initialRoute)
        }

    @Test
    fun testNavigateToPreviewVideo() =
        testScope.runTest {
            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            assertWithMessage("Expected route to be preview/media")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_MEDIA.route)

            val previewMedia: Media? =
                navController.currentBackStackEntry
                    ?.savedStateHandle
                    ?.get(PreviewFeature.PREVIEW_MEDIA_KEY)

            assertWithMessage("Expected backstack entry to have a media item")
                .that(previewMedia)
                .isNotNull()

            assertWithMessage("Expected media to be the selected media")
                .that(previewMedia)
                .isEqualTo(TEST_MEDIA_VIDEO)
        }

    /** Ensures the PreviewSelection route can be navigated to. */
    @Test
    fun testNavigateToPreviewSelection() =
        testScope.runTest {
            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            selection.add(TEST_MEDIA_IMAGE)
            advanceTimeBy(100)

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({ navController.navigateToPreviewSelection() })
            composeTestRule.waitForIdle()

            assertWithMessage("Expected route to be preview/selection")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_SELECTION.route)
        }

    /**
     * Ensures the PreviewSelection select and deselect actions correctly toggle the item in the
     * selection.
     */
    @Test
    fun testPreviewSelectionActions() =
        testScope.runTest {
            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            selection.add(TEST_MEDIA_IMAGE)
            advanceTimeBy(100)

            val resources = getTestableContext().getResources()
            val selectButtonLabel =
                resources.getString(
                    R.string.photopicker_select_button_label,
                    selection.snapshot().size,
                )
            val deselectButtonLabel =
                resources.getString(
                    R.string.photopicker_deselect_button_label,
                    selection.snapshot().size,
                )

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({ navController.navigateToPreviewSelection() })

            // Wait for the flows to resolve and the UI to update.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            assertWithMessage("Expected route to be preview/media")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_SELECTION.route)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Allow the PreviewViewModel to collect flows
            advanceTimeBy(100)

            composeTestRule
                .onNode(hasText(deselectButtonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            // Allow selection to update
            advanceTimeBy(100)
            assertWithMessage("Selection contained an unexpected item")
                .that(selection.snapshot())
                .doesNotContain(TEST_MEDIA_IMAGE)

            composeTestRule
                .onNode(hasText(selectButtonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            // Allow selection to update
            advanceTimeBy(100)
            assertWithMessage("Selection did not contain an expected item")
                .that(selection.snapshot())
                .contains(TEST_MEDIA_IMAGE)
        }

    /**
     * Ensures the PreviewSelection select and deselect actions are not displayed when the selection
     * is grants aware.
     */
    @Test
    fun testPreviewSelectionActionsWithGrantsAwareSelection() =
        testScope.runTest {
            composeTestRule.setContent {
                val testPhotoPickerConfiguration =
                    TestPhotopickerConfiguration.build {
                        action(MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP)
                        intent(Intent(MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP))
                        callingPackage("com.example.test")
                        callingPackageUid(1234)
                        callingPackageLabel("test_app")
                    }
                val selection =
                    GrantsAwareSelectionImpl<Media>(
                        backgroundScope,
                        null,
                        MutableStateFlow(testPhotoPickerConfiguration),
                        TestDataServiceImpl().preGrantedMediaCount,
                    )
                val navController = createNavController()
                val disruptiveFlow = flow { emit(0) }
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    CompositionLocalProvider(
                        LocalFeatureManager provides featureManager,
                        LocalSelection provides selection,
                        LocalPhotopickerConfiguration provides testPhotoPickerConfiguration,
                        LocalNavController provides navController,
                        LocalEvents provides events,
                    ) {
                        PhotopickerTheme(config = testPhotoPickerConfiguration) {
                            PhotopickerMain(disruptiveDataNotification = disruptiveFlow)
                        }
                    }
                }
            }

            selection.clear()
            // Add an item to make the preview option visible
            selection.add(TEST_MEDIA_IMAGE)
            advanceTimeBy(100)

            // Verify that the select all and de-select all option is not available for
            // grantsAwareSelection.
            val resources = getTestableContext().getResources()
            val selectButtonLabel =
                resources.getString(
                    R.string.photopicker_select_button_label,
                    selection.snapshot().size,
                )
            val deselectButtonLabel =
                resources.getString(
                    R.string.photopicker_deselect_button_label,
                    selection.snapshot().size,
                )

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({ navController.navigateToPreviewSelection() })

            // Wait for the flows to resolve and the UI to update.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            assertWithMessage("Expected route to be preview/media")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_SELECTION.route)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Allow the PreviewViewModel to collect flows
            advanceTimeBy(100)

            composeTestRule.onNode(hasText(deselectButtonLabel)).assertIsNotDisplayed()

            composeTestRule.onNode(hasText(selectButtonLabel)).assertIsNotDisplayed()

            // Allow selection to update
            advanceTimeBy(100)
            assertWithMessage("Selection did not contain an expected item")
                .that(selection.snapshot())
                .contains(TEST_MEDIA_IMAGE)
        }

    @Test
    fun testPreviewSelectInSingleSelect() =
        testScope.runTest {
            val emittedEvents = mutableListOf<Event>()
            val job = mainScope.launch(testDispatcher) { events.flow.toList(emittedEvents) }

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("initial route was null").that(initialRoute).isNotNull()

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Allow the PreviewViewModel to collect flows
            advanceTimeBy(100)

            val resources = getTestableContext().getResources()
            val buttonLabel = resources.getString(R.string.photopicker_select_current_button_label)

            composeTestRule
                .onNode(hasText(buttonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            composeTestRule.waitForIdle()

            // Allow selection to update
            advanceTimeBy(100)
            assertWithMessage("Selection did not contain the expected item")
                .that(selection.snapshot())
                .contains(TEST_MEDIA_VIDEO)

            assertWithMessage("MediaSelectionConfirmed event was not emitted")
                .that(emittedEvents)
                .contains(Event.MediaSelectionConfirmed(FeatureToken.PREVIEW.token))

            job.cancel()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testPreviewDisabledItemShowsSnackbarInSingleSelect_withFollowUps() =
        testScope.runTest {
            val maxFileSize = SIZE_100KB
            val selectionParams =
                PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(maxFileSize).build()

            val mediaWithDisabledReason =
                createImage(
                    mediaId = "1",
                    pickerId = 1L,
                    selectionParams = selectionParams,
                    sizeInBytes = maxFileSize * 2,
                )

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_SELECTION_PARAMS, selectionParams)
                }
            configurationManager.get().setIntent(intent)
            configurationManager.get().setCaller("com.android.test", 123, TEST_APP_LABEL)

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("initial route was null").that(initialRoute).isNotNull()

            // Navigate on the UI thread
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(mediaWithDisabledReason)
            })

            val resources = getTestableContext().resources
            val buttonLabel = resources.getString(R.string.photopicker_select_current_button_label)

            // Wait until the previewed media item is visible and in focus
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                advanceTimeBy(100)
                composeTestRule
                    .onAllNodes(hasContentDescription("taken on", substring = true) and isFocused())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            composeTestRule
                .onNode(hasText(buttonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            composeTestRule.waitForIdle()

            // Assert selection is not updated
            advanceTimeBy(100)
            assertWithMessage("Expected selection snapshot to be empty")
                .that(selection.snapshot())
                .isEmpty()

            // Verify snackbar message
            val expectedMessage =
                resources.getString(
                    R.string.photopicker_selection_max_media_item_size_error_kb_with_app_icon,
                    maxFileSize / 1024,
                )

            assertSnackbarIsShown(expectedMessage, composeTestRule)
        }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testPreviewDisabledItemShowsSnackbarInSingleSelect_withoutFollowUps() =
        testScope.runTest {
            val maxFileSize = SIZE_100KB
            val selectionParams =
                PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(maxFileSize).build()

            val mediaWithDisabledReason =
                createImage(
                    mediaId = "1",
                    pickerId = 1L,
                    selectionParams = selectionParams,
                    sizeInBytes = maxFileSize * 2,
                )

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_SELECTION_PARAMS, selectionParams)
                }
            configurationManager.get().setIntent(intent)
            configurationManager.get().setCaller("com.android.test", 123, TEST_APP_LABEL)

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("initial route was null").that(initialRoute).isNotNull()

            // Navigate on the UI thread
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(mediaWithDisabledReason)
            })

            val resources = getTestableContext().resources
            val buttonLabel = resources.getString(R.string.photopicker_select_current_button_label)

            // Wait until the previewed media item is visible and in focus
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                advanceTimeBy(100)
                composeTestRule
                    .onAllNodes(hasContentDescription("taken on", substring = true) and isFocused())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            composeTestRule
                .onNode(hasText(buttonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            composeTestRule.waitForIdle()

            // Assert selection is not updated
            advanceTimeBy(100)
            assertWithMessage("Expected selection snapshot to be empty")
                .that(selection.snapshot())
                .isEmpty()

            // Verify snackbar message
            val expectedMessage =
                resources.getString(
                    R.string.photopicker_selection_max_media_item_size_error_kb,
                    TEST_APP_LABEL,
                    maxFileSize / 1024,
                )

            assertSnackbarIsShown(expectedMessage, composeTestRule)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testPreviewItemExceedingBatchSizeLimitShowsSnackbarInSingleSelect_withFollowUps() =
        testScope.runTest {
            val batchSizeLimit = SIZE_100KB
            val selectionParams =
                PhotoPickerSelectionParams.Builder()
                    .setMaxSelectionBatchSizeInBytes(batchSizeLimit)
                    .build()

            val mediaWithDisabledReason =
                createImage(
                    mediaId = "1",
                    pickerId = 1L,
                    selectionParams = selectionParams,
                    sizeInBytes = batchSizeLimit * 2,
                )

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_SELECTION_PARAMS, selectionParams)
                }
            configurationManager.get().setIntent(intent)
            configurationManager.get().setCaller("com.android.test", 123, TEST_APP_LABEL)

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("initial route was null").that(initialRoute).isNotNull()

            // Navigate on the UI thread
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(mediaWithDisabledReason)
            })

            val resources = getTestableContext().resources
            val buttonLabel = resources.getString(R.string.photopicker_select_current_button_label)

            // Wait until the previewed media item is visible and in focus
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                advanceTimeBy(100)
                composeTestRule
                    .onAllNodes(hasContentDescription("taken on", substring = true) and isFocused())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            composeTestRule
                .onNode(hasText(buttonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            composeTestRule.waitForIdle()

            // Assert selection is not updated
            advanceTimeBy(100)
            assertWithMessage("Expected selection snapshot to be empty")
                .that(selection.snapshot())
                .isEmpty()

            // Verify snackbar message
            val expectedMessage =
                resources.getString(
                    R.string.photopicker_selection_max_selection_batch_size_error_kb_with_app_icon,
                    batchSizeLimit / 1024,
                )

            assertSnackbarIsShown(expectedMessage, composeTestRule)
        }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testPreviewItemExceedingBatchSizeLimitShowsSnackbarInSingleSelect_withoutFollowUps() =
        testScope.runTest {
            val batchSizeLimit = SIZE_100KB
            val selectionParams =
                PhotoPickerSelectionParams.Builder()
                    .setMaxSelectionBatchSizeInBytes(batchSizeLimit)
                    .build()

            val mediaWithDisabledReason =
                createImage(
                    mediaId = "1",
                    pickerId = 1L,
                    selectionParams = selectionParams,
                    sizeInBytes = batchSizeLimit * 2,
                )

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_SELECTION_PARAMS, selectionParams)
                }
            configurationManager.get().setIntent(intent)
            configurationManager.get().setCaller("com.android.test", 123, TEST_APP_LABEL)

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("initial route was null").that(initialRoute).isNotNull()

            // Navigate on the UI thread
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(mediaWithDisabledReason)
            })

            val resources = getTestableContext().resources
            val buttonLabel = resources.getString(R.string.photopicker_select_current_button_label)

            // Wait until the previewed media item is visible and in focus
            composeTestRule.waitUntil(timeoutMillis = 5_000) {
                advanceTimeBy(100)
                composeTestRule
                    .onAllNodes(hasContentDescription("taken on", substring = true) and isFocused())
                    .fetchSemanticsNodes()
                    .isNotEmpty()
            }

            composeTestRule
                .onNode(hasText(buttonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            composeTestRule.waitForIdle()

            // Assert selection is not updated
            advanceTimeBy(100)
            assertWithMessage("Expected selection snapshot to be empty")
                .that(selection.snapshot())
                .isEmpty()

            // Verify snackbar message
            val expectedMessage =
                resources.getString(
                    R.string.photopicker_selection_max_selection_batch_size_error_kb,
                    TEST_APP_LABEL,
                    batchSizeLimit / 1024,
                )

            assertSnackbarIsShown(expectedMessage, composeTestRule)
        }

    @Test
    fun testPreviewDoneNavigatesBack() =
        testScope.runTest {
            val emittedEvents = mutableListOf<Event>()
            val job = mainScope.launch(testDispatcher) { events.flow.toList(emittedEvents) }

            // Ensure multi select
            configurationManager
                .get()
                .setIntent(
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 50)
                    }
                )

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("initial route was null").that(initialRoute).isNotNull()

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({ navController.navigateToPreviewSelection() })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Allow the PreviewViewModel to collect flows
            advanceTimeBy(100)

            val resources = getTestableContext().getResources()
            val buttonLabel = resources.getString(R.string.photopicker_done_button_label)

            composeTestRule
                .onNode(hasText(buttonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            composeTestRule.waitForIdle()

            // Allow selection to update
            advanceTimeBy(100)
            assertWithMessage("Expected route to be the initial route")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(initialRoute)

            assertWithMessage("MediaSelectionConfirmed event was emitted incorrectly")
                .that(emittedEvents)
                .doesNotContain(Event.MediaSelectionConfirmed(FeatureToken.PREVIEW.token))

            job.cancel()
        }

    /** Ensures the VideoUi creates a RemoteSurfaceController */
    @Test
    fun testVideoUiCreatesRemoteSurfaceController() =
        testScope.runTest {
            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            verify(mockContentProvider)
                .call(
                    /*authority=*/ anyString(),
                    /*method=*/ nonNullableEq(METHOD_CREATE_SURFACE_CONTROLLER),
                    /*arg=*/ isNull(),
                    /*extras=*/ any(Bundle::class.java),
                )

            val bundle = controllerBundle.getValue()
            assertWithMessage("SurfaceStateChangedCallback was not provided")
                .that(bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK))
                .isNotNull()
            assertWithMessage("Surface controller was not looped by default")
                // Default value from bundle is false so this fails if it wasn't set
                .that(bundle.getBoolean(EXTRA_LOOPING_PLAYBACK_ENABLED, false))
                .isTrue()
            assertWithMessage("Surface controller was not muted by default")
                // Default value from bundle is false so this fails if it wasn't set
                .that(bundle.getBoolean(EXTRA_SURFACE_CONTROLLER_AUDIO_MUTE_ENABLED, false))
                .isTrue()
        }

    /** Ensures the VideoUi notifies of surfaceCreation */
    @Test
    fun testVideoUiNotifySurfaceCreated() =
        testScope.runTest {
            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            assertWithMessage("SurfaceStateChangedCallback was not provided")
                .that(bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK))
                .isNotNull()

            verify(mockContentProvider)
                .call(
                    /*authority=*/ anyString(),
                    /*method=*/ nonNullableEq(METHOD_CREATE_SURFACE_CONTROLLER),
                    /*arg=*/ isNull(),
                    /*extras=*/ any(Bundle::class.java),
                )

            verify(mockCloudMediaSurfaceController)
                .onSurfaceCreated(anyInt(), any(Surface::class.java), anyString())
            verify(mockCloudMediaSurfaceController)
                .onSurfaceChanged(anyInt(), anyInt(), anyInt(), anyInt())
            verify(mockCloudMediaSurfaceController).onPlayerCreate()
        }

    /** Ensures the VideoUi attempts to play videos when the controller indicates it is ready. */
    @Test
    fun testVideoUiRequestsPlayWhenMediaReady() =
        testScope.runTest {
            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            val binder = bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK)
            val callback = ICloudMediaSurfaceStateChangedCallback.Stub.asInterface(binder)

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_READY, null)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())
        }

    /** Ensures the VideoUi auto shows & hides the player controls. */
    @Test
    fun testVideoUiShowsAndHidesPlayerControls() =
        testScope.runTest {
            val resources = getTestableContext().getResources()

            val playButtonDescription =
                resources.getString(R.string.photopicker_video_play_button_description)

            val pauseButtonDescription =
                resources.getString(R.string.photopicker_video_pause_button_description)

            val muteButtonDescription =
                resources.getString(R.string.photopicker_video_mute_button_description)

            val unmuteButtonDescription =
                resources.getString(R.string.photopicker_video_unmute_button_description)

            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            val binder = bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK)
            val callback = ICloudMediaSurfaceStateChangedCallback.Stub.asInterface(binder)

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_READY, null)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_STARTED, null)
            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Pause is the button shown once the player begins playing.
            composeTestRule
                .onNode(hasContentDescription(pauseButtonDescription))
                .assertIsDisplayed()
                .assert(hasClickAction())

            // Unmute is the audio button shown once the player begins playing.
            composeTestRule
                .onNode(hasContentDescription(unmuteButtonDescription))
                .assertIsDisplayed()
                .assert(hasClickAction())

            composeTestRule.mainClock.autoAdvance = false
            // Wait enough time for the delay & the animation to end
            composeTestRule.mainClock.advanceTimeBy(10_000L)
            composeTestRule.waitForIdle()

            // Now the player controls should not be visible
            composeTestRule
                .onNode(hasContentDescription(pauseButtonDescription))
                .assertIsNotDisplayed()
            composeTestRule
                .onNode(hasContentDescription(unmuteButtonDescription))
                .assertIsNotDisplayed()
            composeTestRule
                .onNode(hasContentDescription(playButtonDescription))
                .assertIsNotDisplayed()
            composeTestRule
                .onNode(hasContentDescription(muteButtonDescription))
                .assertIsNotDisplayed()
        }

    /** Ensures the VideoUi Play/Pause buttons work correctly. */
    @Test
    fun testVideoUiPlayPauseButtonOnClick() =
        testScope.runTest {
            val resources = getTestableContext().getResources()

            val playButtonDescription =
                resources.getString(R.string.photopicker_video_play_button_description)

            val pauseButtonDescription =
                resources.getString(R.string.photopicker_video_pause_button_description)

            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            val binder = bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK)
            val callback = ICloudMediaSurfaceStateChangedCallback.Stub.asInterface(binder)

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_READY, null)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_STARTED, null)
            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())

            clearInvocations(mockCloudMediaSurfaceController)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Pause is the button shown once the player begins playing.
            composeTestRule
                .onNode(hasContentDescription(pauseButtonDescription))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            advanceTimeBy(100)
            verify(mockCloudMediaSurfaceController).onMediaPause(anyInt())

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_PAUSED, null)
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            composeTestRule
                .onNode(hasContentDescription(playButtonDescription))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())
        }

    /** Ensures the VideoUi Mute/UnMute buttons work correctly. */
    @Test
    fun testVideoUiMuteButtonOnClick() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val muteButtonDescription =
                resources.getString(R.string.photopicker_video_mute_button_description)

            val unmuteButtonDescription =
                resources.getString(R.string.photopicker_video_unmute_button_description)

            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            val binder = bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK)
            val callback = ICloudMediaSurfaceStateChangedCallback.Stub.asInterface(binder)

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_READY, null)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_STARTED, null)
            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())

            clearInvocations(mockCloudMediaSurfaceController)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Pause is the button shown once the player begins playing.
            composeTestRule
                .onNode(hasContentDescription(unmuteButtonDescription))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            advanceTimeBy(100)
            verify(mockCloudMediaSurfaceController).onConfigChange(any(Bundle::class.java))

            clearInvocations(mockCloudMediaSurfaceController)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            composeTestRule
                .onNode(hasContentDescription(muteButtonDescription))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            verify(mockCloudMediaSurfaceController).onConfigChange(any(Bundle::class.java))
        }

    /** Ensures the VideoUi shows an error dialog for temporary failures. */
    @Test
    fun testVideoUiRetriablePlaybackError() =
        testScope.runTest {
            val resources = getTestableContext().getResources()

            val retryButtonLabel =
                resources.getString(R.string.photopicker_preview_dialog_error_retry_button_label)
            val errorTitle = resources.getString(R.string.photopicker_preview_dialog_error_title)
            val errorMessage =
                resources.getString(R.string.photopicker_preview_dialog_error_message)

            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            val binder = bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK)
            val callback = ICloudMediaSurfaceStateChangedCallback.Stub.asInterface(binder)

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_READY, null)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_STARTED, null)
            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())

            clearInvocations(mockCloudMediaSurfaceController)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(
                /*surfaceId=*/ 1,
                PLAYBACK_STATE_ERROR_RETRIABLE_FAILURE,
                null,
            )

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            composeTestRule.onNode(hasText(errorTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorMessage)).assertIsDisplayed()
            composeTestRule
                .onNode(hasText(retryButtonLabel))
                .assertIsDisplayed()
                .assert(hasClickAction())
                .performClick()

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())

            composeTestRule.onNode(hasText(errorTitle)).assertIsNotDisplayed()
            composeTestRule.onNode(hasText(errorMessage)).assertIsNotDisplayed()
            composeTestRule.onNode(hasText(retryButtonLabel)).assertIsNotDisplayed()
        }

    /** Ensures the VideoUi shows a snackbar for permanent failures. */
    @Test
    fun testVideoUiPermanentPlaybackError() =
        testScope.runTest {
            val resources = getTestableContext().getResources()

            val errorMessage =
                resources.getString(R.string.photopicker_preview_video_error_snackbar)

            composeTestRule.setContent {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val bundle = controllerBundle.getValue()
            val binder = bundle.getBinder(EXTRA_SURFACE_STATE_CALLBACK)
            val callback = ICloudMediaSurfaceStateChangedCallback.Stub.asInterface(binder)

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_READY, null)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(/* surfaceId= */ 1, PLAYBACK_STATE_STARTED, null)
            verify(mockCloudMediaSurfaceController).onMediaPlay(anyInt())

            clearInvocations(mockCloudMediaSurfaceController)

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            callback.setPlaybackState(
                /*surfaceId=*/ 1,
                PLAYBACK_STATE_ERROR_PERMANENT_FAILURE,
                null,
            )

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            composeTestRule.onNode(hasText(errorMessage)).assertIsDisplayed()
        }

    @Test
    fun testPreviewSelectionChangesContentDescription() =
        testScope.runTest {
            configurationManager
                .get()
                .setIntent(
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 50)
                    }
                )

            val resources = getTestableContext().resources
            val selectedContentDescriptionSubstring = "Selected Photo taken on"
            val unselectedContentDescriptionSubstring = "Photo taken on"

            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            // Initially select the item
            selection.add(TEST_MEDIA_IMAGE)
            advanceTimeBy(100)

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("Unable to find initial route").that(initialRoute).isNotNull()

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread { navController.navigateToPreviewSelection() }

            awaitAndVerifyPreviewSelection()

            // Verify that there exists an item with "Selected" substring in its content description
            composeTestRule
                .onAllNodes(
                    hasContentDescription(selectedContentDescriptionSubstring, substring = true),
                    useUnmergedTree = true,
                )
                .assertCountEquals(1)
            composeTestRule
                .onNode(
                    hasContentDescription(unselectedContentDescriptionSubstring, substring = true),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()

            // Click the selection icon to deselect
            composeTestRule
                .onNode(
                    hasContentDescription(resources.getString(R.string.photopicker_item_selected))
                )
                .performClick()

            // Allow selection to update
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Verify that no item exists with "Selected" substring in its content description
            composeTestRule
                .onAllNodes(
                    hasContentDescription(selectedContentDescriptionSubstring, substring = true),
                    useUnmergedTree = true,
                )
                .assertCountEquals(0)
            composeTestRule
                .onNode(
                    hasContentDescription(unselectedContentDescriptionSubstring, substring = true),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()

            // Click the selection icon to select again
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_item_not_selected)
                    )
                )
                .performClick()

            // Allow selection to update
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Verify that there exists an item with "Selected" substring in its content description
            composeTestRule
                .onAllNodes(
                    hasContentDescription(selectedContentDescriptionSubstring, substring = true),
                    useUnmergedTree = true,
                )
                .assertCountEquals(1)
            composeTestRule
                .onNode(
                    hasContentDescription(unselectedContentDescriptionSubstring, substring = true),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()
        }

    /** Ensures that a pinch-out gesture on the preview screen navigates backwards. */
    @Test
    fun testPinchToZoomOutNavigatesBack() =
        testScope.runTest {
            composeTestRule.setContent {
                // Set an explicit size to prevent errors in glide being unable to measure
                Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                    callPhotopickerMain(
                        featureManager = featureManager,
                        selection = selection,
                        events = events,
                    )
                }
            }

            val initialRoute = navController.currentBackStackEntry?.destination?.route
            assertWithMessage("Unable to find initial route").that(initialRoute).isNotNull()

            // Navigate on the UI thread (similar to a click handler)
            composeTestRule.runOnUiThread({
                navController.navigateToPreviewMedia(TEST_MEDIA_IMAGE)
            })

            // This looks a little awkward, but is necessary. There are two flows that need
            // to be awaited, and a recomposition is required between them, so await idle twice
            // and advance the test clock twice.
            advanceTimeBy(100)
            composeTestRule.waitForIdle()
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            assertWithMessage("Expected route to be preview/media")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(PhotopickerDestinations.PREVIEW_MEDIA.route)

            // The content description is composed of multiple parts, so we do a substring match.
            // We target the image itself to perform the pinch gesture on.
            // By scoping the search to descendants of the dialog, we avoid finding items in
            // the background.
            composeTestRule
                .onNode(
                    hasAnyAncestor(isDialog()) and
                        hasContentDescription("taken on", substring = true),
                    useUnmergedTree = true,
                )
                .assertIsDisplayed()
                .performTouchInput {
                    // Perform a pinch-in gesture to simulate zooming out.
                    // This moves two touch points from far apart to close together.
                    pinch(
                        start0 = this.center + Offset(x = -100f, y = 0f),
                        start1 = this.center + Offset(x = 100f, y = 0f),
                        end0 = this.center,
                        end1 = this.center,
                    )
                }

            composeTestRule.waitForIdle()

            // After zooming out, the app should navigate back.
            assertWithMessage("Expected route to be initial route after pinch out")
                .that(navController.currentBackStackEntry?.destination?.route)
                .isEqualTo(initialRoute)
        }

    /**
     * Ensures that the preview snapshot remains stable even after deselecting all items and
     * triggering a recomposition.
     */
    @Test
    fun testPreviewSnapshotIsStableOnRecompositionAfterDeselection() =
        testScope.runTest {
            createNavController()
            val restorationTester = StateRestorationTester(composeTestRule)
            restorationTester.setContent {
                val photopickerConfiguration by
                    configurationManager.get().configuration.collectAsStateWithLifecycle()

                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager,
                    LocalSelection provides selection,
                    LocalPhotopickerConfiguration provides photopickerConfiguration,
                    LocalNavController provides navController,
                    LocalEvents provides events,
                ) {
                    PhotopickerTheme(config = photopickerConfiguration) {
                        PhotopickerMain(disruptiveDataNotification = flow { emit(0) })
                    }
                }
            }

            // Initially select an item
            selection.add(TEST_MEDIA_IMAGE)
            advanceTimeBy(100)

            // Navigate to Preview Selection
            composeTestRule.runOnUiThread { navController.navigateToPreviewSelection() }

            awaitAndVerifyPreviewSelection()

            // Unselect all items using the "Unselect all" button
            val resources = getTestableContext().getResources()
            val deselectAllButtonLabel =
                resources.getString(R.string.photopicker_deselect_button_label, 1)

            composeTestRule.onNode(hasText(deselectAllButtonLabel)).performClick()
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            // Verify selection is now empty
            assertWithMessage("Selection should be empty").that(selection.snapshot()).isEmpty()

            // Recreate the activity to trigger a full lifecycle teardown/reconstruction
            restorationTester.emulateSavedInstanceStateRestore()

            awaitAndVerifyPreviewSelection()
        }

    private suspend fun TestScope.awaitAndVerifyPreviewSelection() {
        // This looks a little awkward, but is necessary. There are two flows that need
        // to be awaited, and a recomposition is required between them, so await idle twice
        // and advance the test clock twice.
        advanceTimeBy(100)
        composeTestRule.waitForIdle()
        advanceTimeBy(100)
        composeTestRule.waitForIdle()

        assertWithMessage("Expected route to be preview/selection")
            .that(navController.currentBackStackEntry?.destination?.route)
            .isEqualTo(PhotopickerDestinations.PREVIEW_SELECTION.route)

        // A third wait is required for the LazyPagingItems to finish loading the async data
        // from the PagingSource, and for the HorizontalPager to compose the page with the
        // loaded item. The content description is only available after this point.
        advanceTimeBy(100)
        composeTestRule.waitForIdle()

        // Verify item is visible in the pager
        // By scoping the search to descendants of the dialog, we avoid finding items in
        // the background.
        composeTestRule
            .onNode(
                hasAnyAncestor(isDialog()) and hasContentDescription("taken on", substring = true),
                useUnmergedTree = true,
            )
            .assertIsDisplayed()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreview_HEIF_overflowMenu_visibleWhenFlagEnabled() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_preview_overflow_menu_description)
                    )
                )
                .assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreview_HEIF_overflowMenu_showsOptionWithTextAndIcon_offState() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            val useSupportedFormatOffDescription =
                resources.getString(R.string.photopicker_preview_menu_use_supported_format_off)

            // Click the overflow menu icon
            openPreviewOverflowMenu()

            // Verify that the overflow menu option with OFF description is displayed
            composeTestRule
                .onNode(hasContentDescription(useSupportedFormatOffDescription))
                .assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreview_HEIF_overflowMenu_showsOptionWithTextAndIcon_onState() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            selection.toggleImageTranscoding(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            val useSupportedFormatOnDescription =
                resources.getString(R.string.photopicker_preview_menu_use_supported_format_on)

            // Click the overflow menu icon
            openPreviewOverflowMenu()

            // Verify that the overflow menu option with ON description is displayed
            composeTestRule
                .onNode(hasContentDescription(useSupportedFormatOnDescription))
                .assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreview_HEIF_overflowMenu_hiddenWhenNotSelected() =
        testScope.runTest {
            setupPreviewTestContent()
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_preview_overflow_menu_description)
                    )
                )
                .assertDoesNotExist()
        }

    @Test
    @DisableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING,
        Flags.FLAG_PHOTOPICKER_IMAGE_EDITING,
    )
    fun testPreview_HEIF_overflowMenu_hiddenWhenFlagDisabled() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_preview_overflow_menu_description)
                    )
                )
                .assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreview_nonHEIF_overflowMenu_hiddenWhenFlagEnabled() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_IMAGE)
            navigateToPreviewMediaAndWait(TEST_MEDIA_IMAGE)

            val resources = getTestableContext().resources
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_preview_overflow_menu_description)
                    )
                )
                .assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreview_HEIF_overflowMenu_hiddenInPermissionMode() =
        testScope.runTest {
            val callingPackage = "com.android.test"
            val callingPackageUid = 123
            val intent = Intent(MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP)
            configurationManager.get().setIntent(intent)
            configurationManager.get().setCaller(callingPackage, callingPackageUid, TEST_APP_LABEL)

            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_preview_overflow_menu_description)
                    )
                )
                .assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreview_HEIF_overflowMenu_hiddenWhenRuntimeEnvNotActivity() =
        testScope.runTest {
            val embeddedConfig =
                TestPhotopickerConfiguration.build {
                    runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED)
                    action(MediaStore.ACTION_PICK_IMAGES)
                    intent(Intent(MediaStore.ACTION_PICK_IMAGES))
                }

            setupPreviewTopBarTestContent(config = embeddedConfig)

            val resources = getTestableContext().resources
            composeTestRule
                .onNode(
                    hasContentDescription(
                        resources.getString(R.string.photopicker_preview_overflow_menu_description)
                    )
                )
                .assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreviewTopBar_Image_editButtonAndDownloadMenu_areDisplayed() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            val editButtonLabel =
                resources.getString(R.string.photopicker_preview_edit_button)
            val overflowMenuDescription =
                resources.getString(R.string.photopicker_preview_overflow_menu_description)
            val downloadMenuLabel =
                resources.getString(R.string.photopicker_preview_menu_download)
            val useSupportedFormatLabel =
                resources.getString(R.string.photopicker_preview_menu_use_supported_format)

            // 1. Verify that the Edit button is displayed in the Preview top bar
            composeTestRule.onNode(hasText(editButtonLabel)).assertIsDisplayed()

            // 2. Click the overflow menu anchor icon
            composeTestRule
                .onNode(hasContentDescription(overflowMenuDescription))
                .assertIsDisplayed()
                .performClick()

            composeTestRule.waitForIdle()

            // 3. Verify that the Download menu option is displayed inside the overflow menu
            composeTestRule.onNode(hasText(downloadMenuLabel)).assertIsDisplayed()
            composeTestRule.onNode(hasText(useSupportedFormatLabel)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testPreviewTopBar_Video_editButtonAndDownloadMenu_areHidden() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_VIDEO)
            navigateToPreviewMediaAndWait(TEST_MEDIA_VIDEO)

            val resources = getTestableContext().resources
            val editButtonLabel =
                resources.getString(R.string.photopicker_preview_edit_button)
            val overflowMenuDescription =
                resources.getString(R.string.photopicker_preview_overflow_menu_description)

            // 1. Verify that the Edit button is NOT displayed for a video
            composeTestRule.onNode(hasText(editButtonLabel)).assertDoesNotExist()

            // 2. Verify that the overflow menu anchor is hidden for a video (when not HEIF)
            composeTestRule
                .onNode(hasContentDescription(overflowMenuDescription))
                .assertDoesNotExist()
        }

    @Test
    @DisableFlags(
        Flags.FLAG_PHOTOPICKER_IMAGE_EDITING,
        Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING,
    )
    fun testPreviewTopBar_Image_editButtonAndDownloadMenu_hiddenWhenFlagDisabled() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            val editButtonLabel =
                resources.getString(R.string.photopicker_preview_edit_button)
            val overflowMenuDescription =
                resources.getString(R.string.photopicker_preview_overflow_menu_description)

            // 1. Verify that the Edit button is hidden when the feature flag is disabled
            composeTestRule.onNode(hasText(editButtonLabel)).assertDoesNotExist()

            // 2. Verify that the overflow menu is hidden when the feature flag is disabled
            composeTestRule
                .onNode(hasContentDescription(overflowMenuDescription))
                .assertDoesNotExist()
        }

    @Test
    @EnableFlags(
        Flags.FLAG_PHOTOPICKER_IMAGE_EDITING,
        Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING,
    )
    fun testPreviewTopBar_overflowMenu_showsBothDownloadAndHeifOptions_whenBothEnabled() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            val overflowMenuDescription =
                resources.getString(R.string.photopicker_preview_overflow_menu_description)
            val downloadMenuLabel =
                resources.getString(R.string.photopicker_preview_menu_download)

            composeTestRule
                .onNode(hasContentDescription(overflowMenuDescription))
                .assertIsDisplayed()
                .performClick()

            composeTestRule.waitForIdle()

            composeTestRule.onNode(hasText(downloadMenuLabel)).assertIsDisplayed()
            assertUseSupportedFormatCheckedState(isChecked = false)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreviewTopBar_overflowMenu_showsOnlyHeifOption_whenEditingDisabled() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            val resources = getTestableContext().resources
            val overflowMenuDescription =
                resources.getString(R.string.photopicker_preview_overflow_menu_description)
            val downloadMenuLabel =
                resources.getString(R.string.photopicker_preview_menu_download)

            composeTestRule
                .onNode(hasContentDescription(overflowMenuDescription))
                .assertIsDisplayed()
                .performClick()

            composeTestRule.waitForIdle()

            assertUseSupportedFormatCheckedState(isChecked = false)
            composeTestRule.onNode(hasText(downloadMenuLabel)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(
        Flags.FLAG_PHOTOPICKER_IMAGE_EDITING,
        Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING,
    )
    fun testPreviewTopBar_overflowMenu_showsOnlyDownloadOption_forNonHeifImage_whenHeifSelected() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_IMAGE)
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_IMAGE)

            val resources = getTestableContext().resources
            val overflowMenuDescription =
                resources.getString(R.string.photopicker_preview_overflow_menu_description)
            val downloadMenuLabel =
                resources.getString(R.string.photopicker_preview_menu_download)
            val useSupportedFormatOffDescription =
                resources.getString(R.string.photopicker_preview_menu_use_supported_format_off)
            val useSupportedFormatOnDescription =
                resources.getString(R.string.photopicker_preview_menu_use_supported_format_on)

            composeTestRule
                .onNode(hasContentDescription(overflowMenuDescription))
                .assertIsDisplayed()
                .performClick()

            composeTestRule.waitForIdle()

            composeTestRule.onNode(hasText(downloadMenuLabel)).assertIsDisplayed()
            composeTestRule
                .onNode(hasContentDescription(useSupportedFormatOffDescription))
                .assertDoesNotExist()
            composeTestRule
                .onNode(hasContentDescription(useSupportedFormatOnDescription))
                .assertDoesNotExist()
        }

    /** Sets up the Compose content for testing the Preview feature. */
    private fun setupPreviewTestContent() {
        composeTestRule.setContent {
            Column(modifier = Modifier.defaultMinSize(minHeight = 100.dp, minWidth = 100.dp)) {
                callPhotopickerMain(
                    featureManager = featureManager,
                    selection = selection,
                    events = events,
                )
            }
        }
    }

    /**
     * Sets up the Compose content specifically for testing the [PreviewTopBar] composable in
     * isolation with a custom [PhotopickerConfiguration].
     *
     * @param config The [PhotopickerConfiguration] to provide to the UI tree.
     * @param currentMedia The [Media] item currently active in the preview.
     * @param currentSelection The set of currently selected [Media] items.
     */
    private fun setupPreviewTopBarTestContent(
        config: PhotopickerConfiguration,
        currentMedia: Media? = TEST_MEDIA_HEIF,
        currentSelection: Set<Media> = setOf(TEST_MEDIA_HEIF),
    ) {
        composeTestRule.setContent {
            val navController = createNavController()
            val snackbarHostState = SnackbarHostState()
            CompositionLocalProvider(
                LocalFeatureManager provides featureManager,
                LocalSelection provides selection,
                LocalPhotopickerConfiguration provides config,
                LocalNavController provides navController,
                LocalEvents provides events,
            ) {
                PreviewTopBar(
                    navController = navController,
                    snackbarHostState = snackbarHostState,
                    config = config,
                    currentMedia = currentMedia,
                    currentSelection = currentSelection,
                )
            }
        }
    }

    /** Navigates to the preview media screen for the given item and waits for the UI to settle. */
    private suspend fun TestScope.navigateToPreviewMediaAndWait(media: Media) {
        composeTestRule.runOnUiThread { navController.navigateToPreviewMedia(media) }
        val backOptionDescription =
            getTestableContext().resources.getString(R.string.photopicker_back_option)

        // Await the top-bar Back button (`photopicker_back_option`) rather than media item content
        // descriptions (e.g. "taken on...") because media items are already present on the initial
        // picker grid screen. Waiting for the Preview-specific Back button guarantees that the
        // navigation transition to the Preview screen has actually completed.
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            advanceTimeBy(100)
            composeTestRule
                .onAllNodes(hasContentDescription(backOptionDescription))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }
        advanceTimeBy(100)
        composeTestRule.waitForIdle()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreview_HEIF_overflowMenu_toggleOption_updatesCheckedState() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            // 1. Initial check (should be Off by default)
            openPreviewOverflowMenu()
            assertUseSupportedFormatCheckedState(isChecked = false)

            // 2. Toggle ON and verify it is checked
            toggleImageTranscoding()
            openPreviewOverflowMenu()
            assertUseSupportedFormatCheckedState(isChecked = true)

            // 3. Toggle OFF and verify it is unchecked again
            toggleImageTranscoding()
            openPreviewOverflowMenu()
            assertUseSupportedFormatCheckedState(isChecked = false)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreview_HEIF_overflowMenu_hiddenOnItemDeselection() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            // 1. Overflow menu is initially displayed when item is selected
            assertPreviewOverflowMenuVisibility(isVisible = true)

            // 2. Deselect the item
            toggleMediaSelectionAndWait(TEST_MEDIA_HEIF)

            // 3. Overflow menu is now hidden
            assertPreviewOverflowMenuVisibility(isVisible = false)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreview_HEIF_overflowMenu_transcodingStateResetsOnDeselectionAndReselection() =
        testScope.runTest {
            setupPreviewTestContent()
            selection.add(TEST_MEDIA_HEIF)
            navigateToPreviewMediaAndWait(TEST_MEDIA_HEIF)

            // 1. Toggle ON transcoding option
            openPreviewOverflowMenu()
            toggleImageTranscoding()
            openPreviewOverflowMenu()
            assertUseSupportedFormatCheckedState(isChecked = true)

            // 2. Deselect the item
            toggleMediaSelectionAndWait(TEST_MEDIA_HEIF)

            // 3. Re-select the item
            toggleMediaSelectionAndWait(TEST_MEDIA_HEIF)

            // 4. Re-open overflow menu and verify transcoding state is reset to unchecked (OFF)
            openPreviewOverflowMenu()
            assertUseSupportedFormatCheckedState(isChecked = false)
        }

    /**
     * Opens the preview overflow menu.
     *
     * @param menuDescRes The resource ID for the overflow menu's content description.
     */
    private fun TestScope.openPreviewOverflowMenu(menuDescRes: Int = OVERFLOW_MENU_DESC) {
        advanceTimeBy(100)
        composeTestRule.waitForIdle()
        val menuDesc = getTestableContext().resources.getString(menuDescRes)
        composeTestRule.onNode(hasContentDescription(menuDesc)).performClick()
        composeTestRule.waitForIdle()
    }

    /** Toggles the "Use supported format" option. */
    private fun TestScope.toggleImageTranscoding() {
        val resources = getTestableContext().resources
        val onDesc = resources.getString(R.string.photopicker_preview_menu_use_supported_format_on)
        val offDesc =
            resources.getString(R.string.photopicker_preview_menu_use_supported_format_off)
        composeTestRule
            .onNode(hasContentDescription(onDesc) or hasContentDescription(offDesc))
            .performClick()
        advanceTimeBy(100)
        composeTestRule.waitForIdle()
    }

    /**
     * Asserts the checked/unchecked state of the "Use supported format" option.
     *
     * @param isChecked True if the option is expected to be checked (checked state), false
     *   otherwise.
     */
    private fun assertUseSupportedFormatCheckedState(isChecked: Boolean) {
        val resources = getTestableContext().resources
        val description =
            if (isChecked) {
                resources.getString(R.string.photopicker_preview_menu_use_supported_format_on)
            } else {
                resources.getString(R.string.photopicker_preview_menu_use_supported_format_off)
            }
        composeTestRule.onNode(hasContentDescription(description)).assertIsDisplayed()
    }

    /**
     * Asserts that the preview overflow menu is displayed or does not exist.
     *
     * @param isVisible True if the overflow menu is expected to be displayed, false if it should
     *   not exist.
     * @param menuDescRes The resource ID for the overflow menu's content description.
     */
    private fun assertPreviewOverflowMenuVisibility(
        isVisible: Boolean,
        menuDescRes: Int = OVERFLOW_MENU_DESC,
    ) {
        val menuDesc = getTestableContext().resources.getString(menuDescRes)
        val node = composeTestRule.onNode(hasContentDescription(menuDesc))
        if (isVisible) {
            node.assertIsDisplayed()
        } else {
            node.assertDoesNotExist()
        }
    }

    /**
     * Toggles the selection state for the given media item and waits for the UI to settle.
     *
     * @param media The [Media] item to toggle in selection.
     */
    private suspend fun TestScope.toggleMediaSelectionAndWait(media: Media) {
        selection.toggle(media)
        advanceTimeBy(100)
        composeTestRule.waitForIdle()
    }
}
