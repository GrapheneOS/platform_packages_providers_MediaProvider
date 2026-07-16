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

package com.android.photopicker.extensions

import androidx.navigation.NavController
import androidx.navigation.NavOptions
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.navigation.PhotopickerDestinations.PHOTO_GRID
import com.android.photopicker.core.navigation.PhotopickerDestinations.PREVIEW_MEDIA
import com.android.photopicker.core.navigation.PhotopickerDestinations.PREVIEW_SELECTION
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Media
import com.android.photopicker.features.categorygrid.CategoryGridFeature
import com.android.photopicker.features.edit.EditFeature
import com.android.photopicker.features.preview.PreviewFeature

/**
 * Utility function for navigating to the [PhotopickerDestinations.PHOTO_GRID] route.
 *
 * This attempts to reclaim an existing BackStack entry, preserving any previous state that existed.
 *
 * If the route is not currently on the BackStack, then this will navigate directly.
 */
fun NavController.navigateToPhotoGrid(navOptions: NavOptions? = null) {
    // First, check to see if the destination is already the current route.
    if (this.currentDestination?.route == PHOTO_GRID.route) {
        // Nothing to do. Return early to prevent navigation animations from triggering.
        return
    } else if (
        // Try to return to the entry that is already on the backstack, so the user's
        // previous state and scroll position is restored.
        !this.popBackStack(PHOTO_GRID.route, /* inclusive= */ false, /* saveState= */ false)
    ) {
        // Last resort; PHOTO_GRID isn't on the backstack, then navigate directly.
        this.navigate(PHOTO_GRID.route, navOptions)
    }
}

/** Utility function for navigating to the [PhotopickerDestinations.PREVIEW_SELECTION] route. */
fun NavController.navigateToPreviewSelection(navOptions: NavOptions? = null) {
    this.navigate(PREVIEW_SELECTION.route, navOptions)
}

/**
 * Utility function for navigating to the [PhotopickerDestinations.PREVIEW_MEDIA] route.
 *
 * Additionally, this adds the relevant media data to the BackStackEntry for the route to use to
 * avoid refetching it from the provider.
 *
 * @param media The media item that should be previewed in full resolution.
 */
fun NavController.navigateToPreviewMedia(media: Media, navOptions: NavOptions? = null) {
    this.navigate(PREVIEW_MEDIA.route, navOptions)
    // Media object must be parcellized and passed to the new route so it can be loaded.
    // This back stack entry is guaranteed to exist since it was just navigated to.
    this.getBackStackEntry(PREVIEW_MEDIA.route)
        .savedStateHandle
        .set(PreviewFeature.PREVIEW_MEDIA_KEY, media)
}

/**
 * Utility function for navigating to the [PhotopickerDestinations.CATEGORY_GRID] route.
 *
 * This attempts to reclaim an existing BackStack entry, preserving any previous state that existed.
 *
 * If the route is not currently on the BackStack, then this will navigate directly.
 */
fun NavController.navigateToCategoryGrid(navOptions: NavOptions? = null) {
    // First, check to see if the destination is already the current route.
    if (this.currentDestination?.route == PhotopickerDestinations.CATEGORY_GRID.route) {
        // Nothing to do. Return early to prevent navigation animations from triggering.
        return
    } else if (
        // Try to return to the entry that is already on the backstack, so the user's
        // previous state and scroll position is restored.
        !this.popBackStack(
            PhotopickerDestinations.CATEGORY_GRID.route,
            /* inclusive= */ false,
            /* saveState = */ true,
        )
    ) {
        // Last resort; CATEGORY_GRID for Category isn't on the backstack, then navigate directly.
        this.navigate(PhotopickerDestinations.CATEGORY_GRID.route, navOptions)
    }
}

/**
 * Utility function for navigating to the [PhotopickerDestinations.ALBUM_MEDIA_GRID] route for
 * categories.
 *
 * @param album The album for which the media needs to be displayed.
 */
