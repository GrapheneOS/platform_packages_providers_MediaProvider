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

import com.android.photopicker.core.events.Telemetry

/**
 * Utility mapper to convert internal [LocationSharingState] to [Telemetry.LocationSharingState] for
 * logging telemetry events.
 */
object LocationMetadataTelemetryMapper {

    /**
     * Maps the internal [LocationSharingState] to [Telemetry.LocationSharingState] for logging.
     *
     * @param state The current UI/ViewModel state of the location button.
     */
    fun map(state: LocationSharingState): Telemetry.LocationSharingState {
        return when (state) {
            is LocationSharingState.Uninitialized ->
                Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNINITIALIZED

            is LocationSharingState.Loading ->
                Telemetry.LocationSharingState.LOCATION_SHARING_STATE_LOADING

            is LocationSharingState.NoState ->
                Telemetry.LocationSharingState.LOCATION_SHARING_STATE_NO_STATE

            is LocationSharingState.Crash ->
                Telemetry.LocationSharingState.LOCATION_SHARING_STATE_CRASH

            is LocationSharingState.Loaded -> {
                if (state.isLocationEnabled) {
                    Telemetry.LocationSharingState.LOCATION_SHARING_STATE_ON
                } else {
                    Telemetry.LocationSharingState.LOCATION_SHARING_STATE_OFF
                }
            }
        }
    }
}
