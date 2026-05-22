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

package com.android.photopicker.features.navigationbar

import android.provider.MediaStore
import androidx.compose.animation.expandVertically
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CollectionInfo
import androidx.compose.ui.semantics.collectionInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.traversalIndex
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex
import androidx.navigation.compose.currentBackStackEntryAsState
import com.android.photopicker.R
import com.android.photopicker.core.StateSelector
import com.android.photopicker.core.animations.standardDecelerate
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.embedded.LocalEmbeddedState
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.glide.ParcelableGlideLoadable
import com.android.photopicker.core.glide.Resolution
import com.android.photopicker.core.glide.loadMedia
import com.android.photopicker.core.hideWhenState
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.theme.CustomAccentColorScheme
import com.android.photopicker.data.model.CategoryType
import com.android.photopicker.data.model.GlideIcon
import com.android.photopicker.data.model.Group
import com.android.photopicker.data.model.Icon
import com.android.photopicker.data.model.VectorIcon
import com.android.photopicker.data.model.VectorIconBadge
import com.android.photopicker.extensions.navigateToCategoryGrid
import com.android.photopicker.extensions.navigateToMediaSetGrid
import com.android.photopicker.features.categorygrid.CategoryGridFeature
import com.android.photopicker.features.overflowmenu.OverflowMenuFeature
import com.android.photopicker.features.profileselector.ProfileSelectorFeature
import com.android.photopicker.features.search.SearchFeature
import com.android.photopicker.util.applyWhen

/* Navigation bar button measurements */
private val MEASUREMENT_ICON_BUTTON_WIDTH = 48.dp
private val MEASUREMENT_ICON_BUTTON_OUTSIDE_PADDING = 4.dp

/* Profile selector icon and dropdown width */
private val MEASUREMENT_PROFILE_SELECTOR_WIDTH = 72.dp
/* Distance between the search bar and the navigation buttons */
private val MEASUREMENT_NAV_ITEMS_VERTICAL_SPACING = 8.dp

/* Distance between two navigation buttons */
private val MEASUREMENT_SPACER_SIZE = 8.dp

/* Padding values around the edges of the NavigationBar */
private val MEASUREMENT_EDGE_PADDING = 4.dp
private val MEASUREMENT_BOT_PADDING = 24.dp

/* Minimum height for the NavigationBar */
private val MEASUREMENT_MIN_HEIGHT = 48.dp

/* Navigation bar badge icon measurements */
private val MEASUREMENT_BADGE_ICON_SIZE = 32.dp
private val MEASUREMENT_BADGE_VECTOR_ICON_SIZE = 20.dp
private val MEASUREMENT_BADGE_NEGATIVE_OFFSET = 4.dp
private val MEASUREMENT_OVERLAPPING_BADGES_BOX_SIZE =
    MEASUREMENT_BADGE_ICON_SIZE + MEASUREMENT_BADGE_ICON_SIZE - MEASUREMENT_BADGE_NEGATIVE_OFFSET

private val MODIFIER_BADGE_ICON = Modifier.size(MEASUREMENT_BADGE_ICON_SIZE)
private val BUTTON_CONTENT_PADDING = PaddingValues(horizontal = 12.dp, vertical = 8.dp)

/**
 * Top of the NavigationBar feature.
 *
 * Since NavigationBar doesn't register any routes its top composable is drawn at
 * [Location.NAVIGATION_BAR] which begins here.
 *
 * This composable provides a full width row for the navigation bar and calls the feature manager to
 * provide [NavigationBarButton]s for the row.
 *
 * If the search feature is enabled [Location.SEARCH_BAR] is drawn above the [NavigationBarButtons]
 * at the top.
 *
 * Additionally, the composable also calls for the [PROFILE_SELECTOR] and [OVERFLOW_MENU] locations.
 */
