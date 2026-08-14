/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.photopicker.features.data.paging

import android.content.ContentResolver
import android.content.Intent
import android.net.Uri
import android.provider.MediaStore
import androidx.paging.PagingSource.LoadParams
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.generatePickerSessionId
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureRegistration
import com.android.photopicker.data.MediaProviderClient
import com.android.photopicker.data.TestMediaProvider
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.model.CategoryType
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.GroupPageKey
import com.android.photopicker.data.model.Icon
import com.android.photopicker.data.model.Icon.Companion.invoke
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.data.model.Provider
import com.android.photopicker.features.categorygrid.paging.MediaSetsPagingSource
import com.android.photopicker.util.test.nonNullableEq
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.Mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.MockitoAnnotations

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class MediaSetsPagingSourceTest {
    private val testSessionId = generatePickerSessionId()
    private val testContentProvider: TestMediaProvider = TestMediaProvider()
    private val contentResolver: ContentResolver = ContentResolver.wrap(testContentProvider)
    private val availableProviders: List<Provider> =
        listOf(
            Provider(
                authority = "local_authority",
                mediaSource = MediaSource.LOCAL,
                uid = 1,
                displayName = "Local Provider",
            )
        )
    private val testPhotopickerConfiguration: PhotopickerConfiguration =
        PhotopickerConfiguration(
            action = MediaStore.ACTION_PICK_IMAGES,
            intent = Intent(MediaStore.ACTION_PICK_IMAGES),
            sessionId = testSessionId,
        )

    private val parentCategory =
        Group.Category(
            id = "local",
            pickerId = 1L,
            authority = "local_authority",
            displayName = "From this device",
            categoryType = CategoryType.DEVICE_FOLDERS,
            icons = ArrayList(),
            isLeafCategory = false,
            badge = null,
        )

    @Mock private lateinit var mockMediaProviderClient: MediaProviderClient

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
    }

    @Test
    fun testLoad() = runTest {
        val featureManager =
            FeatureManager(
                provideTestConfigurationFlow(this.backgroundScope, testPhotopickerConfiguration),
                this.backgroundScope,
                TestPrefetchDataService(),
                emptySet<FeatureRegistration>(),
            )
        val events =
            Events(
                scope = this.backgroundScope,
                provideTestConfigurationFlow(this.backgroundScope, testPhotopickerConfiguration),
                featureManager,
            )
        val icon = Icon(Uri.EMPTY, MediaSource.LOCAL)
        val providerToIconMap = testContentProvider.providers.associateWith { provider -> icon }

        val mediaSetsPagingSource =
            MediaSetsPagingSource(
                contentResolver = contentResolver,
                parentCategory = parentCategory,
                mediaProviderClient = mockMediaProviderClient,
                availableProviders = availableProviders,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                configuration = testPhotopickerConfiguration,
                events = events,
                providerToIconMap = providerToIconMap,
            )

        val pageKey = GroupPageKey()
        val pageSize = 10
        val params =
            LoadParams.Append<GroupPageKey>(
                key = pageKey,
                loadSize = pageSize,
                placeholdersEnabled = false,
            )

        backgroundScope.launch { mediaSetsPagingSource.load(params) }
        advanceTimeBy(100)

        verify(mockMediaProviderClient, times(1))
            .fetchMediaSets(
                nonNullableEq(pageKey),
                nonNullableEq(pageSize),
                nonNullableEq(contentResolver),
                nonNullableEq(availableProviders),
                nonNullableEq(parentCategory),
                nonNullableEq(testPhotopickerConfiguration),
                any(),
                nonNullableEq(providerToIconMap),
            )
    }
}
