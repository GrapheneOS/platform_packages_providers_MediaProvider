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

package com.android.photopicker.features.locationmetadata

import android.util.Log
import com.android.photopicker.core.Background
import com.android.photopicker.core.database.DatabaseManager
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.withContext

/**
 * Implementation of [LocationSharingManager] that persists user preferences using the Room
 * database.
 */
class LocationSharingManagerImpl(
    private val databaseManager: DatabaseManager,
    @Background private val backgroundDispatcher: CoroutineDispatcher,
) : LocationSharingManager {

    companion object {
        private const val TAG = "LocationSharingManager"
    }

    /**
     * Retrieves the user's location sharing choice from the database and returns the corresponding
     * location sharing state.
     */
    override suspend fun getLocationSharingState(
        uid: Int,
        packageName: String,
    ): LocationSharingState {
        return withContext(backgroundDispatcher) {
            try {
                val state =
                    databaseManager
                        .acquireDao(LocationButtonDefaultStateDao::class.java)
                        .getState(uid, packageName)

                if (state != null) {
                    LocationSharingState.Loaded(state.locationButtonStatus)
                } else {
                    LocationSharingState.NoState
                }
            } catch (ex: Exception) {
                // Safely catch SQLiteExceptions (e.g. disk full, DB corrupted).
                Log.e(
                    TAG,
                    "Database error while retrieving location sharing choice. Returning Crash state.",
                    ex,
                )
                LocationSharingState.Crash
            }
        }
    }

    /** Persist the location sharing choice to the database */
    override suspend fun setLocationSharingChoice(
        uid: Int,
        packageName: String,
        isLocationShared: Boolean,
    ) {
        withContext(backgroundDispatcher) {
            try {
                val state =
                    LocationButtonDefaultState(
                        uid = uid,
                        packageName = packageName,
                        locationButtonStatus = isLocationShared,
                    )

                databaseManager
                    .acquireDao(LocationButtonDefaultStateDao::class.java)
                    .setState(state)
            } catch (ex: Exception) {
                // Prevent the app from crashing if the DB fails to write.
                Log.e(TAG, "Failed to save location sharing choice to database", ex)
            }
        }
    }
}
