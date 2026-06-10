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

import androidx.annotation.VisibleForTesting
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
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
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
    // Check if a scope override was injected before using the default [viewModelScope]
    private val scope: CoroutineScope = scopeOverride ?: this.viewModelScope

    // The album for which the media items are currently cached.
    private var cachedAlbum: Group.BaseAlbum? = null

    // We use a SupervisorJob tied to the parent's Job so that:
    // 1. Cancelling this child job/scope (on album switch) does not cancel the parent ViewModel
    // scope.
    // 2. Cancelling the parent scope (on ViewModel clear) automatically cancels this child scope.
    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    var cacheJob = SupervisorJob(parent = scope.coroutineContext[Job])
        private set

    // A child scope combining parent context and the child Job. We cache flows in this scope
    // to ensure that the caching coroutine launched by cachedIn() can be cancelled when the user
    // switches albums, avoiding a coroutine leak.
    private var cacheScope = CoroutineScope(scope.coroutineContext + cacheJob)

    // The cached flow of album media. We only keep the flow for the latest album
    // to limit memory usage (avoiding keeping a map of all albums).
    private var cachedFlow: Flow<PagingData<MediaGridItem>>? = null

    /** Represents the visibility state of the highlight section. */
    private val _showHighlightSection = MutableStateFlow(true)
    val showHighlightSection: StateFlow<Boolean> = _showHighlightSection

    init {
        scope.launch(backgroundDispatcher) {
            // When available providers change, reset the highlight section visibility to true.
            dataService.availableProviders.collect { setShowHighlightSection(true) }
        }
    }

    /**
     * Sets the visibility of the highlight section.
     *
     * @param show The new visibility state.
     */
    fun setShowHighlightSection(show: Boolean) {
        _showHighlightSection.value = show
    }

    private val CATEGORY_GRID_PAGE_SIZE = 50
    private val CATEGORY_GRID_HIGHLIGHT_PAGE_SIZE = 10
    private val CATEGORY_GRID_MAX_ITEMS_IN_MEMORY = CATEGORY_GRID_PAGE_SIZE * 10

    /** Fetches the local album authority */
    fun getLocalAlbumAuthority(): String? {
        val localProvider =
            dataService.availableProviders.value.firstOrNull { it.mediaSource == MediaSource.LOCAL }
        return localProvider?.authority
    }

    /**
     * Returns [PagingData] of type [MediaGridItem.MediaItem] as a [Flow] containing media for the
     * album represented by [Group.BaseAlbum] without any date separators.
     *
     * Note: This method lives in [HighlightMediaViewModel] rather than [AlbumMediaViewModel]
     * because the highlight preview is displayed on the main grid screen. At this point, the
     * route-scoped [AlbumMediaViewModel] is not active. Keeping this here keeps the highlight
     * preview decoupled from the full album grid lifecycle.
     */
    fun getHighlightAlbumMedia(album: Group.BaseAlbum): Flow<PagingData<MediaGridItem>> {
        if (album.id != cachedAlbum?.id || album.authority != cachedAlbum?.authority) {
            // Cancel the previous child scope to clean up Paging caching coroutines
            cacheScope.cancel()

            // Recreate the job and scope for the new album. Re-creation is required
            // because a cancelled Job cannot be transitioned back to active state.
            cacheJob = SupervisorJob(parent = scope.coroutineContext[Job])
            cacheScope = CoroutineScope(scope.coroutineContext + cacheJob)

            val pagerForAlbumMedia =
                Pager(
                    PagingConfig(
                        pageSize = CATEGORY_GRID_HIGHLIGHT_PAGE_SIZE,
                        prefetchDistance = 0,
                        maxSize = CATEGORY_GRID_MAX_ITEMS_IN_MEMORY,
                    )
                ) {
                    // pagingSource
                    dataService.albumMediaPagingSource(album, CATEGORY_GRID_HIGHLIGHT_PAGE_SIZE)
                }

            /** Export the data from the pager and prepare it for use in the [HighlightMedia] */
            cachedFlow =
                pagerForAlbumMedia.flow
                    .toMediaGridItemBaseFromMedia()
                    // After the load and transformations, cache the data in the cacheScope.
                    // This ensures that the list position and state will be remembered by the
                    // MediaGrid when the user returns.
                    .cachedIn(cacheScope)
            cachedAlbum = album
        }

        return checkNotNull(cachedFlow) { "cachedFlow was not initialized" }
    }

    /**
     * Click handler that is called when items in the grid are clicked. Selection updates are made
     * in the viewModelScope to ensure they aren't cancelled if the user navigates away from the
     * HighlightMedia composable.
     */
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
        // Update the selectable values in the received media item.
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
