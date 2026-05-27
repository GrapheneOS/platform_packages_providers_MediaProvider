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

package com.android.photopicker.features.search

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
import android.net.Uri
import android.os.UserHandle
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.CheckFlagsRule
import android.platform.test.flag.junit.DeviceFlagsValueProvider
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.core.banners.BannerManagerImpl
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestDeviceConfigProxyImpl
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.database.DatabaseManagerTestImpl
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.generatePickerSessionId
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.network.NetworkMonitor
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.selection.SelectionImpl
import com.android.photopicker.core.user.UserMonitor
import com.android.photopicker.data.TestDataServiceImpl
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.TestSearchDataServiceImpl
import com.android.photopicker.data.model.Icon
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.data.model.Provider
import com.android.photopicker.features.profileselector.SwitchProfileBannerTest.Companion.USER_HANDLE_PRIMARY
import com.android.photopicker.features.search.model.SearchSuggestion
import com.android.photopicker.features.search.model.SearchSuggestionType
import com.android.photopicker.util.test.mockSystemService
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestCoroutineScheduler
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.ArgumentMatchers.any
import org.mockito.ArgumentMatchers.anyInt
import org.mockito.Mock
import org.mockito.MockitoAnnotations

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {

    @get:Rule(order = 0) var setFlagsRule = SetFlagsRule()
    @get:Rule(order = 1)
    val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()

    lateinit var selection: Selection<Media>
    lateinit var featureManager: FeatureManager
    lateinit var events: Events
    private val deviceConfigProxy = TestDeviceConfigProxyImpl()

    @Mock lateinit var mockContext: Context
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockConnectivityManager: ConnectivityManager
    @Mock lateinit var mockPackageManager: PackageManager
    @Mock lateinit var mockContentResolver: ContentResolver

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        mockSystemService(mockContext, UserManager::class.java) { mockUserManager }
        mockSystemService(mockContext, ConnectivityManager::class.java) { mockConnectivityManager }
        whenever(mockContext.packageManager) { mockPackageManager }
        whenever(mockContext.packageName) { "" }
        whenever(mockContext.contentResolver) { mockContentResolver }
        whenever(mockContext.createPackageContextAsUser(any(), anyInt(), any())) { mockContext }
        whenever(mockContext.createContextAsUser(any(UserHandle::class.java), anyInt())) {
            mockContext
        }
    }

    @Test
    fun testfetchSuggestions_initialState_hasFaceSuggestionAsSeparateList() {
        runTest {
            provideSelectionEvents(this.backgroundScope)
            val configurationManager =
                ConfigurationManager(
                    runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                    scope = this.backgroundScope,
                    dispatcher = StandardTestDispatcher(this.testScheduler),
                    deviceConfigProxy,
                    generatePickerSessionId(),
                )
            val viewModel =
                SearchViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestSearchDataServiceImpl(),
                    TestDataServiceImpl(),
                    selection,
                    events,
                    configurationManager,
                    getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
                )
            viewModel.fetchSuggestions("")
            advanceTimeBy(1000)
            val suggestionLists = viewModel.searchSuggestions.value
            assertWithMessage("Unexpected total suggestions list size not correct")
                .that(viewModel.searchSuggestions.value.totalSuggestions)
                .isEqualTo(4)
            assertWithMessage("Unexpected history suggestions list size")
                .that(suggestionLists.history.size)
                .isEqualTo(1)
            assertWithMessage("Unexpected face suggestions list size")
                .that(suggestionLists.face.size)
                .isEqualTo(1)
            assertWithMessage("Unexpected other suggestions list size")
                .that(suggestionLists.other.size)
                .isEqualTo(2)
        }
    }

    @Test
    fun testfetchSuggestions_textQueryState_hasFaceSuggestionIntegratedList() {
        runTest {
            provideSelectionEvents(this.backgroundScope)
            val configurationManager =
                ConfigurationManager(
                    runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                    scope = this.backgroundScope,
                    dispatcher = StandardTestDispatcher(this.testScheduler),
                    deviceConfigProxy,
                    generatePickerSessionId(),
                )
            val viewModel =
                SearchViewModel(
                    this.backgroundScope,
                    StandardTestDispatcher(this.testScheduler),
                    TestSearchDataServiceImpl(),
                    TestDataServiceImpl(),
                    selection,
                    events,
                    configurationManager,
                    getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
                )
            advanceTimeBy(1000)
            viewModel.fetchSuggestions("abc")
            advanceTimeBy(1000)
            val suggestionLists = viewModel.searchSuggestions.value
            assertWithMessage("Unexpected total suggestions list size not correct")
                .that(suggestionLists.totalSuggestions)
                .isEqualTo(4)
            assertWithMessage("Unexpected history suggestions list size")
                .that(suggestionLists.history.size)
                .isEqualTo(1)
            assertWithMessage("Unexpected face suggestions list size")
                .that(suggestionLists.face.size)
                .isEqualTo(0)
            assertWithMessage("Unexpected other suggestions list size")
                .that(suggestionLists.other.size)
                .isEqualTo(3)
        }
    }

    @Test
    fun clearSearch_searchState_isInactive() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )
        viewModel.performSearch("test") // Set a search state
        viewModel.clearSearch()
        assertWithMessage("Search state is not Inactive")
            .that(SearchState.Inactive)
            .isEqualTo(viewModel.searchState.value)
    }

    @Test
    fun performSearch_withSuggestion_searchStateIsActiveSuggestion() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )
        val suggestion =
            SearchSuggestion(
                "suggestion",
                authority = "",
                "text",
                type = SearchSuggestionType.TEXT,
                null,
            )
        viewModel.performSearch(suggestion)
        assertWithMessage("Search state is not Active for suggestion search")
            .that(SearchState.Active.SuggestionSearch(suggestion))
            .isEqualTo(viewModel.searchState.value)
    }

    @Test
    fun performSearch_withQuery_searchStateIsActiveQuery() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )
        val query = "test query"
        viewModel.performSearch(query)
        assertWithMessage("Search state is not Active for query search")
            .that(SearchState.Active.QuerySearch(query))
            .isEqualTo(viewModel.searchState.value)
    }

    @Test
    fun onSearch_suggestionsAreCached() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )
        advanceTimeBy(1000)
        val query = "test query"
        assertWithMessage("Initial Cached suggestions is not empty")
            .that(viewModel.getCachedSuggestions().getSuggestions(query))
            .isNull()
        viewModel.fetchSuggestions(query)
        advanceTimeBy(1000)
        assertWithMessage("After fetchSuggestions UI cached suggestions is Null")
            .that(viewModel.getCachedSuggestions().getSuggestions(query))
            .isNotNull()
    }

    @Test
    fun onProvidersChange_cachedSuggestionsCleared() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val testDataService = TestDataServiceImpl()
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                testDataService,
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        advanceTimeBy(1000)
        val query = "test query"
        viewModel.fetchSuggestions(query)
        advanceTimeBy(1000)
        assertWithMessage("UI cached suggestions is Null")
            .that(viewModel.getCachedSuggestions().getSuggestions(query))
            .isNotNull()
        testDataService.setAvailableProviders(
            listOf(
                Provider(
                    authority = "local_authority",
                    mediaSource = MediaSource.LOCAL,
                    uid = 1,
                    displayName = "Local Provider",
                )
            )
        )
        advanceTimeBy(1000)
        assertWithMessage("After active provider change cached suggestions is not cleared")
            .that(viewModel.getCachedSuggestions().getSuggestions(query))
            .isNull()
    }

    @Test
    fun testSetSearchBarText() = runTest {
        val searchText = "london"
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        // Assert initial value is empty
        assertWithMessage("Initial search bar text should be empty")
            .that("")
            .isEqualTo(viewModel.searchBarTextState.value)

        // Update the search text
        viewModel.setSearchBarText(searchText)

        // Assert the new value
        assertWithMessage("Initial search bar text should be empty")
            .that(searchText)
            .isEqualTo(viewModel.searchBarTextState.value)
    }

    @Test
    fun testSetSearchBarFocusedState() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        // Assert initial value is empty
        assertWithMessage("Initial search bar focused value should be false")
            .that(false)
            .isEqualTo(viewModel.searchBarFocusedState.value)

        // Update the search text
        viewModel.setSearchBarFocusedState(true)

        // Assert the new value
        assertWithMessage("Initial search bar text should be empty")
            .that(true)
            .isEqualTo(viewModel.searchBarFocusedState.value)
    }

    @Test
    fun testSearchableProviders_withNoSearchableProviders_isEmpty() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )

        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        advanceTimeBy(100)

        assertWithMessage("searchableProviders should be empty")
            .that(viewModel.searchableProviders.value)
            .isEmpty()
    }

    @Test
    fun testSearchableProviders_withSearchEnabledRemoteProvider() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val testSearchDataService = TestSearchDataServiceImpl()
        val cloudProvider = Provider("cloud_authority", MediaSource.REMOTE, 1, "Cloud")
        testSearchDataService.setSearchableProviders(listOf(cloudProvider))

        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                testSearchDataService,
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        advanceUntilIdle()

        assertWithMessage("searchableProviders does not contain the cloud provider")
            .that(viewModel.searchableProviders.value)
            .containsExactly(cloudProvider)
    }

    @Test
    fun testSearchableProviders_withSearchEnabledLocalProvider() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val testSearchDataService = TestSearchDataServiceImpl()
        val localProvider = Provider("local_authority", MediaSource.LOCAL, 1, "Local")
        testSearchDataService.setSearchableProviders(listOf(localProvider))

        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                testSearchDataService,
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        advanceUntilIdle()

        assertWithMessage("searchableProviders does not contain the local provider")
            .that(viewModel.searchableProviders.value)
            .containsExactly(localProvider)
    }

    @Test
    fun testSearchableProviders_updatesWithChangeInSearchableProviders() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        // Start with no searchable providers
        val testSearchDataService = TestSearchDataServiceImpl()

        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                testSearchDataService,
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        val job = backgroundScope.launch { viewModel.searchableProviders.collect {} }
        advanceTimeBy(100)

        assertWithMessage("searchable providers should initially be an empty list")
            .that(viewModel.searchableProviders.value)
            .isEmpty()

        // Add a searchable cloud provider
        val cloudProvider = Provider("cloud_authority", MediaSource.REMOTE, 1, "Cloud")
        testSearchDataService.setSearchableProviders(listOf(cloudProvider))

        // Wait for the flow to emit the new value.
        withTimeout(1000) { viewModel.searchableProviders.first { it == listOf(cloudProvider) } }

        assertWithMessage("searchable providers should update when a cloud provider is added")
            .that(viewModel.searchableProviders.value)
            .containsExactly(cloudProvider)
    }

    @Test
    fun testProvidersToIconMapUpdatesOnProviderChange() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val testDataService = TestDataServiceImpl()
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                TestSearchDataServiceImpl(),
                testDataService,
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        val job = backgroundScope.launch { viewModel.providerToIconMap.collect {} }
        advanceTimeBy(100)

        assertWithMessage("providerToIconMap should initially be an empty map")
            .that(viewModel.providerToIconMap.value)
            .isEmpty()

        // Add a cloud provider
        val cloudProvider = Provider("cloud_authority", MediaSource.REMOTE, 1, "Cloud")
        val icon = Icon(Uri.EMPTY, MediaSource.REMOTE)
        testDataService.setAvailableProviders(listOf(cloudProvider))
        testDataService.setProviderToIconMap(mapOf(cloudProvider to icon))

        // Wait for the flow to emit the new value.
        withTimeout(1000) { viewModel.providerToIconMap.first { it.isNotEmpty() } }

        assertWithMessage("providerToIconMap should update when a cloud provider is added")
            .that(viewModel.providerToIconMap.value)
            .containsExactly(cloudProvider, icon)
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_DELETE_HISTORY_SUGGESTION)
    fun removeSearchHistory_flagEnabled_clearsCacheAndRefetches() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val testSearchDataService = TestSearchDataServiceImpl()
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                testSearchDataService,
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        assertWithMessage("Cache is empty before fetching suggestions")
            .that(viewModel.getCachedSuggestions().getSuggestions(""))
            .isNull()

        viewModel.fetchSuggestions("")
        advanceTimeBy(1000)
        // Populate the cache first
        assertWithMessage("Unexpected: total suggestions list size not correct")
            .that(viewModel.searchSuggestions.value.totalSuggestions)
            .isEqualTo(4)
        val cachedSuggestions = viewModel.getCachedSuggestions().getSuggestions("")
        assertWithMessage("Cache should not be empty before removal")
            .that(cachedSuggestions)
            .isNotNull()
        assertWithMessage("Unexpected: cache suggestions list size is not correct before delete")
            .that(cachedSuggestions?.size)
            .isEqualTo(4)

        val suggestionToRemove =
            SearchSuggestion(null, "authority", "paris", SearchSuggestionType.HISTORY, null)
        viewModel.removeSearchHistory(suggestionToRemove)
        // Verify cache is cleared and refetched
        advanceTimeBy(300)
        advanceTimeBy(300)
        advanceTimeBy(300)

        assertWithMessage("Unexpected: total suggestions list size not correct")
            .that(viewModel.searchSuggestions.value.totalSuggestions)
            .isEqualTo(3)
        val cachedSuggestions2 = viewModel.getCachedSuggestions().getSuggestions("")
        assertWithMessage("Cache should not be empty after removal")
            .that(cachedSuggestions2)
            .isNotNull()
        assertWithMessage("Unexpected: cache suggestions list size is not correct after delete")
            .that(cachedSuggestions2?.size)
            .isEqualTo(3)
    }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_DELETE_HISTORY_SUGGESTION)
    fun removeSearchHistory_flagDisabled_doesNotDelete() = runTest {
        provideSelectionEvents(this.backgroundScope)
        val configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = this.backgroundScope,
                dispatcher = StandardTestDispatcher(this.testScheduler),
                deviceConfigProxy,
                generatePickerSessionId(),
            )
        val testSearchDataService = TestSearchDataServiceImpl()
        val viewModel =
            SearchViewModel(
                this.backgroundScope,
                StandardTestDispatcher(this.testScheduler),
                testSearchDataService,
                TestDataServiceImpl(),
                selection,
                events,
                configurationManager,
                getBannerManager(this.backgroundScope, this.testScheduler, configurationManager),
            )

        assertWithMessage("Cache is empty before fetching suggestions")
            .that(viewModel.getCachedSuggestions().getSuggestions(""))
            .isNull()

        viewModel.fetchSuggestions("")
        advanceTimeBy(1000)
        // Populate the cache first
        assertWithMessage("Unexpected: total suggestions list size not correct")
            .that(viewModel.searchSuggestions.value.totalSuggestions)
            .isEqualTo(4)
        val cachedSuggestions = viewModel.getCachedSuggestions().getSuggestions("")
        assertWithMessage("Cache should not be empty before removal")
            .that(cachedSuggestions)
            .isNotNull()
        assertWithMessage("Unexpected: cache suggestions list size is not correct before delete")
            .that(cachedSuggestions?.size)
            .isEqualTo(4)

        val suggestionToRemove =
            SearchSuggestion(null, "authority", "paris", SearchSuggestionType.HISTORY, null)
        viewModel.removeSearchHistory(suggestionToRemove)
        // Verify cache is cleared and refetched
        advanceTimeBy(300)
        advanceTimeBy(300)
        advanceTimeBy(300)

        assertWithMessage("Unexpected: total suggestions list size not correct")
            .that(viewModel.searchSuggestions.value.totalSuggestions)
            .isEqualTo(4)
        val cachedSuggestions2 = viewModel.getCachedSuggestions().getSuggestions("")
        assertWithMessage("Cache should not be empty after delete")
            .that(cachedSuggestions2)
            .isNotNull()
        assertWithMessage("Unexpected: cache suggestions list size is not correct")
            .that(cachedSuggestions2?.size)
            .isEqualTo(4)
    }

    private fun provideSelectionEvents(scope: CoroutineScope) {
        selection =
            SelectionImpl<Media>(
                scope = scope,
                configuration = provideTestConfigurationFlow(scope = scope),
                preSelectedMedia = TestDataServiceImpl().preSelectionMediaData,
            )

        featureManager =
            FeatureManager(
                configuration = provideTestConfigurationFlow(scope = scope),
                scope = scope,
                prefetchDataService = TestPrefetchDataService(),
            )

        events =
            Events(
                scope = scope,
                provideTestConfigurationFlow(scope = scope),
                featureManager = featureManager,
            )
    }

    private fun getBannerManager(
        scope: CoroutineScope,
        testScheduler: TestCoroutineScheduler,
        configurationManager: ConfigurationManager,
    ): BannerManagerImpl {

        val userMonitor =
            UserMonitor(
                mockContext,
                provideTestConfigurationFlow(
                    scope = scope,
                    defaultConfiguration =
                        TestPhotopickerConfiguration.build {
                            action(MediaStore.ACTION_PICK_IMAGES)
                            intent(Intent(MediaStore.ACTION_PICK_IMAGES))
                        },
                ),
                scope,
                StandardTestDispatcher(testScheduler),
                USER_HANDLE_PRIMARY,
            )

        val databaseManager = DatabaseManagerTestImpl()
        val networkMonitor = NetworkMonitor(mockContext, scope)
        return BannerManagerImpl(
            scope = scope,
            backgroundDispatcher = StandardTestDispatcher(testScheduler),
            configurationManager = configurationManager,
            databaseManager = databaseManager,
            featureManager = featureManager,
            dataService = TestDataServiceImpl(),
            userMonitor = userMonitor,
            networkMonitor = networkMonitor,
            processOwnerHandle = USER_HANDLE_PRIMARY,
        )
    }
}
