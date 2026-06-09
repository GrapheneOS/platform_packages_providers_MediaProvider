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
import com.android.photopicker.core.Background
import com.android.photopicker.core.components.MediaGridItem
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureToken.CATEGORY_GRID
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.selection.SelectionModifiedResult
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Media
import com.android.photopicker.extensions.insertMonthSeparators
import com.android.photopicker.extensions.toMediaGridItemFromMedia
import com.android.photopicker.features.categorygrid.data.CategoryDataService
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** The view model for the MediaSet content grid (inside a Category). */
@HiltViewModel
class MediaSetContentViewModel
@Inject
constructor(
    private val scopeOverride: CoroutineScope?,
    @Background val backgroundDispatcher: CoroutineDispatcher,
    private val categoryDataService: CategoryDataService,
    private val selection: Selection<Media>,
    private val events: Events,
) : ViewModel() {

    private val scope = scopeOverride ?: viewModelScope

    private val MEDIA_SET_PAGE_SIZE = 50
    private val MEDIA_SET_MAX_ITEMS_IN_MEMORY = MEDIA_SET_PAGE_SIZE * 10

    private val mediaSetPagingConfig =
        PagingConfig(pageSize = MEDIA_SET_PAGE_SIZE, maxSize = MEDIA_SET_MAX_ITEMS_IN_MEMORY)

    fun getMediaSetContentFlow(mediaSet: Group.MediaSet): Flow<PagingData<MediaGridItem>> {
        return Pager(mediaSetPagingConfig) {
                categoryDataService.getMediaSetContents(mediaSet, MEDIA_SET_PAGE_SIZE)
            }
            .flow
            .toMediaGridItemFromMedia()
            .insertMonthSeparators()
            .cachedIn(scope)
    }

    /**
     * Click handler that is called when items in the grid are clicked. Selection updates are made
     * in the viewModelScope to ensure they aren't canceled if the user navigates away from the
     * MediaSetContentGrid composable.
     */
    fun handleMediaSetItemSelection(
        item: Media,
        selectionLimitExceededMessage: String,
        disabledReasonMessage: String?,
        selectionBatchSizeLimitExceededMessage: String? = null,
    ) {
        disabledReasonMessage?.let {
            scope.launch { events.dispatch(Event.ShowSnackbarMessage(CATEGORY_GRID.token, it)) }
            return
        }
        val updatedMediaItem =
            Media.withSelectable(
                item, /* selectionSource */
                Telemetry.MediaLocation.CATEGORY, /* album */
                null,
            )
        scope.launch {
            val result = selection.toggle(updatedMediaItem)
            when (result) {
                SelectionModifiedResult.SUCCESS -> {
                    events.dispatch(Event.DismissSnackbar(CATEGORY_GRID.token))
                }
                SelectionModifiedResult.FAILURE_SELECTION_LIMIT_EXCEEDED -> {
                    events.dispatch(
                        Event.ShowSnackbarMessage(
                            CATEGORY_GRID.token,
                            selectionLimitExceededMessage,
                        )
                    )
                }
                SelectionModifiedResult.FAILURE_SELECTION_BATCH_SIZE_LIMIT_EXCEEDED -> {
                    selectionBatchSizeLimitExceededMessage?.let {
                        events.dispatch(Event.ShowSnackbarMessage(CATEGORY_GRID.token, it))
                    }
                }
            }
        }
    }
}