fun NavController.navigateToAlbumMediaGridForCategories(
    navOptions: NavOptions? = null,
    album: Group.BaseAlbum,
) {
    this.navigate(PhotopickerDestinations.ALBUM_MEDIA_GRID.route, navOptions)

    // Album object must be parcellized and passed to the new route so it can be loaded.
    // This back stack entry is guaranteed to exist since it was just navigated to.
    this.getBackStackEntry(PhotopickerDestinations.ALBUM_MEDIA_GRID.route)
        .savedStateHandle
        .set(CategoryGridFeature.GROUP_KEY, album)
}

/**
 * Utility function for navigating to the [PhotopickerDestinations.MEDIA_SET_CONTENT_GRID] route for
 * categories.
 *
 * @param mediaSet The media set for which the media needs to be displayed.
 */
fun NavController.navigateToMediaSetContentGrid(
    navOptions: NavOptions? = null,
    mediaSet: Group.MediaSet,
) {
    this.navigate(PhotopickerDestinations.MEDIA_SET_CONTENT_GRID.route, navOptions)

    // Album object must be parcellized and passed to the new route so it can be loaded.
    // This back stack entry is guaranteed to exist since it was just navigated to.
    this.getBackStackEntry(PhotopickerDestinations.MEDIA_SET_CONTENT_GRID.route)
        .savedStateHandle
        .set(CategoryGridFeature.GROUP_KEY, mediaSet)
}

/**
 * Utility function for navigating to the [PhotopickerDestinations.MEDIA_SET_GRID] route for
 * categories.
 *
 * @param category The category for which the media set needs to be displayed.
 */
fun NavController.navigateToMediaSetGrid(
    navOptions: NavOptions? = null,
    category: Group.Category? = null,
) {
    if (this.currentDestination?.route == PhotopickerDestinations.MEDIA_SET_GRID.route) {
        // Nothing to do. Return early to prevent navigation animations from triggering.
        return
    } else if (
        // Try to return to the entry that is already on the backstack, so the user's
        // previous state and scroll position is restored.
        !this.popBackStack(
            PhotopickerDestinations.MEDIA_SET_GRID.route,
            /* inclusive= */ false,
            /* saveState = */ true,
        )
    ) {
        // Last resort; MEDIA_SET_GRID isn't on the backstack, then navigate directly.
        this.navigate(PhotopickerDestinations.MEDIA_SET_GRID.route, navOptions)
        // Category object must be parcellized and passed to the new route so it can be loaded.
        // This back stack entry is guaranteed to exist since it was just navigated to.
        this.getBackStackEntry(PhotopickerDestinations.MEDIA_SET_GRID.route)
            .savedStateHandle
            .set(CategoryGridFeature.GROUP_KEY, category)
    }
}

/** Utility method to navigate to Camera screen that allows users to capture images or videos. */
fun NavController.navigateToCamera(navOptions: NavOptions? = null) {
    if (this.currentDestination?.route == PhotopickerDestinations.CAMERA.route) {
        // Nothing to do. Return early to prevent navigation animations from triggering.
        return
    } else if (
        // Try to return to the entry that is already on the backstack, so the user's
        // previous state is restored.
        !this.popBackStack(
            PhotopickerDestinations.CAMERA.route,
            /* inclusive= */ false,
            /* saveState = */ true,
        )
    ) {
        // CAMERA isn't in the backstack, navigate directly.
        this.navigate(PhotopickerDestinations.CAMERA.route, navOptions)
    }
}

/** Utility method to navigate to Edit screen and pass the media to be edited. */
fun NavController.navigateToEdit(media: Media, navOptions: NavOptions? = null) {
    this.navigate(PhotopickerDestinations.EDIT_MEDIA.route, navOptions)
    // Pass the media to the edit destination's SavedStateHandle
    this.getBackStackEntry(PhotopickerDestinations.EDIT_MEDIA.route)
        .savedStateHandle
        .set(EditFeature.EDIT_MEDIA_KEY, media)
}
