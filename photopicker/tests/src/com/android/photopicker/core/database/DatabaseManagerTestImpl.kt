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

package com.android.photopicker.core.database

import com.android.photopicker.core.banners.BannerDefinition
import com.android.photopicker.core.banners.BannerInteractionState
import com.android.photopicker.core.banners.BannerInteractionStateDao
import com.android.photopicker.core.banners.BannerStateDao
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.features.cloudmedia.UserCloudMediaProviderSelection
import com.android.photopicker.features.cloudmedia.UserCloudMediaProviderSelectionDao
import com.android.photopicker.features.locationmetadata.LocationButtonDefaultStateDao
import org.mockito.Mockito.mock

/**
 * This is a test implementation of [DatabaseManager] that will isolate the device state and mock
 * out any database interactions.
 */
open class DatabaseManagerTestImpl() : DatabaseManager {

    val bannerState = mock(BannerStateDao::class.java)
    val bannerInteractionState = mock(BannerInteractionStateDao::class.java)
    val userCloudMediaProviderSelection = mock(UserCloudMediaProviderSelectionDao::class.java)
    val locationButtonDefaultState = mock(LocationButtonDefaultStateDao::class.java)

    @Suppress("UNCHECKED_CAST")
    override fun <T> acquireDao(daoClass: Class<T>): T {
        with(daoClass) {
            return when {
                isAssignableFrom(BannerStateDao::class.java) -> bannerState as T
                isAssignableFrom(BannerInteractionStateDao::class.java) ->
                    bannerInteractionState as T
                isAssignableFrom(UserCloudMediaProviderSelectionDao::class.java) ->
                    userCloudMediaProviderSelection as T
                isAssignableFrom(LocationButtonDefaultStateDao::class.java) ->
                    locationButtonDefaultState as T
                else ->
                    throw IllegalArgumentException(
                        "Cannot acquire ${daoClass.simpleName} from DatabaseManagerImpl"
                    )
            }
        }
    }

    override suspend fun resetBannersAndUpdateCloudAuthority(
        userId: Int,
        newAuthority: String?,
        configuration: PhotopickerConfiguration,
        bannersToReset: List<BannerDefinition>,
    ) {
        userCloudMediaProviderSelection.setUserCloudMediaProviderSelection(
            UserCloudMediaProviderSelection(userId = userId, authority = newAuthority)
        )

        bannersToReset.forEach { bannerDef ->
            val targetAppId =
                BannerDefinition.getTargetAppId(bannerDef, configuration.callingPackageUid)
            val targetAppName =
                BannerDefinition.getTargetAppName(bannerDef, configuration.callingPackage)
            bannerInteractionState.setBannerInteractionState(
                BannerInteractionState(
                    bannerId = bannerDef,
                    appUid = targetAppId,
                    packageName = targetAppName ?: "system",
                    isDismissed = false,
                    shownCount = 0,
                )
            )
        }
    }
}
