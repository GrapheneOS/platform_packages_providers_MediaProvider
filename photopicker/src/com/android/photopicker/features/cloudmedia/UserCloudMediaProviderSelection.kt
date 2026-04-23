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

package com.android.photopicker.features.cloudmedia

import androidx.room.Dao
import androidx.room.Entity
import androidx.room.PrimaryKey
import androidx.room.Query
import androidx.room.Upsert

/**
 * A [PhotopickerDatabase] table related to the persisted state of the active Cloud Media
 * Provider(CMP) authority currently selected by the user. This cached value is only persisted for
 * process owner of the current photopicker session. This value doesn't reflect the CMP currently
 * selected by the user but is more of an indicator of the last known cloud media provider serving
 * the photopicker up until this point.
 *
 * This table uses [userId] as the primary key to relate the cached authority with the user profile.
 *
 * @property userId The ID of the user profile this cached state belongs to.
 * @property authority The cached authority of the active CMP currently serving the photopicker for
 *   user [userId]. The CMP authority can be null.
 */
@Entity(tableName = "user_cloud_media_provider_selection")
data class UserCloudMediaProviderSelection(@PrimaryKey val userId: Int, val authority: String?)

/** An interface to read and write rows from the [UserCloudMediaProviderSelection] table. */
@Dao
interface UserCloudMediaProviderSelectionDao {

    /**
     * Read the cached cloud provider selection for a specific user profile.
     *
     * @param userId the ID of the user profile.
     * @return The [UserCloudMediaProviderSelection] object, if it exists. If it does not exist,
     *   null is returned instead.
     */
    @Query("SELECT * from user_cloud_media_provider_selection WHERE userId=:userId")
    suspend fun getUserCloudMediaProviderSelection(userId: Int): UserCloudMediaProviderSelection?

    /**
     * Write a row for a specific [UserCloudMediaProviderSelection]. This method will either insert
     * a new row if the primary key doesn't exist or update the existing row if the primary key
     * already exists in the table.
     *
     * @param userCmpSelection The row to write to the database.
     */
    @Upsert
    suspend fun setUserCloudMediaProviderSelection(
        userCmpSelection: UserCloudMediaProviderSelection
    )
}
