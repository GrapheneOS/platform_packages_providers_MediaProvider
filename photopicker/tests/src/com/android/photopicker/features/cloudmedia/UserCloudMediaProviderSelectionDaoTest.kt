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

package com.android.photopicker.features.cloudmedia

import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.core.database.PhotopickerDatabase
import com.google.common.truth.Truth.assertThat
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
class UserCloudMediaProviderSelectionDaoTest {

    private lateinit var database: PhotopickerDatabase
    private lateinit var dao: UserCloudMediaProviderSelectionDao

    private val testUserId = 0
    private val testAuthority1 = "com.example.authority1"
    private val testAuthority2 = "com.example.authority2"

    @Before
    fun setUp() {
        database =
            Room.inMemoryDatabaseBuilder(
                    ApplicationProvider.getApplicationContext(),
                    PhotopickerDatabase::class.java,
                )
                .build()
        dao = database.userCloudMediaProviderSelectionDao()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun getUserCloudMediaProviderSelection_returnsNullUserSelectionObjectWhenNoData() = runTest {
        val selection = dao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(selection).isNull()
    }

    @Test
    fun setUserCloudMediaProviderSelection_insertAndGet() = runTest {
        val selection =
            UserCloudMediaProviderSelection(userId = testUserId, authority = testAuthority1)
        dao.setUserCloudMediaProviderSelection(selection)

        val retrievedSelection = dao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(retrievedSelection).isNotNull()
        assertThat(retrievedSelection!!.authority).isEqualTo(testAuthority1)
    }

    @Test
    fun setUserCloudMediaProviderSelection_updateExisting() = runTest {
        val initialSelection =
            UserCloudMediaProviderSelection(userId = testUserId, authority = testAuthority1)
        dao.setUserCloudMediaProviderSelection(initialSelection)
        val selection = dao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(selection).isNotNull()
        assertThat(selection!!.authority).isEqualTo(testAuthority1)

        val updatedSelection =
            UserCloudMediaProviderSelection(userId = testUserId, authority = testAuthority2)
        dao.setUserCloudMediaProviderSelection(updatedSelection)

        val retrievedSelection = dao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(retrievedSelection).isNotNull()
        assertThat(retrievedSelection!!.authority).isEqualTo(testAuthority2)
    }

    @Test
    fun setUserCloudMediaProviderSelection_insertNullAuthority() = runTest {
        val selection = UserCloudMediaProviderSelection(userId = testUserId, authority = null)
        dao.setUserCloudMediaProviderSelection(selection)

        val retrievedSelection = dao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(retrievedSelection).isNotNull()
        assertThat(retrievedSelection!!.authority).isNull()
    }

    @Test
    fun setUserCloudMediaProviderSelection_updateToNullAuthority() = runTest {
        val initialSelection =
            UserCloudMediaProviderSelection(userId = testUserId, authority = testAuthority1)
        dao.setUserCloudMediaProviderSelection(initialSelection)

        val updatedSelection =
            UserCloudMediaProviderSelection(userId = testUserId, authority = null)
        dao.setUserCloudMediaProviderSelection(updatedSelection)

        val retrievedSelection = dao.getUserCloudMediaProviderSelection(testUserId)
        assertThat(retrievedSelection).isNotNull()
        assertThat(retrievedSelection!!.authority).isNull()
    }
}
