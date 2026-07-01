/*
 * Copyright 2026 The Android Open Source Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package com.android.photopicker.features.locationmetadata

import android.util.Log
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateIntAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.Image
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalAccessibilityManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.android.photopicker.R
import com.android.photopicker.core.components.ElevationTokens
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.obtainViewModel
import com.android.photopicker.features.locationmetadata.LocationMetadataViewModel.Companion.ANIMATION_DURATION_MS
import com.android.photopicker.features.locationmetadata.LocationMetadataViewModel.Companion.COLLAPSED_STATE_POST_TOGGLE_DURATION_MS
import com.android.photopicker.features.locationmetadata.LocationMetadataViewModel.Companion.DEFAULT_EXPANDED_STATE_DWELL_MS
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

// --- Layout Constants ---
private val ICON_SIZE = 24.dp
private val TEXT_START_PADDING = 8.dp
private val HORIZONTAL_PADDING = 16.dp
private val VERTICAL_PADDING = 16.dp
private val TEXT_FONT_SIZE = 15.sp
private const val CORNER_RADIUS_PERCENT_ENABLED = 16
private const val CORNER_RADIUS_PERCENT_DISABLED = 50

/**
 * A toggle button that allows users to enable or disable location metadata sharing.
 *
 * When clicked, the button updates the state and performs a timed sequence:
 * 1. Immediate color/shape transition.
 * 2. Short dwell in collapsed state ([COLLAPSED_STATE_POST_TOGGLE_DURATION_MS]).
 * 3. Expansion to show text label.
 * 4. Dwell in expanded state ([DEFAULT_EXPANDED_STATE_DWELL_MS]).
 * 5. Shrink back to icon.
 *
 * @param modifier The [Modifier] to be applied to the button container.
 * @param viewModel The [LocationMetadataViewModel] managing the location state.
 * @param params The [LocationParams] providing the interaction callbacks.
 */
