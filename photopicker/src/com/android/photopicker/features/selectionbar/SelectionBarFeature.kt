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

package com.android.photopicker.features.selectionbar

import android.os.Build
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.RegisteredEventClass
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureRegistration
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.features.PhotopickerUiFeature
import com.android.photopicker.core.features.PrefetchResultKey
import com.android.photopicker.core.features.Priority
import com.android.photopicker.core.navigation.Route
import kotlinx.coroutines.Deferred

/** Feature class for the Photopicker's selection bar. */
class SelectionBarFeature : PhotopickerUiFeature {

    companion object Registration : FeatureRegistration {
        override val TAG: String = "PhotopickerSelectionBarFeature"

        // The selection bar is generally enabled. However, in the embedded picker:
        // - In expanded mode, its visibility can be customized and potentially disabled by the
        //  host app via [EmbeddedPhotoPickerUiCustomizationParams].
        // - In collapsed mode, it is hidden by default.
        override fun isEnabled(
            config: PhotopickerConfiguration,
            deferredPrefetchResultsMap: Map<PrefetchResultKey, Deferred<Any?>>,
        ): Boolean {
            if (
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE &&
                    config.flags.EMBEDDED_PICKER_V2_ENABLED &&
                    config.runtimeEnv == PhotopickerRuntimeEnv.EMBEDDED
            ) {
                val embeddedUiConfig = config.embeddedUiCustomizationParams
                if (embeddedUiConfig != null) {
                    return embeddedUiConfig.isSelectionBarVisibleInExpandedMode
                }
            }
            return true
        }

        override fun build(featureManager: FeatureManager) = SelectionBarFeature()
    }

    override fun registerLocations(): List<Pair<Location, Int>> {
        return listOf(Pair(Location.SELECTION_BAR, Priority.HIGH.priority))
    }

    override fun registerNavigationRoutes(): Set<Route> {
        return emptySet()
    }

    override val token = FeatureToken.SELECTION_BAR.token

    /** Events consumed by the selection bar */
    override val eventsConsumed = setOf<RegisteredEventClass>()

    /** Events produced by the selection bar */
    override val eventsProduced =
        setOf<RegisteredEventClass>(Event.LogPhotopickerUIEvent::class.java)

    @Composable
    override fun compose(location: Location, modifier: Modifier, params: LocationParams) {
        when (location) {
            Location.SELECTION_BAR -> SelectionBar(modifier, params)
            else -> {}
        }
    }
}
