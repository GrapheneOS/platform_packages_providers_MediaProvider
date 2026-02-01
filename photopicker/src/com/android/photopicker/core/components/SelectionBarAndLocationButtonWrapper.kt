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
package com.android.photopicker.core.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import com.android.photopicker.core.StateSelector
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.hideWhenState

// --- Layout Weight Constants ---
// When the location button is expanded, it needs to display a long text label.
// We use a 1:2 ratio so the expanding button takes up ~66%
// of the flexible space, preventing its text from wrapping on narrow screens,
// while the selection bar takes the remaining ~33%.
private const val SELECTION_BAR_WEIGHT = 1f
private const val LOCATION_BUTTON_EXPANDED_WEIGHT = 2f

/**
 * Wraps SelectionBar and LocationButton to allow coordinated expansion animations while maintaining
 * complete structural separation and proper edge alignments.
 */
@Composable
fun SelectionBarAndLocationButtonWrapper(
    onMediaSelectionConfirmed: () -> Unit,
    modifier: Modifier = Modifier,
    hideSelectionBarWhen: StateSelector? = null,
) {
    val scope = rememberCoroutineScope()
    var isLocationButtonExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement =
            Arrangement
                .SpaceBetween, // Required to keep the selection bar always on the left side and
        // the location button always on right size in all screen sizes.
        verticalAlignment = Alignment.CenterVertically,
    ) {
        // --- SELECTION BAR ---
        Box(
            modifier =
                Modifier.then(
                    /**
                     * When the location button is collapsed, this container consumes all available
                     * space. When the button expands, it stops filling the width (fill = false) to
                     * grant the button the space required for its expansion.
                     */
                    if (isLocationButtonExpanded) Modifier.weight(SELECTION_BAR_WEIGHT, false)
                    else Modifier.weight(SELECTION_BAR_WEIGHT)
                ),
            contentAlignment = Alignment.CenterStart,
        ) {
            val selectionBarContent =
                @Composable {
                    LocalFeatureManager.current.composeLocation(
                        Location.SELECTION_BAR,
                        maxSlots = 1,
                        modifier = Modifier, // The weight is handled by the wrapper Box above!
                        params =
                            object :
                                LocationParams.WithClickAction,
                                LocationParams.WithLocationButtonExpansionState {
                                override fun onClick() {
                                    onMediaSelectionConfirmed()
                                }

                                override val isLocationButtonExpanded = isLocationButtonExpanded
                            },
                    )
                }

            if (hideSelectionBarWhen != null) {
                hideWhenState(hideSelectionBarWhen) { selectionBarContent() }
            } else {
                selectionBarContent()
            }
        }

        // --- LOCATION BUTTON ---
        // TODO(b/492462987): Shift the location button on top in embedded collapse mode
        Box(
            modifier =
                Modifier.then(
                    /**
                     * Dynamically manages the space for the location button. When expanded, it
                     * takes priority weight to grow leftward into the Row. When collapsed, it wraps
                     * its content to stay as small as possible.
                     */
                    if (isLocationButtonExpanded)
                        Modifier.weight(LOCATION_BUTTON_EXPANDED_WEIGHT, false)
                    else Modifier.wrapContentWidth()
                ),
            contentAlignment = Alignment.CenterEnd,
        ) {
            LocalFeatureManager.current.composeLocation(
                Location.LOCATION_METADATA,
                modifier = Modifier,
                params =
                    object : LocationParams.WithLocationMetadata {
                        override fun onLocationButtonExpansionStateChange(isExpanded: Boolean) {
                            isLocationButtonExpanded = isExpanded
                        }
                    },
            )
        }
    }
}
