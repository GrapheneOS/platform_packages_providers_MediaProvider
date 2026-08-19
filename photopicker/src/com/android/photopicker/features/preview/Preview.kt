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

package com.android.photopicker.features.preview

import android.provider.MediaStore
import androidx.compose.foundation.background
import androidx.compose.foundation.focusable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.systemBars
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.PagerState
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.PhotoLibrary
import androidx.compose.material.icons.outlined.Circle
import androidx.compose.material.icons.outlined.Compare
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.res.vectorResource
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import androidx.paging.compose.LazyPagingItems
import androidx.paging.compose.collectAsLazyPagingItems
import com.android.photopicker.R
import com.android.photopicker.core.MEASUREMENT_DESKTOP_CORNER_RADIUS
import com.android.photopicker.core.MEASUREMENT_DESKTOP_MAX_HEIGHT
import com.android.photopicker.core.MEASUREMENT_DESKTOP_MAX_WIDTH
import com.android.photopicker.core.components.PinchToZoomEvent
import com.android.photopicker.core.components.pinchToZoom
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.glide.RESOLUTION_REQUESTED
import com.android.photopicker.core.glide.Resolution
import com.android.photopicker.core.glide.loadMedia
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.obtainViewModel
import com.android.photopicker.core.selection.LocalSelection
import com.android.photopicker.core.selection.SelectionStrategy
import com.android.photopicker.core.selection.SelectionStrategy.Companion.determineSelectionStrategy
import com.android.photopicker.core.theme.CustomAccentColorScheme
import com.android.photopicker.core.theme.LocalFixedAccentColors
import com.android.photopicker.data.model.Media
import com.android.photopicker.data.model.SelectionDisabledReason
import com.android.photopicker.extensions.getOrNull
import com.android.photopicker.extensions.navigateToPreviewSelection
import com.android.photopicker.features.edit.EditFeature
import com.android.photopicker.features.edit.isEditable
import com.android.photopicker.features.overflowmenu.OverflowMenu
import com.android.photopicker.features.overflowmenu.OverflowMenuItemWithIcon
import com.android.photopicker.util.HierarchicalFocusCoordinator
import com.android.photopicker.util.LocalLocalizationHelper
import com.android.photopicker.util.MEASUREMENT_DISABLED_GRADIENT_ALPHA
import com.android.photopicker.util.SelectionDisabledOverlay
import com.android.photopicker.util.getMediaContentDescription
import com.android.photopicker.util.rememberActiveFocusRequester
import java.text.DateFormat
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

private val PREVIEW_TOP_BAR_PADDING =
    PaddingValues(top = 16.dp, bottom = 4.dp, start = 8.dp, end = 4.dp)

/**
 * Entry point for the [PhotopickerDestinations.PREVIEW_SELECTION] and
 * [PhotopickerDestinations.PREVIEW_MEDIA]route.
 *
 * This composable will snapshot the current selection when created so that photos are not removed
 * from the list of preview-able photos.
 */
