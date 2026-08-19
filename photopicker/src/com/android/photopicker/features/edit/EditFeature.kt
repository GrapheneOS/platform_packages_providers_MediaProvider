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

package com.android.photopicker.features.edit

import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.window.DialogProperties
import androidx.navigation.NamedNavArgument
import androidx.navigation.NavBackStackEntry
import androidx.navigation.NavDeepLink
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.events.RegisteredEventClass
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureRegistration
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.features.PhotopickerUiFeature
import com.android.photopicker.core.features.PrefetchResultKey
import com.android.photopicker.core.features.Priority
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.navigation.Route
import com.android.photopicker.features.preview.PreviewFeature
import kotlinx.coroutines.Deferred

/**
 * Feature class for the Photopicker's media editing experience.
 *
 * This feature adds the [EDIT_MEDIA] route to the application.
 */
class EditFeature : PhotopickerUiFeature {

    companion object Registration : FeatureRegistration {
        override val TAG: String = "PhotopickerEditFeature"

        // Key used to pass the Media object to be edited to the Edit route.
        const val EDIT_MEDIA_KEY = "edit_media"

        // Key used to pass the edited Media object back to the caller via SavedStateHandle.
        const val EDIT_RESULT_KEY = "edit_result"

        override fun isEnabled(
            config: PhotopickerConfiguration,
            deferredPrefetchResultsMap: Map<PrefetchResultKey, Deferred<Any?>>,
        ): Boolean {
            if (!config.flags.IMAGE_EDITING_ENABLED) return false

            // EditFeature requires PreviewFeature to be enabled as it is the entry point.
            // TODO Also check for post-capture preview feature once it is implemented.
            if (!PreviewFeature.Registration.isEnabled(config, deferredPrefetchResultsMap)) {
                return false
            }

            // Edit feature will not be available for
            // picker choice.
            if (config.action == MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP) return false

            return true
        }

        override fun build(featureManager: FeatureManager) = EditFeature()
    }

    override val token = FeatureToken.EDIT_MEDIA.token

    override val eventsConsumed = emptySet<RegisteredEventClass>()

    override val eventsProduced = emptySet<RegisteredEventClass>()

    override fun registerLocations(): List<Pair<Location, Int>> {
        return listOf(
            Pair(Location.PREVIEW_TOP_BAR_ACTIONS, Priority.HIGH.priority),
            Pair(Location.PREVIEW_OVERFLOW_MENU_ITEMS, Priority.HIGH.priority),
        )
    }

    override fun registerNavigationRoutes(): Set<Route> {
        return setOf(
            object : Route {
                override val route = PhotopickerDestinations.EDIT_MEDIA.route
                override val initialRoutePriority = Priority.DISABLED.priority
                override val arguments = emptyList<NamedNavArgument>()
                override val deepLinks = emptyList<NavDeepLink>()
                override val isDialog = true
                override val dialogProperties =
                    DialogProperties(
                        // Intercept back press in the composable and show a confirmation dialog.
                        dismissOnBackPress = false,
                        // Prevent dismissal when clicking outside the dialog to avoid losing
                        // unsaved edits.
                        dismissOnClickOutside = false,
                        usePlatformDefaultWidth = false,
                        decorFitsSystemWindows = false,
                    )

                override val enterTransition = null
                override val exitTransition = null
                override val popEnterTransition = null
                override val popExitTransition = null

                @Composable
                override fun composable(navBackStackEntry: NavBackStackEntry?) {
                    // Empty for now, will be implemented when composables are added.
                }
            }
        )
    }

    @Composable
    override fun compose(location: Location, modifier: Modifier, params: LocationParams) {
        when (location) {
            Location.PREVIEW_TOP_BAR_ACTIONS -> PreviewEditButton(modifier, params)
            Location.PREVIEW_OVERFLOW_MENU_ITEMS -> PreviewDownloadMenuItem(params)
            else -> {}
        }
    }
}
