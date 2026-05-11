/*
 * Copyright 2024 The Android Open Source Project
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

package com.android.photopicker.core

import android.util.Log
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.BottomSheetScaffold
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SheetValue
import androidx.compose.material3.Surface
import androidx.compose.material3.rememberBottomSheetScaffoldState
import androidx.compose.material3.rememberStandardBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.isSpecified
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.max
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavHostController
import androidx.navigation.compose.rememberNavController
import com.android.modules.utils.build.SdkLevel
import com.android.photopicker.core.components.SelectionBarAndLocationButtonWrapper
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.embedded.LocalEmbeddedState
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.navigation.PhotopickerNavGraph
import com.android.photopicker.core.selection.LocalSelection
import com.android.photopicker.data.model.Media
import com.android.photopicker.extensions.transferTouchesToHostInEmbedded
import com.android.photopicker.features.locationmetadata.LocationMetadataFeature
import com.android.photopicker.features.preparemedia.PrepareMediaResult
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

private val MEASUREMENT_BOTTOM_SHEET_EDGE_PADDING = 12.dp
private val MEASUREMENT_BANNER_PADDING =
    PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = 24.dp)

private val SELECTION_BAR_MIN_BOTTOM_PADDING = 48.dp
private val SELECTION_BAR_CUTOUT_GAP = 12.dp
private val NAV_BAR_EMBEDDED_ENTER_ANIMATION =
    expandVertically(animationSpec = tween(durationMillis = 500)) +
        fadeIn(animationSpec = tween(durationMillis = 750))
private val NAV_BAR_EMBEDDED_EXIT_ANIMATION =
    shrinkVertically(animationSpec = tween(durationMillis = 500)) + fadeOut()

private const val MEASUREMENT_SCRIM_ALPHA = 0.32f
private val MEASUREMENT_DESKTOP_DIALOG_VERTICAL_PADDING = 56.dp
private val MEASUREMENT_DESKTOP_HORIZONTAL_PADDING = 24.dp
private val MEASUREMENT_DESKTOP_VERT_PADDING = 16.dp
internal val MEASUREMENT_DESKTOP_MAX_WIDTH = 820.dp
internal val MEASUREMENT_DESKTOP_MAX_HEIGHT = 688.dp
private val MEASUREMENT_DESKTOP_SHADOW_ELEVATION = 3.dp
private val MEASUREMENT_DESKTOP_TONAL_ELEVATION = 2.dp
internal val MEASUREMENT_DESKTOP_CORNER_RADIUS = 12.dp
private val MEASUREMENT_SNACKBAR_TOP_PADDING = 16.dp

/**
 * This is an entrypoint of the Photopicker Compose UI. This is called from the MainActivity and is
 * the top-most [@Composable] in the activity application. This should not be called except inside
 * an Activity's [setContent] block.
 *
 * @param onDismissRequest handler for when the BottomSheet is dismissed.
 * @param onMediaSelectionConfirmed A callback to pass to the [Location.SELECTION_BAR] to indicate
 *   the user has indicated the media selection is final.
 * @param prepareMedia A flow of Media that the [MEDIA_PREPARER] should begin preparing.
 * @param obtainPreparerDeferred A callback to obtain a deferred for the currently requested media
 *   prepare.
 * @param disruptiveDataNotification The data disruption flow that emits when the underlying data
 *   the UI has been created with is invalid
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotopickerAppWithBottomSheet(
    onDismissRequest: () -> Unit,
    onMediaSelectionConfirmed: () -> Unit,
    prepareMedia: Flow<Set<Media>>,
    obtainPreparerDeferred: () -> CompletableDeferred<PrepareMediaResult>,
    disruptiveDataNotification: Flow<Int>,
) {
    // Initialize and remember the NavController. This needs to be provided before the call to
    // the NavigationGraph, so this is done at the top.
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val events = LocalEvents.current
    val configuration = LocalPhotopickerConfiguration.current

    // Attach a BackHandler above the BottomSheet & PhotopickerNavGraph composables.
    // The NavHost composable attaches its own BackHandler (below this one) which will become
    // disabled when the backstack size is zero. At that point, Back navigation will reach this
    // handler.
    BackHandler(true) {
        // First try to pop the Backstack, but if that does not result in navigation, the user
        // is at the startDestination with no further location to go back to, so then we should
        // dismiss the Photopicker session.
        if (!navController.popBackStack()) {
            onDismissRequest()
        }
    }

    // TODO(b/514245556): Migrate to rememberBottomSheetState
    @Suppress("DEPRECATION")
    val state =
        rememberBottomSheetScaffoldState(
            bottomSheetState =
                rememberStandardBottomSheetState(
                    initialValue = SheetValue.PartiallyExpanded,
                    // Allow a hidden state to close the bottom sheet.
                    skipHiddenState = false,
                )
        )
    // TODO (b/469751944): Revisit introduction of LaunchedEffect after
    // discussion of better API surface at the SheetState or AnchoredDraggable
    // component level.
    LaunchedEffect(state.bottomSheetState) {
        snapshotFlow { state.bottomSheetState.currentValue }
            .collect { sheetValue ->
                when (sheetValue) {
                    SheetValue.Hidden -> onDismissRequest()
                    // Log picker state change
                    SheetValue.Expanded -> {
                        events.dispatch(
                            Event.LogPhotopickerUIEvent(
                                FeatureToken.CORE.token,
                                configuration.sessionId,
                                configuration.callingPackageUid ?: -1,
                                Telemetry.UiEvent.EXPAND_PICKER,
                            )
                        )
                    }
                    SheetValue.PartiallyExpanded -> {
                        events.dispatch(
                            Event.LogPhotopickerUIEvent(
                                FeatureToken.CORE.token,
                                configuration.sessionId,
                                configuration.callingPackageUid ?: -1,
                                Telemetry.UiEvent.COLLAPSE_PICKER,
                            )
                        )
                    }
                }
            }
    }

    // Photopicker's BottomSheet peeks at 75% of screen height.
    val localConfig = LocalConfiguration.current
    val sheetPeekHeight = remember(localConfig) { (localConfig.screenHeightDp * .75).dp }

    // Provide the NavController to the rest of the Compose stack.
    CompositionLocalProvider(LocalNavController provides navController) {
        Column(
            modifier =
                // Apply WindowInsets to this wrapping column to prevent the Bottom Sheet
                // from drawing over the status bars.
                Modifier.windowInsetsPadding(
                    WindowInsets.statusBars.only(WindowInsetsSides.Vertical)
                )
        ) {
            BottomSheetScaffold(
                containerColor = Color.Transparent, // The color used behind the BottomSheet
                scaffoldState = state,
                sheetPeekHeight = sheetPeekHeight,
                sheetContainerColor = MaterialTheme.colorScheme.surfaceContainer,
                sheetContentColor = MaterialTheme.colorScheme.onSurface,
                sheetContent = {
                    Box(
                        modifier = Modifier.fillMaxHeight(),
                        contentAlignment = Alignment.BottomCenter,
                    ) {
                        PhotopickerMain(
                            disruptiveDataNotification,
                            onSearchBarClicked = {
                                scope.launch { state.bottomSheetState.expand() }
                            },
                        )

                        Column(
                            modifier =
                                // Some elements needs to be drawn over the UI inside of the
                                // BottomSheet A negative y offset will move it from the bottom of
                                // the content to the bottom of the onscreen BottomSheet.
                                Modifier.offset {
                                    IntOffset(
                                        x = 0,
                                        y = -state.bottomSheetState.requireOffset().toInt(),
                                    )
                                }
                        ) {
                            LocalFeatureManager.current.composeLocation(
                                Location.SNACK_BAR,
                                maxSlots = 1,
                            )

                            if (isLocationMetadataFeatureEnabled()) {
                                SelectionBarAndLocationButtonWrapper(
                                    onMediaSelectionConfirmed = onMediaSelectionConfirmed,
                                    modifier = getSelectionBarModifier(),
                                )
                            } else {
                                LocalFeatureManager.current.composeLocation(
                                    Location.SELECTION_BAR,
                                    maxSlots = 1,
                                    modifier = getSelectionBarModifier(),
                                    params =
                                        LocationParams.WithClickAction {
                                            onMediaSelectionConfirmed()
                                        },
                                )
                            }
                        }
                    }
                    // If a [MEDIA_PREPARER] is configured in the current session, attach it
                    // to the compose UI here, so that any dialogs it shows are drawn overtop
                    // of the application.
                    val params =
                        object : LocationParams.WithMediaPreparer {
                            override fun obtainDeferred(): CompletableDeferred<PrepareMediaResult> {
                                return obtainPreparerDeferred()
                            }

                            override val prepareMedia = prepareMedia
                        }
                    LocalFeatureManager.current.composeLocation(
                        Location.MEDIA_PREPARER,
                        maxSlots = 1,
                        params = params,
                    )
                },
            ) {
                // Intentionally empty, this is the background content behind the BottomSheet.
            }
        }
    }
}

/**
 * This is an entrypoint of the Photopicker Compose UI. This is called from the MainActivity and is
 * the top-most @Composable in the activity application. This should not be called except inside an
 * Activity's setContent block.
 *
 * This is only called when run on devices with the FEATURE_PC system feature, and renders the
 * regular activity Photopicker but outside of the bottomsheet, placed instead on a surface.
 *
 * @param onDismissRequest handler for the navigate back action if no routes exist on the backstack.
 * @param onMediaSelectionConfirmed A callback to pass to the [Location.SELECTION_BAR] to indicate
 *   the user has indicated the media selection is final.
 * @param prepareMedia A flow of Media that the [MEDIA_PREPARER] should begin preparing.
 * @param obtainPreparerDeferred A callback to obtain a deferred for the currently requested media
 *   prepare.
 * @param disruptiveDataNotification The data disruption flow that emits when the underlying data
 *   the UI has been created with is invalid
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PhotopickerDesktop(
    onDismissRequest: () -> Unit,
    onMediaSelectionConfirmed: () -> Unit,
    prepareMedia: Flow<Set<Media>>,
    obtainPreparerDeferred: () -> CompletableDeferred<PrepareMediaResult>,
    disruptiveDataNotification: Flow<Int>,
) {
    // Initialize and remember the NavController. This needs to be provided before the call to
    // the NavigationGraph, so this is done at the top.
    val navController = rememberNavController()
    val scope = rememberCoroutineScope()
    val events = LocalEvents.current
    val configuration = LocalPhotopickerConfiguration.current

    // Attach a BackHandler above the BottomSheet & PhotopickerNavGraph composables.
    // The NavHost composable attaches its own BackHandler (below this one) which will become
    // disabled when the backstack size is zero. At that point, Back navigation will reach this
    // handler.
    BackHandler(true) {
        // First try to pop the Backstack, but if that does not result in navigation, the user
        // is at the startDestination with no further location to go back to, so then we should
        // dismiss the Photopicker session.
        if (!navController.popBackStack()) {
            onDismissRequest()
        }
    }

    // Provide the NavController and other dependencies to the rest of the Compose stack.
    CompositionLocalProvider(LocalNavController provides navController) {
        Column(
            modifier =
                // Apply WindowInsets to this wrapping column to prevent the surface
                // from drawing over the status bars.
                Modifier.windowInsetsPadding(
                    WindowInsets.statusBars.only(WindowInsetsSides.Vertical)
                )
        ) {
            Box(modifier = Modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                Scrim(
                    color =
                        MaterialTheme.colorScheme.onSurface.copy(alpha = MEASUREMENT_SCRIM_ALPHA),
                    onDismissRequest = onDismissRequest,
                    visible = true,
                    dismissEnabled = true,
                )
                Surface(
                    modifier =
                        Modifier.align(Alignment.Center)
                            .padding(vertical = MEASUREMENT_DESKTOP_DIALOG_VERTICAL_PADDING)
                            .widthIn(max = MEASUREMENT_DESKTOP_MAX_WIDTH)
                            .heightIn(max = MEASUREMENT_DESKTOP_MAX_HEIGHT)
                            .fillMaxWidth(),
                    contentColor = MaterialTheme.colorScheme.onSurface,
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    shadowElevation = MEASUREMENT_DESKTOP_SHADOW_ELEVATION,
                    tonalElevation = MEASUREMENT_DESKTOP_TONAL_ELEVATION,
                    shape = RoundedCornerShape(MEASUREMENT_DESKTOP_CORNER_RADIUS),
                ) {
                    Column(
                        modifier =
                            Modifier.padding(
                                PaddingValues(
                                    top = MEASUREMENT_DESKTOP_VERT_PADDING,
                                    start = MEASUREMENT_DESKTOP_HORIZONTAL_PADDING,
                                    end = MEASUREMENT_DESKTOP_HORIZONTAL_PADDING,
                                    bottom = MEASUREMENT_DESKTOP_VERT_PADDING,
                                )
                            )
                    ) {
                        PhotopickerMain(
                            disruptiveDataNotification,
                            modifier = Modifier.weight(1f),
                            onDismissRequest = onDismissRequest,
                        )

                        LocalFeatureManager.current.composeLocation(
                            Location.SNACK_BAR,
                            maxSlots = 1,
                        )

                        if (isLocationMetadataFeatureEnabled()) {
                            SelectionBarAndLocationButtonWrapper(
                                onMediaSelectionConfirmed = onMediaSelectionConfirmed,
                                modifier = getSelectionBarModifier(),
                            )
                        } else {
                            LocalFeatureManager.current.composeLocation(
                                Location.SELECTION_BAR,
                                maxSlots = 1,
                                modifier = getSelectionBarModifier(),
                                params =
                                    LocationParams.WithClickAction { onMediaSelectionConfirmed() },
                            )
                        }
                    }
                }
            }
            // If a [MEDIA_PREPARER] is configured in the current session, attach it
            // to the compose UI here, so that any dialogs it shows are drawn overtop
            // of the application.
            val params =
                object : LocationParams.WithMediaPreparer {
                    override fun obtainDeferred(): CompletableDeferred<PrepareMediaResult> {
                        return obtainPreparerDeferred()
                    }

                    override val prepareMedia = prepareMedia
                }
            LocalFeatureManager.current.composeLocation(
                Location.MEDIA_PREPARER,
                maxSlots = 1,
                params = params,
            )
        }
    }
}

/**
 * This is an entry point of the Photopicker Compose UI. This is called from a hosting View and is
 * the top-most @Composable in the view based application. This should not be called by any Activity
 * code, and should only be called inside of the ComposeView setContent block.
 *
 * @param disruptiveDataNotification The data disruption flow that emits when the underlying data
 *   the UI has been created with is invalid
 * @param onMediaSelectionConfirmed A callback to pass to the [Location.SELECTION_BAR] to indicate
 *   the user has indicated the media selection is final.
 * @param navController The [NavHostController] to be used for navigation within the Photopicker.
 */
