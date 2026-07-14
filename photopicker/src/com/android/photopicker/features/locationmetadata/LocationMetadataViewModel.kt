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
import androidx.annotation.VisibleForTesting
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.android.photopicker.core.Background
import com.android.photopicker.core.configuration.ConfigurationManager
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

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
    private val locationSharingManager: LocationSharingManager,
) : ViewModel() {
    companion object {
        val TAG: String = "LocationMetadataViewModel"

        // --- Animation Constants ---
        /** Duration for the location button's expand/shrink animations. */
        const val ANIMATION_DURATION_MS = 300
        /** The default duration the location button remains expanded before shrinking. */
        const val DEFAULT_EXPANDED_STATE_DWELL_MS = 2000
        /**
         * The duration the button remains in the collapsed state after a click (allowing
         * color/shape transitions to start) before the expansion begins.
         */
        const val COLLAPSED_STATE_POST_TOGGLE_DURATION_MS = 150

        // --- Database Constants ---
        /**
         * The maximum duration (in milliseconds) to wait for the user's location sharing choice to
         * be saved to the database. This strict timeout ensures the UI closing sequence is never
         * frozen indefinitely by a slow disk or locked database.
         */
        const val DB_WRITE_TIMEOUT_MS = 200L
    }

    /** Check if a scope override was injected before using the default [viewModelScope] */
    private val scope: CoroutineScope = scopeOverride ?: this.viewModelScope

    /** Tracks the state currently saved in the database to avoid redundant writes. */
    private var currentlySavedLocationSharingState: LocationSharingState =
        LocationSharingState.Uninitialized

    /** Internal [MutableStateFlow] representing the current location sharing state. */
    private val _locationSharingState =
        MutableStateFlow<LocationSharingState>(LocationSharingState.Uninitialized)

    /** Publicly exposed [StateFlow] to observe the location sharing state. */
    val locationSharingState: StateFlow<LocationSharingState> = _locationSharingState.asStateFlow()

    private val _locationSharingInitialState =
        MutableStateFlow<LocationSharingState>(LocationSharingState.Uninitialized)

    /** Represents the initial location sharing state when the session started. */
    val locationSharingInitialState: StateFlow<LocationSharingState> =
        _locationSharingInitialState.asStateFlow()

    init {
        initializeLocationButtonState()
    }

    /** Initializes the location button state. */
    private fun initializeLocationButtonState() {
        scope.launch(backgroundDispatcher) {
            if (shouldShowLocationButton()) {
                val fetchedState =
                    try {
                        val uid =
                            checkNotNull(
                                configurationManager.configuration.value.callingPackageUid
                            ) {
                                "No callingPackageUid"
                            }
                        val packageName =
                            checkNotNull(configurationManager.configuration.value.callingPackage) {
                                "No callingPackage"
                            }

                        // Just before the database call, set state to Loading
                        _locationSharingState.update { LocationSharingState.Loading }

                        // Query the user's choice table for their saved preference
                        currentlySavedLocationSharingState =
                            locationSharingManager.getLocationSharingState(uid, packageName)

                        Log.d(
                            TAG,
                            "Retrieved location sharing state from database: $currentlySavedLocationSharingState for package: $packageName (UID: $uid)",
                        )

                        currentlySavedLocationSharingState
                    } catch (ex: IllegalStateException) {
                        Log.w(
                            TAG,
                            "Attempted to retrieve location sharing choice but caller identity is missing from configuration.",
                            ex,
                        )
                        LocationSharingState.Crash // Fallback to Crash if the caller is unknown
                    }

                // Update the UI state with the loaded preference.
                // Note: For [LocationSharingState.NoState] and [LocationSharingState.Crash], the
                // user consent dialog is triggered.
                // Resolving the state from [LocationSharingState.Loading] to
                // [LocationSharingState.NoState]
                // (or [LocationSharingState.Loaded] / [LocationSharingState.Crash]) makes the
                // location button
                // immediately visible on the UI. Ensure this is only done after the database query
                // is complete.
                _locationSharingState.update { fetchedState }
                _locationSharingInitialState.update { fetchedState }
            }
        }
    }

    /**
     * Determines whether the location button should be visible.
     *
     * TODO(b/506765299): Enable Location Button in ACTION_GET_CONTENT
     */
    private fun shouldShowLocationButton(): Boolean {
        // If the calling app did not request location metadata access, do not show the button.
        return configurationManager.configuration.value.locationMetadataAccessRequested
    }

    /**
     * Updates the location button status when the user interacts with the button.
     *
     * @param isEnabled The new state for location sharing (true = shared, false = redacted).
     */
    fun updateLocationButtonStatus(isEnabled: Boolean) {
        // Optimistically update the UI
        _locationSharingState.update { LocationSharingState.Loaded(isEnabled) }
    }

    /**
     * Persists the user's final location sharing choice to the database.
     *
     * This should be called just before the PhotoPicker session is closed (e.g., from MainActivity
     * or Session) to save the final interaction state.
     *
     * This is a suspend function that waits for the database write to complete. It enforces a
     * strict timeout defined by [DB_WRITE_TIMEOUT_MS] to ensure the UI closing sequence is never
     * frozen by a slow disk or locked database.
     */
    suspend fun persistLocationSharingChoice() {
        val currentState = _locationSharingState.value

        // If the state is Uninitialized or Loading, the button isn't visible, so do nothing.
        if (
            currentState is LocationSharingState.Uninitialized ||
                currentState is LocationSharingState.Loading
        ) {
            return
        }

        if (currentState !is LocationSharingState.Loaded) {
            Log.w(
                TAG,
                "Failed to persist location sharing choice because there is no user preference available.",
            )
            return
        }

        // Avoid redundant database writes if the state hasn't changed from the known database state
        if (currentState == currentlySavedLocationSharingState) {
            Log.i(
                TAG,
                "Skipping database write: Location sharing choice ($currentState) hasn't changed.",
            )
            return
        }

        val isEnabled = currentState.isLocationEnabled

        try {
            val uid =
                checkNotNull(configurationManager.configuration.value.callingPackageUid) {
                    "No callingPackageUid"
                }
            val packageName =
                checkNotNull(configurationManager.configuration.value.callingPackage) {
                    "No callingPackage"
                }

            // Switch to the background thread for the database operation
            withContext(backgroundDispatcher) {
                try {
                    // Attempt to save the user's choice to the database.
                    withTimeout(DB_WRITE_TIMEOUT_MS) {
                        locationSharingManager.setLocationSharingChoice(uid, packageName, isEnabled)
                    }

                    // SUCCESS: Update local tracker to match what is now in the database!
                    currentlySavedLocationSharingState = currentState

                    Log.d(
                        TAG,
                        "Successfully saved User's location sharing preference as ($isEnabled) for package: $packageName (UID: $uid)",
                    )
                } catch (_: TimeoutCancellationException) {
                    // If the database takes longer than the timeout, this block catches the
                    // exception.
                    // The save operation is abandoned, preventing the UI from freezing,
                    // and execution naturally continues so the app can finish closing.
                    Log.w(
                        TAG,
                        "Database write timed out after ${DB_WRITE_TIMEOUT_MS}ms. Abandoning location preference save to avoid UI freeze.",
                    )
                }
            }
        } catch (ex: IllegalStateException) {
            Log.w(
                TAG,
                "Failed to persist location sharing choice because caller identity is missing from configuration.",
                ex,
            )
        }
    }

    /** Helper method for testing to manually set the location sharing state. */
    @VisibleForTesting
    fun updateLocationSharingState(state: LocationSharingState) {
        _locationSharingState.update { state }
    }
}
