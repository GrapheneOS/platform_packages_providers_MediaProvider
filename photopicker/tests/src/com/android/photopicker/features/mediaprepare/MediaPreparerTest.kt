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

package com.android.photopicker.features.preparemedia

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.media.ApplicationMediaCapabilities
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import android.test.mock.MockContentResolver
import androidx.activity.viewModels
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assert
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.filters.SdkSuppress
import com.android.photopicker.R
import com.android.photopicker.core.ActivityModule
import com.android.photopicker.core.ApplicationModule
import com.android.photopicker.core.ApplicationOwned
import com.android.photopicker.core.Background
import com.android.photopicker.core.ConcurrencyModule
import com.android.photopicker.core.EmbeddedServiceModule
import com.android.photopicker.core.Main
import com.android.photopicker.core.ViewModelModule
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.DeviceConfigProxy
import com.android.photopicker.core.configuration.FEATURE_CLOUD_ENFORCE_PROVIDER_ALLOWLIST
import com.android.photopicker.core.configuration.FEATURE_CLOUD_MEDIA_FEATURE_ENABLED
import com.android.photopicker.core.configuration.FEATURE_CLOUD_MEDIA_PROVIDER_ALLOWLIST
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.NAMESPACE_MEDIAPROVIDER
import com.android.photopicker.core.configuration.TestDeviceConfigProxyImpl
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.glide.GlideTestRule
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.selection.SelectionImpl
import com.android.photopicker.data.PICKER_SEGMENT
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.features.PhotopickerFeatureBaseTest
import com.android.photopicker.features.preparemedia.MediaPreparerViewModel.Companion.PICKER_TRANSCODE_RESULT
import com.android.photopicker.features.preparemedia.TranscoderImpl.Companion.DURATION_LIMIT_MS
import com.android.photopicker.features.preparemedia.TranscoderImpl.Companion.MAX_TRANSCODING_IMAGE_SIZE_BYTES
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.tests.HiltTestActivity
import com.android.photopicker.util.test.MockContentProviderWrapper
import com.android.photopicker.util.test.nonNullableAny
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
import java.io.FileNotFoundException
import javax.inject.Inject
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.Mock
import org.mockito.Mockito.any
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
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
class MediaPreparerTest : PhotopickerFeatureBaseTest() {

