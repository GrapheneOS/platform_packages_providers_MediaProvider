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
package com.android.photopicker.core.embedded

import android.app.KeyguardManager
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.Process
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.annotations.RequiresFlagsEnabled
import android.platform.test.flag.junit.CheckFlagsRule
import android.platform.test.flag.junit.DeviceFlagsValueProvider
import android.platform.test.flag.junit.SetFlagsRule
import android.test.mock.MockContentResolver
import android.view.SurfaceView
import android.view.WindowManager
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import android.widget.photopicker.EmbeddedPhotoPickerUiCustomizationParams
import android.widget.photopicker.IEmbeddedPhotoPickerClient
import android.widget.photopicker.ParcelableException
import android.widget.photopicker.PhotoPickerSelectionParams
import android.widget.photopicker.PhotoPickerUiCustomizationParams
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.SemanticsNodeInteractionCollection
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.text.TextLayoutResult
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.test.filters.SdkSuppress
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.UiDevice
import com.android.photopicker.R
import com.android.photopicker.core.ActivityModule
import com.android.photopicker.core.ApplicationModule
import com.android.photopicker.core.ApplicationOwned
import com.android.photopicker.core.Background
import com.android.photopicker.core.EmbeddedServiceComponent
import com.android.photopicker.core.EmbeddedServiceComponentBuilder
import com.android.photopicker.core.EmbeddedServiceModule
import com.android.photopicker.core.Main
import com.android.photopicker.core.ViewModelModule
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.glide.GlideTestRule
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.data.DataService
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.model.CollectionInfo
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.data.model.Provider
import com.android.photopicker.extensions.requireSystemService
import com.android.photopicker.features.highlightmediaresults.model.HighlightQuery
import com.android.photopicker.features.locationmetadata.LocationSharingManager
import com.android.photopicker.features.locationmetadata.LocationSharingState
import com.android.photopicker.features.locationmetadata.TestLocationSharingManagerImpl
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.inject.TestOptions
import com.android.photopicker.tests.HiltTestActivity
import com.android.photopicker.util.test.MockContentProviderWrapper
import com.android.photopicker.util.test.StubProvider
import com.android.photopicker.util.test.capture
import com.android.photopicker.util.test.mockSystemService
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import dagger.Lazy
import dagger.Module
import dagger.hilt.EntryPoints
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import java.time.Duration
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertThrows
import org.junit.Assert.fail
import org.junit.Assume.assumeTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.ArgumentCaptor
import org.mockito.Captor
import org.mockito.Mock
import org.mockito.Mockito.any
import org.mockito.Mockito.clearInvocations
import org.mockito.Mockito.mock
import org.mockito.Mockito.never
import org.mockito.Mockito.spy
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.MockitoAnnotations

