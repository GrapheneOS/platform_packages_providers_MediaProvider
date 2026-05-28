/*
 * Copyright 2025 The Android Open Source Project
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
package com.android.photopicker.features.highlightmediaresults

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
import com.android.photopicker.data.DataService
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaSource
import com.android.photopicker.extensions.toMediaGridItemBaseFromMedia
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/**
 * ViewModel for [HighlightMedia] composable.
 *
 * This ViewModel manages the highlight section visibility state, and handles the flow of highlight
 * media items and selection actions for the highlight section.
 *
 * @param scopeOverride An optional CoroutineScope to be used instead of the default viewModelScope.
 * @param backgroundDispatcher A CoroutineDispatcher for running background tasks.
 * @param dataService The service for monitoring available providers list.
 * @param selection The selection manager for tracking selected media.
 * @param events The event logger for dispatching UI events.
 */
@HiltViewModel
class HighlightMediaViewModel
@Inject
constructor(
    private val scopeOverride: CoroutineScope?,
    @Background val backgroundDispatcher: CoroutineDispatcher,
    private val dataService: DataService,
    private val selection: Selection<Media>,
    private val events: Events,
) : ViewModel() {
    private val scope: CoroutineScope = scopeOverride ?: this.viewModelScope

    private val _showHighlightSection = MutableStateFlow(true)
    val showHighlightSection: StateFlow<Boolean> = _showHighlightSection

    init {
        scope.launch(backgroundDispatcher) {
            dataService.availableProviders.collect { setShowHighlightSection(true) }
        }
    }

    fun setShowHighlightSection(show: Boolean) {
        _showHighlightSection.value = show
    }

    private val CATEGORY_GRID_PAGE_SIZE = 50
    private val CATEGORY_GRID_HIGHLIGHT_PAGE_SIZE = 10
    private val CATEGORY_GRID_MAX_ITEMS_IN_MEMORY = CATEGORY_GRID_PAGE_SIZE * 10

    fun getLocalAlbumAuthority(): String? {
        val localProvider =
            dataService.availableProviders.value.firstOrNull { it.mediaSource == MediaSource.LOCAL }
        return localProvider?.authority
    }

    fun getHighlightAlbumMediaFlow(album: Group.BaseAlbum): Flow<PagingData<MediaGridItem>> {
        val pagerForAlbumMedia =
            Pager(
                PagingConfig(
                    pageSize = CATEGORY_GRID_HIGHLIGHT_PAGE_SIZE,
                    prefetchDistance = 0,
                    maxSize = CATEGORY_GRID_MAX_ITEMS_IN_MEMORY,
                )
            ) {
                dataService.albumMediaPagingSource(album, CATEGORY_GRID_HIGHLIGHT_PAGE_SIZE)
            }

        return pagerForAlbumMedia.flow.toMediaGridItemBaseFromMedia().cachedIn(scope)
    }

    fun handleAlbumMediaGridItemSelection(
        item: Media,
        selectionLimitExceededMessage: String,
        album: Group.BaseAlbum,
        disabledReasonMessage: String? = null,
        selectionBatchSizeLimitExceededMessage: String? = null,
        selectionSource: Telemetry.MediaLocation = Telemetry.MediaLocation.ALBUM,
    ) {
        disabledReasonMessage?.let {
            scope.launch { events.dispatch(Event.ShowSnackbarMessage(CATEGORY_GRID.token, it)) }
            return
        }
        val updatedMediaItem = Media.withSelectable(item, selectionSource, album)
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
