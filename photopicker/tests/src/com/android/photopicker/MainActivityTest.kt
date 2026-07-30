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

package com.android.photopicker

import android.app.Activity.RESULT_CANCELED
import android.app.Activity.RESULT_OK
import android.content.ComponentName
import android.content.ContentProvider
import android.content.ContentResolver
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.UserProperties
import android.net.ConnectivityManager
import android.net.Uri
import android.os.Bundle
import android.os.Process
import android.os.UserHandle
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import android.provider.MediaStore.PICKER_TRANSCODE_CALL
import android.provider.MediaStore.PICKER_TRANSCODE_RESULT
import android.test.mock.MockContentResolver
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ActivityScenario.launchActivityForResult
import androidx.test.platform.app.InstrumentationRegistry
import androidx.test.uiautomator.By
import androidx.test.uiautomator.UiDevice
import androidx.test.uiautomator.Until
import com.android.modules.utils.build.SdkLevel
import com.android.photopicker.core.ActivityModule
import com.android.photopicker.core.ApplicationModule
import com.android.photopicker.core.ApplicationOwned
import com.android.photopicker.core.Background
import com.android.photopicker.core.EmbeddedServiceModule
import com.android.photopicker.core.Main
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.features.locationmetadata.LocationSharingManager
import com.android.photopicker.features.locationmetadata.LocationSharingState
import com.android.photopicker.features.locationmetadata.TestLocationSharingManagerImpl
import com.android.photopicker.features.preparemedia.TranscoderImpl
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.util.test.StubProvider
import com.android.photopicker.util.test.mockSystemService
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
import java.util.regex.Pattern
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assume.assumeFalse
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.Mock
import org.mockito.Mockito.any
import org.mockito.Mockito.anyInt
import org.mockito.Mockito.anyString
import org.mockito.MockitoAnnotations

/** This test class will run Photopicker's actual MainActivity. */
@UninstallModules(ApplicationModule::class, ActivityModule::class, EmbeddedServiceModule::class)
@HiltAndroidTest
@OptIn(ExperimentalCoroutinesApi::class)
class MainActivityTest {

    // Regex that tests package names for a "documentsui" segment.
    val DOCUMENTSUI_PACKAGE_REGEX: Pattern = Pattern.compile(".*documentsui.*")

    // A regex that parses the output of `am stack list` and
    // finds any running tasks with "documentsui" in the task description.
    val STACK_LIST_REGEX: Pattern =
        Pattern.compile("taskId=(?<taskId>[0-9]+):(.+?)(documentsui)", Pattern.MULTILINE)

    val UI_TIMEOUT = 5000L

    companion object {
        private const val TEST_USER_ID = 1
        private const val PRIMARY_MEDIA_ID = "1"
        private const val SECONDARY_MEDIA_ID = "2"
        private const val MIME_TYPE_IMAGE_ALL = "image/*"
        private const val MIME_TYPE_JPEG = "image/jpeg"
    }

    private val BASE_PICKER_URI_STRING =
        "content://${StubProvider.AUTHORITY}/picker/$TEST_USER_ID/com.android.providers.media.photopicker/media/$PRIMARY_MEDIA_ID"
    private val BASE_TRANSCODED_URI_STRING =
        "content://${StubProvider.AUTHORITY}/picker_transcoded/$TEST_USER_ID/com.android.providers.media.photopicker/media/$PRIMARY_MEDIA_ID"
    private val SECONDARY_PICKER_URI_STRING =
        "content://${StubProvider.AUTHORITY}/picker/$TEST_USER_ID/com.android.providers.media.photopicker/media/$SECONDARY_MEDIA_ID"
    private val IMAGE_SIZE_EXCEEDING_LIMIT_BYTES =
        TranscoderImpl.MAX_TRANSCODING_IMAGE_SIZE_BYTES + 1L

    /** Hilt's rule needs to come first to ensure the DI container is setup for the test. */
    @get:Rule(order = 0) var hiltRule = HiltAndroidRule(this)
    @get:Rule(order = 1) var setFlagsRule = SetFlagsRule()

    val testDispatcher = StandardTestDispatcher()
    /** Overrides for ActivityModule */
    val testScope: TestScope = TestScope(testDispatcher)
    // TODO(b/535788228)
    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope

    /** Setup dependencies for the UninstallModules for the test class. */
    @Module @InstallIn(SingletonComponent::class) class TestModule : PhotopickerTestModule()