@Composable
fun NavigationBar(
    modifier: Modifier = Modifier,
    params: LocationParams,
    badgeIconModifier: Modifier = MODIFIER_BADGE_ICON,
) {

    val navController = LocalNavController.current
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    val currentRoute = navBackStackEntry?.destination?.route
    val featureManager = LocalFeatureManager.current
    val searchFeatureEnabled = featureManager.isFeatureEnabled(SearchFeature::class.java)

    Row(
        modifier =
            modifier
                .padding(
                    start = MEASUREMENT_EDGE_PADDING,
                    end = MEASUREMENT_EDGE_PADDING,
                    bottom = MEASUREMENT_BOT_PADDING,
                )
                .heightIn(min = MEASUREMENT_MIN_HEIGHT),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Top,
    ) {
        when {

            // When inside an album display the album title and a back button,
            // instead of the normal navigation bar contents.
            currentRoute == PhotopickerDestinations.ALBUM_MEDIA_GRID.route ||
                currentRoute == PhotopickerDestinations.HIGHLIGHT_ALBUM_MEDIA_GRID.route -> {
                NavigationBarForGroup(modifier, badgeIconModifier, params)
            }

            currentRoute == PhotopickerDestinations.MEDIA_SET_GRID.route -> {
                NavigationBarForGroup(modifier, badgeIconModifier, params)
            }

            currentRoute == PhotopickerDestinations.MEDIA_SET_CONTENT_GRID.route -> {
                NavigationBarForGroup(modifier, badgeIconModifier, params)
            }

            // When search feature is enabled then display search bar along with profile selector,
            // overflow menu and the navigation buttons below it.
            searchFeatureEnabled -> NavigationBarWithSearch(modifier, params)

            // For all other routes, show the profile selector and the navigation buttons
            else -> BasicNavigationBar(modifier, params)
        }
    }
}

/**
 * Composable that can be used to build a consistent button for the [NavigationBarFeature]
 *
 * @param onClick the handler to run when the button is clicked.
 * @param modifier A modifier which is applied directly to the button. This should be the modifier
 *   that is passed via the Location compose call.
 * @param isCurrentRouteSelected a boolean indicating if the current route matches the route this
 *   button represents.
 * @param buttonContent A composable to render as the button's content. Should most likely be a
 *   string label.
 */
