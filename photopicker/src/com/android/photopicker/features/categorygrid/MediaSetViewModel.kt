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

import androidx.annotation.VisibleForTesting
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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

    // The category for which the media sets are currently cached.
    private var cachedCategory: Group.Category? = null

    // We use a SupervisorJob tied to the parent's Job so that:
    // 1. Cancelling this child job/scope (on category switch) does not cancel the parent ViewModel
    // scope.
    // 2. Cancelling the parent scope (on ViewModel clear) automatically cancels this child scope.
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var cacheJob = SupervisorJob(parent = scope.coroutineContext[Job])
        private set

    // A child scope combining parent context and the child Job. We cache flows in this scope
    // to ensure that the caching coroutine launched by cachedIn() can be cancelled when the user
    // switches categories, avoiding a coroutine leak.
    private var cacheScope = CoroutineScope(scope.coroutineContext + cacheJob)

    // The cached flow of media sets. We only keep the flow for the latest category
    // to limit memory usage (avoiding keeping a map of all categories).
    // This flow is cached in the cacheScope so that the paging state and loaded data
    // are preserved when the Composable is disposed (e.g., during navigation or tab switching)
    // and recreated when the user returns.
    private var cachedFlow: Flow<PagingData<MediaGridItem>>? = null

    fun getMediaSetsFlow(category: Group.Category): Flow<PagingData<MediaGridItem>> {
        if (category.id != cachedCategory?.id || category.authority != cachedCategory?.authority) {
            // Cancel the previous child scope to clean up Paging caching coroutines
            cacheScope.cancel()

            // Recreate the job and scope for the new category. Re-creation is required
            // because a cancelled Job cannot be transitioned back to active state.
            cacheJob = SupervisorJob(parent = scope.coroutineContext[Job])
            cacheScope = CoroutineScope(scope.coroutineContext + cacheJob)

            val flow =
                Pager(mediaSetPagingConfig) { categoryDataService.getMediaSets(category) }.flow
            cachedFlow =
                if (category.categoryType == CategoryType.PEOPLE_AND_PETS) {
                    flow.toMediaGridItemFromPeopleMediaSet().cachedIn(cacheScope)
                } else {
                    flow.toMediaGridItemFromMediaSet().cachedIn(cacheScope)
                }
            cachedCategory = category
        }
        return checkNotNull(cachedFlow) { "cachedFlow was not initialized" }
    }
}