@Composable
fun PreviewSelection(
    viewModel: PreviewViewModel = obtainViewModel(),
    previewItemFlow: StateFlow<Media?>? = null,
) {
    val currentSelection by LocalSelection.current.flow.collectAsStateWithLifecycle()

    val previewSingleItem =
        when (previewItemFlow) {
            null -> false
            else -> true
        }

    val config = LocalPhotopickerConfiguration.current

    val selectionFlow =
        when (previewSingleItem) {
            true -> {
                checkNotNull(previewItemFlow) { "Flow cannot be null for previewSingleItem" }
                val media by previewItemFlow.collectAsStateWithLifecycle()
                val localMedia = media
                if (localMedia != null) {
                    remember(localMedia) {
                        viewModel.getPreviewMediaIncludingPreGrantedItems(
                            setOf(localMedia),
                            SelectionStrategy.determineSelectionStrategy(config),
                            /* isSingleItemPreview */ true,
                        )
                    }
                } else {
                    null
                }
            }
            false -> {
                val selectionSnapshot by viewModel.selectionSnapshot.collectAsStateWithLifecycle()
                remember(selectionSnapshot) {
                    viewModel.getPreviewMediaIncludingPreGrantedItems(
                        selectionSnapshot,
                        SelectionStrategy.determineSelectionStrategy(config),
                        /* isSingleItemPreview */ false,
                    )
                }
            }
        }
    val selection = selectionFlow?.collectAsLazyPagingItems()

    if (selection != null) {
        val localizationHelper = LocalLocalizationHelper.current
        val resources = LocalContext.current.resources
        val dateFormat =
            localizationHelper.getLocalizedDateTimeFormatter(DateFormat.MEDIUM, DateFormat.SHORT)
        val navController = LocalNavController.current

        val isDesktop = config.runtimeEnv == PhotopickerRuntimeEnv.DESKTOP
        Surface(
            modifier =
                if (isDesktop) {
                    Modifier.fillMaxSize()
                        .wrapContentSize(Alignment.Center)
                        .sizeIn(
                            maxWidth = MEASUREMENT_DESKTOP_MAX_WIDTH,
                            maxHeight = MEASUREMENT_DESKTOP_MAX_HEIGHT,
                        )
                        .fillMaxSize()
                } else {
                    Modifier.fillMaxSize()
                },
            color = Color.Black,
            shape =
                if (isDesktop) {
                    RoundedCornerShape(MEASUREMENT_DESKTOP_CORNER_RADIUS)
                } else {
                    RectangleShape
                },
        ) {

            /** SnackbarHost api for launching Snackbars */
            val snackbarHostState = remember { SnackbarHostState() }

            // Page count equal to size of selection
            val state = rememberPagerState { selection.itemCount }

            Column(
                modifier =
                    if (isDesktop) {
                        Modifier
                    } else {
                        // This is inside an edge-to-edge dialog, so apply padding to ensure the
                        // UI buttons stay above the navigation bar.
                        Modifier.windowInsetsPadding(
                            WindowInsets.systemBars.only(WindowInsetsSides.Vertical)
                        )
                    }
            ) {
                val currentMedia = selection.getOrNull(index = state.currentPage)
                LaunchedEffect(currentMedia) { viewModel.setCurrentMedia(currentMedia) }

                PreviewTopBar(
                    navController = navController,
                    snackbarHostState = snackbarHostState,
                    config = config,
                    currentMedia = currentMedia,
                    currentSelection = currentSelection,
                )

                Box(
                    modifier =
                        Modifier.weight(1f)
                            .pinchToZoom(
                                PointerEventPass.Initial,
                                onZoomEvent = pinchToZoomHandler@{ event ->
                                        return@pinchToZoomHandler when (event) {
                                            is PinchToZoomEvent.Changed -> {

                                                // If the user zooms out, navigate backwards
                                                // and exit the preview screen.
                                                if (event.value < 1f) {
                                                    navController.popBackStack()
                                                    true
                                                } else {
                                                    false
                                                }
                                            }
                                            else -> false
                                        }
                                    },
                            )
                ) {
                    if (selection.itemCount > 0) {
                        // Add the pager to show the media.
                        PreviewPager(
                            Modifier.align(Alignment.Center),
                            selection,
                            state,
                            snackbarHostState,
                            /* singleItemPreview */ previewSingleItem,
                            dateFormat,
                            currentSelection,
                        )

                        // Only show the selection button if not previewing single item by zooming
                        // in.
                        if (!previewSingleItem) {
                            IconButton(
                                modifier = Modifier.align(Alignment.TopStart).padding(start = 8.dp),
                                onClick = {
                                    val media = selection.getOrNull(index = state.currentPage)
                                    media?.let { viewModel.toggleInSelection(it) }
                                },
                            ) {
                                if (
                                    currentSelection.contains(
                                        selection.getOrNull(index = state.currentPage)
                                    )
                                ) {
                                    val deselectActionLabel =
                                        stringResource(
                                            R.string.photopicker_deselect_action_description
                                        )
                                    Icon(
                                        ImageVector.vectorResource(
                                            R.drawable.photopicker_selected_media
                                        ),
                                        modifier =
                                            Modifier
                                                // Background is necessary because the icon has
                                                // negative
                                                // space.
                                                .background(
                                                    MaterialTheme.colorScheme.onPrimary,
                                                    CircleShape,
                                                )
                                                .semantics {
                                                    onClick(
                                                        label = deselectActionLabel,
                                                        action = null,
                                                    )
                                                },
                                        contentDescription =
                                            stringResource(R.string.photopicker_item_selected),
                                        tint =
                                            CustomAccentColorScheme.current
                                                .getAccentColorIfDefinedOrElse(
                                                    /* fallback */ MaterialTheme.colorScheme.primary
                                                ),
                                    )
                                } else {
                                    val selectActionLabel =
                                        stringResource(
                                            R.string.photopicker_select_action_description
                                        )
                                    Icon(
                                        Icons.Outlined.Circle,
                                        contentDescription =
                                            stringResource(R.string.photopicker_item_not_selected),
                                        tint = Color.White,
                                        modifier =
                                            Modifier.semantics {
                                                onClick(label = selectActionLabel, action = null)
                                            },
                                    )
                                }
                            }
                        }
                    }
                    // Photopicker is (generally) inside of a BottomSheet, and the preview route
                    // is inside a dialog, so this requires a custom [SnackbarHost] to draw on
                    // top of those elements that do not play nicely with snackbars. Peace was
                    // never an option.
                    SnackbarHost(
                        snackbarHostState,
                        modifier = Modifier.align(Alignment.BottomCenter),
                    )
                }

                // Bottom row of action buttons
                Row(
                    modifier =
                        Modifier.fillMaxWidth()
                            .padding(bottom = 48.dp, start = 4.dp, end = 16.dp, top = 12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    val strategy = remember(config) { determineSelectionStrategy(config) }
                    if (previewSingleItem || strategy == SelectionStrategy.GRANTS_AWARE_SELECTION) {
                        Spacer(Modifier.size(8.dp))
                    } else {
                        SelectionButton(currentSelection = currentSelection)
                    }
                    val scope = rememberCoroutineScope()
                    val events = LocalEvents.current

                    val isSingleSelectSinglePreviewMode =
                        config.selectionLimit == 1 && previewSingleItem

                    val selectionBatchSizeLimitExceededMessage =
                        SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                            config,
                            localizationHelper,
                            resources,
                        )

                    val onBatchSizeLimitExceeded: () -> Unit = {
                        selectionBatchSizeLimitExceededMessage?.let {
                            scope.launch { snackbarHostState.showSnackbar(it) }
                        }
                    }

                    val onSuccessInSingleSelect: () -> Unit = {
                        scope.launch {
                            events.dispatch(
                                Event.MediaSelectionConfirmed(FeatureToken.PREVIEW.token)
                            )
                        }
                    }

                    FilledTonalButton(
                        onClick = {
                            if (isSingleSelectSinglePreviewMode) {
                                val media = selection.getOrNull(index = state.currentPage)
                                media?.let {
                                    // If an item has a disabledReason, it failed item-level
                                    // restrictions (e.g. max size, duration, resolution).
                                    if (it.disabledReason != null) {
                                        val message =
                                            it.disabledReason!!.getDisabledMessage(
                                                config,
                                                localizationHelper,
                                                resources,
                                            )
                                        scope.launch { snackbarHostState.showSnackbar(message) }
                                    } else {
                                        // Item is selectable, but its selection might still
                                        // fail due to batch-level selection restrictions
                                        // (e.g. batch size limit).
                                        viewModel.toggleInSelection(
                                            media = it,
                                            onSuccess = onSuccessInSingleSelect,
                                            onSelectionLimitExceeded = {},
                                            onBatchSizeLimitExceeded = onBatchSizeLimitExceeded,
                                        )
                                    }
                                }
                            } else {
                                navController.popBackStack()
                            }
                        },
                        colors =
                            ButtonDefaults.filledTonalButtonColors(
                                containerColor =
                                    CustomAccentColorScheme.current.getAccentColorIfDefinedOrElse(
                                        /* fallback */ MaterialTheme.colorScheme.primary
                                    ),
                                contentColor =
                                    CustomAccentColorScheme.current
                                        .getTextColorForAccentComponentsIfDefinedOrElse(
                                            /* fallback */ MaterialTheme.colorScheme.onPrimary
                                        ),
                            ),
                    ) {
                        Text(
                            text =
                                if (isSingleSelectSinglePreviewMode) {
                                    stringResource(R.string.photopicker_select_current_button_label)
                                } else {
                                    stringResource(R.string.photopicker_done_button_label)
                                }
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun SelectionButton(
    currentSelection: Set<Media>,
    viewModel: PreviewViewModel = obtainViewModel(),
) {
    TextButton(
        onClick = {
            if (currentSelection.size > 0 && viewModel.selectionSnapshot.value.size > 0) {
                // Deselect All in current selection
                viewModel.toggleInSelection(currentSelection)
            } else {
                // Select All in snapshot
                viewModel.toggleInSelection(viewModel.selectionSnapshot.value)
            }
        },
        colors =
            ButtonDefaults.textButtonColors(
                contentColor =
                    // The background color for Preview is always fixed to Black, so when the
                    // custom accent color is defined, switch to a White color for this button
                    // so it doesn't clash with the custom color.
                    if (CustomAccentColorScheme.current.isAccentColorDefined()) Color.White
                    else LocalFixedAccentColors.current.primaryFixedDim
            ),
    ) {
        val localizationHelper = LocalLocalizationHelper.current
        if (currentSelection.size > 0) {
            Icon(ImageVector.vectorResource(R.drawable.tab_close), contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text(
                stringResource(
                    R.string.photopicker_deselect_button_label,
                    localizationHelper.getLocalizedCount(currentSelection.size),
                )
            )
        } else {
            Icon(Icons.Filled.PhotoLibrary, contentDescription = null)
            Spacer(Modifier.size(8.dp))
            Text(
                stringResource(
                    R.string.photopicker_select_button_label,
                    localizationHelper.getLocalizedCount(viewModel.selectionSnapshot.value.size),
                )
            )
        }
    }
}

/**
 * Composable that creates a [HorizontalPager] and shows items in the provided selection set.
 *
 * @param modifier
 * @param selection selected items that should be included in the pager.
 * @param state
 * @param snackbarHostState
 */
@Composable
private fun PreviewPager(
    modifier: Modifier,
    selection: LazyPagingItems<Media>,
    state: PagerState,
    snackbarHostState: SnackbarHostState,
    singleItemPreview: Boolean,
    dateFormat: DateFormat,
    currentSelection: Set<Media>,
) {
    // Preview session state to keep track if the video player's audio is muted.
    val audioIsMuted = rememberSaveable { mutableStateOf(true) }

    HorizontalPager(
        state = state,
        modifier = modifier.semantics(mergeDescendants = true) { traversalIndex = -1f },
    ) { page ->
        HierarchicalFocusCoordinator(
            requiresFocus = {
                state.currentPage == page &&
                    /*The system should not grab focus while the preview page is still moving to
                    avoid the conflicts and flickering issues in RTL layout.*/
                    !state.isScrollInProgress
            }
        ) {
            val focusRequester = rememberActiveFocusRequester()
            val media = selection.get(page)
            if (media != null) {
                Box(modifier = Modifier.focusRequester(focusRequester).focusable(true)) {
                    val isSelected = currentSelection.contains(media)
                    val pageDescription =
                        stringResource(
                            R.string.pohtopicker_horizontal_pager_description,
                            state.currentPage + 1,
                            state.pageCount,
                        )
                    val mediaDescription = getMediaContentDescription(media, dateFormat, isSelected)
                    val contentDescription = "$mediaDescription $pageDescription"
                    when (media) {
                        is Media.Image -> ImageUi(media, singleItemPreview, contentDescription)
                        is Media.Video -> {
                            // Only compose the active page. The remote player controller only
                            // supports a single active session, and prefetching adjacent pages
                            // would cause conflicts.
                            if (state.currentPage == page) {
                                VideoUi(
                                    media,
                                    audioIsMuted.value,
                                    { audioIsMuted.value = it },
                                    snackbarHostState,
                                    singleItemPreview,
                                    contentDescription,
                                )
                            }
                        }
                    }

                    if (media.disabledReason != null) {
                        val scrimColors =
                            listOf(
                                Color.Black.copy(alpha = MEASUREMENT_DISABLED_GRADIENT_ALPHA),
                                Color.Transparent,
                            )
                        val bottomScrimGradient = Brush.verticalGradient(scrimColors.reversed())
                        SelectionDisabledOverlay(
                            modifier =
                                Modifier.align(Alignment.BottomCenter)
                                    .fillMaxWidth()
                                    .background(bottomScrimGradient)
                        )
                    }
                }
            }
        }
    }
}

/**
 * Composable that loads a [Media.Image] in [Resolution.FULL] for the user to preview.
 *
 * @param image
 */
@Composable
private fun ImageUi(image: Media.Image, singleItemPreview: Boolean, contentDescription: String) {
    if (singleItemPreview) {
        val events = LocalEvents.current
        val scope = rememberCoroutineScope()
        val configuration = LocalPhotopickerConfiguration.current

        scope.launch {
            val mediaType =
                if (image.mimeType.contains("gif")) {
                    Telemetry.MediaType.GIF
                } else {
                    Telemetry.MediaType.PHOTO
                }
            // Mark entry into preview mode by long pressing on the media item
            events.dispatch(
                Event.LogPhotopickerPreviewInfo(
                    FeatureToken.PREVIEW.token,
                    configuration.sessionId,
                    Telemetry.PreviewModeEntry.LONG_PRESS,
                    previewItemCount = 1,
                    mediaType,
                    Telemetry.VideoPlayBackInteractions.UNSET_VIDEO_PLAYBACK_INTERACTION,
                )
            )
        }
    }
    loadMedia(
        media = image,
        resolution = Resolution.FULL,
        modifier = Modifier.fillMaxSize(),
        contentDescription = contentDescription,
        // by default loadMedia center crops, so use a custom request builder
        requestBuilderTransformation = { media, resolution, builder ->
            builder.set(RESOLUTION_REQUESTED, resolution).signature(media.getSignature(resolution))
        },
    )
}

/**
 * Composable for [Location.SELECTION_BAR_SECONDARY_ACTION] Creates a button that launches the
 * [PhotopickerDestinations.PREVIEW_SELECTION] route.
 */
@Composable
fun PreviewSelectionButton(modifier: Modifier) {
    val navController = LocalNavController.current
    val events = LocalEvents.current
    val scope = rememberCoroutineScope()
    // TODO(b/353659535): Use Selection.size api when available
    val currentSelection by LocalSelection.current.flow.collectAsStateWithLifecycle()
    val previewItemCount = currentSelection.size
    val configuration = LocalPhotopickerConfiguration.current
    if (currentSelection.isNotEmpty()) {
        TextButton(
            onClick = {
                scope.launch {
                    logPreviewSelectionButtonClicked(configuration, previewItemCount, events)
                }
                navController.navigateToPreviewSelection()
            },
            modifier = modifier,
        ) {
            Text(
                text = stringResource(R.string.photopicker_preview_button_label),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                color =
                    CustomAccentColorScheme.current.getAccentColorIfDefinedOrElse(
                        /* fallback */ MaterialTheme.colorScheme.primary
                    ),
            )
        }
    }
}

/**
 * Dispatches all the relevant logging events for the picker's preview mode when the Preview button
 * is clicked
 */
private suspend fun logPreviewSelectionButtonClicked(
    configuration: PhotopickerConfiguration,
    previewItemCount: Int,
    events: Events,
) {
    // Log preview item details
    events.dispatch(
        Event.LogPhotopickerPreviewInfo(
            FeatureToken.PREVIEW.token,
            configuration.sessionId,
            Telemetry.PreviewModeEntry.VIEW_SELECTED,
            previewItemCount,
            Telemetry.MediaType.UNSET_MEDIA_TYPE,
            Telemetry.VideoPlayBackInteractions.UNSET_VIDEO_PLAYBACK_INTERACTION,
        )
    )

    // Log preview related UI events including clicking the 'preview' button
    events.dispatch(
        Event.LogPhotopickerUIEvent(
            FeatureToken.PREVIEW.token,
            configuration.sessionId,
            configuration.callingPackageUid ?: -1,
            Telemetry.UiEvent.ENTER_PICKER_PREVIEW_MODE,
        )
    )

    events.dispatch(
        Event.LogPhotopickerUIEvent(
            FeatureToken.PREVIEW.token,
            configuration.sessionId,
            configuration.callingPackageUid ?: -1,
            Telemetry.UiEvent.PICKER_CLICK_VIEW_SELECTED,
        )
    )
}

/**
 * Composable that renders the preview overflow menu option for HEIF image transcoding ("Use
 * supported format") for a specific media item.
 *
 * @param params The [LocationParams] provided to the location composable, such as click actions.
 * @param viewModel The [PreviewViewModel] providing the active media state.
 */
@Composable
fun PreviewHeifTranscodeMenuItem(
    params: LocationParams,
    viewModel: PreviewViewModel = obtainViewModel(),
) {
    val currentMedia by viewModel.currentMedia.collectAsStateWithLifecycle()
    val imagesToTranscode by viewModel.imagesToTranscode.collectAsStateWithLifecycle()

    val config = LocalPhotopickerConfiguration.current
    val media = currentMedia
    val selection = LocalSelection.current
    val currentSelection by selection.flow.collectAsStateWithLifecycle()

    val isSelectedHeifImage =
        media != null &&
            currentSelection.contains(media) &&
            media is Media.Image &&
            Media.isHeifOrHeicMimeType(media.mimeType)

    if (!config.flags.ENABLE_PICKER_HEIF_IMAGE_TRANSCODING || !isSelectedHeifImage) return

    val clickAction = params as? LocationParams.WithClickAction

    val useSupportedFormatChecked =
        remember(imagesToTranscode, media) { imagesToTranscode.contains(media) }

    val accessibilityDescription =
        stringResource(
            if (useSupportedFormatChecked) R.string.photopicker_preview_menu_use_supported_format_on
            else R.string.photopicker_preview_menu_use_supported_format_off
        )

    OverflowMenuItemWithIcon(
        label = stringResource(R.string.photopicker_preview_menu_use_supported_format),
        onClick = {
            viewModel.toggleImageTranscoding(media)
            clickAction?.onClick()
        },
        modifier = Modifier.clearAndSetSemantics { contentDescription = accessibilityDescription },
        leadingIcon = { Icon(imageVector = Icons.Outlined.Compare, contentDescription = null) },
        trailingIcon = {
            if (useSupportedFormatChecked) {
                Icon(imageVector = Icons.Default.Check, contentDescription = null)
            }
        },
    )
}

/**
 * Renders the top-bar overflow menu for the preview screen. The menu is conditionally shown when
 * viewing a HEIF/HEIC image with HEIF transcoding enabled or when viewing an editable media item
 * with image editing enabled.
 */
@Composable
private fun PreviewOverflowMenu() {
    val overflowMenuDescription =
        stringResource(R.string.photopicker_preview_overflow_menu_description)
    MaterialTheme(
        colorScheme =
            MaterialTheme.colorScheme.copy(surfaceContainerHigh = Color.Black.copy(alpha = 0.6f)),
        shapes = MaterialTheme.shapes.copy(extraSmall = RoundedCornerShape(16.dp)),
    ) {
        CompositionLocalProvider(LocalContentColor provides Color.White) {
            OverflowMenu(
                location = Location.PREVIEW_OVERFLOW_MENU_ITEMS,
                modifier = Modifier.semantics { contentDescription = overflowMenuDescription },
            )
        }
    }
}

/**
 * Renders the back button for the preview screen.
 *
 * @param navController The [NavController] used to navigate back.
 * @param snackbarHostState The [SnackbarHostState] used to dismiss any active snackbars before
 *   navigating.
 */
@Composable
private fun PreviewBackButton(navController: NavController, snackbarHostState: SnackbarHostState) {
    IconButton(
        onClick = {
            snackbarHostState.currentSnackbarData?.dismiss()
            navController.popBackStack()
        }
    ) {
        Icon(
            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
            // For accessibility
            contentDescription = stringResource(R.string.photopicker_back_option),
            tint = Color.White,
        )
    }
}

/** Checks if the overflow menu is available for the given configuration. */
private fun isOverflowMenuAvailable(config: PhotopickerConfiguration): Boolean {
    if (config.runtimeEnv != PhotopickerRuntimeEnv.ACTIVITY) {
        return false
    }

    // Media Prepare is not available in permission mode.
    if (config.action == MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP) {
        return false
    }

    return true
}

/**
 * Renders the top-bar for the preview screen. The bar includes a back button and conditionally
 * shows an overflow menu if the currently viewed item is a HEIF/HEIC image and transcoding is
 * enabled, or if image editing is enabled for an editable media item.
 *
 * @param navController The [NavController] used to navigate back.
 * @param snackbarHostState The [SnackbarHostState] to manage snackbars.
 * @param config The [PhotopickerConfiguration] of the session.
 * @param currentMedia The [Media] item currently active in the preview.
 * @param currentSelection The set of [Media] items currently selected in the session.
 */
@Composable
fun PreviewTopBar(
    navController: NavController,
    snackbarHostState: SnackbarHostState,
    config: PhotopickerConfiguration,
    currentMedia: Media?,
    currentSelection: Set<Media>,
) {
    val isEditFeatureEnabled = LocalFeatureManager.current.isFeatureEnabled(EditFeature::class.java)
    val showHeifTranscodingMenuItem =
        remember(config, currentMedia, currentSelection) {
            val isSelected = currentMedia != null && currentSelection.contains(currentMedia)
            val isHeifAndHeicTranscodingEnabled = config.flags.ENABLE_PICKER_HEIF_IMAGE_TRANSCODING

            isSelected &&
                isHeifAndHeicTranscodingEnabled &&
                currentMedia is Media.Image &&
                Media.isHeifOrHeicMimeType(currentMedia.mimeType)
        }
    val showDownloadMenuItem = isEditFeatureEnabled && currentMedia.isEditable()

    val showOverflowMenu =
        isOverflowMenuAvailable(config) && (showHeifTranscodingMenuItem || showDownloadMenuItem)

    Row(
        modifier = Modifier.fillMaxWidth().padding(PREVIEW_TOP_BAR_PADDING),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        PreviewBackButton(navController, snackbarHostState)
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            LocalFeatureManager.current.composeLocation(
                Location.PREVIEW_TOP_BAR_ACTIONS,
                modifier = Modifier,
                params =
                    object : LocationParams.WithMedia {
                        override val media = currentMedia
                    },
            )
            if (showOverflowMenu) {
                PreviewOverflowMenu()
            }
        }
    }
}
