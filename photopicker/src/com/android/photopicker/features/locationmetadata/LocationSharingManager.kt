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

/**
 * Interface responsible for managing the user's location sharing preferences across PhotoPicker
 * sessions.
 *
 * This manager acts as an abstraction over the underlying database, allowing the PhotoPicker to
 * securely store and retrieve the user's decision on whether to include or redact location metadata
 * for specific calling applications.
 */
interface LocationSharingManager {

    /**
     * Retrieves the user's last saved location sharing choice for a specific app.
     *
     * @param uid The UID of the calling app.
     * @param packageName The package name of the calling app.
     * @return [LocationSharingState] representing the result of the database query. It will be
     *   [LocationSharingState.Loaded] if a preference exists, [LocationSharingState.NoState] if no
     *   preference was found, or [LocationSharingState.Crash] if an error occurred.
     */
    suspend fun getLocationSharingState(uid: Int, packageName: String): LocationSharingState

    /**
     * Persists the user's location sharing choice for a specific app.
     *
     * @param uid The UID of the calling app.
     * @param packageName The package name of the calling app.
     * @param isLocationShared The user's choice to share (true) or redact (false) location
     *   metadata.
     */
    suspend fun setLocationSharingChoice(uid: Int, packageName: String, isLocationShared: Boolean)
}
