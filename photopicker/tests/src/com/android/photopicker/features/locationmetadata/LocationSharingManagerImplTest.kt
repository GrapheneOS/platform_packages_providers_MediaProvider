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

import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.core.database.DatabaseManagerTestImpl
import com.android.photopicker.util.test.whenever
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.verify
import org.mockito.MockitoAnnotations

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class LocationSharingManagerImplTest {

    private val uid = 12345
    private val packageName = "com.android.test.package"

    private val testDispatcher = StandardTestDispatcher()
    private val testScope = TestScope(testDispatcher)

    private lateinit var databaseManager: DatabaseManagerTestImpl
    private lateinit var locationSharingManager: LocationSharingManagerImpl

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        databaseManager = DatabaseManagerTestImpl()

        locationSharingManager =
            LocationSharingManagerImpl(
                databaseManager = databaseManager,
                backgroundDispatcher = testDispatcher,
            )
    }

    @Test
    fun testGetLocationSharingState_returnsLoadedState() =
        testScope.runTest {
            whenever(databaseManager.locationButtonDefaultState.getState(uid, packageName))
                .thenReturn(LocationButtonDefaultState(uid, packageName, true))

            val result = locationSharingManager.getLocationSharingState(uid, packageName)

            assertWithMessage("Expected location sharing state to be Loaded(true)")
                .that(result)
                .isEqualTo(LocationSharingState.Loaded(true))

            verify(databaseManager.locationButtonDefaultState).getState(uid, packageName)
        }

    @Test
    fun testGetLocationSharingState_returnsNoStateWhenNoEntry() =
        testScope.runTest {
            // Mock the DAO to return null, simulating no existing entry in the database
            whenever(databaseManager.locationButtonDefaultState.getState(uid, packageName))
                .thenReturn(null)

            val result = locationSharingManager.getLocationSharingState(uid, packageName)

            // Verify that the manager correctly bubbles up the NoState result
            assertWithMessage("Expected location sharing state to be NoState when no entry exists")
                .that(result)
                .isEqualTo(LocationSharingState.NoState)

            // Verify the database was actually queried
            verify(databaseManager.locationButtonDefaultState).getState(uid, packageName)
        }

    @Test
    fun testGetLocationSharingState_returnsCrashOnException() =
        testScope.runTest {
            whenever(databaseManager.locationButtonDefaultState.getState(uid, packageName))
                .thenThrow(RuntimeException("Database error"))

            val result = locationSharingManager.getLocationSharingState(uid, packageName)

            assertWithMessage("Expected location sharing state to be Crash on exception")
                .that(result)
                .isEqualTo(LocationSharingState.Crash)

            // Verify the database was actually queried before the exception was thrown
            verify(databaseManager.locationButtonDefaultState).getState(uid, packageName)
        }

    @Test
    fun testSetLocationSharingChoice_savesState() =
        testScope.runTest {
            val expectedState = LocationButtonDefaultState(uid, packageName, false)

            locationSharingManager.setLocationSharingChoice(uid, packageName, false)

            verify(databaseManager.locationButtonDefaultState).setState(expectedState)
        }

    @Test
    fun testSetLocationSharingChoice_catchesException() =
        testScope.runTest {
            val expectedState = LocationButtonDefaultState(uid, packageName, true)

            whenever(databaseManager.locationButtonDefaultState.setState(expectedState))
                .thenThrow(RuntimeException("Database error"))

            // This shouldn't crash since the exception is meant to be handled safely in the
            // implementation.
            locationSharingManager.setLocationSharingChoice(uid, packageName, true)

            verify(databaseManager.locationButtonDefaultState).setState(expectedState)
        }
}
