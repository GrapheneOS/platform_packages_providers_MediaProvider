/*
 * Copyright 2026 The Android Open Source Project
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

package com.android.photopicker.features.categorygrid

import android.net.Uri
import android.os.Build
import androidx.paging.PagingData
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.filters.SmallTest
import com.android.photopicker.core.components.MediaGridItem
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.RegisteredEventClass
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.selection.SelectionImpl
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.model.CategoryType
import com.android.photopicker.data.model.GlideIcon
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.features.categorygrid.data.TestCategoryDataServiceImpl
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class MediaSetContentViewModelTest {

    val mediaItem =
        Media.Image(
            mediaId = "id",
            pickerId = 1000L,
            authority = "a",
            userId = 1,
            mediaSource = MediaSource.LOCAL,
            mediaUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("media")
                        path("picker")
                        path("a")
                        path("id")
                    }
                    .build(),
            glideLoadableUri =
                Uri.EMPTY.buildUpon()
                    .apply {
                        scheme("content")
                        authority("a")
                        path("id")
                    }
                    .build(),
            dateTakenMillisLong = 123456789L,
            sizeInBytes = 1000L,
            mimeType = "image/png",
            standardMimeTypeExtension = 1,
            width = 512,
            height = 512,
        )

    val mediaSet =
        Group.MediaSet(
            id = "test_mediaset",
            pickerId = 1234L,
            authority = "a",
            displayName = "Test MediaSet",
            icon = GlideIcon(uri = Uri.EMPTY, mediaSource = MediaSource.LOCAL),
            badge = null,
            parentCategoryType = CategoryType.USER_ALBUMS.key,
        )

    val updatedMediaItem = mediaItem.copy(selectionSource = Telemetry.MediaLocation.CATEGORY)

    @Test
    fun testMediaSetContentItemClickedUpdatesSelection() {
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
                MediaSetContentViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestCategoryDataServiceImpl(),
                    selection,
                    events,
                )

            assertWithMessage("Unexpected selection start size")
                .that(selection.snapshot().size)
                .isEqualTo(0)

            // Toggle the item into the selection
            viewModel.handleMediaSetItemSelection(
                item = mediaItem,
                selectionLimitExceededMessage = "",
                disabledReasonMessage = null,
            )

            // Wait for selection update.
            advanceTimeBy(100)

            // The selected media item gets updated with the Selectable interface values
            assertWithMessage("Selection did not contain expected item")
                .that(selection.snapshot())
                .contains(updatedMediaItem)

            // Toggle the item out of the selection
            viewModel.handleMediaSetItemSelection(
                item = mediaItem,
                selectionLimitExceededMessage = "",
                disabledReasonMessage = null,
            )

            advanceTimeBy(100)

            assertWithMessage("Selection contains unexpected item")
                .that(selection.snapshot())
                .doesNotContain(updatedMediaItem)
        }
    }

    @Test
    fun testMediaSetContentFlowEmitsData() {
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
                MediaSetContentViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestCategoryDataServiceImpl(),
                    selection,
                    events,
                )

            val flow = viewModel.getMediaSetContentFlow(mediaSet)
            assertWithMessage("PagingData flow was null").that(flow).isNotNull()

            var emittedPagingData: PagingData<MediaGridItem>? = null
            val job = launch { flow.collect { emittedPagingData = it } }
            advanceTimeBy(100)
            assertWithMessage("Flow did not emit PagingData").that(emittedPagingData).isNotNull()
            job.cancel()
        }
    }

    @Test
    fun testMediaSetContentFlowIsCached() {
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
                MediaSetContentViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestCategoryDataServiceImpl(),
                    selection,
                    events,
                )

            val flow1 = viewModel.getMediaSetContentFlow(mediaSet)
            val flow2 = viewModel.getMediaSetContentFlow(mediaSet)

            assertWithMessage("Expected same flow instance (cached)")
                .that(flow1)
                .isSameInstanceAs(flow2)

            val differentMediaSet = mediaSet.copy(id = "different_mediaset")
            val flow3 = viewModel.getMediaSetContentFlow(differentMediaSet)

            assertWithMessage("Expected different flow instance for different mediaset")
                .that(flow1)
                .isNotSameInstanceAs(flow3)
        }
    }

    @Test
    fun testMediaSetContentFlowCancelledOnMediaSetChange() {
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
                MediaSetContentViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestCategoryDataServiceImpl(),
                    selection,
                    events,
                )

            val flow1 = viewModel.getMediaSetContentFlow(mediaSet)
            val job1 = viewModel.cacheJob
            assertWithMessage("Job1 should be active").that(job1.isActive).isTrue()

            val differentMediaSet = mediaSet.copy(id = "different_mediaset")
            viewModel.getMediaSetContentFlow(differentMediaSet)

            assertWithMessage("Job1 should be cancelled on mediaset change")
                .that(job1.isCancelled)
                .isTrue()
        }
    }
}