@Composable
fun PhotopickerApp(
    disruptiveDataNotification: Flow<Int>,
    onMediaSelectionConfirmed: () -> Unit,
    // Initialize and remember the NavController. This needs to be provided before the call to
    // the NavigationGraph, so this is done at the top.
    navController: NavHostController = rememberNavController(),
) {
    val configuration = LocalPhotopickerConfiguration.current
    val isEmbedded = configuration.runtimeEnv == PhotopickerRuntimeEnv.EMBEDDED
    val isExpanded = LocalEmbeddedState.current?.isExpanded ?: false
    val shouldShowSnackbarAtTop =
        configuration.flags.PICKER_SELECTION_PARAMS_ENABLED && isEmbedded && !isExpanded

    CompositionLocalProvider(LocalNavController provides navController) {
        Surface(contentColor = MaterialTheme.colorScheme.onSurface, color = Color.Transparent) {
            Box(modifier = Modifier.fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                PhotopickerMain(disruptiveDataNotification)

                if (shouldShowSnackbarAtTop) {
                    // Render the snackbar at the top of the picker.
                    Box(
                        modifier =
                            Modifier.fillMaxWidth()
                                .align(Alignment.TopCenter)
                                .padding(top = MEASUREMENT_SNACKBAR_TOP_PADDING)
                    ) {
                        LocalFeatureManager.current.composeLocation(
                            Location.SNACK_BAR,
                            maxSlots = 1,
                        )
                    }
                }

                Column {
                    if (!shouldShowSnackbarAtTop) {
                        LocalFeatureManager.current.composeLocation(
                            Location.SNACK_BAR,
                            maxSlots = 1,
                        )
                    }

                    if (isLocationMetadataFeatureEnabled()) {
                        SelectionBarAndLocationButtonWrapper(
                            onMediaSelectionConfirmed = onMediaSelectionConfirmed,
                            modifier = getSelectionBarModifier(),
                            hideSelectionBarWhen = StateSelector.EmbeddedAndCollapsed,
                        )
                    } else {
                        hideWhenState(StateSelector.EmbeddedAndCollapsed) {
                            LocalFeatureManager.current.composeLocation(
                                Location.SELECTION_BAR,
                                maxSlots = 1,
                                modifier = getSelectionBarModifier(),
                                params =
                                    LocationParams.WithClickAction { onMediaSelectionConfirmed() },
                            )
                        }
                    }
                }
            }
        }
    }
}

