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

package com.android.photopicker.core.embedded

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.RegisteredEventClass
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.selection.SelectionImpl
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.TestDateScrubberDataServiceImpl
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.TestSearchDataServiceImpl
import com.android.photopicker.data.model.Media
import com.android.photopicker.features.categorygrid.AlbumMediaViewModel
import com.android.photopicker.features.categorygrid.CategoryGridViewModel
import com.android.photopicker.features.categorygrid.MediaSetContentViewModel
import com.android.photopicker.features.categorygrid.MediaSetViewModel
import com.android.photopicker.features.categorygrid.data.TestCategoryDataServiceImpl
import com.android.photopicker.features.highlightmediaresults.HighlightMediaViewModel
import com.android.photopicker.features.locationmetadata.TestLocationSharingManagerImpl
import dagger.Lazy
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.Mockito.mock
import org.mockito.MockitoAnnotations

@RunWith(AndroidJUnit4::class)
class EmbeddedViewModelFactoryTest {

    @Mock lateinit var mockContext: Context

    private lateinit var factory: EmbeddedViewModelFactory
    private lateinit var embeddedLifecycle: EmbeddedLifecycle

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)

        val testScope = CoroutineScope(Dispatchers.Unconfined)
        val testConfigurationFlow = provideTestConfigurationFlow(scope = testScope)
        val realFeatureManager =
            FeatureManager(
                configuration = testConfigurationFlow,
                scope = testScope,
                prefetchDataService = TestPrefetchDataService(),
                coreEventsConsumed = emptySet<RegisteredEventClass>(),
                coreEventsProduced = emptySet<RegisteredEventClass>(),
            )
        val realEvents =
            Events(
                scope = testScope,
                configuration = testConfigurationFlow,
                featureManager = realFeatureManager,
            )
        val realSelection =
            SelectionImpl<Media>(
                scope = testScope,
                configuration = testConfigurationFlow,
                preSelectedMedia = TestDataServiceImpl().preSelectionMediaData,
            )

        // Construct the factory with mocked dependencies
        factory =
            EmbeddedViewModelFactory(
                appContext = mockContext,
                backgroundDispatcher = Dispatchers.Unconfined,
                configurationManager =
                    Lazy {
                        mock(
                            com.android.photopicker.core.configuration.ConfigurationManager::class
                                .java
                        )
                    },
                bannerManager =
                    Lazy { mock(com.android.photopicker.core.banners.BannerManager::class.java) },
                locationSharingManager = Lazy { TestLocationSharingManagerImpl() },
                dataService = Lazy { TestDataServiceImpl() },
                searchDataService = Lazy { TestSearchDataServiceImpl() },
                categoryDataService = Lazy { TestCategoryDataServiceImpl() },
                dateScrubberDataService = Lazy { TestDateScrubberDataServiceImpl() },
                events = Lazy { realEvents },
                featureManager = Lazy { realFeatureManager },
                selection = Lazy { realSelection },
                userMonitor =
                    Lazy { mock(com.android.photopicker.core.user.UserMonitor::class.java) },
                networkMonitor =
                    Lazy { mock(com.android.photopicker.core.network.NetworkMonitor::class.java) },
            )

        // We need a real EmbeddedLifecycle to trigger the check, and it must be created on Main
        // thread
        InstrumentationRegistry.getInstrumentation().runOnMainSync {
            embeddedLifecycle = EmbeddedLifecycle(factory)
        }
    }

    class TestViewModel : ViewModel()

    @Test
    fun createCategoryGridViewModel_succeeds() {
        val viewModel = factory.create(CategoryGridViewModel::class.java)
        assertNotNull(viewModel)
    }

    @Test
    fun createUnknownViewModel_throwsException() {
        assertThrows(IllegalArgumentException::class.java) {
            factory.create(TestViewModel::class.java)
        }
    }

    @Test
    fun createMediaSetViewModel_succeeds() {
        val viewModel = factory.create(MediaSetViewModel::class.java)
        assertNotNull(viewModel)
    }

    @Test
    fun createMediaSetContentViewModel_succeeds() {
        val viewModel = factory.create(MediaSetContentViewModel::class.java)
        assertNotNull(viewModel)
    }

    @Test
    fun createAlbumMediaViewModel_succeeds() {
        val viewModel = factory.create(AlbumMediaViewModel::class.java)
        assertNotNull(viewModel)
    }

    @Test
    fun createHighlightMediaViewModel_succeeds() {
        val viewModel = factory.create(HighlightMediaViewModel::class.java)
        assertNotNull(viewModel)
    }
}
