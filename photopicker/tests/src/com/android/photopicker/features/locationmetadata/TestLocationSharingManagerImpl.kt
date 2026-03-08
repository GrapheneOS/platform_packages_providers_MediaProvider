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

import kotlinx.coroutines.delay

/** A test implementation of [LocationSharingManager] for testing purposes. */
class TestLocationSharingManagerImpl : LocationSharingManager {
    var simulateTimeout = false
    var savedUid: Int? = null
    var savedPackageName: String? = null
    var savedChoice: Boolean? = null
    var invokeCount = 0

    override suspend fun getLocationSharingState(
        uid: Int,
        packageName: String,
    ): LocationSharingState {
        // TODO(b/481131239): Implement logic to check [ConfigurationManager] for visibility.
        return LocationSharingState
            .NoState // Not currently testing the initialize method, defaults to null
    }

    override suspend fun setLocationSharingChoice(
        uid: Int,
        packageName: String,
        isLocationShared: Boolean,
    ) {
        if (simulateTimeout) {
            delay(LocationMetadataViewModel.DB_WRITE_TIMEOUT_MS + 1L)
        }
        invokeCount++
        savedUid = uid
        savedPackageName = packageName
        savedChoice = isLocationShared
    }
}
