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
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.BiasAlignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.dialog
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.photopicker.R
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.embedded.LocalEmbeddedState
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureToken
import kotlinx.coroutines.launch

// --- UI & Animation Constants ---
private const val SCRIM_ALPHA = 0.32f
private const val ANIM_DURATION_DIALOG_ENTER = 200
private const val ANIM_DURATION_DIALOG_EXIT = 150
private const val ANIM_DURATION_MOVEMENT = 500
private const val ANIM_DURATION_HEADING_FADE = 750

private const val BIAS_CENTER = 0f
private const val BIAS_TOP = -1f

private val DIALOG_MAX_WIDTH = 420.dp // For larger screens
private val DIALOG_ELEVATION = 6.dp
private val ICON_SIZE = 32.dp

private val SPACING_LARGE = 24.dp
private val SPACING_MEDIUM = 16.dp
private val BUTTON_SPACING = 8.dp

private val OFFSET_ACTIVITY_MODE = 48.dp
private val OFFSET_COLLAPSED_MODE = 16.dp

/**
 * An overlay that observes the location button state and presents the user consent dialog if a
 * choice has not been made yet.
 */
@Composable
fun LocationConsentDialogOverlay(
    viewModel: LocationMetadataViewModel,
    modifier: Modifier = Modifier,
) {
    val sharingState by viewModel.locationSharingState.collectAsStateWithLifecycle()
    val events = LocalEvents.current
    val configuration = LocalPhotopickerConfiguration.current
    val scope = rememberCoroutineScope()

    /**
     * Determines whether the consent dialog should be displayed.
     *
     * The dialog is visible only when the database query has completed and no prior user preference
     * was found, which is represented by [LocationSharingState.NoState], or when the database query
     * crashes (represented by [LocationSharingState.Crash]).
     */
    val showDialog =
        sharingState is LocationSharingState.NoState || sharingState is LocationSharingState.Crash

    AnimatedVisibility(
        visible = showDialog,
        modifier = modifier,
        enter = fadeIn(animationSpec = tween(durationMillis = ANIM_DURATION_DIALOG_ENTER)),
        exit = fadeOut(animationSpec = tween(durationMillis = ANIM_DURATION_DIALOG_EXIT)),
    ) {
        LaunchedEffect(Unit) {
            events.dispatch(
                Event.LogPhotopickerUIEvent(
                    FeatureToken.LOCATION_METADATA.token,
                    configuration.sessionId,
                    configuration.callingPackageUid ?: -1,
                    Telemetry.UiEvent.LOCATION_CONSENT_DIALOG_SHOWN,
                )
            )
        }

        LocationInfoDialog(
            onProceed = {
                Log.d(
                    LocationMetadataFeature.TAG,
                    "User chose to include location metadata from consent dialog.",
                )
                viewModel.updateLocationButtonStatus(true)
                scope.launch {
                    events.dispatch(
                        Event.LogPhotopickerUIEvent(
                            FeatureToken.LOCATION_METADATA.token,
                            configuration.sessionId,
                            configuration.callingPackageUid ?: -1,
                            Telemetry.UiEvent.LOCATION_CONSENT_DIALOG_ALLOWED,
                        )
                    )
                }
            },
            onDecline = {
                Log.d(
                    LocationMetadataFeature.TAG,
                    "User chose not to include location metadata from consent dialog.",
                )
                viewModel.updateLocationButtonStatus(false)
                scope.launch {
                    events.dispatch(
                        Event.LogPhotopickerUIEvent(
                            FeatureToken.LOCATION_METADATA.token,
                            configuration.sessionId,
                            configuration.callingPackageUid ?: -1,
                            Telemetry.UiEvent.LOCATION_CONSENT_DIALOG_DECLINED,
                        )
                    )
                }
            },
        )
    }
}

/**
 * The Location Info dialog is presented when a user encounters an app requesting location metadata
 * for the first time. This request is triggered via:
 * - [MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS] in standard mode, or
 * - [EmbeddedPhotoPickerFeatureInfo.setRequestLocationMetadata] in embedded mode.
 *
 * This dialog will be visible one time only for a single app, asking the user about their choice of
 * location sharing. After the user's consent or decline, the status of the location button on the
 * UI will be set accordingly. The user can later change their choice about location sharing using
 * the location button on the PhotoPicker surface.
 *
 * While this dialog is visible, and until the user makes a choice, all interactions with the
 * underlying PhotoPicker surface are blocked.
 *
 * @param onProceed Callback invoked when the user chooses to "Include location".
 * @param onDecline Callback invoked when the user chooses "Don't include".
 */