    @Inject lateinit var configurationManager: ConfigurationManager
    @Inject lateinit var mockContext: Context
    @Inject lateinit var selection: Selection<Media>
    @Inject lateinit var events: Lazy<Events>
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager
    @Mock lateinit var mockConnectivityManager: ConnectivityManager
    @Inject lateinit var locationSharingManager: LocationSharingManager

    @BindValue @ApplicationOwned val contentResolver: ContentResolver = MockContentResolver()
    private var shouldTranscodeFail = false

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        hiltRule.inject()
        // Stubs for UserMonitor
        mockSystemService(mockContext, UserManager::class.java) { mockUserManager }
        mockSystemService(mockContext, ConnectivityManager::class.java) { mockConnectivityManager }
        val resources = InstrumentationRegistry.getInstrumentation().getContext().getResources()

        if (SdkLevel.isAtLeastV()) {
            whenever(mockUserManager.getUserBadge()) {
                resources.getDrawable(R.drawable.android, /* theme= */ null)
            }
            whenever(mockUserManager.getProfileLabel()) { "label" }
            whenever(
                mockUserManager.getUserProperties(any(UserHandle::class.java))
            ) @JvmSerializableLambda { UserProperties.Builder().build() }
        }

        whenever(mockContext.contentResolver) { contentResolver }
        whenever(mockContext.packageManager) { mockPackageManager }
        whenever(mockContext.packageName) { "com.android.photopicker" }
        // Recursively return the same mockContext for all user packages to keep the stubing simple.
        whenever(mockContext.createContextAsUser(any(UserHandle::class.java), anyInt())) {
            mockContext
        }
        whenever(
            mockContext.createPackageContextAsUser(
                anyString(),
                anyInt(),
                any(UserHandle::class.java),
            )
        ) {
            mockContext
        }
        // A mock ContentProvider used to stub out the MediaProvider database.
        val stubProvider =
            object : ContentProvider() {
                override fun onCreate() = true

                override fun query(
                    uri: Uri,
                    p: Array<String>?,
                    s: String?,
                    sa: Array<String>?,
                    sortOrder: String?,
                ) = null

                override fun getType(uri: Uri) = null

                override fun insert(uri: Uri, v: ContentValues?) = null

                override fun delete(uri: Uri, s: String?, sa: Array<String>?) = 0

                override fun update(uri: Uri, v: ContentValues?, s: String?, sa: Array<String>?) = 0