@Composable
fun NavigationBarButton(
    onClick: () -> Unit,
    modifier: Modifier,
    isCurrentRouteSelected: Boolean,
    buttonContent: @Composable () -> Unit,
) {
    FilledTonalButton(
        onClick = onClick,
        modifier = modifier,
        shape = MaterialTheme.shapes.medium,
        contentPadding = BUTTON_CONTENT_PADDING,
        colors =
            if (isCurrentRouteSelected) {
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
                )
            } else {
                ButtonDefaults.filledTonalButtonColors(
                    containerColor = MaterialTheme.colorScheme.surfaceContainerHighest,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
    ) {
        buttonContent()
    }
}

/**
 * Creates and positions any navigation buttons that have been registered for the
 * [NAVIGATION_BAR_NAV_BUTTON] location. Accepts a maximum of two buttons.
 */
@Composable
private fun NavigationBarButtons(modifier: Modifier) {
    val featureManager = LocalFeatureManager.current
    val categoryGridFeatureEnabled =
        featureManager.isFeatureEnabled(CategoryGridFeature::class.java)
    val searchFeatureEnabled = featureManager.isFeatureEnabled(SearchFeature::class.java)
    val configuration = LocalPhotopickerConfiguration.current
    val showButtonIcon =
        categoryGridFeatureEnabled &&
            (searchFeatureEnabled ||
                MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP.equals(configuration.action))
    Row(
        // Consume the incoming modifier to get the correct positioning.
        modifier =
            modifier
                .applyWhen(categoryGridFeatureEnabled) { padding(start = 8.dp, end = 8.dp) }
                .semantics { collectionInfo = CollectionInfo(rowCount = 1, columnCount = 2) },
        horizontalArrangement = Arrangement.Center,
    ) {
        Row(
            // Layout in individual buttons in a row, and space them evenly.
            horizontalArrangement =
                Arrangement.spacedBy(
                    MEASUREMENT_SPACER_SIZE,
                    alignment = Alignment.CenterHorizontally,
                )
        ) {
            // Buttons are provided by registered features, so request for the features to fill
            // this content.
            LocalFeatureManager.current.composeLocation(
                Location.NAVIGATION_BAR_NAV_BUTTON,
                maxSlots = 2,
                modifier = Modifier.weight(1f), // Navigation Buttons with equal width
                params = LocationParams.WithNavButtonIcon { showButtonIcon },
            )
        }
    }
}

/**
 * Composable that provides Navigation Bar when inside a group displays the album or media set title
 * and a back button
 *
 * @param modifier Modifier used to configure the layout of the navigation bar.
 */
@Composable
private fun NavigationBarForGroup(
    modifier: Modifier,
    badgeIconModifier: Modifier = Modifier,
    params: LocationParams,
) {
    val navController = LocalNavController.current
    val navBackStackEntry by navController.currentBackStackEntryAsState()
    Row(modifier = modifier.fillMaxWidth()) {
        val flow =
            navBackStackEntry
                ?.savedStateHandle
                ?.getStateFlow<Group?>(CategoryGridFeature.GROUP_KEY, null)
        val group = flow?.value
        when (group) {
            is Group.BaseAlbum -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    val statDestination = LocalPhotopickerConfiguration.current.startDestination
                    // back button
                    IconButton(
                        modifier =
                            Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH)
                                .padding(horizontal = MEASUREMENT_ICON_BUTTON_OUTSIDE_PADDING),
                        // Navigate to the previous screen when the back button is pressed instead
                        // of going to the CategoryGrid directly.
                        // We need to move back to the PhotoGrid when the See All button of the
                        // highlight section is pressed and to the CategoryGrid otherwise.
                        // In case the photopicker is directly opened to the media grid for a
                        // specific album highlight, we move back to the category grid.
                        onClick = {
                            val hasPopped = navController.popBackStack()
                            // We won't be able to pop anything from the back stack if the picker
                            // is starting from the album media grid. So, we navigate to the
                            // category grid.
                            if (
                                !hasPopped &&
                                    statDestination ==
                                        PhotopickerDestinations.HIGHLIGHT_ALBUM_MEDIA_GRID
                            ) {
                                navController.navigateToCategoryGrid()
                            }
                        },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            // For accessibility
                            contentDescription = stringResource(R.string.photopicker_back_option),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    // Album name
                    Text(
                        text = group.displayName,
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleLarge,
                        // Traversal index -1 forces TalkBack to focus on the album title first.
                        modifier = Modifier.semantics { traversalIndex = -1f },
                    )
                }
            }

            is Group.Category -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // back button
                    IconButton(
                        modifier =
                            Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH)
                                .padding(horizontal = MEASUREMENT_ICON_BUTTON_OUTSIDE_PADDING),
                        onClick = { navController.navigateToCategoryGrid() },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            // For accessibility
                            contentDescription = stringResource(R.string.photopicker_back_option),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    group.badge?.let { NavigationBarBadgeIcon(it, badgeIconModifier) }
                    Spacer(modifier = Modifier.width(MEASUREMENT_SPACER_SIZE))
                    Text(
                        text = group.displayName ?: "",
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleLarge,
                        // Traversal index -1 forces TalkBack to focus on the mediaset title first.
                        modifier = Modifier.semantics { traversalIndex = -1f },
                    )
                }
            }

            is Group.MediaSet -> {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    // back button
                    IconButton(
                        modifier =
                            Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH)
                                .padding(horizontal = MEASUREMENT_ICON_BUTTON_OUTSIDE_PADDING),
                        onClick = { navController.navigateToMediaSetGrid() },
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Filled.ArrowBack,
                            // For accessibility
                            contentDescription = stringResource(R.string.photopicker_back_option),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }

                    group.badge?.let {
                        when (group.parentCategoryType) {
                            CategoryType.PEOPLE_AND_PETS.key ->
                                NavigationBarOverlappingBadgeIcon(
                                    badgeIcon = it,
                                    coverIcon = group.icon,
                                    badgeIconModifier,
                                )

                            else -> NavigationBarBadgeIcon(it, badgeIconModifier)
                        }
                    }

                    Spacer(modifier = Modifier.width(MEASUREMENT_SPACER_SIZE))
                    Text(
                        text = group.displayName ?: "",
                        overflow = TextOverflow.Ellipsis,
                        maxLines = 1,
                        style = MaterialTheme.typography.titleLarge,
                        // Traversal index -1 forces TalkBack to focus on the mediaset title first.
                        modifier = Modifier.semantics { traversalIndex = -1f },
                    )
                }
            }

            else -> {}
        }
        val featureManager = LocalFeatureManager.current
        val overFlowMenuEnabled =
            remember(featureManager) {
                featureManager.isFeatureEnabled(OverflowMenuFeature::class.java)
            }
        Row(modifier = Modifier.weight(1f), horizontalArrangement = Arrangement.End) {
            if (overFlowMenuEnabled) {
                featureManager.composeLocation(
                    Location.OVERFLOW_MENU,
                    modifier = Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH),
                )
            } else {
                Spacer(Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH))
            }
            if (LocalPhotopickerConfiguration.current.runtimeEnv == PhotopickerRuntimeEnv.DESKTOP) {
                DesktopCloseButton(
                    modifier = Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH),
                    params = params,
                )
            }
        }
    }
}

