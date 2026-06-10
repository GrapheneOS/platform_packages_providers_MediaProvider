/*
 * Copyright 2025 The Android Open Source Project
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

package com.android.photopicker.features.highlightmediaresults

import android.net.Uri
import android.os.Build
import android.platform.test.annotations.EnableFlags
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.filters.SmallTest
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.RegisteredEventClass
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.selection.SelectionImpl
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.data.model.Provider
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.MockitoAnnotations

@SmallTest
@RunWith(AndroidJUnit4::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
@OptIn(ExperimentalCoroutinesApi::class)
class HighlightMediaViewModelTest {

    val album =
        Group.Album(
            id = "album_id",
            pickerId = 1234L,
            authority = "album_authority",
            displayName = "album_name",
            coverUri = Uri.EMPTY,
            dateTakenMillisLong = 10L,
            coverMediaSource = MediaSource.LOCAL,
        )

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS)
    fun testInitialState_showHighlightSection_isTrue() = runTest {
        val selection =
            SelectionImpl<Media>(
                scope = this.backgroundScope,
                configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                preSelectedMedia = TestDataServiceImpl().preSelectionMediaData,
            )

        val featureManager =
            FeatureManager(
                configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                scope = this.backgroundScope,
                prefetchDataService = TestPrefetchDataService(),
                coreEventsConsumed = setOf<RegisteredEventClass>(),
                coreEventsProduced = setOf<RegisteredEventClass>(),
            )

        val events =
            Events(
                scope = this.backgroundScope,
                provideTestConfigurationFlow(scope = this.backgroundScope),
                featureManager = featureManager,
            )

        val viewModel =
            HighlightMediaViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestDataServiceImpl(),
                selection,
                events,
            )
        assertThat(viewModel.showHighlightSection.value).isTrue()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS)
    fun testOnProviderChange_resetsShowHighlightSection_toTrue() = runTest {
        val selection =
            SelectionImpl<Media>(
                scope = this.backgroundScope,
                configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                preSelectedMedia = TestDataServiceImpl().preSelectionMediaData,
            )

        val featureManager =
            FeatureManager(
                configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                scope = this.backgroundScope,
                prefetchDataService = TestPrefetchDataService(),
                coreEventsConsumed = setOf<RegisteredEventClass>(),
                coreEventsProduced = setOf<RegisteredEventClass>(),
            )

        val events =
            Events(
                scope = this.backgroundScope,
                provideTestConfigurationFlow(scope = this.backgroundScope),
                featureManager = featureManager,
            )

        val testDataService = TestDataServiceImpl()
        testDataService.setAvailableProviders(
            listOf(
                Provider(
                    authority = "new_authority",
                    mediaSource = MediaSource.LOCAL,
                    uid = 1,
                    displayName = "New Provider",
                )
            )
        )

        val viewModel =
            HighlightMediaViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                testDataService,
                selection,
                events,
            )

        // Set to false initially
        viewModel.setShowHighlightSection(false)
        advanceUntilIdle()
        assertThat(viewModel.showHighlightSection.value).isFalse()

        // Trigger a provider change
        testDataService.setAvailableProviders(emptyList())
        advanceTimeBy(500)
        advanceUntilIdle()

        // Verify the state is reset to true
        assertThat(viewModel.showHighlightSection.value).isTrue()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS)
    fun testHighlightAlbumMediaFlowIsCached() {
        runTest {
            val selection =
                SelectionImpl<Media>(
                    scope = this.backgroundScope,
                    configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                    preSelectedMedia = TestDataServiceImpl().preSelectionMediaData,
                )

            val featureManager =
                FeatureManager(
                    configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                    scope = this.backgroundScope,
                    prefetchDataService = TestPrefetchDataService(),
                    coreEventsConsumed = setOf<RegisteredEventClass>(),
                    coreEventsProduced = setOf<RegisteredEventClass>(),
                )

            val events =
                Events(
                    scope = this.backgroundScope,
                    provideTestConfigurationFlow(scope = this.backgroundScope),
                    featureManager = featureManager,
                )

            val viewModel =
                HighlightMediaViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestDataServiceImpl(),
                    selection,
                    events,
                )

            val flow1 = viewModel.getHighlightAlbumMedia(album)
            val flow2 = viewModel.getHighlightAlbumMedia(album)

            assertWithMessage("Expected same flow instance (cached)")
                .that(flow1)
                .isSameInstanceAs(flow2)

            val differentAlbum = album.copy(id = "different_album")
            val flow3 = viewModel.getHighlightAlbumMedia(differentAlbum)

            assertWithMessage("Expected different flow instance for different album")
                .that(flow1)
                .isNotSameInstanceAs(flow3)
        }
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PICKER_HIGHLIGHT_SEARCH_RESULTS_APIS)
    fun testHighlightAlbumMediaFlowCancelledOnAlbumChange() {
        runTest {
            val selection =
                SelectionImpl<Media>(
                    scope = this.backgroundScope,
                    configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                    preSelectedMedia = TestDataServiceImpl().preSelectionMediaData,
                )

            val featureManager =
                FeatureManager(
                    configuration = provideTestConfigurationFlow(scope = this.backgroundScope),
                    scope = this.backgroundScope,
                    prefetchDataService = TestPrefetchDataService(),
                    coreEventsConsumed = setOf<RegisteredEventClass>(),
                    coreEventsProduced = setOf<RegisteredEventClass>(),
                )

            val events =
                Events(
                    scope = this.backgroundScope,
                    provideTestConfigurationFlow(scope = this.backgroundScope),
                    featureManager = featureManager,
                )

            val viewModel =
                HighlightMediaViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestDataServiceImpl(),
                    selection,
                    events,
                )

            val flow1 = viewModel.getHighlightAlbumMedia(album)
            val job1 = viewModel.cacheJob
            assertWithMessage("Job1 should be active").that(job1.isActive).isTrue()

            val differentAlbum = album.copy(id = "different_album")
            viewModel.getHighlightAlbumMedia(differentAlbum)

            assertWithMessage("Job1 should be cancelled on album change")
                .that(job1.isCancelled)
                .isTrue()
        }
    }
}
