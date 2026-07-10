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

package com.android.photopicker.data.paging

import android.content.ContentResolver
import android.util.Log
import androidx.paging.PagingSource
import androidx.paging.PagingState
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.data.MediaProviderClient
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.MediaPageKey
import com.android.photopicker.data.model.Provider
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * This [PagingSource] class is responsible to providing paginated media data from Picker Database
 * by serving requests from Paging library.
 *
 * It sources data from a [ContentProvider] called [MediaProvider].
 */
class MediaPagingSource(
    private val contentResolver: ContentResolver,
    private val availableProviders: List<Provider>,
    private val mediaProviderClient: MediaProviderClient,
    private val dispatcher: CoroutineDispatcher,
    private val configuration: PhotopickerConfiguration,
    private val shouldEnableJumping: Boolean = false,
    private val events: Events,
    private val nextPageSize:
        Int, // The number of items per page after the first page or after first initial load
    private val isPreviewSession: Boolean = false,
    private val currentSelection: List<String> = emptyList(),
    private val currentDeSelection: List<String> = emptyList(),
    private val mediaPageKeyCache: List<MediaPageKey> = emptyList(),
    private val mediaPageKeyCacheInterval: Int = 0,
    private val userId: Int,
) : CancellablePagingSource<MediaPageKey, Media>() {
    companion object {
        val TAG: String = "PickerMediaPagingSource"
    }

    override suspend fun load(params: LoadParams<MediaPageKey>): LoadResult<MediaPageKey, Media> {
        val pageKey = params.key ?: MediaPageKey()
        val currentPageSize = params.loadSize
        // Switch to the background thread from the main thread using [withContext].
        val mediaFetchResult =
            withContext(dispatcher) {
                try {
                    if (availableProviders.isEmpty()) {
                        throw IllegalArgumentException("No available providers found.")
                    }
                    if (isPreviewSession) {
                        mediaProviderClient.fetchPreviewMedia(
                            pageKey,
                            currentPageSize,
                            nextPageSize,
                            contentResolver,
                            availableProviders,
                            configuration,
                            currentSelection,
                            currentDeSelection,
                            // only true for first page or refreshes.
                            /* isFirstPage */ (params.key == null),
                            cancellationSignal = cancellationSignal,
                            userId = userId,
                        )
                    } else {
                        mediaProviderClient.fetchMedia(
                            pageKey,
                            currentPageSize,
                            nextPageSize,
                            contentResolver,
                            availableProviders,
                            configuration,
                            shouldEnableItemsBeforeCount = true,
                            shouldEnableItemsAfterCount = shouldEnableJumping,
                            cancellationSignal = cancellationSignal,
                            userId = userId,
                        )
                    }
                } catch (e: Exception) {
                    Log.e(TAG, "Could not fetch page from Media provider", e)
                    LoadResult.Error(e)
                }
            }

        if (mediaFetchResult is LoadResult.Page) {
            // Dispatch a pageInfo event to log paging details for fetching media items
            // Keeping page number as 0 for all dispatched events for now for simplicity
            events.dispatch(
                Event.LogPhotopickerPageInfo(
                    FeatureToken.CORE.token,
                    configuration.sessionId,
                    /* pageNumber */ 0,
                    currentPageSize,
                )
            )

            Log.d(TAG, "Received ${mediaFetchResult.data.size} media items from the data source.")
        }
        return mediaFetchResult
    }

    override fun getRefreshKey(state: PagingState<MediaPageKey, Media>): MediaPageKey? {
        if (
            shouldEnableJumping && mediaPageKeyCache.isNotEmpty() && mediaPageKeyCacheInterval > 0
        ) {
            val currentAnchorPosition = state.anchorPosition ?: 0

            // Finds the appropriate MediaPageKey from the cache to use as the refresh key.
            //
            // refresh key = the nearest lower cached key of 'state.anchorPosition'
            // For example:
            // - If anchorPosition = 298 and mediaPageKeyCacheInterval = 100.
            // - validRefreshPosition becomes 200 (298 - 98).
            // - The index into the cache becomes 2 (200 / 100).
            // - The function then returns the MediaPageKey stored at mediaPageKeyCache[2].
            //
            // TODO(b/412418043): If getRefreshKey returns a page key that doesn't align with a
            //  valid page start, it can result in duplicate items being shown in the grid or,
            //  in some cases, cause the grid to crash.
            val validRefreshPosition =
                currentAnchorPosition - currentAnchorPosition % mediaPageKeyCacheInterval

            // TODO(b/463800772): Avoid using mediaPageKeyCache where possible to avoid the
            //  grid crash mentioned above due to stale cache.
            if (validRefreshPosition == 0) {
                return null
            }

            val indexInMediaPageKeyCache = validRefreshPosition / mediaPageKeyCacheInterval
            if (indexInMediaPageKeyCache < mediaPageKeyCache.size) {
                return mediaPageKeyCache[indexInMediaPageKeyCache]
            } else {
                Log.e(
                    TAG,
                    "Index $indexInMediaPageKeyCache out of bounds for MediaPageKeyCache " +
                        "of size ${mediaPageKeyCache.size}",
                )
            }
        }
        return null
    }

    override val jumpingSupported = shouldEnableJumping
}
