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

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.android.photopicker.core.Background
import com.android.photopicker.core.banners.BannerManager
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.network.NetworkMonitor
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.user.UserMonitor
import com.android.photopicker.data.DataService
import com.android.photopicker.data.model.Media
import com.android.photopicker.features.camera.CameraViewModel
import com.android.photopicker.features.categorygrid.AlbumMediaViewModel
import com.android.photopicker.features.categorygrid.CategoryGridViewModel
import com.android.photopicker.features.categorygrid.MediaSetContentViewModel
import com.android.photopicker.features.categorygrid.MediaSetViewModel
import com.android.photopicker.features.categorygrid.data.CategoryDataService
import com.android.photopicker.features.datescrubber.DateScrubberViewModel
import com.android.photopicker.features.datescrubber.data.DateScrubberDataService
import com.android.photopicker.features.highlightmediaresults.HighlightMediaViewModel
import com.android.photopicker.features.locationmetadata.LocationMetadataViewModel
import com.android.photopicker.features.locationmetadata.LocationSharingManager
import com.android.photopicker.features.photogrid.PhotoGridViewModel
import com.android.photopicker.features.preparemedia.MediaPreparerViewModel
import com.android.photopicker.features.preview.PreviewViewModel
import com.android.photopicker.features.profileselector.ProfileSelectorViewModel
import com.android.photopicker.features.search.SearchViewModel
import com.android.photopicker.features.search.data.SearchDataService
import dagger.Lazy
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineDispatcher

/**
 * A [ViewModelProvider.Factory] to construct view models for the Embedded Photopicker.
 *
 * The activity based Photopicker depends on an Activity implementation underneath of Hilt to create
 * / inject view model classes. Since embedded runs as a standalone remote-rendered [ComposeView]
 * this factory emulates the dependency injection of hilt for view models by calling the @Inject
 * constructors manually, and providing the dependencies from the Hilt injection container.
 *
 * Any new View models that need to be able to be used during an Embedded session will need to
 * provide a construction implementation in this factory, or code that attempts to obtain that view
 * model at run time will cause a crash.
 *
 * Additionally, this factory must receive references to the injectable Photopicker dependencies
 * from the [EmbeddedSessionModule] inside of the [EmbeddedServiceComponent]
 *
 * This has the side-effect of having to manually wire up some dependencies for view models in the
 * embedded picker, but allows the Compose based UI to be unaware of how view models get resolved.
 *
 * @property appContext
 * @property backgroundDispatcher
 * @property configurationManager
 * @property dataService
 * @property events
 * @property featureManager
 * @property selection
 * @property userMonitor
 */
@Suppress("UNCHECKED_CAST")
class EmbeddedViewModelFactory(
    @ApplicationContext private val appContext: Context,
    @Background val backgroundDispatcher: CoroutineDispatcher,
    val configurationManager: Lazy<ConfigurationManager>,
    val bannerManager: Lazy<BannerManager>,
    val locationSharingManager: Lazy<LocationSharingManager>,
    val dataService: Lazy<DataService>,
    val searchDataService: Lazy<SearchDataService>,
    val categoryDataService: Lazy<CategoryDataService>,
    val dateScrubberDataService: Lazy<DateScrubberDataService>,
    val events: Lazy<Events>,
    val featureManager: Lazy<FeatureManager>,
    val selection: Lazy<Selection<Media>>,
    val userMonitor: Lazy<UserMonitor>,
    val networkMonitor: Lazy<NetworkMonitor>,
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        with(modelClass) {
            return when {
                isAssignableFrom(MediaPreparerViewModel::class.java) ->
                    MediaPreparerViewModel(
                        null,
                        backgroundDispatcher,
                        selection.get(),
                        userMonitor.get(),
                        configurationManager.get(),
                        events.get(),
                    )
                        as T
                isAssignableFrom(PhotoGridViewModel::class.java) ->
                    PhotoGridViewModel(
                        null,
                        selection.get(),
                        dataService.get(),
                        events.get(),
                        bannerManager.get(),
                        featureManager.get(),
                    )
                        as T
                isAssignableFrom(PreviewViewModel::class.java) ->
                    PreviewViewModel(
                        null,
                        selection.get(),
                        userMonitor.get(),
                        dataService.get(),
                        events.get(),
                        configurationManager.get(),
                    )
                        as T
                isAssignableFrom(ProfileSelectorViewModel::class.java) ->
                    ProfileSelectorViewModel(
                        null,
                        selection.get(),
                        userMonitor.get(),
                        events.get(),
                        configurationManager.get(),
                    )
                        as T
                isAssignableFrom(SearchViewModel::class.java) ->
                    SearchViewModel(
                        null,
                        backgroundDispatcher,
                        searchDataService.get(),
                        dataService.get(),
                        selection.get(),
                        events.get(),
                        configurationManager.get(),
                        bannerManager.get(),
                    )
                        as T
                isAssignableFrom(CategoryGridViewModel::class.java) ->
                    CategoryGridViewModel(null, categoryDataService.get()) as T
                isAssignableFrom(MediaSetViewModel::class.java) ->
                    MediaSetViewModel(null, categoryDataService.get()) as T
                isAssignableFrom(MediaSetContentViewModel::class.java) ->
                    MediaSetContentViewModel(
                        null,
                        backgroundDispatcher,
                        categoryDataService.get(),
                        selection.get(),
                        events.get(),
                    )
                        as T
                isAssignableFrom(AlbumMediaViewModel::class.java) ->
                    AlbumMediaViewModel(null, selection.get(), dataService.get(), events.get()) as T
                isAssignableFrom(HighlightMediaViewModel::class.java) ->
                    HighlightMediaViewModel(
                        null,
                        backgroundDispatcher,
                        dataService.get(),
                        selection.get(),
                        events.get(),
                    )
                        as T
                isAssignableFrom(DateScrubberViewModel::class.java) ->
                    DateScrubberViewModel(null, dateScrubberDataService.get()) as T
                isAssignableFrom(CameraViewModel::class.java) ->
                    CameraViewModel(null, appContext, userMonitor.get()) as T
                isAssignableFrom(LocationMetadataViewModel::class.java) ->
                    LocationMetadataViewModel(
                        null,
                        backgroundDispatcher,
                        configurationManager.get(),
                        locationSharingManager.get(),
                    )
                        as T
                else ->
                    throw IllegalArgumentException(
                        "Unknown ViewModel class: ${modelClass.simpleName}"
                    )
            }
        }
    }
}