/**
 * A composable that displays a badge icon, typically used in the navigation bar next to a title.
 *
 * This badge can render either a [GlideIcon] or a [VectorIcon].
 *
 * @param icon The [Icon] to display in the badge.
 */
@Composable
private fun NavigationBarBadgeIcon(icon: Icon, modifier: Modifier = Modifier) {
    when (icon) {
        is GlideIcon ->
            loadMedia(media = icon, resolution = Resolution.THUMBNAIL, modifier = modifier)

        is VectorIcon ->
            VectorIconBadge(
                icon = icon,
                boxModifier =
                    modifier
                        .clip(CircleShape)
                        .background(MaterialTheme.colorScheme.surfaceContainerLow),
                iconModifier = Modifier.size(MEASUREMENT_BADGE_VECTOR_ICON_SIZE),
            )
    }
}

/**
 * A composable that displays overlapping badge icons, typically used in the navigation bar next to
 * a title.
 *
 * This badge icon can either be a [GlideIcon] or a [VectorIcon]. The cover icon can only be a
 * [ParcelableGlideLoadable] icon.
 *
 * @param badgeIcon The [Icon] to display in the badge.
 * @param coverIcon The overlapping [ParcelableGlideLoadable] icon to display in the badge.
 * @param modifier The modifier to be applied to the icons.
 */
@Composable
private fun NavigationBarOverlappingBadgeIcon(
    badgeIcon: Icon,
    coverIcon: ParcelableGlideLoadable,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = Modifier.width(MEASUREMENT_OVERLAPPING_BADGES_BOX_SIZE),
        contentAlignment = Alignment.CenterStart,
    ) {
        when (badgeIcon) {
            is GlideIcon ->
                loadMedia(media = badgeIcon, resolution = Resolution.THUMBNAIL, modifier = modifier)

            is VectorIcon ->
                VectorIconBadge(
                    icon = badgeIcon,
                    boxModifier =
                        modifier
                            .clip(CircleShape)
                            .background(MaterialTheme.colorScheme.surfaceContainerLow),
                    iconModifier = Modifier.size(MEASUREMENT_BADGE_VECTOR_ICON_SIZE),
                )
        }
        loadMedia(
            media = coverIcon,
            resolution = Resolution.THUMBNAIL,
            modifier =
                modifier
                    .offset(x = MEASUREMENT_BADGE_ICON_SIZE - MEASUREMENT_BADGE_NEGATIVE_OFFSET)
                    .zIndex(1f)
                    .clip(CircleShape),
        )
    }
}

/**
 * A composable function that displays a Navigation Bar with an integrated search bar which is
 * called when the search feature is enabled.
 *
 * This Navigation Bar also includes [PROFILE_SELECTOR] and [OVERFLOW_MENU]
 *
 * Navigation buttons are positioned below the search bar.
 */