@UninstallModules(
    ActivityModule::class,
    ApplicationModule::class,
    EmbeddedServiceModule::class,
    ViewModelModule::class,
)
@HiltAndroidTest
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
@RequiresFlagsEnabled(Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER)
class SessionTest : EmbeddedPhotopickerFeatureBaseTest() {
    /** Hilt's rule needs to come first to ensure the DI container is setup for the test. */
    @get:Rule(order = 0) var hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)
    @get:Rule(order = 2) val glideRule = GlideTestRule()
    @get:Rule(order = 3)
    val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()
    @get:Rule(order = 4) val setFlagsRule = SetFlagsRule()

    /** Setup dependencies for the UninstallModules for the test class. */
    @Module
    @InstallIn(SingletonComponent::class)
    class TestModule :
        PhotopickerTestModule(TestOptions.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) })

    val testDispatcher = StandardTestDispatcher()

    /* Overrides for EmbeddedServiceModule */
    val testScope: TestScope = TestScope(testDispatcher)
    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope

    @Inject @Main lateinit var mainDispatcher: CoroutineDispatcher

    /* Overrides for ViewModelModule */
    @BindValue val viewModelScopeOverride: CoroutineScope? = testScope.backgroundScope

    /**
     * Preview uses Glide for loading images, so we have to mock out the dependencies for Glide
     * Replace the injected ContentResolver binding in [ApplicationModule] with this test value.
     */
    @BindValue @ApplicationOwned lateinit var contentResolver: ContentResolver
    private lateinit var provider: MockContentProviderWrapper
    @Mock lateinit var mockContentProvider: ContentProvider

    // Needed for UserMonitor
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager
    @Mock lateinit var mockConnectivityManager: ConnectivityManager
    @Inject lateinit var mockContext: Context
    @Inject lateinit var embeddedServiceComponentBuilder: EmbeddedServiceComponentBuilder
    @Inject lateinit var selection: Lazy<Selection<Media>>
    @Inject override lateinit var configurationManager: Lazy<ConfigurationManager>
    @Inject lateinit var dataService: Lazy<DataService>
    @Inject lateinit var embeddedLifecycle: EmbeddedLifecycle
    @Inject lateinit var locationSharingManager: LocationSharingManager

    @Captor lateinit var uriCaptor: ArgumentCaptor<Uri>

    @Captor lateinit var uriCaptor2: ArgumentCaptor<Uri>

    @Captor lateinit var uriCaptor3: ArgumentCaptor<Uri>

    @Captor lateinit var uriListCaptor: ArgumentCaptor<List<Uri>>

    @Captor lateinit var exceptionCaptor: ArgumentCaptor<ParcelableException>

    private lateinit var mockTextContextWrapper: FakeTestContextWrapper

    @Mock lateinit var mockClient: IEmbeddedPhotoPickerClient

    val featureInfo = EmbeddedPhotoPickerFeatureInfo.Builder().build()

    private val MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING: String = "taken on"

    private val MAX_MEDIA_ITEM_SIZE_BYTES: Long = 1024L
    private val MAX_VIDEO_DURATION: Duration = Duration.ofSeconds(100)
    private val MIN_VIDEO_DURATION: Duration = Duration.ofSeconds(10)
    private val MAX_MEDIA_ITEM_RESOLUTION_PIXELS: Long = 1000L
    private val MIN_MEDIA_ITEM_RESOLUTION_PIXELS: Long = 100L
    private val MIME_TYPES = listOf("image/png", "video/mp4")
    private val MAX_SELECTION_BATCH_SIZE_BYTES: Long = 2048L

    // Session has a surfacePackage which outlives the test if not closed, so it always needs to be
    // closed at the end of each test to prevent any existing UI activity from leaking into the next
    // test. Hold a reference to it in the test class and try to call close in the @After block.
    private var session: Session? = null
    private var isSessionClosedCallbackCalled = false

    /**
     * This is the method test cases should use to acquire a Session. This ensures the [Session]
     * under test will get cleaned up after the test case is completed. If a Session is not created
     * through this hook, it needs to be closed manually.
     */
    private fun getSessionUnderTest(
        component: EmbeddedServiceComponent,
        customFeatureInfo: EmbeddedPhotoPickerFeatureInfo = featureInfo,
    ): Session {
        val (displayId, width, height) = assumeDisplaysAndGetDisplayDataForTestDevice()
        // Try to close the previous session before it gets dereferenced if one exists.
        session?.close()
        val newSession =
            Session(
                context = getTestableContext(),
                clientPackageName = getTestableContext().packageName,
                clientUid = Process.myUid(),
                component = component,
                width = width,
                height = height,
                displayId = displayId,
                hostToken = Binder(),
                featureInfo = customFeatureInfo,
                clientCallback = mockClient,
                grantUriPermission = { _, uri -> mockTextContextWrapper.grantUriPermission(uri) },
                revokeUriPermission = { _, uri -> mockTextContextWrapper.revokeUriPermission(uri) },
                onSessionClosed = { isSessionClosedCallbackCalled = true },
            )
        session = newSession
        return newSession
    }

    /**
     * Helper to create a [Media.Image] item with a specific 5-segment URI string and ID. This
     * allows isolating the URI modification logic without relying on the StubProvider's
     * single-segment URIs, which are natively ignored by the modification utility.
     */
    private fun createTestMediaWithUri(id: String, uriString: String): Media {
        return Media.Image(
            mediaId = id,
            pickerId = id.toLongOrNull() ?: 1L,
            authority = "com.android.providers.media.photopicker",
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri = Uri.parse(uriString),
            glideLoadableUri = Uri.parse(uriString),
            dateTakenMillisLong = 123456789L,
            sizeInBytes = 1000L,
            mimeType = "image/png",
            standardMimeTypeExtension = 1,
            width = 512,
            height = 512,
        )
    }

    /**
     * Helper to populate the [DataService] with valid, fully-formatted Picker Media items. This
     * ensures the UI renders the items and allows physical clicks to map correctly to the
     * underlying media items in the selection flow.
     */
    private fun setupTestWithValidPickerMediaUris(mediaIds: List<String>): List<Media> {
        val stubProvider =
            Provider(
                authority = "com.android.providers.media.photopicker",
                mediaSource = MediaSource.LOCAL,
                uid = 1,
                displayName = "Stub Provider",
            )
        val testDataService = dataService.get() as? TestDataServiceImpl
        checkNotNull(testDataService) { "Expected a TestDataServiceImpl" }

        testDataService.setAvailableProviders(listOf(stubProvider))
        testDataService.collectionInfo.put(
            stubProvider,
            CollectionInfo(
                authority = stubProvider.authority,
                collectionId = null,
                accountName = null,
            ),
        )

        val mediaList =
            mediaIds.map { id ->
                val uriString =
                    "content://media/picker/0/com.android.providers.media.photopicker/media/$id"
                createTestMediaWithUri(id, uriString)
            }
        testDataService.mediaList = mediaList
        return mediaList
    }

    @Before
    fun setup() {
        val uiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        uiDevice.wakeUp()
        uiDevice.executeShellCommand("wm dismiss-keyguard")

        MockitoAnnotations.openMocks(this)
        hiltRule.inject()

        mockTextContextWrapper = spy(FakeTestContextWrapper())

        whenever(mockContext.getApplicationInfo()) { getTestableContext().getApplicationInfo() }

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
        isSessionClosedCallbackCalled = false
    }

    @After()
    fun teardown() {
        val uiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        uiDevice.wakeUp()
        uiDevice.executeShellCommand("wm dismiss-keyguard")

        // It is important to tearDown glide after every test to ensure it picks up the updated
        // mocks from Hilt and mocks aren't leaked between tests.
        session?.close()
        session = null
    }

    /**
     * Helper method to ensure that a display exists for the test and extracts accurate display
     * information so the test runs with real display data.
     */
    private fun assumeDisplaysAndGetDisplayDataForTestDevice(): Triple<Int, Int, Int> {

        val context = getTestableContext()
        val displayManager: DisplayManager = context.requireSystemService()
        val windowManager: WindowManager = context.requireSystemService()

        // Suppress this test on any devices that don't have a display.
        assumeTrue(displayManager.displays.size > 0)
        val display =
            checkNotNull(displayManager.displays.first()) {
                "The displayId provided to openSession did not result in a valid display."
            }
        val windowMetrics = windowManager.getCurrentWindowMetrics()
        val bounds = windowMetrics.getBounds()

        return Triple(display.getDisplayId(), bounds.width(), bounds.height())
    }

    @Test
    fun testCreateSessionStartsPhotopickerUi() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()

            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)
            val sessionLifecycle: EmbeddedLifecycle = entryPoint.lifecycle()

            // After creating the view the lifecycle should be advanced to RESUMED to ensure the
            // view is running.
            assertWithMessage("Expected state to be Resumed")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.RESUMED)

            // Now the view is in the test's compose tree, so do a simple check to make sure
            // the view actually initialized and the test can locate the photo grid / modify the
            // selection.
            composeTestRule.setContent {
                // Wrap the surfacePackage inside of an [AndroidView] to make the view accessible to
                // the test.
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            // Wait for the PhotoGridViewModel to load data and for the UI to update.
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Verify that data in PhotoGrid is displayed
            composeTestRule
                .onAllNodes(
                    hasContentDescription(
                        value = MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )
                .onFirst()
                .assert(hasClickAction())
                .assertIsDisplayed()
                .performClick()

            // Wait for PhotoGridViewModel to modify Selection
            advanceTimeBy(100)

            // Ensure the click handler correctly ran by checking the selection snapshot.
            assertWithMessage("Expected selection to contain an item, but it did not.")
                .that(selection.get().snapshot().size)
                .isEqualTo(1)
        }

    @Test
    fun testCloseSessionDestroysLifecycle() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()

            val session = getSessionUnderTest(component)
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)
            val sessionLifecycle: EmbeddedLifecycle = entryPoint.lifecycle()
            advanceTimeBy(100)

            assertWithMessage("Expected state to be RESUMED")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.RESUMED)

            session.close()
            advanceTimeBy(100)

            assertWithMessage("Expected state to be Destroyed")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.DESTROYED)
        }

    @Test
    fun testSessionInitSetsLifecycleToResumed() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()

            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)
            val sessionLifecycle: EmbeddedLifecycle = entryPoint.lifecycle()

            assertWithMessage("Expected state to be Initialized")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.INITIALIZED)

            getSessionUnderTest(component)
            advanceTimeBy(100)

            assertWithMessage("Expected state to be RESUMED")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.RESUMED)
        }

    @Test
    fun testSessionInit_withInvalidDisplayId_callsOnSessionError() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)
            val sessionLifecycle: EmbeddedLifecycle = entryPoint.lifecycle()

            val invalidDisplayId = 99999

            assertThrows(IllegalArgumentException::class.java) {
                Session(
                    context = getTestableContext(),
                    clientPackageName = getTestableContext().getPackageName(),
                    clientUid = Process.myUid(),
                    component = component,
                    width = 100,
                    height = 100,
                    displayId = invalidDisplayId,
                    hostToken = Binder(),
                    featureInfo = featureInfo,
                    clientCallback = mockClient,
                    grantUriPermission = { _, _ -> EmbeddedService.GrantResult.SUCCESS },
                    revokeUriPermission = { _, _ -> EmbeddedService.GrantResult.SUCCESS },
                    onSessionClosed = {},
                )
            }
            advanceTimeBy(100)

            // Verify that the client was notified of an error.
            verify(mockClient).onSessionError(exceptionCaptor.capture())

            val capturedException = exceptionCaptor.value
            assertThat(capturedException.cause).isInstanceOf(IllegalArgumentException::class.java)
            assertThat(capturedException.cause?.message)
                .isEqualTo(
                    "The displayId provided to openSession did not result in a valid display."
                )

            assertWithMessage("Expected state to be DESTROYED")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.DESTROYED)
        }

    @Test
    fun testSessionClose_callsOnSessionClosedCallback() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            assertThat(isSessionClosedCallbackCalled).isFalse()

            session.close()
            advanceTimeBy(100)

            assertThat(isSessionClosedCallbackCalled).isTrue()
        }

    @Test
    fun testSessionNotifyVisibilityChangedUpdatesLifecycleState() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)
            val sessionLifecycle: EmbeddedLifecycle = entryPoint.lifecycle()

            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            assertWithMessage("Expected initial state to be RESUMED")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.RESUMED)

            session.notifyVisibilityChanged(isVisible = false)
            advanceTimeBy(100)

            assertWithMessage("Expected state to be CREATED")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.CREATED)

            session.notifyVisibilityChanged(isVisible = true)
            advanceTimeBy(100)

            assertWithMessage("Expected final state to be RESUMED")
                .that(sessionLifecycle.lifecycle.currentState)
                .isEqualTo(Lifecycle.State.RESUMED)
        }

    @Test
    fun testSessionSetsCallerInConfiguration() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage("Expected configuration to contain caller's package name")
                .that(configuration.callingPackage)
                .isEqualTo(getTestableContext().getPackageName())
            assertWithMessage("Expected configuration to contain caller's uid")
                .that(configuration.callingPackageUid)
                .isEqualTo(Process.myUid())
            assertWithMessage("Expected configuration to contain caller's display label")
                .that(configuration.callingPackageLabel)
                .isNotNull()
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
        Flags.FLAG_ENABLE_PHOTOPICKER_SELECTION_PARAMS_API,
        Flags.FLAG_ENABLE_PHOTOPICKER_UI_CUSTOMIZATION_PARAMS_API,
        Flags.FLAG_ENABLE_EMBEDDED_PICKER_V2_APIS,
    )
    fun testSessionSetsEmbeddedPhotopickerFeatureInfoInConfiguration() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage(
                    "Expected configuration to contain the featureInfo max selection limit"
                )
                .that(configuration.selectionLimit)
                .isEqualTo(featureInfo.maxSelectionLimit)
            assertWithMessage("Expected configuration to contain the featureInfo mime types")
                .that(configuration.mimeTypes)
                .isEqualTo(featureInfo.mimeTypes)
            assertWithMessage(
                    "Expected configuration to contain the featureInfo ordered selection flag"
                )
                .that(configuration.pickImagesInOrder)
                .isEqualTo(featureInfo.isOrderedSelection)
            assertWithMessage("Expected configuration to contain the featureInfo pre-selected URIs")
                .that(configuration.preSelectedUris)
                .isEqualTo(featureInfo.preSelectedUris)
            assertWithMessage("Expected configuration to contain the highlight query")
                .that(configuration.highlightQueryResultsParams.queryResultsHighlightQuery)
                .isEqualTo(HighlightQuery.Search(searchQuery = ""))
            assertWithMessage("Expected configuration to contain the location access value")
                .that(configuration.locationMetadataAccessRequested)
                .isEqualTo(false)
            assertWithMessage("Expected configuration to contain the selection params value")
                .that(configuration.selectionParams)
                .isNull()
            assertWithMessage("Expected configuration to contain the ui customization options")
                .that(configuration.uiCustomizationParams)
                .isNull()
            assertWithMessage(
                    "Expected configuration to contain the default scrolling enabled value"
                )
                .that(configuration.embeddedCollapsedModeScrollingEnabled)
                .isEqualTo(false)
            assertWithMessage(
                    "Expected configuration to contain the embedded ui customization options"
                )
                .that(configuration.embeddedUiCustomizationParams)
                .isNull()
            assertWithMessage("Expected configuration to contain default start destination")
                .that(configuration.startDestination)
                .isEqualTo(PhotopickerDestinations.PHOTO_GRID)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_EMBEDDED_PICKER_V2_APIS)
    fun testSessionSetsCollapsedModeScrollingnConfiguration() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            val featureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setCollapsedModeScrollingEnabled(true)
                    .build()
            entryPoint.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage("Expected configuration to contain the selection params value")
                .that(configuration.embeddedCollapsedModeScrollingEnabled)
                .isEqualTo(true)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_UI_CUSTOMIZATION_PARAMS_API)
    fun testSessionSetsUiCustomizationParamsInConfiguration() {
        val uiCustomizationParams =
            PhotoPickerUiCustomizationParams.Builder()
                .setAspectRatio(PhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16)
                .build()
        val featureInfo =
            EmbeddedPhotoPickerFeatureInfo.Builder()
                .setUiCustomizationParams(uiCustomizationParams)
                .build()

        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            // Manually update the feature info since we have a custom one
            entryPoint.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage("Expected configuration to contain the ui customization options")
                .that(configuration.uiCustomizationParams!!.aspectRatio)
                .isEqualTo(PhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16)
        }
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_EMBEDDED_PICKER_V2_APIS)
    fun testSessionSetsStartDestinationInConfiguration() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            val featureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setLaunchTab(EmbeddedPhotoPickerFeatureInfo.TAB_ALBUMS)
                    .build()
            entryPoint.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage(
                    "Expected configuration to contain the selected destination params value"
                )
                .that(configuration.startDestination)
                .isEqualTo(PhotopickerDestinations.CATEGORY_GRID)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_SELECTION_PARAMS_API)
    fun testSessionSetsSelectionParamsInConfiguration() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            val selectionParams =
                PhotoPickerSelectionParams.Builder()
                    .setMaxMediaItemSizeInBytes(MAX_MEDIA_ITEM_SIZE_BYTES)
                    .setMaxVideoDuration(MAX_VIDEO_DURATION)
                    .setMinVideoDuration(MIN_VIDEO_DURATION)
                    .setMaxMediaItemResolutionInPixels(MAX_MEDIA_ITEM_RESOLUTION_PIXELS)
                    .setMinMediaItemResolutionInPixels(MIN_MEDIA_ITEM_RESOLUTION_PIXELS)
                    .setMimeTypes(MIME_TYPES)
                    .setMaxSelectionBatchSizeInBytes(MAX_SELECTION_BATCH_SIZE_BYTES)
                    .build()
            val featureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder().setSelectionParams(selectionParams).build()
            entryPoint.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage("Expected configuration to contain the selection params value")
                .that(configuration.selectionParams)
                .isNotNull()

            val receivedSelectionParams = configuration.selectionParams!!
            assertWithMessage("Expected configuration to contain the max media item size")
                .that(receivedSelectionParams.maxMediaItemSizeInBytes)
                .isEqualTo(MAX_MEDIA_ITEM_SIZE_BYTES)
            assertWithMessage("Expected configuration to contain the max video duration")
                .that(receivedSelectionParams.maxVideoDuration)
                .isEqualTo(MAX_VIDEO_DURATION)
            assertWithMessage("Expected configuration to contain the min video duration")
                .that(receivedSelectionParams.minVideoDuration)
                .isEqualTo(MIN_VIDEO_DURATION)
            assertWithMessage("Expected configuration to contain the max media item resolution")
                .that(receivedSelectionParams.maxMediaItemResolutionInPixels)
                .isEqualTo(MAX_MEDIA_ITEM_RESOLUTION_PIXELS)
            assertWithMessage("Expected configuration to contain the min media item resolution")
                .that(receivedSelectionParams.minMediaItemResolutionInPixels)
                .isEqualTo(MIN_MEDIA_ITEM_RESOLUTION_PIXELS)
            assertWithMessage("Expected configuration to contain the mime types")
                .that(receivedSelectionParams.mimeTypes)
                .isEqualTo(MIME_TYPES)
            assertWithMessage("Expected configuration to contain the max selection batch size")
                .that(receivedSelectionParams.maxSelectionBatchSizeInBytes)
                .isEqualTo(MAX_SELECTION_BATCH_SIZE_BYTES)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_EMBEDDED_PICKER_V2_APIS)
    fun testSessionSetsEmbeddedUiCustomizationParamsInConfiguration() {
        val uiCustomizationOptions =
            EmbeddedPhotoPickerUiCustomizationParams.Builder()
                .setAspectRatio(EmbeddedPhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16)
                .setSelectionBarVisibleInExpandedMode(false)
                .build()

        val featureInfo =
            EmbeddedPhotoPickerFeatureInfo.Builder()
                .setEmbeddedUiCustomizationParams(uiCustomizationOptions)
                .build()

        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // Create a session with the component and let it initialize.
            getSessionUnderTest(component)
            advanceTimeBy(100)

            // Manually update the feature info since we have a custom one
            entryPoint.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)
            advanceTimeBy(100)

            val configuration = entryPoint.configurationManager().get().configuration.value
            assertWithMessage(
                    "Expected configuration to contain the embedded ui customization options"
                )
                .that(configuration.embeddedUiCustomizationParams!!.aspectRatio)
                .isEqualTo(EmbeddedPhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16)
            assertWithMessage("Expected configuration to contain selection bar visible as false")
                .that(
                    configuration.embeddedUiCustomizationParams!!
                        .isSelectionBarVisibleInExpandedMode()
                )
                .isEqualTo(false)
        }
    }

    @Test
    fun testSelectionUpdateGrantsAndRevokesPermissionSuccess() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()

            setUpTestDataWithStubProvider(mediaCount = 20)

            val session = getSessionUnderTest(component)

            advanceTimeBy(100)

            // Now the view is in the test's compose tree, so do a simple check to make sure
            // the view actually initialized and the test can locate the photo grid / modify the
            // selection.
            composeTestRule.setContent {
                // Wrap the surfacePackage inside of an [AndroidView] to make the view accessible to
                // the test.
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }

            composeTestRule.waitForIdle()

            // Get all image nodes
            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        value = MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Make list of indices to select
            var indicesToSelect = setOf(2, 0, 4) // Select images at indices 2, 0, and 4
            var expectedUris: List<Uri> = constructUrisForIndices(indicesToSelect)

            // Filter image nodes based on the indices to select and performClick
            performClickForIndices(allImageNodes, indicesToSelect)

            // Wait for PhotoGridViewModel to modify Selection
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Ensure the click handler correctly ran by checking the selection snapshot.
            assertWithMessage("Expected selection to contain an item, but it did not.")
                .that(selection.get().snapshot().size)
                .isEqualTo(3)

            // Verify that grantUriPermission is invoked for all newly selected media.
            verify(mockTextContextWrapper, times(3)).grantUriPermission(capture(uriCaptor))
            var capturedUris = uriCaptor.allValues

            assertThat(capturedUris.toList()).containsExactlyElementsIn(expectedUris)

            // Verify that client callback is invoked for all uris that were successfully
            // granted permission
            verify(mockClient, times(1)).onUriPermissionGranted(expectedUris)

            clearInvocations(mockTextContextWrapper, mockClient)

            // Make list of indices to deselect.
            val indicesToDeselect = setOf(2, 0) // Deselect images at indices 2, 0
            // Get difference of two list which is the final selected uris and get expectedUri list.
            expectedUris = constructUrisForIndices(indicesToDeselect)

            // Filter image nodes based on the indices to select and performClick
            performClickForIndices(allImageNodes, indicesToDeselect)

            // Wait for PhotoGridViewModel to modify Selection
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            assertWithMessage("Expected selection to contain an item, but it did not.")
                .that(selection.get().snapshot().size)
                .isEqualTo(1)

            // Verify that revokeUriPermission is invoked for all newly deselected media.
            verify(mockTextContextWrapper, times(2)).revokeUriPermission(capture(uriCaptor2))
            capturedUris = uriCaptor2.allValues

            assertThat(capturedUris.toList()).containsExactlyElementsIn(expectedUris)

            // Verify that client callback is invoked for all uris that were successfully
            // revoked permission
            verify(mockClient, times(1)).onUriPermissionRevoked(expectedUris)

            clearInvocations(mockTextContextWrapper, mockClient)

            // Make list of indices to select again
            indicesToSelect = setOf(7, 8) // Select images at indices 7,8
            expectedUris = constructUrisForIndices(indicesToSelect)

            // Filter image nodes based on the indices to select and performClick
            performClickForIndices(allImageNodes, indicesToSelect)

            // Wait for PhotoGridViewModel to modify Selection
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            assertWithMessage("Expected selection to contain an item, but it did not.")
                .that(selection.get().snapshot().size)
                .isEqualTo(3)

            // Verify that grantUriPermission is invoked for all newly selected media.
            verify(mockTextContextWrapper, times(2)).grantUriPermission(capture(uriCaptor3))
            capturedUris = uriCaptor3.allValues

            assertThat(capturedUris).containsExactlyElementsIn(expectedUris)

            // Verify that client callback is invoked for all uris that were successfully
            // granted permission
            verify(mockClient, times(1)).onUriPermissionGranted(expectedUris)
        }

    @Test
    fun testSelectionGrantOrRevokePermissionFailed() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()

            setUpTestDataWithStubProvider(mediaCount = 20)

            // Mark image at node 0 as media item we aren't able to grant permission.
            val grantFailureUri = constructUrisForIndices(setOf(0))[0]
            whenever(mockTextContextWrapper.grantUriPermission(grantFailureUri)) {
                EmbeddedService.GrantResult.FAILURE
            }

            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            // Now the view is in the test's compose tree, so do a simple check to make sure
            // the view actually initialized and the test can locate the photo grid / modify the
            // selection.
            composeTestRule.setContent {
                // Wrap the surfacePackage inside of an [AndroidView] to make the view accessible to
                // the test.
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }

            composeTestRule.waitForIdle()

            // Get all image nodes
            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        value = MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Make list of indices to select
            var indicesToSelect = setOf(2, 0, 4) // Select images at indices 2, 0, and 4
            var expectedUris: List<Uri> = constructUrisForIndices(indicesToSelect)

            // Filter image nodes based on the indices to select and performClick
            performClickForIndices(allImageNodes, indicesToSelect)

            // Wait for PhotoGridViewModel to modify Selection
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Ensure the click handler correctly ran by checking the selection snapshot.
            assertWithMessage("Expected selection to contain an item, but it did not.")
                .that(selection.get().snapshot().size)
                .isEqualTo(3)

            // Verify that client callback is invoked for all uris that were successfully
            // granted permission and never for the uri that we failed granting permission
            verify(mockTextContextWrapper, times(3)).grantUriPermission(capture(uriCaptor))
            var capturedUris = uriCaptor.allValues

            assertThat(capturedUris.toList()).containsExactlyElementsIn(expectedUris)

            verify(mockClient, never()).onUriPermissionGranted(expectedUris)
            verify(mockClient, times(1)).onUriPermissionGranted(expectedUris - grantFailureUri)

            clearInvocations(mockTextContextWrapper, mockClient)

            // Mark image at node 2 as media item we aren't able to revoke permission.
            val revokeFailureUri = constructUrisForIndices(setOf(2))[0]
            whenever(mockTextContextWrapper.revokeUriPermission(revokeFailureUri)) {
                EmbeddedService.GrantResult.FAILURE
            }

            // Make list of indices to select
            var indicesToDeselect = setOf(2) // Deselect image at indices 2
            expectedUris = constructUrisForIndices(indicesToDeselect)

            // Filter image nodes based on the indices to select and performClick
            performClickForIndices(allImageNodes, indicesToDeselect)

            // Wait for PhotoGridViewModel to modify Selection
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Ensure the click handler correctly ran by checking the selection snapshot.
            assertWithMessage("Expected selection to contain an item, but it did not.")
                .that(selection.get().snapshot().size)
                .isEqualTo(2) // images at indices 0, 4 are still selected

            // Verify client callback is never invoked if we failed to revoke permission to uri
            verify(mockTextContextWrapper, times(1)).revokeUriPermission(capture(uriCaptor2))
            capturedUris = uriCaptor2.allValues

            assertThat(capturedUris.toList()).containsExactlyElementsIn(expectedUris)

            verify(mockClient, never()).onUriPermissionRevoked(listOf(revokeFailureUri))
        }

    @Test
    fun testSessionNotifyResizedChangesViewSize() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()

            val session = getSessionUnderTest(component)
            advanceUntilIdle()

            // Now the view is in the test's compose tree, so do a simple check to make sure
            // the view actually initialized and the test can locate the photo grid / modify the
            // selection.
            composeTestRule.setContent {
                // Wrap the surfacePackage inside of an [AndroidView] to make the view accessible to
                // the test.
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()

            composeTestRule.waitUntil { session.getView().width > 0 }

            val initialWidth = session.getView().width
            val initialHeight = session.getView().height

            val newWidth = initialWidth / 2
            val newHeight = initialHeight / 2

            session.notifyResized(newWidth, newHeight)
            advanceUntilIdle()

            // Wait for the view to resize
            composeTestRule.waitUntil { session.getView().width == newWidth }

            assertWithMessage("Expected view's width to be resized")
                .that(session.getView().width)
                .isEqualTo(newWidth)

            assertWithMessage("Expected view's height to be resized")
                .that(session.getView().height)
                .isEqualTo(newHeight)
        }

    @Test
    fun testSessionNotifyConfigurationChangedOnThemeChange() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            // Now the view is in the test's compose tree, so do a simple check to make sure
            // the view actually initialized and the test can locate the photo grid / modify the
            // selection.
            composeTestRule.setContent {
                // Wrap the surfacePackage inside of an [AndroidView] to make the view accessible to
                // the test.
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }

            session.notifyPhotopickerExpanded(true)
            advanceTimeBy(100)

            val resources = getTestableContext().getResources()
            // This is the label for the "Photos" tab in the picker.
            val photosTabLabel = resources.getString(R.string.photopicker_photos_nav_button_label)

            // 1. Force the initial configuration to Light Mode to establish a known baseline.
            // Using bitwise operations safely preserves the device type bits.
            val baseConfig = Configuration(getTestableContext().resources.configuration)
            baseConfig.uiMode =
                (baseConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    Configuration.UI_MODE_NIGHT_NO
            session.notifyConfigurationChanged(baseConfig)
            advanceTimeBy(100)

            val node = composeTestRule.onNodeWithText(photosTabLabel, useUnmergedTree = true)
            node.assertIsDisplayed()

            // Extract the color now that we are guaranteed to be in Light Mode
            val initialColor = node.extractTextColor()

            // 2. Create a new configuration and switch the theme to Dark Mode.
            // Again, using bitwise operations to safely update the bitmask.
            val darkConfig = Configuration(getTestableContext().resources.configuration)
            darkConfig.uiMode =
                (darkConfig.uiMode and Configuration.UI_MODE_NIGHT_MASK.inv()) or
                    Configuration.UI_MODE_NIGHT_YES
            session.notifyConfigurationChanged(darkConfig)
            advanceTimeBy(100)

            // Extract the color now that we are guaranteed to be in Dark Mode
            val finalColor = node.extractTextColor()

            assertWithMessage("Expected text colors to change on theme change")
                .that(initialColor)
                .isNotEqualTo(finalColor)
        }

    @Test
    fun testNotifyPhotopickerExpandedTrueHiddenFeaturesVisible() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            // Now the view is in the test's compose tree, so do a simple check to make sure
            // the view actually initialized and the test can locate the photo grid / modify the
            // selection.
            composeTestRule.setContent {
                // Wrap the surfacePackage inside of an [AndroidView] to make the view accessible to
                // the test.
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }

            val resources = getTestableContext().getResources()
            // This is the label for the "Photos" tab in the picker.
            val photosTabLabel = resources.getString(R.string.photopicker_photos_nav_button_label)

            composeTestRule.onNodeWithContentDescription(photosTabLabel).assertDoesNotExist()

            session.notifyPhotopickerExpanded(true)
            advanceTimeBy(100)

            composeTestRule
                .onNodeWithContentDescription(photosTabLabel)
                .assertExists()
                .assertIsDisplayed()
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_SELECTION_PARAMS_API,
        Flags.FLAG_ENABLE_PHOTOPICKER_SELECTION_PARAMS_USAGE,
    )
    fun testSelectionRespectsBatchSizeLimit() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val entryPoint = EntryPoints.get(component, Session.EmbeddedEntryPoint::class.java)

            // 2048 bytes limit. Each stub media item is 1000 bytes.
            val selectionParams =
                PhotoPickerSelectionParams.Builder()
                    .setMaxSelectionBatchSizeInBytes(MAX_SELECTION_BATCH_SIZE_BYTES)
                    .build()
            val featureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder().setSelectionParams(selectionParams).build()

            val session = getSessionUnderTest(component)
            advanceTimeBy(100)

            entryPoint.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)
            advanceTimeBy(100)

            setUpTestDataWithStubProvider(mediaCount = 10)

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        value = MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Select 3 items. Each is 1000 bytes. Total 3000 bytes > 2048 bytes limit.
            performClickForIndices(allImageNodes, setOf(0, 1, 2))

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            // Only the first item should be selected.
            assertWithMessage("Expected selection to respect batch size limit")
                .that(selection.get().snapshot().size)
                .isEqualTo(2)
        }

    @Test
    fun testApiCallOnClosedSession_callsOnSessionError() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)

            // Mock the binder to be alive to ensure the error callback is triggered.
            val mockBinder = mock(IBinder::class.java)
            whenever(mockClient.asBinder()).thenReturn(mockBinder)
            whenever(mockBinder.isBinderAlive()).thenReturn(true)

            // Close the session, which should make it inactive.
            session.close()
            advanceTimeBy(100)

            // Clear any invocations on the mock client that may have occurred during
            // session.close()
            clearInvocations(mockClient)

            // Attempt to call another method on the now-closed session.
            session.notifyVisibilityChanged(true)

            // Verify that the client was notified of an error.
            verify(mockClient).onSessionError(exceptionCaptor.capture())

            // Assert that the correct exception type and message were passed.
            val capturedException = exceptionCaptor.value
            assertThat(capturedException.cause).isInstanceOf(IllegalStateException::class.java)
            assertThat(capturedException.cause?.message)
                .isEqualTo("Attempted to use a session that has already been closed.")
        }

    @Test
    fun testCloseOnClosedSession_callsOnSessionError() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)

            // Mock the binder to be alive to ensure the error callback is triggered.
            val mockBinder = mock(IBinder::class.java)
            whenever(mockClient.asBinder()).thenReturn(mockBinder)
            whenever(mockBinder.isBinderAlive()).thenReturn(true)

            // Close the session, which should make it inactive.
            session.close()
            advanceTimeBy(100)

            // Clear any invocations on the mock client that may have occurred during
            // session.close()
            clearInvocations(mockClient)

            // Attempt to call close() again on the now-closed session.
            session.close()

            // Verify that the client was notified of an error.
            verify(mockClient).onSessionError(exceptionCaptor.capture())

            // Assert that the correct exception type and message were passed.
            val capturedException = exceptionCaptor.value
            assertThat(capturedException.cause).isInstanceOf(IllegalStateException::class.java)
            assertThat(capturedException.cause?.message)
                .isEqualTo("Attempted to use a session that has already been closed.")
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testSessionClose_persistsLocationChoice() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)

            // Set up the state as if the user made a choice
            session._locationMetadataViewModel.updateLocationSharingState(
                LocationSharingState.Loaded(true)
            )

            // Trigger session.close()
            session.close()
            advanceTimeBy(100)

            // Verify persistence
            val testManager = locationSharingManager as TestLocationSharingManagerImpl
            assertWithMessage("Expected location sharing choice to be persisted on session close")
                .that(testManager.invokeCount)
                .isEqualTo(1)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testSessionClose_buttonNotVisible_stateIsUninitialized_doesNotPersist() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)

            // Set up the state: Button is NOT visible (Uninitialized)
            session._locationMetadataViewModel.updateLocationSharingState(
                LocationSharingState.Uninitialized
            )

            // Trigger session.close()
            session.close()
            advanceTimeBy(100)

            // Verify no persistence occurred because the state was not Loaded
            val testManager = locationSharingManager as TestLocationSharingManagerImpl
            assertWithMessage(
                    "Expected no persistence on session close when button is not visible (Uninitialized)"
                )
                .that(testManager.invokeCount)
                .isEqualTo(0)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testSessionClose_buttonNotVisible_stateIsLoading_doesNotPersist() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val session = getSessionUnderTest(component)

            // Set up the state: Button is NOT visible (Loading)
            session._locationMetadataViewModel.updateLocationSharingState(
                LocationSharingState.Loading
            )

            // Trigger session.close()
            session.close()
            advanceTimeBy(100)

            // Verify no persistence occurred because the state was not Loaded
            val testManager = locationSharingManager as TestLocationSharingManagerImpl
            assertWithMessage(
                    "Expected no persistence on session close when button is not visible (Loading)"
                )
                .that(testManager.invokeCount)
                .isEqualTo(0)
        }

    /**
     * Verifies that when the Location Metadata feature is completely disabled, the selection flow
     * grants and revokes the unmodified original URIs.
     */
    @Test
    @DisableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_locationMetadataDisabled_usesOriginalUri() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder().setMaxSelectionLimit(10).build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            val mediaList = setupTestWithValidPickerMediaUris(listOf("901"))
            val expectedUri = mediaList[0].mediaUri // Should remain unmodified

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()
            clearInvocations(mockTextContextWrapper, mockClient)

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Select via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).grantUriPermission(expectedUri)
            verify(mockClient).onUriPermissionGranted(listOf(expectedUri))

            // Deselect via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).revokeUriPermission(expectedUri)
            verify(mockClient).onUriPermissionRevoked(listOf(expectedUri))
        }

    /**
     * Verifies that when location metadata is requested and the user shares location, the selection
     * flow appends the `.location-true` attribute to the granted/revoked URIs.
     */
    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_locationMetadataRequestedAndShared_usesModifiedUri() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setRequestLocationMetadata(true)
                    .setMaxSelectionLimit(10)
                    .build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            val mediaList = setupTestWithValidPickerMediaUris(listOf("902"))

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()
            clearInvocations(mockTextContextWrapper, mockClient)

            // Simulate user sharing location
            session._locationMetadataViewModel.updateLocationSharingState(
                LocationSharingState.Loaded(true)
            )
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            val expectedModifiedUri =
                Uri.parse(
                    mediaList[0]
                        .mediaUri
                        .toString()
                        .replaceFirst("/picker/", "/picker.location-true/")
                )
            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Select via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).grantUriPermission(expectedModifiedUri)
            verify(mockClient).onUriPermissionGranted(listOf(expectedModifiedUri))

            // Deselect via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).revokeUriPermission(expectedModifiedUri)
            verify(mockClient).onUriPermissionRevoked(listOf(expectedModifiedUri))
        }

    /**
     * Verifies that when location metadata is requested but the user denies it, the selection flow
     * leaves the `picker/` URI unmodified.
     */
    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_locationMetadataRequestedAndDenied_usesOriginalUri() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setRequestLocationMetadata(true)
                    .setMaxSelectionLimit(10)
                    .build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            val mediaList = setupTestWithValidPickerMediaUris(listOf("903"))
            val expectedUri = mediaList[0].mediaUri // Denied means unmodified for picker/ segment

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()
            clearInvocations(mockTextContextWrapper, mockClient)

            // Simulate user denying location
            session._locationMetadataViewModel.updateLocationSharingState(
                LocationSharingState.Loaded(false)
            )
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Select via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).grantUriPermission(expectedUri)
            verify(mockClient).onUriPermissionGranted(listOf(expectedUri))

            // Deselect via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).revokeUriPermission(expectedUri)
            verify(mockClient).onUriPermissionRevoked(listOf(expectedUri))
        }

    /**
     * Verifies that if location metadata is not requested by the caller, the selection flow leaves
     * the `picker/` URI unmodified.
     */
    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_locationMetadataNotRequested_usesOriginalUri() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setRequestLocationMetadata(false)
                    .setMaxSelectionLimit(10)
                    .build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            val mediaList = setupTestWithValidPickerMediaUris(listOf("904"))
            val expectedUri = mediaList[0].mediaUri // Not requested means unmodified

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()
            clearInvocations(mockTextContextWrapper, mockClient)

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // Select via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).grantUriPermission(expectedUri)
            verify(mockClient).onUriPermissionGranted(listOf(expectedUri))

            // Deselect via UI Click
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            verify(mockTextContextWrapper).revokeUriPermission(expectedUri)
            verify(mockClient).onUriPermissionRevoked(listOf(expectedUri))
        }

    /**
     * Iterates through unresolved, non-blocking states ([LocationSharingState.Uninitialized] and
     * [LocationSharingState.Loading]). Proves that if a user selects media while the database is
     * still being queried (before the UI is blocked by the consent dialog), the system safely
     * defaults to redacting location sharing, keeping the URI unmodified.
     */
    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_unresolvedNonBlockingStates_usesOriginalUri() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setRequestLocationMetadata(true)
                    .setMaxSelectionLimit(10)
                    .build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            val unresolvedNonBlockingStates =
                listOf(LocationSharingState.Uninitialized, LocationSharingState.Loading)

            val mediaIds = unresolvedNonBlockingStates.indices.map { (910 + it).toString() }
            val mediaList = setupTestWithValidPickerMediaUris(mediaIds)

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            for ((index, state) in unresolvedNonBlockingStates.withIndex()) {
                clearInvocations(mockTextContextWrapper, mockClient)

                session._locationMetadataViewModel.updateLocationSharingState(state)
                advanceTimeBy(100)
                composeTestRule.waitForIdle()

                val testMedia = mediaList[index]
                val expectedUri = testMedia.mediaUri // Should remain unmodified

                performClickForIndices(allImageNodes, setOf(index))
                advanceTimeBy(100)
                composeTestRule.waitForIdle()

                verify(mockTextContextWrapper).grantUriPermission(expectedUri)
                verify(mockClient).onUriPermissionGranted(listOf(expectedUri))

                performClickForIndices(allImageNodes, setOf(index))
                advanceTimeBy(100)
                composeTestRule.waitForIdle()

                verify(mockTextContextWrapper).revokeUriPermission(expectedUri)
                verify(mockClient).onUriPermissionRevoked(listOf(expectedUri))
            }
        }

    /**
     * Verifies a complete end-to-end user flow where the user INCLUDES location initially, then
     * toggles the location button to disabled between selections. Proves that [grantedUrisMap]
     * safely tracks and revokes the exact modified URI variant issued for each individual media
     * item regardless of current state.
     */
    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_fullUserFlow_includesLocationThenToggles() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setRequestLocationMetadata(true)
                    .setMaxSelectionLimit(10)
                    .build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            // Setup two unique media items for the two stages of our flow
            val mediaList = setupTestWithValidPickerMediaUris(listOf("920", "921"))
            val expectedModifiedUriForItem1 =
                Uri.parse(
                    mediaList[0]
                        .mediaUri
                        .toString()
                        .replaceFirst("/picker/", "/picker.location-true/")
                )
            val expectedUriForItem2 = mediaList[1].mediaUri // Denied later, so remains unmodified

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // 1. Session opens -> User Consent Dialog is visible (State is NoState).
            // Click "Include location" natively through the Compose UI
            val resources = getTestableContext().resources
            val includeString = resources.getString(R.string.photopicker_location_include)
            composeTestRule.onNodeWithText(includeString).assertIsDisplayed().performClick()

            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()
            clearInvocations(mockTextContextWrapper, mockClient)

            // 2. User clicks Media 1
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 3. Verify Grant for Media 1 (.location-true)
            verify(mockTextContextWrapper).grantUriPermission(expectedModifiedUriForItem1)
            verify(mockClient).onUriPermissionGranted(listOf(expectedModifiedUriForItem1))
            clearInvocations(mockTextContextWrapper, mockClient)

            // 4. User toggles Location Button (Native UI click)
            val toggleDesc = resources.getString(R.string.photopicker_location_included)
            composeTestRule
                .onNodeWithContentDescription(toggleDesc)
                .assertIsDisplayed()
                .performClick()
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 5. User clicks Media 2
            performClickForIndices(allImageNodes, setOf(1))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 6. Verify Grant for Media 2 (Original URI)
            verify(mockTextContextWrapper).grantUriPermission(expectedUriForItem2)
            verify(mockClient).onUriPermissionGranted(listOf(expectedUriForItem2))
            clearInvocations(mockTextContextWrapper, mockClient)

            // 7. User revokes (deselects) BOTH media items by clicking them again
            performClickForIndices(allImageNodes, setOf(0, 1))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 8. Verify Revoke correctly processes both exact URI variants simultaneously
            verify(mockTextContextWrapper, times(2)).revokeUriPermission(capture(uriCaptor))
            assertThat(uriCaptor.allValues)
                .containsExactly(expectedModifiedUriForItem1, expectedUriForItem2)

            verify(mockClient).onUriPermissionRevoked(capture(uriListCaptor))
            assertThat(uriListCaptor.value)
                .containsExactly(expectedModifiedUriForItem1, expectedUriForItem2)
        }

    /**
     * Verifies a complete end-to-end user flow where the user DENIES location initially, then
     * toggles the location button to enabled between selections. Proves that [grantedUrisMap]
     * safely tracks and revokes the exact modified URI variant issued for each individual media
     * item regardless of current state.
     */
    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testSelectionUpdateGrantsAndRevokes_fullUserFlow_doesNotIncludeLocationThenToggles() =
        testScope.runTest {
            val component = embeddedServiceComponentBuilder.build()
            val customFeatureInfo =
                EmbeddedPhotoPickerFeatureInfo.Builder()
                    .setRequestLocationMetadata(true)
                    .setMaxSelectionLimit(10)
                    .build()
            val session = getSessionUnderTest(component, customFeatureInfo)

            // Setup two unique media items for the two stages of our flow
            val mediaList = setupTestWithValidPickerMediaUris(listOf("930", "931"))
            val expectedUri1 = mediaList[0].mediaUri // Denied initially, so remains unmodified
            val expectedModifiedUri2 =
                Uri.parse(
                    mediaList[1]
                        .mediaUri
                        .toString()
                        .replaceFirst("/picker/", "/picker.location-true/")
                )

            composeTestRule.setContent {
                AndroidView(
                    factory = {
                        SurfaceView(getTestableContext()).apply {
                            setChildSurfacePackage(session.surfacePackage)
                        }
                    }
                )
            }
            composeTestRule.waitForIdle()

            val allImageNodes =
                composeTestRule.onAllNodes(
                    hasContentDescription(
                        MEDIA_ITEM_CONTENT_DESCRIPTION_SUBSTRING,
                        substring = true,
                    )
                )

            // 1. Session opens -> User Consent Dialog is visible (State is NoState).
            // Click "Don't include" natively through the Compose UI
            val resources = getTestableContext().resources
            val dontIncludeString = resources.getString(R.string.photopicker_location_dont_include)
            composeTestRule.onNodeWithText(dontIncludeString).assertIsDisplayed().performClick()

            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()
            clearInvocations(mockTextContextWrapper, mockClient)

            // 2. User clicks Media 1
            performClickForIndices(allImageNodes, setOf(0))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 3. Verify Grant for Media 1 (Original URI)
            verify(mockTextContextWrapper).grantUriPermission(expectedUri1)
            verify(mockClient).onUriPermissionGranted(listOf(expectedUri1))
            clearInvocations(mockTextContextWrapper, mockClient)

            // 4. User toggles Location Button (Native UI click)
            val toggleDesc = resources.getString(R.string.photopicker_location_not_included)
            composeTestRule
                .onNodeWithContentDescription(toggleDesc)
                .assertIsDisplayed()
                .performClick()
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 5. User clicks Media 2
            performClickForIndices(allImageNodes, setOf(1))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 6. Verify Grant for Media 2 (.location-true)
            verify(mockTextContextWrapper).grantUriPermission(expectedModifiedUri2)
            verify(mockClient).onUriPermissionGranted(listOf(expectedModifiedUri2))
            clearInvocations(mockTextContextWrapper, mockClient)

            // 7. User revokes (deselects) BOTH media items by clicking them again
            performClickForIndices(allImageNodes, setOf(0, 1))
            advanceTimeBy(100)
            advanceUntilIdle()
            composeTestRule.waitForIdle()

            // 8. Verify Revoke correctly processes both exact URI variants simultaneously
            verify(mockTextContextWrapper, times(2)).revokeUriPermission(capture(uriCaptor))
            assertThat(uriCaptor.allValues).containsExactly(expectedUri1, expectedModifiedUri2)

            verify(mockClient).onUriPermissionRevoked(capture(uriListCaptor))
            assertThat(uriListCaptor.value).containsExactly(expectedUri1, expectedModifiedUri2)
        }

    /** Gets the correct nodes of media item for given indices and performs click. */
    private fun performClickForIndices(
        allImageNodes: SemanticsNodeInteractionCollection,
        indicesToSelect: Set<Int>,
    ) {
        var imageNodesToSelect =
            indicesToSelect.mapNotNull { index ->
                try {
                    allImageNodes.get(index)
                } catch (e: AssertionError) {
                    // Fail the test if no node found at given position
                    fail("Unexpected AssertionError: Index out of bounds") // Fail the test
                    null
                }
            }

        for (node in imageNodesToSelect) {
            node.assert(hasClickAction()).assertIsDisplayed().performClick()
        }
    }

    /** Using [StubProvider] as a backing provider, set custom number of media */
    private fun setUpTestDataWithStubProvider(mediaCount: Int): List<Media> {
        val stubProvider =
            Provider(
                authority = StubProvider.AUTHORITY,
                mediaSource = MediaSource.LOCAL,
                uid = 1,
                displayName = "Stub Provider",
            )

        val testDataService = dataService.get() as? TestDataServiceImpl
        checkNotNull(testDataService) { "Expected a TestDataServiceImpl" }
        testDataService.setAvailableProviders(listOf(stubProvider))
        testDataService.collectionInfo.put(
            stubProvider,
            CollectionInfo(
                authority = stubProvider.authority,
                collectionId = null,
                accountName = null,
            ),
        )

        val testImages = StubProvider.getTestMediaFromStubProvider(mediaCount)
        testDataService.mediaList = testImages
        return testImages
    }

    /**
     * Fake [ContextWrapper] class to mock [ContextWrapper#grantUriPermission] and
     * [ContextWrapper#revokeUriPermission] in tests.
     *
     * These methods by default return Success. Tests can manipulate the behaviour for specific uri
     * in their tests as we are spying this class instead of mocking.
     */
    open class FakeTestContextWrapper {
        open fun grantUriPermission(uri: Uri): EmbeddedService.GrantResult {
            return EmbeddedService.GrantResult.SUCCESS
        }

        open fun revokeUriPermission(uri: Uri): EmbeddedService.GrantResult {
            return EmbeddedService.GrantResult.SUCCESS
        }
    }

    /**
     * Constructs URI for given indices for test.
     *
     * Follows format "content://stubprovider/$id"
     */
    private fun constructUrisForIndices(uriIndices: Set<Int>): List<Uri> {
        val newUris = uriIndices.map { index -> Uri.parse("content://stubprovider/${index + 1}") }
        return newUris
    }

    private fun SemanticsNodeInteraction.extractTextColor(): Color? {
        val textLayoutResults = mutableListOf<TextLayoutResult>()
        this.fetchSemanticsNode()
            .config
            .getOrNull(SemanticsActions.GetTextLayoutResult)
            ?.action
            ?.invoke(textLayoutResults)
        return if (textLayoutResults.isEmpty()) {
            null // No text found, return null
        } else {
            textLayoutResults.first().layoutInput.style.color
        }
    }

    @Test
    fun testSession_whenKeyguardLockedOnInit_throwsAndNotifiesError() =
        testScope.runTest {
            val uiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val testContext = getTestableContext()
            val (displayId, width, height) = assumeDisplaysAndGetDisplayDataForTestDevice()
            val component = embeddedServiceComponentBuilder.build()

            val wasLockDisabled =
                uiDevice.executeShellCommand("locksettings get-disabled").trim().toBoolean()
            try {
                uiDevice.executeShellCommand("locksettings set-disabled false")
                uiDevice.sleep()
                advanceTimeBy(1000)
                composeTestRule.waitForIdle()
                val keyguardManager = testContext.getSystemService(KeyguardManager::class.java)
                assumeTrue("Device keyguard is not locked", keyguardManager?.isKeyguardLocked == true)

                val thrown =
                    assertThrows(IllegalStateException::class.java) {
                        Session(
                            context = testContext,
                            clientPackageName = testContext.packageName,
                            clientUid = Process.myUid(),
                            component = component,
                            width = width,
                            height = height,
                            displayId = displayId,
                            hostToken = Binder(),
                            featureInfo = featureInfo,
                            clientCallback = mockClient,
                            grantUriPermission = { _, uri -> mockTextContextWrapper.grantUriPermission(uri) },
                            revokeUriPermission = { _, uri -> mockTextContextWrapper.revokeUriPermission(uri) },
                            onSessionClosed = { isSessionClosedCallbackCalled = true },
                        )
                    }
                assertThat(thrown.message)
                    .isEqualTo("Cannot open EmbeddedPhotoPickerSession when device is locked.")

                verify(mockClient).onSessionError(exceptionCaptor.capture())
                val capturedException = exceptionCaptor.value
                val cause = capturedException.cause
                assertThat(cause).isInstanceOf(IllegalStateException::class.java)
                assertThat(cause?.message)
                    .isEqualTo("Cannot open EmbeddedPhotoPickerSession when device is locked.")
            } finally {
                if (wasLockDisabled) {
                    uiDevice.executeShellCommand("locksettings set-disabled true")
                }
            }
        }

    @Test
    fun testSession_whenKeyguardLockedOnInit_handlesRemoteExceptionAndMarksInactive() =
        testScope.runTest {
            val uiDevice = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
            val testContext = getTestableContext()
            val (displayId, width, height) = assumeDisplaysAndGetDisplayDataForTestDevice()
            val component = embeddedServiceComponentBuilder.build()

            val mockClientWithDeadBinder = mock(IEmbeddedPhotoPickerClient::class.java)
            org.mockito.Mockito.doThrow(android.os.RemoteException("Binder dead"))
                .`when`(mockClientWithDeadBinder)
                .onSessionError(any(ParcelableException::class.java))

            val wasLockDisabled =
                uiDevice.executeShellCommand("locksettings get-disabled").trim().toBoolean()
            try {
                uiDevice.executeShellCommand("locksettings set-disabled false")
                uiDevice.sleep()
                advanceTimeBy(1000)
                composeTestRule.waitForIdle()
                val keyguardManager = testContext.getSystemService(KeyguardManager::class.java)
                assumeTrue("Device keyguard is not locked", keyguardManager?.isKeyguardLocked == true)

                var observedIsActive: Boolean? = null
                val thrown =
                    assertThrows(IllegalStateException::class.java) {
                        object :
                            Session(
                                context = testContext,
                                clientPackageName = testContext.packageName,
                                clientUid = Process.myUid(),
                                component = component,
                                width = width,
                                height = height,
                                displayId = displayId,
                                hostToken = Binder(),
                                featureInfo = featureInfo,
                                clientCallback = mockClientWithDeadBinder,
                                grantUriPermission = { _, uri ->
                                    mockTextContextWrapper.grantUriPermission(uri)
                                },
                                revokeUriPermission = { _, uri ->
                                    mockTextContextWrapper.revokeUriPermission(uri)
                                },
                                onSessionClosed = { isSessionClosedCallbackCalled = true },
                            ) {
                            init {
                                observedIsActive = isActive.get()
                            }
                        }
                    }
                assertThat(thrown.message)
                    .isEqualTo("Cannot open EmbeddedPhotoPickerSession when device is locked.")

                // Verify client callback was attempted and caught
                verify(mockClientWithDeadBinder)
                    .onSessionError(any(ParcelableException::class.java))

                // Verify session never reached child init and was safely marked inactive
                assertThat(observedIsActive).isNull()
            } finally {
                if (wasLockDisabled) {
                    uiDevice.executeShellCommand("locksettings set-disabled true")
                }
            }
        }
}