@Composable
private fun LocationInfoDialog(onProceed: () -> Unit, onDecline: () -> Unit) {
    val scrollState = rememberScrollState()
    val embeddedState = LocalEmbeddedState.current
    val isEmbeddedCollapsed = embeddedState?.isExpanded == false

    val configuration = LocalPhotopickerConfiguration.current
    val isEmbedded = configuration.runtimeEnv == PhotopickerRuntimeEnv.EMBEDDED
    val appName =
        configuration.callingPackageLabel ?: stringResource(id = R.string.photopicker_this_app)

    // 1. Calculate Target Alignment Bias based on the current UI mode
    // In Embedded mode, when the bottom sheet is collapsed, the dialog must be anchored
    // to the top so it remains fully visible. Otherwise, it is centered.
    // TODO(b/496227816): Center the user consent dialog in embedded collapsed mode
    val targetBias = if (isEmbeddedCollapsed) BIAS_TOP else BIAS_CENTER

    // 2. Calculate Target Offset (in DP) based on the current UI mode
    val targetOffset =
        when {
            // In standard Activity mode, push the dialog down 48dp from the exact center.
            !isEmbedded -> OFFSET_ACTIVITY_MODE
            // In Embedded mode (Collapsed), push the dialog down 16dp from the top edge.
            isEmbeddedCollapsed -> OFFSET_COLLAPSED_MODE
            // In Embedded mode (Expanded), keep it at exactly 0dp offset from the center.
            else -> 0.dp
        }

    // Animate the dialog's vertical position smoothly between states.
    val verticalBias by
        animateFloatAsState(
            targetValue = targetBias,
            animationSpec = tween(durationMillis = ANIM_DURATION_MOVEMENT),
        )

    // Animate the dialog's vertical offset smoothly between states.
    val yOffset by
        animateDpAsState(
            targetValue = targetOffset,
            animationSpec = tween(durationMillis = ANIM_DURATION_MOVEMENT),
        )

    // The heading is hidden in the embedded collapsed state to save vertical space.
    val showHeading = if (isEmbedded) !isEmbeddedCollapsed else true

    Box(
        modifier =
            Modifier.fillMaxSize()
                .pointerInput(
                    Unit
                ) {} // Consume touches to prevent interaction with the background UI.
                // Applies the dark, semi-transparent shadow over the PhotoPicker when the dialog is
                // visible
                .background(MaterialTheme.colorScheme.onSurface.copy(alpha = SCRIM_ALPHA))
                .semantics {
                    // Prevents TalkBack from interacting with the background UI.
                    // Marking this as a dialog traps the screen reader's focus inside the overlay.
                    dialog()
                },
        contentAlignment = BiasAlignment(horizontalBias = 0f, verticalBias = verticalBias),
    ) {
        Surface(
            modifier =
                Modifier.offset(y = yOffset)
                    .padding(horizontal = SPACING_LARGE)
                    .widthIn(max = DIALOG_MAX_WIDTH)
                    .wrapContentHeight(),
            shape = MaterialTheme.shapes.large,
            tonalElevation = DIALOG_ELEVATION,
            color = MaterialTheme.colorScheme.surfaceContainerHigh,
        ) {
            Column(
                modifier = Modifier.padding(horizontal = SPACING_LARGE).verticalScroll(scrollState),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Spacer(modifier = Modifier.height(SPACING_LARGE))

                // Location icon
                Icon(
                    painter = painterResource(id = R.drawable.ic_location_enabled),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.size(ICON_SIZE),
                )

                Spacer(modifier = Modifier.height(SPACING_MEDIUM))

                // Location info heading
                // Animate the heading visibility to sync with the dialog's movement.
                AnimatedVisibility(
                    visible = showHeading,
                    enter =
                        expandVertically(
                            animationSpec = tween(durationMillis = ANIM_DURATION_MOVEMENT)
                        ) +
                            fadeIn(
                                animationSpec = tween(durationMillis = ANIM_DURATION_HEADING_FADE)
                            ),
                    exit =
                        shrinkVertically(
                            animationSpec = tween(durationMillis = ANIM_DURATION_MOVEMENT)
                        ) + fadeOut(),
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text =
                                stringResource(
                                    id = R.string.photopicker_location_consent_dialog_heading
                                ),
                            style = MaterialTheme.typography.headlineSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                            textAlign = TextAlign.Center,
                        )
                        Spacer(modifier = Modifier.height(SPACING_MEDIUM))
                    }
                }

                // Location Consent Request text
                Text(
                    text =
                        stringResource(
                            id = R.string.photopicker_location_consent_request_desc,
                            appName,
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )

                Spacer(modifier = Modifier.height(SPACING_LARGE))

                // Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    OutlinedButton(onClick = onDecline) {
                        Text(stringResource(id = R.string.photopicker_location_dont_include))
                    }

                    Spacer(modifier = Modifier.width(BUTTON_SPACING))

                    Button(onClick = onProceed) {
                        Text(stringResource(id = R.string.photopicker_location_include))
                    }
                }

                Spacer(modifier = Modifier.height(SPACING_LARGE))
            }
        }
    }
}