@Composable
private fun NavigationBarWithSearch(modifier: Modifier, params: LocationParams) {
    val featureManager = LocalFeatureManager.current

    val navbarParams: LocationParams.WithNavigationBar =
        checkNotNull(params as? LocationParams.WithNavigationBar)

    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(MEASUREMENT_NAV_ITEMS_VERTICAL_SPACING),
        horizontalAlignment = Alignment.Start,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(horizontal = MEASUREMENT_SPACER_SIZE),
        ) {
            featureManager.composeLocation(
                Location.SEARCH_BAR,
                maxSlots = 1,
                modifier = Modifier.weight(1f),
                params = LocationParams.WithClickAction { navbarParams.onSearchBarClicked() },
            )
            featureManager.composeLocation(
                Location.PROFILE_SELECTOR,
                maxSlots = 1,
                modifier = Modifier,
            )
            Row(modifier = Modifier, horizontalArrangement = Arrangement.End) {
                val overFlowMenuEnabled =
                    remember(featureManager) {
                        featureManager.isFeatureEnabled(OverflowMenuFeature::class.java)
                    }
                if (
                    overFlowMenuEnabled &&
                        LocalFeatureManager.current.getSizeOfLocationInRegistry(
                            Location.OVERFLOW_MENU_ITEMS
                        ) > 0
                ) {
                    featureManager.composeLocation(
                        Location.OVERFLOW_MENU,
                        modifier = Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH),
                    )
                }

                if (
                    LocalPhotopickerConfiguration.current.runtimeEnv ==
                        PhotopickerRuntimeEnv.DESKTOP
                ) {
                    DesktopCloseButton(
                        modifier = Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH),
                        params = params,
                    )
                }
            }
        }
        NavigationBarButtons(Modifier)
    }
}

/**
 * A composable function that displays a default Navigation Bar. This includes a [PROFILE_SELECTOR]
 * and [OVERFLOW_MENU] along with navigation buttons.
 */
@Composable
private fun BasicNavigationBar(modifier: Modifier, params: LocationParams) {
    val featureManager = LocalFeatureManager.current
    val profileSelectorEnabled =
        remember(featureManager) {
            featureManager.isFeatureEnabled(ProfileSelectorFeature::class.java)
        }
    val overFlowMenuEnabled =
        remember(featureManager) {
            featureManager.isFeatureEnabled(OverflowMenuFeature::class.java)
        }
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        if (profileSelectorEnabled) {
            featureManager.composeLocation(
                Location.PROFILE_SELECTOR,
                maxSlots = 1,
                modifier = Modifier.padding(start = 8.dp).width(MEASUREMENT_PROFILE_SELECTOR_WIDTH),
            )
        } else {
            Spacer(
                Modifier.width(MEASUREMENT_PROFILE_SELECTOR_WIDTH)
                    .padding(start = MEASUREMENT_ICON_BUTTON_OUTSIDE_PADDING)
            )
        }
        hideWhenState(
            selector =
                object : StateSelector.AnimatedVisibilityInEmbedded {
                    override val visible = LocalEmbeddedState.current?.isExpanded ?: false
                    override val enter = expandVertically(animationSpec = standardDecelerate(150))
                    override val exit = shrinkVertically(animationSpec = standardDecelerate(100))
                }
        ) {
            NavigationBarButtons(Modifier.weight(1f))
        }

        Row {
            if (overFlowMenuEnabled) {
                featureManager.composeLocation(
                    Location.OVERFLOW_MENU,
                    modifier = Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH),
                )
            } else {
                Spacer(Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH))
            }
            if (LocalPhotopickerConfiguration.current.runtimeEnv == PhotopickerRuntimeEnv.DESKTOP) {
                DesktopCloseButton(
                    modifier = Modifier.width(MEASUREMENT_ICON_BUTTON_WIDTH),
                    params = params,
                )
            }
        }
    }
}

@Composable
private fun DesktopCloseButton(modifier: Modifier, params: LocationParams) {
    val navbarParams: LocationParams.WithNavigationBar =
        checkNotNull(params as? LocationParams.WithNavigationBar)
    IconButton(onClick = { navbarParams.onCloseButtonClicked() }) {
        Icon(
            Icons.Filled.Close,
            contentDescription = stringResource(R.string.photopicker_close_button_description),
        )
    }
}
