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

import android.os.Build
import androidx.paging.PagingData
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import androidx.test.filters.SmallTest
import com.android.photopicker.core.components.MediaGridItem
import com.android.photopicker.data.model.CategoryType
import com.android.photopicker.data.model.Group
import com.android.photopicker.features.categorygrid.data.TestCategoryDataServiceImpl
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
class MediaSetViewModelTest {

    val category =
        Group.Category(
            id = "test_category",
            pickerId = 1234L,
            authority = "a",
            displayName = "Test Category",
            categoryType = CategoryType.USER_ALBUMS,
            icons = emptyList(),
            isLeafCategory = true,
            badge = null,
        )

    @Test
    fun testMediaSetsFlowEmitsData() {
        runTest {
            val viewModel = MediaSetViewModel(this.backgroundScope, TestCategoryDataServiceImpl())

            val flow = viewModel.getMediaSetsFlow(category)
            assertWithMessage("PagingData flow was null").that(flow).isNotNull()

            var emittedPagingData: PagingData<MediaGridItem>? = null
            val job = launch { flow.collect { emittedPagingData = it } }
            advanceTimeBy(100)
            assertWithMessage("Flow did not emit PagingData").that(emittedPagingData).isNotNull()
            job.cancel()
        }
    }

    @Test
    fun testMediaSetsFlowIsCached() {
        runTest {
            val viewModel = MediaSetViewModel(this.backgroundScope, TestCategoryDataServiceImpl())

            val flow1 = viewModel.getMediaSetsFlow(category)
            val flow2 = viewModel.getMediaSetsFlow(category)

            assertWithMessage("Expected same flow instance (cached)")
                .that(flow1)
                .isSameInstanceAs(flow2)

            val differentCategory = category.copy(id = "different_category")
            val flow3 = viewModel.getMediaSetsFlow(differentCategory)

            assertWithMessage("Expected different flow instance for different category")
                .that(flow1)
                .isNotSameInstanceAs(flow3)
        }
    }

    @Test
    fun testMediaSetsFlowCancelledOnCategoryChange() {
        runTest {
            val viewModel = MediaSetViewModel(this.backgroundScope, TestCategoryDataServiceImpl())

            val flow1 = viewModel.getMediaSetsFlow(category)
            val job1 = viewModel.cacheJob
            assertWithMessage("Job1 should be active").that(job1.isActive).isTrue()

            val differentCategory = category.copy(id = "different_category")
            viewModel.getMediaSetsFlow(differentCategory)

            assertWithMessage("Job1 should be cancelled on category change")
                .that(job1.isCancelled)
                .isTrue()
        }
    }
}