/**
 * This is the shared entry point for the Photopicker compose-UI. Composables above this function
 * must provide the required dependencies to the compose UI before calling this entry point.
 *
 * It is presumed after this composable the compose UI can either be running inside of a wrapped
 * View or an Activity lifecycle.
 *
 * By this entrypoint, the expected CompositionLocals should already exist:
 * - LocalEvents
 * - LocalFeatureManager
 * - LocalNavController
 * - LocalPhotopickerConfiguration
 * - LocalSelection
 * - PhotopickerTheme
 *
 * @param disruptiveDataNotification The data disruption flow that emits when the underlying data
 *   the UI has been created with is invalid
 * @param onSearchBarClicked A callback to pass to the [Location.SEARCH_BAR] from
 *   [Location.NAVIGATION_BAR] to indicate the user has clicked on Search Bar.
 * @param onDismissRequest handler for when the photopicker is dismissed.
 */
@Composable
fun PhotopickerMain(
    disruptiveDataNotification: Flow<Int>,
    modifier: Modifier = Modifier,
    onSearchBarClicked: () -> Unit = {},
    onDismissRequest: () -> Unit = {},
) {

    // Collect the data disrupt flow so that Photopicker will navigate on disruptive data changes.
    // The data service can detect when the providers that are supplying grid data have changed
    // in such a way that the grid should immediately be cleared as the new list of providers
    // does not include the providers that have populated the currently displayed view. When
    // this DisruptionSignal is sent, we collect the value here to force recomposition to rebuild
    // the view immediately.
    val disruptCounter by disruptiveDataNotification.collectAsStateWithLifecycle(initialValue = 0)
    watchForDataDisruptions(disruptCounter)
    val isEmbedded =
        LocalPhotopickerConfiguration.current.runtimeEnv == PhotopickerRuntimeEnv.EMBEDDED
    val isExpanded = LocalEmbeddedState.current?.isExpanded ?: false
    val host = LocalEmbeddedState.current?.host
    Box(
        modifier =
            modifier.then(
                if (SdkLevel.isAtLeastU() && isEmbedded && host != null) {
                    // Transfer touch gestures to host in embedded in the [PointerEventPass.Final]
                    // pass.
                    // This will ensure that if no UI elements in Photopicker can consume the touch
                    // gesture, then the touch gesture will automatically be transferred to the
                    // host.
                    Modifier.fillMaxWidth()
                        .transferTouchesToHostInEmbedded(host = host, pass = PointerEventPass.Final)
                } else {
                    Modifier.fillMaxWidth()
                }
            )
    ) {
        Column {
            // The navigation bar and banners are drawn above the navigation graph
            hideWhenState(
                selector =
                    object : StateSelector.AnimatedVisibilityInEmbedded {
                        override val visible = isExpanded
                        override val enter = NAV_BAR_EMBEDDED_ENTER_ANIMATION
                        override val exit = NAV_BAR_EMBEDDED_EXIT_ANIMATION
                    }
            ) {
                LocalFeatureManager.current.composeLocation(
                    Location.NAVIGATION_BAR,
                    maxSlots = 1,
                    modifier = Modifier.fillMaxWidth(),
                    params =
                        object : LocationParams.WithNavigationBar {
                            override fun onSearchBarClicked() {
                                onSearchBarClicked()
                            }

                            override fun onCloseButtonClicked() {
                                onDismissRequest()
                            }
                        },
                )
            }

            // Initialize the navigation graph.
            PhotopickerNavGraph()
        }
    }
}