@Composable
fun LocationButton(
    modifier: Modifier = Modifier,
    viewModel: LocationMetadataViewModel = obtainViewModel(isSessionScoped = true),
    params: LocationParams,
) {
    // If locationMetadataParameter is null, return early
    val locationParams = params as? LocationParams.WithLocationMetadata ?: return
    val sharingState by viewModel.locationSharingState.collectAsState()

    // Button is hidden during Uninitialized and Loading states
    val isVisible =
        sharingState !is LocationSharingState.Uninitialized &&
            sharingState !is LocationSharingState.Loading

    // Do not render anything if the feature is configured to be hidden
    if (!isVisible) return

    // If there is no past user preference available in the database (i.e., if
    // sharingState is NoState or Crash), the location button should
    // be displayed as enabled under the blocking user consent dialog shadow.
    val shouldDisplayAsEnabled =
        when (val currentState = sharingState) {
            is LocationSharingState.Loaded -> currentState.isLocationEnabled
            else -> true // Fallback for NoState and Crash
        }
    val scope = rememberCoroutineScope()
    val accessibilityManager = LocalAccessibilityManager.current

    // Visual State: Controls the expansion of the button to show the text label
    var isExpanded by remember { mutableStateOf(false) }

    // Concurrency Lock: Ensures the animation sequence is atomic and prevents multi-click glitches
    var isSequenceRunning by remember { mutableStateOf(false) }
    val colorScheme = MaterialTheme.colorScheme

    // 1. Color State Calculation
    val targetBgColor =
        if (shouldDisplayAsEnabled) colorScheme.primaryFixed else colorScheme.surfaceContainer
    val targetContentColor =
        if (shouldDisplayAsEnabled) colorScheme.onPrimaryFixed else colorScheme.onSurfaceVariant

    // Animate color transitions smoothly when targetValue changes
    val animatedBgColor by animateColorAsState(targetValue = targetBgColor)
    val animatedContentColor by animateColorAsState(targetValue = targetContentColor)

    // 2. Shape State Calculation
    val targetCornerPercent =
        if (shouldDisplayAsEnabled) {
            CORNER_RADIUS_PERCENT_ENABLED
        } else {
            CORNER_RADIUS_PERCENT_DISABLED
        }
    val animatedCornerPercent by animateIntAsState(targetValue = targetCornerPercent)

    // 3. Resource & Description Resolution
    // TODO(b/493522539): Use Material Icons for Enable and Disable Icons
    val currentIcon =
        if (shouldDisplayAsEnabled) R.drawable.ic_location_enabled
        else R.drawable.ic_location_disabled

    val currentLocationButtonText =
        if (shouldDisplayAsEnabled) {
            stringResource(R.string.photopicker_location_included)
        } else {
            stringResource(R.string.photopicker_location_not_included)
        }

    // Outer container handling layout and user interaction
    Box(
        modifier =
            modifier.wrapContentHeight().wrapContentWidth().clickable(
                interactionSource = remember { MutableInteractionSource() },
                indication = null,
                enabled =
                    !isSequenceRunning, // The location button cannot be toggled while an animation
                // is in progress.
            ) {
                // Initialize the coordinated animation sequence
                isSequenceRunning = true
                val newState = !shouldDisplayAsEnabled

                Log.d(
                    LocationMetadataFeature.TAG,
                    "Location button toggled. New location metadata sharing state: $newState",
                )
                viewModel.updateLocationButtonStatus(newState)

                scope.launch {
                    // Delay 1: // Briefly show the color/shape change before sliding the text out
                    delay(COLLAPSED_STATE_POST_TOGGLE_DURATION_MS.toLong())

                    // Phase 2: Show the descriptive text label
                    isExpanded = true
                    locationParams.onLocationButtonExpansionStateChange(
                        true
                    ) // Notify parent it expanded

                    // Calculate dwell duration using LocalAccessibilityManager to honor user's
                    // "Time to take action" accessibility timing setting.
                    val dwellDuration =
                        accessibilityManager?.calculateRecommendedTimeoutMillis(
                            originalTimeoutMillis = DEFAULT_EXPANDED_STATE_DWELL_MS.toLong(),
                            containsIcons = true,
                            containsText = true,
                            containsControls = false,
                        ) ?: DEFAULT_EXPANDED_STATE_DWELL_MS.toLong()
                    delay(dwellDuration)

                    // Phase 3: Hide the text label and return to icon-only state
                    isExpanded = false
                    locationParams.onLocationButtonExpansionStateChange(
                        false
                    ) // Notify parent it collapsed

                    // Final Buffer: Ensure the shrink animation completes before unlocking the
                    // button
                    delay(ANIMATION_DURATION_MS.toLong())
                    isSequenceRunning = false
                }
            },
        contentAlignment = Alignment.Center,
    ) {
        Surface(
            modifier = Modifier,
            shape = RoundedCornerShape(animatedCornerPercent),
            color = animatedBgColor,
            shadowElevation = ElevationTokens.Level2,
        ) {
            Row(
                modifier =
                    Modifier.padding(horizontal = HORIZONTAL_PADDING, vertical = VERTICAL_PADDING),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Image(
                    painter = painterResource(id = currentIcon),
                    contentDescription = currentLocationButtonText,
                    colorFilter = ColorFilter.tint(animatedContentColor),
                    modifier = Modifier.size(ICON_SIZE),
                    contentScale = ContentScale.Fit,
                )
                // Managed Visibility: Animates the horizontal expansion and opacity of the text
                // label
                AnimatedVisibility(
                    visible = isExpanded,
                    enter = expandHorizontally(tween(ANIMATION_DURATION_MS)),
                    exit = shrinkHorizontally(tween(ANIMATION_DURATION_MS)),
                ) {
                    Text(
                        text = currentLocationButtonText,
                        color = animatedContentColor,
                        fontSize = TEXT_FONT_SIZE,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.padding(start = TEXT_START_PADDING),
                        softWrap = true, // Supports vertical growth for multi-line localized strings
                    )
                }
            }
        }
    }
}
