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

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.paging.Pager
import androidx.paging.PagingConfig
import androidx.paging.PagingData
import androidx.paging.cachedIn
import com.android.photopicker.core.components.MediaGridItem
import com.android.photopicker.data.model.CategoryType
import com.android.photopicker.data.model.Group
import com.android.photopicker.extensions.toMediaGridItemFromMediaSet
import com.android.photopicker.extensions.toMediaGridItemFromPeopleMediaSet
import com.android.photopicker.features.categorygrid.data.CategoryDataService
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/** The view model for the MediaSet grid (inside a Category). */
@HiltViewModel
class MediaSetViewModel
@Inject
constructor(
    private val scopeOverride: CoroutineScope?,
    private val categoryDataService: CategoryDataService,
) : ViewModel() {

    private val scope = scopeOverride ?: viewModelScope

    private val MEDIA_SET_PAGE_SIZE = 50
    private val MEDIA_SET_MAX_ITEMS_IN_MEMORY = MEDIA_SET_PAGE_SIZE * 10

    private val mediaSetPagingConfig =
        PagingConfig(pageSize = MEDIA_SET_PAGE_SIZE, maxSize = MEDIA_SET_MAX_ITEMS_IN_MEMORY)

    fun getMediaSetsFlow(category: Group.Category): Flow<PagingData<MediaGridItem>> {
        val flow = Pager(mediaSetPagingConfig) { categoryDataService.getMediaSets(category) }.flow
        return if (category.categoryType == CategoryType.PEOPLE_AND_PETS) {
            flow.toMediaGridItemFromPeopleMediaSet().cachedIn(scope)
        } else {
            flow.toMediaGridItemFromMediaSet().cachedIn(scope)
        }
    }
}