/**
 * Attaches a [LaunchedEffect] to the compose hierarchy that runs whenever the disruptionCounter is
 * changed. This will attempt to navigate the session back to the navigation graph's starting route
 * since a Data Disruption means that the current view is unstable and likely stale / obsolete.
 *
 * To prevent showing data that is irrelevant to the user in a route that may no longer exist (i.e
 * inside of an Album in a provider that is no longer attached), the session is force-navigated to
 * the main route.
 *
 * @param disruptionCounter the current disruptionCounter value from the data service.
 */
@Composable
private fun watchForDataDisruptions(disruptionCounter: Int) {

    val navController = LocalNavController.current
    val selection = LocalSelection.current
    LaunchedEffect(disruptionCounter) {
        if (disruptionCounter > 0) {
            Log.d("Photopicker", "DisruptiveData notification received.")

            // The selection may contain items from the provider that was removed, since this is
            // a very unlikely event, the entire selection will be cleared to prevent the user
            // from selecting any media from a provider that may no longer exist, or may be in a
            // bad state.
            selection.clear()

            try {
                val startDestination =
                    checkNotNull(navController.graph.startDestinationRoute) {
                        "startDestination was Null"
                    }
                if (navController.currentBackStackEntry?.destination?.route != startDestination) {

                    // Try to return to the start destination for the data reload, by attempting to
                    // move backwards via the backstack.
                    val navigated =
                        navController.popBackStack(
                            startDestination,
                            /* inclusive= */ false,
                            /* saveState = */ false,
                        )

                    // The start route is not on the backstack, so as a last resort, navigate
                    // directly.
                    if (!navigated) {
                        navController.navigate(startDestination, /* navOptions= */ null)
                    }
                }
            } catch (e: IllegalStateException) {
                Log.e(
                    "Photopicker",
                    "disruptiveDataNotification was received, but unable to resolve the graph.",
                    e,
                )
            }
        }
    }
}