                override fun call(method: String, arg: String?, extras: Bundle?): Bundle? {
                    if (method == PICKER_TRANSCODE_CALL) {
                        return Bundle().apply {
                            putBoolean(PICKER_TRANSCODE_RESULT, !shouldTranscodeFail)
                        }
                    }
                    return null
                }
            }
        val info = android.content.pm.ProviderInfo().apply { authority = StubProvider.AUTHORITY }
        stubProvider.attachInfo(mockContext, info)
        (contentResolver as MockContentResolver).addProvider(StubProvider.AUTHORITY, stubProvider)
    }

    @After
    fun teardown() {
        shouldTranscodeFail = false
        // Forcefully wipe the shared Selection memory after every test finishes
        // so that the next test starts with a completely empty state.
        runBlocking { selection.clear() }
    }

    /** Helper to create a [Media.Image] item with a specific 5-segment URI string for testing. */
    private fun createTestMediaWithUri(
        id: String,
        uriString: String,
        mimeType: String = "image/png",
        sizeInBytes: Long = 1000L,
    ): Media {
        return Media.Image(
            mediaId = id,
            pickerId = id.toLongOrNull() ?: 1L,
            authority = StubProvider.AUTHORITY,
            userId = TEST_USER_ID,
            mediaSource = MediaSource.LOCAL,
            mediaUri = Uri.parse(uriString),
            glideLoadableUri = Uri.parse(uriString),
            dateTakenMillisLong = 123456789L,
            sizeInBytes = sizeInBytes,
            mimeType = mimeType,
            standardMimeTypeExtension = 1,
            width = 512,
            height = 512,
        )
    }

    @Test
    fun testMainActivitySetsActivityAction() {
        testScope.runTest {
            val intent =
                Intent()
                    .setAction(MediaStore.ACTION_PICK_IMAGES)
                    .setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
            with(ActivityScenario.launch<MainActivity>(intent)) {
                advanceTimeBy(100)
                assertWithMessage("Expected configuration to contain an action")
                    .that(configurationManager.configuration.first().action)
                    .isEqualTo(MediaStore.ACTION_PICK_IMAGES)
            }
        }
    }

    @Test
    fun testMainActivitySetsCaller() {
        val intent =
            Intent()
                .setAction(MediaStore.ACTION_PICK_IMAGES)
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )
        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity {
                    advanceTimeBy(100)
                    val configuration = configurationManager.configuration.value
                    assertWithMessage("Expected configuration to contain caller's package name")
                        .that(configuration.callingPackage)
                        .isEqualTo("com.android.photopicker.tests")
                    assertWithMessage("Expected configuration to contain caller's uid")
                        .that(configuration.callingPackageUid)
                        .isNotNull()
                    assertWithMessage("Expected configuration to contain caller's display label")
                        .that(configuration.callingPackageLabel)
                        .isNotNull()
                }
            }
        }
    }

    @Test
    fun testMainActivitySetsCallerUserSelectImagesForApp() {
        val intent =
            Intent()
                .setAction(MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP)
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )
                .putExtra(Intent.EXTRA_UID, Process.myUid())

        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity {
                    advanceTimeBy(100)
                    val configuration = configurationManager.configuration.value
                    assertWithMessage("Expected configuration to contain caller's package name")
                        .that(configuration.callingPackage)
                        .isEqualTo("com.android.photopicker.tests")
                    assertWithMessage("Expected configuration to contain caller's uid")
                        .that(configuration.callingPackageUid)
                        .isEqualTo(Process.myUid())
                    assertWithMessage("Expected configuration to contain caller's display label")
                        .that(configuration.callingPackageLabel)
                        .isNotNull()
                }
            }
        }
    }

    /**
     * Using [StubProvider] as a backing provider, ensure that [MainActivity] returns data to the
     * calling app when the selection is confirmed by the user.
     */
    @Test
    fun testMainActivityReturnsPickerUrisSingleSelectionActionPickImages() {

        val testImage = StubProvider.getTestMediaFromStubProvider(1).first()

        val intent =
            Intent()
                .setAction(MediaStore.ACTION_PICK_IMAGES)
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )

        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity { activity ->
                    activity.lifecycleScope.launch {
                        selection.add(testImage)
                        activity.onMediaSelectionConfirmed()
                    }
                }

                advanceTimeBy(100)
            }

            val result = this.result
            assertWithMessage("Expected scenario result to be OK")
                .that(result?.resultCode)
                .isEqualTo(RESULT_OK)
            val data = result?.resultData

            assertWithMessage("Expected activity to return a uri")
                .that(data?.getData())
                .isEqualTo(testImage.mediaUri)
        }
    }

    @Test
    fun testMainActivityFinishesOnMediaSelectionConfirmedEvent() {
        val testImage = StubProvider.getTestMediaFromStubProvider(1).first()

        val intent =
            Intent()
                .setAction(MediaStore.ACTION_PICK_IMAGES)
                .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 1)
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )

        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity { activity ->
                    activity.lifecycleScope.launch {
                        selection.add(testImage)
                        events
                            .get()
                            .dispatch(
                                Event.MediaSelectionConfirmed(
                                    dispatcherToken = FeatureToken.PREVIEW.token
                                )
                            )
                    }
                }

                advanceTimeBy(100)
            }

            val result = this.result
            assertWithMessage("Expected scenario result to be OK")
                .that(result?.resultCode)
                .isEqualTo(RESULT_OK)

            val data = result?.resultData
            assertWithMessage("Expected activity to return a uri")
                .that(data?.getData())
                .isEqualTo(testImage.mediaUri)
        }
    }

    /**
     * Using [StubProvider] as a backing provider, ensure that [MainActivity] returns data to the
     * calling app when the selection is confirmed by the user.
     */
    @Test
    fun testMainActivityReturnsPickerUrisSingleSelectionActionGetContent() {

        val testImage = StubProvider.getTestMediaFromStubProvider(1).first()

        val intent =
            Intent()
                .setAction(Intent.ACTION_GET_CONTENT)
                .setType("image/*")
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )

        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity { activity ->
                    activity.lifecycleScope.launch {
                        selection.add(testImage)
                        activity.onMediaSelectionConfirmed()
                    }
                }

                advanceTimeBy(100)
            }

            val result = this.result
            assertWithMessage("Expected scenario result to be OK")
                .that(result?.resultCode)
                .isEqualTo(RESULT_OK)
            val data = result?.resultData

            assertWithMessage("Expected activity to return a uri")
                .that(data?.getData())
                .isEqualTo(testImage.mediaUri)
        }
    }

    /**
     * Using [StubProvider] as a backing provider, ensure that [MainActivity] returns data to the
     * calling app when the selection is confirmed by the user.
     */
    @Test
    fun testMainActivityReturnsPickerUrisMultiSelection() {

        val selectedItems = StubProvider.getTestMediaFromStubProvider(20)

        val intent =
            Intent()
                .setAction(MediaStore.ACTION_PICK_IMAGES)
                .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )

        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity { activity ->
                    activity.lifecycleScope.launch {
                        selection.addAll(selectedItems)
                        activity.onMediaSelectionConfirmed()
                    }
                }

                advanceTimeBy(100)
            }

            val result = this.result
            assertWithMessage("Expected scenario result to be OK")
                .that(result?.resultCode)
                .isEqualTo(RESULT_OK)

            val data = result?.resultData
            val results = data?.getClipDataUris()

            assertWithMessage("Expected activity to return correct number of URIs")
                .that(data?.clipData?.itemCount)
                .isEqualTo(selectedItems.size)

            assertWithMessage("Expected returned URIs to match selection")
                .that(results)
                .isEqualTo(selectedItems.map { it.mediaUri })
        }
    }

    @Test
    fun testMainActivityGetContentWithPickImagesMaxCancelsActivity() {

        val intent =
            Intent()
                .setAction(Intent.ACTION_GET_CONTENT)
                .setType("image/*")
                .putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
                .setComponent(
                    ComponentName(
                        InstrumentationRegistry.getInstrumentation().targetContext,
                        MainActivity::class.java,
                    )
                )

        with(launchActivityForResult<MainActivity>(intent)) {
            val result = this.result
            assertWithMessage("Expected scenario result to be CANCELED")
                .that(result?.resultCode)
                .isEqualTo(RESULT_CANCELED)
        }
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testMainActivity_onStop_persistsLocationChoice() {
        val intent = getMainActivityIntent()

        with(launchActivityForResult<MainActivity>(intent)) {
            testScope.runTest {
                onActivity { activity ->
                    // Simulate the user making a choice
                    val viewModel = activity.locationMetadataViewModel
                    viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))
                }

                // Simulate the user pressing the Home button (or swiping away)
                moveToState(Lifecycle.State.CREATED)

                // Advance time to allow the background coroutine launched in onStop to complete
                advanceTimeBy(100)
            }

            val testManager = locationSharingManager as TestLocationSharingManagerImpl
            assertWithMessage(
                    "Expected location sharing choice to be persisted when Activity reaches onStop"
                )
                .that(testManager.invokeCount)
                .isEqualTo(1)
        }
    }

    @Test
    fun testMainActivityGetContentWithInvalidMimetypesRedirects() {

        val device = UiDevice.getInstance(InstrumentationRegistry.getInstrumentation())
        val context = InstrumentationRegistry.getInstrumentation().targetContext

        // HSUM does not have documentsUI installed on system user, and this test requires
        // documentsUI to be present in the user the test is running under.
        assumeFalse(
            "Skipping test not supported on HSUM devices.",
            UserManager.isHeadlessSystemUserMode(),
        )

        val intent =
            Intent()
                .setAction(Intent.ACTION_GET_CONTENT)
                // In order to launch this and test whether DocumentsUI appears this needs to
                // run in a new task. However, this will leak the task into the device state, so
                // this needs to be cleaned up before this test case ends.
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .setType("application/pdf")
                .setComponent(ComponentName(context, MainActivity::class.java))

        context.startActivity(intent)
        assertWithMessage("Expected documentsUI")
            .that(device.wait(Until.findObject(By.pkg(DOCUMENTSUI_PACKAGE_REGEX)), UI_TIMEOUT))
            .isNotNull()

        // The DocumentsUI application is now running in a new task, and needs to be found and
        // killed to ensure this test cleans up the device state.

        // Get the current list of tasks that are visible.
        val result = device.executeShellCommand("am stack list")

        // Identify any that are from DocumentsUI and close them.
        val matcher = STACK_LIST_REGEX.matcher(result)
        while (matcher.find()) {
            device.executeShellCommand("am stack remove ${matcher.group("taskId")}")
        }
    }

    // ACTION_PICK_IMAGES Tests (Picker)

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsOriginalUri_unresolvedStates_PickImages() =
        testScope.runTest {
            val unresolvedStates =
                listOf(LocationSharingState.Uninitialized, LocationSharingState.Loading)

            for ((index, state) in unresolvedStates.withIndex()) {
                selection.clear()

                val baseUriString =
                    "content://${StubProvider.AUTHORITY}/picker/0/com.android.providers.media.photopicker/media/$index"
                val testMedia = createTestMediaWithUri(index.toString(), baseUriString)
                val expectedUri = Uri.parse(baseUriString) // Remains unmodified on fallback

                val intent =
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                        setComponent(
                            ComponentName(
                                InstrumentationRegistry.getInstrumentation().targetContext,
                                MainActivity::class.java,
                            )
                        )
                    }

                runActivityAndAssertResult(
                    intent = intent,
                    onActivityBlock = { activity ->
                        activity.locationMetadataViewModel.updateLocationSharingState(state)
                    },
                    selectionBlock = { selection.add(testMedia) },
                    assertBlock = { resultData ->
                        assertWithMessage(
                                "Expected activity to return unmodified uri for state: $state"
                            )
                            .that(resultData?.data)
                            .isEqualTo(expectedUri)
                    },
                )
            }
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsModifiedUri_PickImages_RequestedAndShared() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri =
                Uri.parse(
                    "content://${StubProvider.AUTHORITY}/picker.location-true/0/com.android.providers.media.photopicker/media/1"
                )

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                onActivityBlock = { activity ->
                    activity.locationMetadataViewModel.updateLocationSharingState(
                        LocationSharingState.Loaded(true)
                    )
                },
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage("Expected activity to return modified .location-true uri")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsOriginalUri_PickImages_RequestedAndDenied() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString) // Remains unmodified

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                onActivityBlock = { activity ->
                    activity.locationMetadataViewModel.updateLocationSharingState(
                        LocationSharingState.Loaded(false)
                    )
                },
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage("Expected activity to return unmodified uri when denied")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsOriginalUri_PickImages_NotRequested() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString) // Remains unmodified

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    // Intentionally omitting EXTRA_REQUEST_LOCATION_METADATA_ACCESS
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage(
                            "Expected activity to return unmodified uri when not requested"
                        )
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    // TRANSCODED Tests

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsModifiedUri_Transcoded_RequestedAndShared() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker_transcoded/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri =
                Uri.parse(
                    "content://${StubProvider.AUTHORITY}/picker_transcoded.location-true/0/com.android.providers.media.photopicker/media/1"
                )

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setType("video/*") // Transcoded implies video
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                onActivityBlock = { activity ->
                    activity.locationMetadataViewModel.updateLocationSharingState(
                        LocationSharingState.Loaded(true)
                    )
                },
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage(
                            "Expected activity to return modified .location-true transcoded uri"
                        )
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsOriginalUri_Transcoded_RequestedAndDenied() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker_transcoded/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString) // Remains unmodified

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setType("video/*")
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                onActivityBlock = { activity ->
                    activity.locationMetadataViewModel.updateLocationSharingState(
                        LocationSharingState.Loaded(false)
                    )
                },
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage(
                            "Expected activity to return unmodified transcoded uri when denied"
                        )
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testMainActivity_ReturnsOriginalUri_Transcoded_NotRequested() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker_transcoded/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString) // Remains unmodified

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    // Intentionally omitting EXTRA_REQUEST_LOCATION_METADATA_ACCESS
                    setType("video/*")
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage(
                            "Expected activity to return unmodified transcoded uri when not requested"
                        )
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMainActivity_ReturnsTranscodedUri_HEIF_OptIn() =
        testScope.runTest {
            // 1. Setup test HEIF media and expected transcoded URI.
            val testMedia =
                createTestMediaWithUri(
                    PRIMARY_MEDIA_ID,
                    BASE_PICKER_URI_STRING,
                    Media.MIME_TYPE_HEIF,
                )
            val expectedUri = Uri.parse(BASE_TRANSCODED_URI_STRING)

            // 2. Create PhotoPicker activity launch intent.
            val intent = getMainActivityIntent().apply { type = MIME_TYPE_IMAGE_ALL }

            // 3. Launch activity, select HEIF media with transcoding opt-in, and assert transcoded
            // URI is returned.
            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = {
                    selection.add(testMedia)
                    selection.toggleImageTranscoding(testMedia)
                },
                assertBlock = { resultData ->
                    assertWithMessage("Expected activity to return transcoded uri when opted in")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMainActivity_ReturnsOriginalUri_HEIF_NoOptIn() =
        testScope.runTest {
            // 1. Setup test HEIF media and expected original URI.
            val testMedia =
                createTestMediaWithUri(
                    PRIMARY_MEDIA_ID,
                    BASE_PICKER_URI_STRING,
                    Media.MIME_TYPE_HEIF,
                )
            val expectedUri = Uri.parse(BASE_PICKER_URI_STRING)

            // 2. Create PhotoPicker activity launch intent.
            val intent = getMainActivityIntent().apply { type = MIME_TYPE_IMAGE_ALL }

            // 3. Launch activity, select HEIF media without opting in to transcoding, and assert
            // original URI is returned.
            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage("Expected activity to return original uri when not opted in")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMainActivity_ReturnsMixedUris_HEIF_OptIn_And_JPEG() =
        testScope.runTest {
            // 1. Setup test HEIF and JPEG media items with their expected URIs.
            val heifMedia =
                createTestMediaWithUri(
                    PRIMARY_MEDIA_ID,
                    BASE_PICKER_URI_STRING,
                    Media.MIME_TYPE_HEIF,
                )
            val jpegMedia =
                createTestMediaWithUri(
                    SECONDARY_MEDIA_ID,
                    SECONDARY_PICKER_URI_STRING,
                    MIME_TYPE_JPEG,
                )

            val expectedHeifUri = Uri.parse(BASE_TRANSCODED_URI_STRING)
            val expectedJpegUri = Uri.parse(SECONDARY_PICKER_URI_STRING)

            // 2. Create multi-select PhotoPicker activity launch intent.
            val intent =
                getMainActivityIntent().apply {
                    type = MIME_TYPE_IMAGE_ALL
                    putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, MediaStore.getPickImagesMaxLimit())
                }

            // 3. Launch activity, select both items with HEIF transcoding opted in, and assert
            // returned URIs.
            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = {
                    selection.add(heifMedia)
                    selection.add(jpegMedia)
                    selection.toggleImageTranscoding(heifMedia)
                },
                assertBlock = { resultData ->
                    val results = resultData?.getClipDataUris()
                    assertWithMessage("Expected returned URIs to match selection")
                        .that(results)
                        .containsExactly(expectedHeifUri, expectedJpegUri)
                },
            )
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMainActivity_ReturnsOriginalUri_HEIF_ExceedingSizeLimit_OptIn() =
        testScope.runTest {
            // 1. Setup test HEIF media with size exceeding safety limit and expected original URI.
            val testMedia =
                createTestMediaWithUri(
                    id = PRIMARY_MEDIA_ID,
                    uriString = BASE_PICKER_URI_STRING,
                    mimeType = Media.MIME_TYPE_HEIF,
                    sizeInBytes = IMAGE_SIZE_EXCEEDING_LIMIT_BYTES,
                )
            val expectedUri = Uri.parse(BASE_PICKER_URI_STRING)

            // 2. Create PhotoPicker activity launch intent.
            val intent = getMainActivityIntent().apply { type = MIME_TYPE_IMAGE_ALL }

            // 3. Launch activity, select HEIF media with transcoding opt-in, and assert original
            // URI is returned because file size exceeds safety limit.
            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = {
                    selection.add(testMedia)
                    selection.toggleImageTranscoding(testMedia)
                },
                assertBlock = { resultData ->
                    assertWithMessage(
                            "Expected activity to return original uri when file size exceeds safety limit"
                        )
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMainActivity_ReturnsOriginalUri_HEIF_TranscodeFailed_OptIn() =
        testScope.runTest {
            // 1. Setup test HEIF media configured to fail transcoding and expected original URI.
            val testMedia =
                createTestMediaWithUri(
                    id = PRIMARY_MEDIA_ID,
                    uriString = BASE_PICKER_URI_STRING,
                    mimeType = Media.MIME_TYPE_HEIF,
                )
            val expectedUri = Uri.parse(BASE_PICKER_URI_STRING)
            shouldTranscodeFail = true

            // 2. Create PhotoPicker activity launch intent.
            val intent = getMainActivityIntent().apply { type = MIME_TYPE_IMAGE_ALL }

            // 3. Launch activity, select HEIF media with transcoding opt-in, and assert original
            // URI is returned when transcoding call fails.
            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = {
                    selection.add(testMedia)
                    selection.toggleImageTranscoding(testMedia)
                },
                assertBlock = { resultData ->
                    assertWithMessage(
                            "Expected activity to return original uri when transcoding fails"
                        )
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    // 4. Feature Disabled Tests (API Enabled, Feature Disabled)

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API)
    fun testMainActivity_ReturnsOriginalUri_LocationMetadataDisabled_PickImages() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString)

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage("Expected unmodified uri when feature is disabled")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API)
    fun testMainActivity_ReturnsOriginalUri_LocationMetadataDisabled_GetContent() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker_get_content/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString)

            val intent =
                Intent(Intent.ACTION_GET_CONTENT).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setType("image/*")
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage("Expected unmodified uri when feature is disabled")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API)
    fun testMainActivity_ReturnsOriginalUri_LocationMetadataDisabled_Transcoded() =
        testScope.runTest {
            val baseUriString =
                "content://${StubProvider.AUTHORITY}/picker_transcoded/0/com.android.providers.media.photopicker/media/1"
            val testMedia = createTestMediaWithUri("1", baseUriString)
            val expectedUri = Uri.parse(baseUriString)

            val intent =
                Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                    putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    setType("video/*")
                    setComponent(
                        ComponentName(
                            InstrumentationRegistry.getInstrumentation().targetContext,
                            MainActivity::class.java,
                        )
                    )
                }

            runActivityAndAssertResult(
                intent = intent,
                selectionBlock = { selection.add(testMedia) },
                assertBlock = { resultData ->
                    assertWithMessage("Expected unmodified uri when feature is disabled")
                        .that(resultData?.data)
                        .isEqualTo(expectedUri)
                },
            )
        }

    /**
     * Helper method to launch [MainActivity] and await the media confirmation flow, executing
     * custom selection actions inside the activity's lifecycle scope and asserting on the returned
     * activity result data.
     *
     * @param intent The intent used to launch MainActivity.
     * @param selectionBlock The lambda execution block for selection modifications before
     *   confirming.
     * @param assertBlock The lambda execution block for assertions on the resulting activity data.
     */
    private fun TestScope.runActivityAndAssertResult(
        intent: Intent,
        onActivityBlock: (MainActivity) -> Unit = {},
        selectionBlock: suspend () -> Unit,
        assertBlock: (Intent?) -> Unit,
    ) {
        with(launchActivityForResult<MainActivity>(intent)) {
            onActivity { activity ->
                onActivityBlock(activity)
                activity.lifecycleScope.launch {
                    selectionBlock()
                    activity.onMediaSelectionConfirmed()
                }
            }
            advanceTimeBy(100)
            assertWithMessage("Expected activity result code to be RESULT_OK")
                .that(this.result?.resultCode)
                .isEqualTo(RESULT_OK)
            assertBlock(this.result?.resultData)
        }
    }
}

/** Helper function to extract the list of Uris from a [ClipData] object found in an intent. */
private fun Intent.getClipDataUris(): List<Uri> {
    // Use a LinkedHashSet to maintain any ordering that may be
    // present in the ClipData
    val resultSet = LinkedHashSet<Uri>()
    data?.let { data -> resultSet.add(data) }
    val clipData = clipData
    if (clipData == null && resultSet.isEmpty()) {
        return emptyList()
    } else if (clipData != null) {
        for (i in 0 until clipData.itemCount) {
            val uri = clipData.getItemAt(i).uri
            if (uri != null) {
                resultSet.add(uri)
            }
        }
    }
    return ArrayList(resultSet)
}

/** Helper function to construct the intent used to launch MainActivity for the tests. */
private fun getMainActivityIntent(): Intent {
    return Intent()
        .setAction(MediaStore.ACTION_PICK_IMAGES)
        .setComponent(
            ComponentName(
                InstrumentationRegistry.getInstrumentation().targetContext,
                MainActivity::class.java,
            )
        )
}
