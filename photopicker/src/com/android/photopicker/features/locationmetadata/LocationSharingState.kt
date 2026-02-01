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

/** Represents the possible states of the user's location sharing preference. */
sealed interface LocationSharingState {
    /** Indicates that the database call to know the user's preference has not yet started. */
    data object Uninitialized : LocationSharingState

    /** Indicates that the database call to know the user's preference is currently in progress. */
    data object Loading : LocationSharingState

    /** Indicates that there is no user's preference available yet. */
    data object NoState : LocationSharingState

    /** Indicates that the db call to retrieve the location sharing info has failed. */
    data object Crash : LocationSharingState

    /**
     * Indicates the user's current choice for the active session.
     *
     * @property isLocationEnabled `true`: The user has opted to share location metadata. `false`:
     *   The user has opted to redact location metadata.
     */
    data class Loaded(val isLocationEnabled: Boolean) : LocationSharingState
}
