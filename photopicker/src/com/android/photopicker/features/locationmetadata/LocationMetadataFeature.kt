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

import android.content.Intent
import android.provider.MediaStore
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.android.photopicker.core.configuration.PhotopickerConfiguration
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

/** Feature class for the Photopicker's Location Metadata feature. */
class LocationMetadataFeature : PhotopickerUiFeature {
    companion object Registration : FeatureRegistration {
        override val TAG: String = "PhotoPickerLocationMetadataFeature"

        override fun isEnabled(
            config: PhotopickerConfiguration,
            deferredPrefetchResultsMap: Map<PrefetchResultKey, Deferred<Any?>>,
        ): Boolean {
            // Location Metadata feature is not enabled in permission mode.
            if (
                config.action == MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP ||
                    config.action == Intent.ACTION_GET_CONTENT
            )
                return false

            return config.flags.PICKER_LOCATION_METADATA_ENABLED
        }

        override fun build(featureManager: FeatureManager) = LocationMetadataFeature()
    }

    override fun registerLocations(): List<Pair<Location, Int>> {
        // Updated to use specific LOCATION_METADATA location
        return listOf(Pair(Location.LOCATION_METADATA, Priority.HIGH.priority))
    }

    override fun registerNavigationRoutes(): Set<Route> {
        return emptySet()
    }

    override val token = FeatureToken.LOCATION_METADATA.token
    /** Events consumed by the Location Metadata feature */
    override val eventsConsumed = setOf<RegisteredEventClass>()
    /** Events produced by the Location Metadata feature */
    override val eventsProduced =
        setOf<RegisteredEventClass>(Event.LogPhotopickerUIEvent::class.java)

    @Composable
    override fun compose(location: Location, modifier: Modifier, params: LocationParams) {
        when (location) {
            Location.LOCATION_METADATA -> LocationButton(modifier = modifier, params = params)
            else -> {}
        }
    }
}
