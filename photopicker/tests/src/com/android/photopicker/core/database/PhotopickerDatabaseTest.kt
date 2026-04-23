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

package com.android.photopicker.core.database

import android.provider.MediaStore
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.photopicker.core.banners.BannerDefinition
import com.android.photopicker.core.banners.BannerInteractionState
import com.android.photopicker.core.banners.BannerInteractionStateDao
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.features.cloudmedia.UserCloudMediaProviderSelection
import com.android.photopicker.features.cloudmedia.UserCloudMediaProviderSelectionDao
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class PhotopickerDatabaseTest {
    private lateinit var database: PhotopickerDatabase
    private lateinit var bannerInteractionState: BannerInteractionStateDao
    private lateinit var userCmpSelectionDao: UserCloudMediaProviderSelectionDao

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext(),
                    PhotopickerDatabase::class.java,
                )
                .allowMainThreadQueries()
                .build()
        bannerInteractionState = database.bannerInteractionStateDao()
        userCmpSelectionDao = database.userCloudMediaProviderSelectionDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun testResetCloudBannersAndUpdateCloudAuthority() = runTest {
        // Setup initial states
        val oldAuthority = "com.old.authority"
        val testUserId = 0
        val updatedAuthority = "com.updated.authority"
        val packageName = "name"
        val uid = 12
        userCmpSelectionDao.setUserCloudMediaProviderSelection(
            UserCloudMediaProviderSelection(testUserId, oldAuthority)
        )
        val bannersToReset =
            listOf(BannerDefinition.CLOUD_CHOOSE_ACCOUNT, BannerDefinition.CLOUD_MEDIA_AVAILABLE)
        // Mark banners as dismissed initially
        bannersToReset.forEach { bannerDef ->
            bannerInteractionState.setBannerInteractionState(
                BannerInteractionState(
                    bannerId = bannerDef,
                    appUid = 0,
                    packageName = "system",
                    isDismissed = true,
                    shownCount = 1,
                )
            )
        }

        database.resetBannersAndUpdateCloudAuthority(
            userId = testUserId,
            newAuthority = updatedAuthority,
            configuration =
                PhotopickerConfiguration(
                    action = MediaStore.ACTION_PICK_IMAGES,
                    callingPackageUid = uid,
                    callingPackage = packageName,
                    sessionId = 1234,
                ),
            bannersToReset = bannersToReset,
        )

        // Verify CMP authority is updated
        val userSelectionCmpData =
            userCmpSelectionDao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(userSelectionCmpData).isNotNull()
        val newCachedAuthority = userSelectionCmpData!!.authority
        assertThat(newCachedAuthority).isEqualTo(updatedAuthority)

        // Verify banner dismiss state is false
        val bannerStates = bannerInteractionState.getBannerInteractionStates(uid, packageName)
        assertThat(bannerStates).isNotNull()
        assertThat(bannerStates).hasSize(2)
        bannerStates!!.forEach { bannerState -> assertThat(bannerState.isDismissed).isFalse() }
    }

    @Test
    fun resetCloudBannersAndUpdateCloudAuthority_setsNullAuthority() = runTest {
        // Setup initial states
        val oldAuthority = "com.old.authority"
        val testUserId = 0
        val updatedAuthority = null
        val packageName = "name"
        val uid = 12
        userCmpSelectionDao.setUserCloudMediaProviderSelection(
            UserCloudMediaProviderSelection(testUserId, oldAuthority)
        )
        val bannersToReset =
            listOf(
                BannerDefinition.CLOUD_CHOOSE_PROVIDER,
                BannerDefinition.CLOUD_CHOOSE_ACCOUNT,
                BannerDefinition.CLOUD_MEDIA_AVAILABLE,
            )
        bannersToReset.forEach { bannerDef ->
            bannerInteractionState.setBannerInteractionState(
                BannerInteractionState(
                    bannerId = bannerDef,
                    appUid = 0,
                    packageName = "system",
                    isDismissed = true,
                    shownCount = 1,
                )
            )
        }

        database.resetBannersAndUpdateCloudAuthority(
            userId = testUserId,
            newAuthority = updatedAuthority,
            configuration =
                PhotopickerConfiguration(
                    action = MediaStore.ACTION_PICK_IMAGES,
                    callingPackageUid = uid,
                    callingPackage = packageName,
                    sessionId = 1234,
                ),
            bannersToReset = bannersToReset,
        )

        // Verify CMP authority is updated to null
        val userSelectionCmpData =
            userCmpSelectionDao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(userSelectionCmpData).isNotNull()
        val newCachedAuthority = userSelectionCmpData!!.authority
        assertThat(newCachedAuthority).isNull()

        // Verify banner dismiss state is false
        val bannerStates = bannerInteractionState.getBannerInteractionStates(uid, packageName)
        assertThat(bannerStates).isNotNull()
        assertThat(bannerStates).hasSize(3)
        bannerStates!!.forEach { bannerState -> assertThat(bannerState.isDismissed).isFalse() }
    }
}