/**
 * A composable that draws a translucent scrim over its content, often used to obscure content
 * behind a modal UI element like a dialog or a bottom sheet.
 *
 * @param color The color of the scrim. If [Color.Unspecified], no scrim is drawn.
 * @param onDismissRequest A callback that will be invoked when the scrim is clicked, typically to
 *   dismiss the UI element it's obscuring.
 * @param visible Whether the scrim is currently visible. Controls the animation of its alpha.
 * @param dismissEnabled Whether the scrim can be dismissed by clicking on it.
 */
@Composable
private fun Scrim(
    color: Color,
    onDismissRequest: () -> Unit,
    visible: Boolean,
    dismissEnabled: Boolean,
) {
    if (color.isSpecified) {
        val alpha by animateFloatAsState(targetValue = if (visible) 1f else 0f)
        val dismissSheet =
            if (dismissEnabled) {
                Modifier.pointerInput(onDismissRequest) { detectTapGestures { onDismissRequest() } }
                    .semantics(mergeDescendants = true) {
                        traversalIndex = 1f
                        onClick {
                            onDismissRequest()
                            true
                        }
                    }
            } else {
                Modifier
            }
        Canvas(Modifier.fillMaxSize().then(dismissSheet)) {
            drawRect(color = color, alpha = alpha.coerceIn(0f, 1f))
        }
    }
}

