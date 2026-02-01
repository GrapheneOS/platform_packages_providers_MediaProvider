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

import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.photopicker.core.Background
import com.android.photopicker.core.configuration.ConfigurationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * ViewModel for managing the Location Metadata feature logic.
 *
 * This ViewModel is responsible for:
 * 1. Determining if the Location Button should be visible based on the intent configuration.
 * 2. Managing the user's preference (Location Shared/Redacted).
 */
@HiltViewModel
class LocationMetadataViewModel
@Inject
constructor(
    scopeOverride: CoroutineScope?,
    @Background val backgroundDispatcher: CoroutineDispatcher,
    private val configurationManager: ConfigurationManager,
) : ViewModel() {
    companion object {
        val TAG: String = "LocationMetadataViewModel"

        // --- Animation Constants ---
        /** Duration for the location button's expand/shrink animations. */
        const val ANIMATION_DURATION_MS = 300
        /** The duration the location button remains expanded before shrinking. */
        const val EXPANDED_STATE_DWELL_MS = 2000

        /**
         * The duration the button remains in the collapsed state after a click (allowing
         * color/shape transitions to start) before the expansion begins.
         */
        const val COLLAPSED_STATE_POST_TOGGLE_DURATION_MS = 150
    }

    /** Check if a scope override was injected before using the default [viewModelScope] */
    private val scope: CoroutineScope = scopeOverride ?: this.viewModelScope

    /** Internal [MutableStateFlow] representing the current location sharing state. */
    private val _locationSharingState =
        MutableStateFlow<LocationSharingState>(LocationSharingState.Uninitialized)

    /** Publicly exposed [StateFlow] to observe the location sharing state. */
    val locationSharingState: StateFlow<LocationSharingState> = _locationSharingState.asStateFlow()

    init {
        initializeLocationButtonState()
    }

    /** Initializes the location button state. */
    private fun initializeLocationButtonState() {
        scope.launch(backgroundDispatcher) {
            if (shouldShowLocationButton()) {
                // Just before the database call, set state to Loading
                _locationSharingState.update { LocationSharingState.Loading }

                // TODO(b/481130091): Implement logic to query the user's choice table for their
                // saved preference.
                // Resolving the state from [LocationSharingState.Loading] to
                // [LocationSharingState.NoState]
                // (or [LocationSharingState.Loaded] / [LocationSharingState.Crash]) makes the
                // location button
                // immediately visible on the UI. Ensure this is only done after the database query
                // is complete.
                _locationSharingState.update { LocationSharingState.NoState }
            }
        }
    }

    /** Determines whether the location button should be visible. */
    private fun shouldShowLocationButton(): Boolean {
        // TODO(b/481131239): Implement logic to check [ConfigurationManager] for visibility.
        // Changes will be done along with URI segmentation support.
        return false
    }

    /**
     * Updates the location button status when the user interacts with the button.
     *
     * @param isEnabled The new state for location sharing (true = shared, false = redacted).
     *
     * TODO(b/481130091): Implement logic to save user's preference in the user's choice table
     */
    fun updateLocationButtonStatus(isEnabled: Boolean) {
        // Optimistically update the UI
        _locationSharingState.update { LocationSharingState.Loaded(isEnabled) }
    }

    /** Helper method for testing to manually set the location sharing state. */
    @VisibleForTesting
    fun updateLocationSharingState(state: LocationSharingState) {
        _locationSharingState.update { state }
    }
}
