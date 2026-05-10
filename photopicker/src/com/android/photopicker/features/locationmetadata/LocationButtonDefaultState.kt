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

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.Query
import androidx.room.Upsert

/**
 * A Room database table to store the default state of the location button for each calling app.
 *
 * @property uid The UID of the calling app.
 * @property packageName The package name of the calling app.
 * @property locationButtonStatus The user's persisted choice (true = Location Included, false =
 *   Don't Include).
 */
@Entity(tableName = LocationButtonDefaultState.TABLE_NAME, primaryKeys = ["uid", "packageName"])
data class LocationButtonDefaultState(
    val uid: Int,
    val packageName: String,
    val locationButtonStatus: Boolean,
) {
    companion object {
        const val TABLE_NAME = "location_button_default_state"
    }
}

/** Data Access Object (DAO) for the [LocationButtonDefaultState] table. */
@Dao
interface LocationButtonDefaultStateDao {

    /**
     * Retrieves the persisted location button state for a specific app.
     *
     * @param uid The UID of the calling app.
     * @param packageName The package name of the calling app.
     * @return The [LocationButtonDefaultState] if a choice was previously saved, or null if no
     *   record exists.
     */
    @Query(
        "SELECT * FROM location_button_default_state WHERE uid = :uid AND packageName = :packageName LIMIT 1"
    )
    suspend fun getState(uid: Int, packageName: String): LocationButtonDefaultState?

    /**
     * Inserts or updates the location button state for a specific app.
     *
     * If a record with the same [LocationButtonDefaultState.uid] and
     * [LocationButtonDefaultState.packageName] already exists, it will be updated with the new
     * status. Otherwise, a new record is safely inserted.
     *
     * @param state The [LocationButtonDefaultState] object containing the app's identity and the
     *   user's choice.
     */
    @Upsert suspend fun setState(state: LocationButtonDefaultState)
}
