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

package com.android.photopicker.features.categorygrid

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.android.photopicker.core.components.MediaGridItem
import com.android.photopicker.extensions.toMediaGridItemFromCategory
import com.android.photopicker.features.categorygrid.data.CategoryDataService
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * The view model for the primary album grid.
 *
 * This view model collects the data from [DataService] and caches it in its scope so that loaded
 * data is saved between navigations so that the composable can maintain list positions when
 * navigating back and forth between routes.
 */
@HiltViewModel
class CategoryGridViewModel
@Inject
constructor(
    private val scopeOverride: CoroutineScope?,
    private val categoryDataService: CategoryDataService,
) : ViewModel() {

    // Check if a scope override was injected before using the default [viewModelScope]
    private val scope: CoroutineScope = scopeOverride ?: this.viewModelScope

    // Request Media in batches of 50 items
    private val CATEGORY_GRID_PAGE_SIZE = 50

    // Keep up to 10 pages loaded in memory before unloading pages.
    private val CATEGORY_GRID_MAX_ITEMS_IN_MEMORY = CATEGORY_GRID_PAGE_SIZE * 10

    private val _previouslySelectedItem = MutableStateFlow<MediaGridItem?>(null)
    val previouslySelectedItem: StateFlow<MediaGridItem?> = _previouslySelectedItem

    /**
     * Sets the previously selected category grid item.
     *
     * This function updates the [_previouslySelectedItem] with the provided item. The stored item
     * is used to request focus to that album's cell in the album grid when the user navigates back
     * from the album media grid.
     *
     * @param item The media grid item to store as the previously selected item, or null to reset
     */
    fun setPreviouslySelectedItem(item: MediaGridItem?) {
        _previouslySelectedItem.value = item
    }

    /**
     * Returns [PagingData] of type [MediaGridItem] as a [Flow] containing data for root categories
     * and albums.
     *
     * This is exposed as a cached property to ensure that the list position and state will be
     * remembered by the MediaGrid when navigating back to the CategoryGrid route.
     */
    val categoriesAndAlbumsFlow: Flow<PagingData<MediaGridItem>> by lazy {
        Pager(
                PagingConfig(
                    pageSize = CATEGORY_GRID_PAGE_SIZE,
                    maxSize = CATEGORY_GRID_MAX_ITEMS_IN_MEMORY,
                )
            ) {
                categoryDataService.getCategories()
            }
            .flow
            .toMediaGridItemFromCategory(null)
            .cachedIn(scope)
    }
}