    /* Hilt's rule needs to come first to ensure the DI container is setup for the test. */
    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)
    @get:Rule(order = 1)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)
    @get:Rule(order = 2) val glideRule = GlideTestRule()
    @get:Rule(order = 3) val setFlagsRule = SetFlagsRule()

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

    // Needed for UserMonitor
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager

    @Inject lateinit var mockContext: Context
    @Inject lateinit var selection: Lazy<Selection<Media>>
    @Inject lateinit var featureManager: Lazy<FeatureManager>
    @Inject override lateinit var configurationManager: Lazy<ConfigurationManager>
    @Inject lateinit var deviceConfig: DeviceConfigProxy
    @Inject lateinit var events: Lazy<Events>

    // Use a distinct ID range (101-110) for videos to avoid collisions with
    // image IDs (1-20) during combined preparation tests.
    companion object {
        private val IMAGE_MEDIA_ID_RANGE = 1..20
        private val VIDEO_MEDIA_ID_RANGE = 101..110
    }

    val mediaToPrepare = MutableSharedFlow<Set<Media>>()

    val VIDEO =
        Media.Video(
            mediaId = "0",
            pickerId = 0L,
            authority = "a",
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri = Uri.EMPTY,
            glideLoadableUri = Uri.EMPTY,
            dateTakenMillisLong = 123456789L,
            sizeInBytes = 1000L,
            mimeType = "video/mp4",
            standardMimeTypeExtension = 1,
            duration = 45_000,
            width = 512,
            height = 512,
        )
    val DATA =
        buildList<Media>() {
            for (i in IMAGE_MEDIA_ID_RANGE) {
                val uri =
                    Uri.EMPTY.buildUpon()
                        .apply {
                            scheme(ContentResolver.SCHEME_CONTENT)
                            authority(MockContentProviderWrapper.AUTHORITY)
                            path("$i")
                        }
                        .build()
                add(
                    Media.Image(
                        mediaId = "$i",
                        pickerId = i.toLong(),
                        authority = "a",
                        userId = 1,
                        // 50% of items should be remote items
                        mediaSource =
                            when (i % 2 == 0) {
                                true -> MediaSource.LOCAL
                                false -> MediaSource.REMOTE
                            },
                        mediaUri = uri,
                        glideLoadableUri = uri,
                        dateTakenMillisLong = 123456789L,
                        sizeInBytes = 1000L,
                        mimeType = "image/png",
                        standardMimeTypeExtension = 1,
                        width = 512,
                        height = 512,
                    )
                )
            }
        }
    val LOCAL_IMAGE_DATA =
        buildList<Media>() {
            for (i in IMAGE_MEDIA_ID_RANGE) {
                val uri =
                    Uri.EMPTY.buildUpon()
                        .apply {
                            scheme(ContentResolver.SCHEME_CONTENT)
                            authority(MockContentProviderWrapper.AUTHORITY)
                            path("$i")
                        }
                        .build()
                add(
                    Media.Image(
                        mediaId = "$i",
                        pickerId = i.toLong(),
                        authority = "a",
                        userId = 1,
                        mediaSource = MediaSource.LOCAL,
                        mediaUri = uri,
                        glideLoadableUri = uri,
                        dateTakenMillisLong = 123456789L,
                        sizeInBytes = 1000L,
                        mimeType = "image/png",
                        standardMimeTypeExtension = 1,
                        width = 512,
                        height = 512,
                    )
                )
            }
        }
    val LOCAL_HEIF_DATA =
        buildList<Media>() {
            for (i in IMAGE_MEDIA_ID_RANGE) {
                val uri =
                    Uri.EMPTY.buildUpon()
                        .apply {
                            scheme(ContentResolver.SCHEME_CONTENT)
                            authority(MockContentProviderWrapper.AUTHORITY)
                            appendPath(PICKER_SEGMENT)
                            appendPath("user_id")
                            appendPath("a")
                            appendPath("media")
                            appendPath("$i")
                        }
                        .build()
                add(
                    Media.Image(
                        mediaId = "$i",
                        pickerId = i.toLong(),
                        authority = "a",
                        userId = 1,
                        mediaSource = MediaSource.LOCAL,
                        mediaUri = uri,
                        glideLoadableUri = uri,
                        dateTakenMillisLong = 123456789L,
                        sizeInBytes = 1000L,
                        mimeType = Media.MIME_TYPE_HEIF,
                        standardMimeTypeExtension = 1,
                        width = 512,
                        height = 512,
                    )
                )
            }
        }
    val LARGE_LOCAL_HEIF_IMAGE =
        Media.Image(
            mediaId = "999",
            pickerId = 999L,
            authority = "a",
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri = Uri.parse("content://media/picker/a/media/999"),
            glideLoadableUri = Uri.parse("content://media/picker/a/media/999"),
            dateTakenMillisLong = 123456789L,
            sizeInBytes = MAX_TRANSCODING_IMAGE_SIZE_BYTES + 1L,
            mimeType = Media.MIME_TYPE_HEIF,
            standardMimeTypeExtension = 1,
            width = 512,
            height = 512,
        )

    val VIDEO_DATA =
        buildList<Media> {
            for (i in VIDEO_MEDIA_ID_RANGE) {
                val uri =
                    Uri.EMPTY.buildUpon()
                        .apply {
                            scheme(ContentResolver.SCHEME_CONTENT)
                            authority(MockContentProviderWrapper.AUTHORITY)
                            appendPath(PICKER_SEGMENT)
                            appendPath("user_id")
                            appendPath("a")
                            appendPath("media")
                            appendPath("$i")
                        }
                        .build()
                add(
                    Media.Video(
                        mediaId = "$i",
                        pickerId = i.toLong(),
                        authority = "a",
                        userId = 1,
                        // 50% of items should be remote items
                        mediaSource =
                            when (i % 2 == 0) {
                                true -> MediaSource.LOCAL
                                false -> MediaSource.REMOTE
                            },
                        mediaUri = uri,
                        glideLoadableUri = uri,
                        dateTakenMillisLong = 123456789L,
                        sizeInBytes = 1000L,
                        mimeType = "video/mp4",
                        standardMimeTypeExtension = 1,
                        duration = 45_000,
                        width = 512,
                        height = 512,
                    )
                )
            }
        }
    val MIXED_FAILURE_DATA =
        setOf(
            DATA.first { it.mediaSource == MediaSource.REMOTE }, // A remote image
            VIDEO_DATA.first { it.mediaSource == MediaSource.REMOTE }, // A remote video
        )
    val MULTIPLE_MIXED_FAILURE_DATA = buildSet {
        // Add 5 remote images
        addAll(DATA.filter { it.mediaSource == MediaSource.REMOTE && it is Media.Image }.take(5))
        // Add 5 remote videos
        addAll(VIDEO_DATA.filter { it.mediaSource == MediaSource.REMOTE }.take(5))
    }
    val LOCAL_VIDEO_DATA_WITH_HALF_OUT_OF_DURATION_LIMITATION =
        buildList<Media> {
            for (i in VIDEO_MEDIA_ID_RANGE) {
                val uri =
                    Uri.EMPTY.buildUpon()
                        .apply {
                            scheme(ContentResolver.SCHEME_CONTENT)
                            authority(MockContentProviderWrapper.AUTHORITY)
                            appendPath(PICKER_SEGMENT)
                            appendPath("user_id")
                            appendPath("a")
                            appendPath("media")
                            appendPath("$i")
                        }
                        .build()
                add(
                    Media.Video(
                        mediaId = "$i",
                        pickerId = i.toLong(),
                        authority = "a",
                        userId = 1,
                        mediaSource = MediaSource.LOCAL,
                        mediaUri = uri,
                        glideLoadableUri = uri,
                        dateTakenMillisLong = 123456789L,
                        sizeInBytes = 1000L,
                        mimeType = "video/mp4",
                        standardMimeTypeExtension = 1,
                        // 50% of items should be out of duration limit
                        duration =
                            when (i % 2 == 0) {
                                true -> 90_000
                                false -> 45_000
                            },
                        width = 512,
                        height = 512,
                    )
                )
            }
        }

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)

        hiltRule.inject()

        val testDeviceConfigProxy =
            checkNotNull(deviceConfig as? TestDeviceConfigProxyImpl) {
                "Expected a TestDeviceConfigProxy"
            }

        testDeviceConfigProxy.setFlag(
            NAMESPACE_MEDIAPROVIDER,
            FEATURE_CLOUD_MEDIA_FEATURE_ENABLED.first,
            true,
        )
        testDeviceConfigProxy.setFlag(
            NAMESPACE_MEDIAPROVIDER,
            FEATURE_CLOUD_ENFORCE_PROVIDER_ALLOWLIST.first,
            true,
        )
        testDeviceConfigProxy.setFlag(
            NAMESPACE_MEDIAPROVIDER,
            FEATURE_CLOUD_MEDIA_PROVIDER_ALLOWLIST.first,
            "com.android.test.cloudpicker",
        )

        val testIntent =
            Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                putExtra(MediaStore.EXTRA_PICK_IMAGES_MAX, 50)
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                    val testMediaCapabilities = ApplicationMediaCapabilities.Builder().build()
                    putExtra(MediaStore.EXTRA_MEDIA_CAPABILITIES, testMediaCapabilities)
                }
            }
        configurationManager.get().setIntent(testIntent)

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
        whenever(mockContentProvider.openTypedAssetFile(any(), any(), any())) {
            getTestableContext().getResources().openRawResourceFd(R.drawable.android)
        }
        // Return success flag when transcoding is requested.
        whenever(mockContentProvider.call(any(), any(), any(), any())) {
            Bundle().apply { putBoolean(PICKER_TRANSCODE_RESULT, true) }
        }
        setupTestForUserMonitor(mockContext, mockUserManager, contentResolver, mockPackageManager)
    }

    @Test
    fun testMediaPreparerCompletesDeferredWhenSuccessful() =
        testScope.runTest {
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            selection.get().addAll(DATA)
            advanceTimeBy(100)

            val snapshot = selection.get().snapshot()
            mediaToPrepare.emit(snapshot)

            val prepareResult = prepareDeferred.await()

            assertWithMessage("Expected prepare result to be true, the prepare must have failed.")
                .that(prepareResult is PrepareMediaResult.PreparedMedia)
                .isTrue()

            val preparedMedia = (prepareResult as? PrepareMediaResult.PreparedMedia)?.preparedMedia
            assertWithMessage("Expected prepared media size was not same as selected")
                .that(snapshot.size == preparedMedia?.size)
                .isTrue()
        }

    @Test
    fun testMediaPreparerCompletesDeferredWhenPreparationNotRequired() =
        testScope.runTest {
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // Local images do not need to be preloaded and transcoded.
            selection.get().addAll(LOCAL_IMAGE_DATA)
            advanceTimeBy(100)

            val snapshot = selection.get().snapshot()
            mediaToPrepare.emit(snapshot)

            val prepareResult = prepareDeferred.await()

            assertWithMessage("Expected prepare result to be true, the prepare must have failed.")
                .that(prepareResult is PrepareMediaResult.PreparedMedia)
                .isTrue()

            val preparedMedia = (prepareResult as? PrepareMediaResult.PreparedMedia)?.preparedMedia
            assertWithMessage("Expected prepared media size was not same as selected")
                .that(snapshot.size == preparedMedia?.size)
                .isTrue()
        }

    @Test
    fun testMediaPreparerShowsPreparingDialog() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val loadingDialogTitle =
                resources.getString(R.string.photopicker_preloading_dialog_title)

            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(DATA)
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            mediaToPrepare.emit(selection.get().snapshot())
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            composeTestRule.waitUntilExactlyOneExists(hasText(loadingDialogTitle))
            composeTestRule.onNode(hasText(loadingDialogTitle)).assertIsDisplayed()
            composeTestRule
                .onNode(hasText(resources.getString(android.R.string.cancel)))
                .assert(hasClickAction())
                .assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerCancelPrepareFromPreparingDialog() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val loadingDialogTitle =
                resources.getString(R.string.photopicker_preloading_dialog_title)

            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(DATA)
            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            mediaToPrepare.emit(selection.get().snapshot())
            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            composeTestRule.waitUntilExactlyOneExists(hasText(loadingDialogTitle))
            composeTestRule.onNode(hasText(loadingDialogTitle)).assertIsDisplayed()
            composeTestRule
                .onNode(hasText(resources.getString(android.R.string.cancel)))
                .assert(hasClickAction())
                .assertIsDisplayed()
                .performClick()

            advanceTimeBy(100)
            composeTestRule.waitForIdle()

            composeTestRule.onNode(hasText(loadingDialogTitle)).assertIsNotDisplayed()
        }

    @Test
    fun testMediaPreparerLoadsRemoteMedia() =
        testScope.runTest {
            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(100)

            advanceTimeBy(100)

            // Should receive a total of 5 calls. (20 Media items and 50% are MediaSource.REMOTE)
            verify(mockContentProvider, times(10)).openTypedAssetFile(any(), any(), any())
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    fun testMediaPreparerTranscodeMedia() =
        testScope.runTest {
            initialMediaPreparer(CompletableDeferred())

            // Use mock Transcoder to bypass checks require extracting info from videos.
            val viewModel = composeTestRule.activity.viewModels<MediaPreparerViewModel>().value
            val mockTranscoder = mock(Transcoder::class.java)
            whenever(
                mockTranscoder.isVideoTranscodeRequired(
                    nonNullableAny(Context::class.java, mockContext),
                    any(),
                    nonNullableAny(Media.Video::class.java, VIDEO),
                )
            ) {
                true
            }
            viewModel.transcoder = mockTranscoder
            composeTestRule.waitForIdle()

            selection.get().addAll(VIDEO_DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(100)

            // Buffer time for the busy checking delay. (10 videos)
            advanceTimeBy(1000)

            // Should receive a total of 5 calls. (10 videos and 50% are MediaSource.REMOTE)
            verify(mockContentProvider, times(5)).openTypedAssetFile(any(), any(), any())
            // Should receive a total of 10 calls. (10 videos and all their durations are in limit)
            verify(mockContentProvider, times(10)).call(any(), any(), any(), any())
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    fun testMediaPreparerTranscodeMedia_notTranscodeOverDurationLimitVideos() =
        testScope.runTest {
            initialMediaPreparer(CompletableDeferred())

            // Use mock Transcoder to bypass checks require extracting info from videos.
            val viewModel = composeTestRule.activity.viewModels<MediaPreparerViewModel>().value
            val mockTranscoder = mock(Transcoder::class.java)
            whenever(
                mockTranscoder.isVideoTranscodeRequired(
                    nonNullableAny(Context::class.java, mockContext),
                    any(),
                    nonNullableAny(Media.Video::class.java, VIDEO),
                )
            ) {
                val video = this.arguments[2] as Media.Video
                video.duration <= DURATION_LIMIT_MS
            }
            viewModel.transcoder = mockTranscoder
            composeTestRule.waitForIdle()

            selection.get().addAll(LOCAL_VIDEO_DATA_WITH_HALF_OUT_OF_DURATION_LIMITATION)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(100)

            // Buffer time for the busy checking delay. (10 videos)
            advanceTimeBy(1000)

            // Should receive a total of 5 calls. (10 videos and 50% are out of duration limit)
            verify(mockContentProvider, times(5)).call(any(), any(), any(), any())
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_flagEnabled_transcodesLocalHeifImage() =
        testScope.runTest {
            // 1. Initialize media preparer with a deferred result.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 2. Add local HEIF images to selection and enable transcoding for each item.
            selection.get().addAll(LOCAL_HEIF_DATA)
            toggleImageTranscoding(LOCAL_HEIF_DATA)

            // 3. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 4. Verify that call() was invoked for each HEIF image.
            verify(mockContentProvider, times(LOCAL_HEIF_DATA.size))
                .call(any(), any(), any(), any())

            // 5. Assert preparation completed successfully and output URIs point to transcoded
            // paths.
            assertPreparationResult(prepareDeferred, expectedSize = LOCAL_HEIF_DATA.size) {
                index,
                uri ->
                val expectedTranscodedUri =
                    Transcoder.toTranscodedUri(LOCAL_HEIF_DATA[index].mediaUri)
                assertWithMessage("Output URI should point to transcoded file path")
                    .that(uri)
                    .isEqualTo(expectedTranscodedUri)
            }
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_transcodeFails_fallsBackToOriginalUri() =
        testScope.runTest {
            // 1. Mock ContentProvider call() to return transcoding failure.
            whenever(mockContentProvider.call(any(), any(), any(), any())) {
                Bundle().apply { putBoolean(PICKER_TRANSCODE_RESULT, false) }
            }

            // 2. Initialize media preparer with a deferred result.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 3. Add local HEIF images to selection and enable transcoding for each item.
            val testData = LOCAL_HEIF_DATA.take(5)
            selection.get().addAll(testData)
            toggleImageTranscoding(testData)

            // 4. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 5. Verify call() was still invoked for each HEIF image.
            verify(mockContentProvider, times(testData.size)).call(any(), any(), any(), any())

            // 6. Assert preparation completed and output URIs fall back to original media URIs.
            assertPreparationResult(prepareDeferred, expectedSize = testData.size) { index, uri ->
                assertWithMessage("Output URI should fall back to original on failure")
                    .that(uri)
                    .isEqualTo(testData[index].mediaUri)
            }
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_flagDisabled_doesNotTranscode() =
        testScope.runTest {
            // 1. Initialize media preparer with a deferred result when flag is disabled.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 2. Add local HEIF images to selection and attempt to enable transcoding for each
            // item.
            selection.get().addAll(LOCAL_HEIF_DATA)
            toggleImageTranscoding(LOCAL_HEIF_DATA)

            // 3. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 4. Verify call() was NOT invoked.
            verify(mockContentProvider, times(0)).call(any(), any(), any(), any())

            // 5. Assert preparation completed and output URIs remain original media URIs.
            assertPreparationResult(prepareDeferred, expectedSize = LOCAL_HEIF_DATA.size) {
                index,
                uri ->
                assertWithMessage("Output URI should remain original when flag is disabled")
                    .that(uri)
                    .isEqualTo(LOCAL_HEIF_DATA[index].mediaUri)
            }
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_transcodeSucceeds_logsSuccessTelemetryEvents() =
        testScope.runTest {
            val eventDispatches = collectEvents()

            // 1. Initialize media preparer with a deferred result.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 2. Add local HEIF images to selection and enable transcoding.
            val testData = LOCAL_HEIF_DATA.take(1)
            val testImage = testData[0] as Media.Image
            selection.get().addAll(testData)
            toggleImageTranscoding(testData)

            // 3. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 4. Assert preparation completed successfully and output URIs point to transcoded
            // paths.
            assertPreparationResult(prepareDeferred, expectedSize = 1) { index, uri ->
                val expectedTranscodedUri = Transcoder.toTranscodedUri(testData[index].mediaUri)
                assertWithMessage("Output URI should point to transcoded file path")
                    .that(uri)
                    .isEqualTo(expectedTranscodedUri)
            }

            // 5. Verify telemetry events are dispatched for transcoding start, details, and
            // success.
            assertTelemetryUiEventDispatched(
                Telemetry.UiEvent.PICKER_IMAGE_TRANSCODING_START,
                eventDispatches,
            )
            assertTelemetryUiEventDispatched(
                Telemetry.UiEvent.PICKER_IMAGE_TRANSCODING_SUCCESS,
                eventDispatches,
            )

            val sessionId = configurationManager.get().configuration.value.sessionId
            val expectedDetailsEvent =
                createExpectedImageDetailsEvent(sessionId, testImage, Telemetry.ImageMimeType.HEIF)
            assertWithMessage("Expected ReportTranscodingImageDetails event to be dispatched")
                .that(eventDispatches)
                .contains(expectedDetailsEvent)
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_transcodeFails_logsFailureTelemetryEvent() =
        testScope.runTest {
            val eventDispatches = collectEvents()

            // 1. Mock ContentProvider call() to return transcoding failure.
            whenever(mockContentProvider.call(any(), any(), any(), any())) {
                Bundle().apply { putBoolean(PICKER_TRANSCODE_RESULT, false) }
            }

            // 2. Initialize media preparer with a deferred result.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 3. Add local HEIF images to selection and enable transcoding.
            val testData = LOCAL_HEIF_DATA.take(1)
            selection.get().addAll(testData)
            toggleImageTranscoding(testData)

            // 4. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 5. Assert preparation completed and output URIs fall back to original media URIs.
            assertPreparationResult(prepareDeferred, expectedSize = 1) { index, uri ->
                assertWithMessage("Output URI should fall back to original on failure")
                    .that(uri)
                    .isEqualTo(testData[index].mediaUri)
            }

            // 6. Verify telemetry start and failure events are dispatched.
            assertTelemetryUiEventDispatched(
                Telemetry.UiEvent.PICKER_IMAGE_TRANSCODING_START,
                eventDispatches,
            )
            assertTelemetryUiEventDispatched(
                Telemetry.UiEvent.PICKER_IMAGE_TRANSCODING_FAILED,
                eventDispatches,
            )
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_sizeExceedsLimit_skipsTranscode() =
        testScope.runTest {
            // 1. Initialize media preparer with a deferred result.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 2. Add oversized local HEIF image to selection and request transcoding.
            selection.get().add(LARGE_LOCAL_HEIF_IMAGE)
            toggleImageTranscoding(setOf(LARGE_LOCAL_HEIF_IMAGE))

            // 3. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 4. Verify call() was NOT invoked due to file size safety limit.
            verify(mockContentProvider, times(0)).call(any(), any(), any(), any())

            // 5. Assert preparation completed and output URI remains original media URI.
            assertPreparationResult(prepareDeferred, expectedSize = 1) { _, uri ->
                assertWithMessage("Output URI should remain original when file is too large")
                    .that(uri)
                    .isEqualTo(LARGE_LOCAL_HEIF_IMAGE.mediaUri)
            }
        }

    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    fun testMediaPreparerTranscodeHEIFImage_sizeExceedsLimit_logsTelemetryEvent() =
        testScope.runTest {
            val eventDispatches = collectEvents()

            // 1. Initialize media preparer with a deferred result.
            val prepareDeferred = CompletableDeferred<PrepareMediaResult>()
            initialMediaPreparer(prepareDeferred)

            // 2. Add oversized local HEIF image to selection and request transcoding.
            selection.get().add(LARGE_LOCAL_HEIF_IMAGE)
            toggleImageTranscoding(setOf(LARGE_LOCAL_HEIF_IMAGE))

            // 3. Emit media selection to trigger preparation and advance clock for processing.
            emitSelectionToPrepareAndWait()

            // 4. Verify telemetry failure event is dispatched when file size exceeds safety limit.
            assertTelemetryUiEventDispatched(
                Telemetry.UiEvent.PICKER_IMAGE_TRANSCODING_SIZE_LIMIT_EXCEEDED,
                eventDispatches,
            )
        }

    @Test
    fun testMediaPreparerFailureShowsErrorDialog_MultipleImageFailure() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitle =
                resources.getString(R.string.photopicker_preloading_error_some_photos_unavailable)
            val errorDialogMessage =
                resources.getString(R.string.photopicker_preloading_error_message)

            whenever(mockContentProvider.openTypedAssetFile(any(), any(), any()))
                .thenThrow(FileNotFoundException())

            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntilExactlyOneExists(hasText(errorDialogTitle))
            composeTestRule.onNode(hasText(errorDialogTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorDialogMessage)).assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerFailureShowsErrorDialog_SingleImageFailure() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitle =
                resources.getString(R.string.photopicker_preloading_error_single_photo_unavailable)
            val errorDialogMessage =
                resources.getString(R.string.photopicker_preloading_error_message)

            whenever(mockContentProvider.openTypedAssetFile(any(), any(), any()))
                .thenThrow(FileNotFoundException())

            initialMediaPreparer(CompletableDeferred())

            // Single remote image
            val singleRemoteImage =
                listOf(DATA.first { it.mediaSource == MediaSource.REMOTE && it is Media.Image })
            selection.get().addAll(singleRemoteImage)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntilExactlyOneExists(hasText(errorDialogTitle))
            composeTestRule.onNode(hasText(errorDialogTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorDialogMessage)).assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerFailureShowsErrorDialog_SingleVideoFailure() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitle =
                resources.getString(R.string.photopicker_preloading_error_single_video_unavailable)
            val errorDialogMessage =
                resources.getString(R.string.photopicker_preloading_error_message)

            whenever(mockContentProvider.openTypedAssetFile(any(), any(), any()))
                .thenThrow(FileNotFoundException())

            initialMediaPreparer(CompletableDeferred())

            // Single remote video
            val singleRemoteVideo =
                listOf(VIDEO_DATA.first { it.mediaSource == MediaSource.REMOTE })
            selection.get().addAll(singleRemoteVideo)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntilExactlyOneExists(hasText(errorDialogTitle))
            composeTestRule.onNode(hasText(errorDialogTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorDialogMessage)).assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerFailureShowsErrorDialog_MultipleVideoFailure() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitle =
                resources.getString(R.string.photopicker_preloading_error_some_videos_unavailable)
            val errorDialogMessage =
                resources.getString(R.string.photopicker_preloading_error_message)

            whenever(mockContentProvider.openTypedAssetFile(any(), any(), any()))
                .thenThrow(FileNotFoundException())

            initialMediaPreparer(CompletableDeferred())

            // VIDEO_DATA has 5 remote videos
            selection.get().addAll(VIDEO_DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntilExactlyOneExists(hasText(errorDialogTitle))
            composeTestRule.onNode(hasText(errorDialogTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorDialogMessage)).assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerFailureShowsErrorDialog_SinglePhotoVideoFailure() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitle =
                resources.getString(
                    R.string.photopicker_preloading_error_single_photo_and_video_unavailable
                )
            val errorDialogMessage =
                resources.getString(R.string.photopicker_preloading_error_message)

            whenever(mockContentProvider.openTypedAssetFile(any(), any(), any()))
                .thenThrow(FileNotFoundException())

            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(MIXED_FAILURE_DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntilExactlyOneExists(hasText(errorDialogTitle))
            composeTestRule.onNode(hasText(errorDialogTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorDialogMessage)).assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerFailureShowsErrorDialog_MultiplePhotoVideoFailure() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitle =
                resources.getString(
                    R.string.photopicker_preloading_error_some_photos_and_videos_unavailable
                )
            val errorDialogMessage =
                resources.getString(R.string.photopicker_preloading_error_message)

            whenever(mockContentProvider.openTypedAssetFile(any(), any(), any()))
                .thenThrow(FileNotFoundException())

            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(MULTIPLE_MIXED_FAILURE_DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            composeTestRule.waitUntilExactlyOneExists(hasText(errorDialogTitle))
            composeTestRule.onNode(hasText(errorDialogTitle)).assertIsDisplayed()
            composeTestRule.onNode(hasText(errorDialogMessage)).assertIsDisplayed()
        }

    @Test
    fun testMediaPreparerNoFailureShowsNoDialog() =
        testScope.runTest {
            val resources = getTestableContext().getResources()
            val errorDialogTitles =
                listOf(
                        R.string.photopicker_preloading_error_some_photos_unavailable,
                        R.string.photopicker_preloading_error_single_photo_unavailable,
                        R.string.photopicker_preloading_error_some_videos_unavailable,
                        R.string.photopicker_preloading_error_single_video_unavailable,
                        R.string.photopicker_preloading_error_single_photo_and_video_unavailable,
                        R.string.photopicker_preloading_error_some_photos_and_videos_unavailable,
                    )
                    .map { resources.getString(it) }
            val loadingDialogTitle =
                resources.getString(R.string.photopicker_preloading_dialog_title)

            initialMediaPreparer(CompletableDeferred())

            selection.get().addAll(DATA)
            advanceTimeBy(100)

            mediaToPrepare.emit(selection.get().snapshot())
            composeTestRule.waitForIdle()
            advanceTimeBy(500)
            composeTestRule.waitForIdle()

            // Verify that the loading dialog is still displayed while awaiting activity finish
            composeTestRule.onNode(hasText(loadingDialogTitle)).assertIsDisplayed()

            // Verify that none of the error dialogs are displayed
            errorDialogTitles.forEach { title ->
                composeTestRule.onNode(hasText(title)).assertIsNotDisplayed()
            }
        }

    private fun initialMediaPreparer(prepareDeferred: CompletableDeferred<PrepareMediaResult>) {
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides
                    configurationManager.get().configuration.value,
                LocalEvents provides events.get(),
            ) {
                val params =
                    object : LocationParams.WithMediaPreparer {
                        override fun obtainDeferred(): CompletableDeferred<PrepareMediaResult> {
                            return prepareDeferred
                        }

                        override val prepareMedia = mediaToPrepare
                    }
                featureManager
                    .get()
                    .composeLocation(
                        location = Location.MEDIA_PREPARER,
                        modifier = Modifier,
                        params = params,
                    )
            }
        }
        composeTestRule.waitForIdle()
    }

    /**
     * Helper assertion method to await the result of the media preparation operation, verify it
     * succeeded, check the size of the prepared media list matches expectation, and execute a
     * custom assertion block on each prepared item's URI.
     *
     * @param deferred The deferred result of the preparation.
     * @param expectedSize The expected count of prepared items.
     * @param assertUriBlock Callback to perform assertions on each item's URI.
     */
    private suspend fun assertPreparationResult(
        deferred: CompletableDeferred<PrepareMediaResult>,
        expectedSize: Int,
        assertUriBlock: (index: Int, uri: Uri) -> Unit,
    ) {
        val result = deferred.await()
        assertWithMessage("Expected preparation operation to succeed")
            .that(result is PrepareMediaResult.PreparedMedia)
            .isTrue()

        val preparedMedia = (result as? PrepareMediaResult.PreparedMedia)?.preparedMedia
        assertWithMessage("Prepared media size mismatch")
            .that(preparedMedia?.size)
            .isEqualTo(expectedSize)

        preparedMedia?.forEachIndexed { index, outputMedia ->
            assertUriBlock(index, outputMedia.mediaUri)
        }
    }

    /**
     * Toggles the image transcoding preference for the provided media items in the current
     * selection.
     *
     * @param items The collection of media items for which to toggle image transcoding.
     */
    private suspend fun toggleImageTranscoding(items: Collection<Media>) {
        items.forEach { (selection.get() as SelectionImpl<Media>).toggleImageTranscoding(it) }
    }

    /**
     * Emits the current selection snapshot to the media preparer flow and advances virtual test
     * time to process background preparation and debouncing delays.
     */
    private suspend fun TestScope.emitSelectionToPrepareAndWait() {
        advanceTimeBy(100)
        mediaToPrepare.emit(selection.get().snapshot())
        advanceTimeBy(100)
        advanceTimeBy(1000)
    }

    /**
     * Helper method to construct an expected [Event.LogPhotopickerUIEvent] for assertions.
     *
     * @param sessionId The active PhotoPicker session ID.
     * @param uiEvent The [Telemetry.UiEvent] expected to be dispatched.
     */
    private fun createExpectedUIEvent(
        sessionId: Int,
        uiEvent: Telemetry.UiEvent,
    ): Event.LogPhotopickerUIEvent {
        return Event.LogPhotopickerUIEvent(
            dispatcherToken = FeatureToken.CORE.token,
            sessionId = sessionId,
            packageUid = -1,
            uiEvent = uiEvent,
        )
    }

    /**
     * Helper method to construct an expected [Event.ReportTranscodingImageDetails] for assertions.
     *
     * @param sessionId The active PhotoPicker session ID.
     * @param image The [Media.Image] item whose metadata is logged.
     * @param mimeType The [Telemetry.ImageMimeType] expected to be logged.
     */
    private fun createExpectedImageDetailsEvent(
        sessionId: Int,
        image: Media.Image,
        mimeType: Telemetry.ImageMimeType,
    ): Event.ReportTranscodingImageDetails {
        return Event.ReportTranscodingImageDetails(
            dispatcherToken = FeatureToken.CORE.token,
            sessionId = sessionId,
            width = image.width,
            height = image.height,
            sizeBytes = image.sizeInBytes,
            mimeType = mimeType.type,
        )
    }

    /** Helper to continuously collect events emitted during a test. */
    private fun TestScope.collectEvents(): MutableList<Event> {
        val eventDispatches = mutableListOf<Event>()
        backgroundScope.launch { events.get().flow.toList(eventDispatches) }
        runCurrent()
        return eventDispatches
    }

    /** Helper to assert that a specific [Telemetry.UiEvent] was dispatched. */
    private fun TestScope.assertTelemetryUiEventDispatched(
        expectedUiEvent: Telemetry.UiEvent,
        eventDispatches: List<Event>,
    ) {
        advanceTimeBy(100L)
        val sessionId = configurationManager.get().configuration.value.sessionId
        val expectedEvent = createExpectedUIEvent(sessionId, expectedUiEvent)
        assertWithMessage("Expected $expectedUiEvent event to be dispatched")
            .that(eventDispatches)
            .contains(expectedEvent)
    }
}