/** Shared helper method to determine if the LocationMetadataFeature is enabled. */
@Composable
fun isLocationMetadataFeatureEnabled(): Boolean {
    val featureManager = LocalFeatureManager.current
    return remember(featureManager) {
        featureManager.isFeatureEnabled(LocationMetadataFeature::class.java)
    }
}

/**
 * Dynamically calculates the modifier for the Selection Bar to ensure it clears any physical OS
 * bottom cutouts while maintaining standard visual padding.
 *
 * TODO(b/515305716): Investigate if the selection bar intercepts with the navigation bar and apply
 *   the necessary WindowInsets and padding to prevent overlap
 */
@Composable
private fun getSelectionBarModifier(): Modifier {
    val configuration = LocalPhotopickerConfiguration.current
    if (configuration.runtimeEnv == PhotopickerRuntimeEnv.DESKTOP) {
        return Modifier.padding(PaddingValues(start = 0.dp, end = 0.dp, top = 8.dp, bottom = 0.dp))
    }

    val bottomCutoutPadding = WindowInsets.displayCutout.asPaddingValues().calculateBottomPadding()
    val dynamicBottomPadding =
        max(SELECTION_BAR_MIN_BOTTOM_PADDING - bottomCutoutPadding, SELECTION_BAR_CUTOUT_GAP)

    return Modifier
        // Apply WindowInsets to the selection bar to prevent it
        // from drawing over the bottom physical hardware cutout.
        .windowInsetsPadding(WindowInsets.displayCutout.only(WindowInsetsSides.Bottom))
        .padding(
            PaddingValues(start = 16.dp, end = 16.dp, top = 0.dp, bottom = dynamicBottomPadding)
        )
}
