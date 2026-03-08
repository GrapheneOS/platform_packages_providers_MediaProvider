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
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestDeviceConfigProxyImpl
import com.android.photopicker.core.events.generatePickerSessionId
import com.google.common.truth.Truth.assertWithMessage
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith

@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class LocationMetadataViewModelTest {

    private lateinit var configurationManager: ConfigurationManager
    private lateinit var testLocationSharingManager: TestLocationSharingManagerImpl
    private val deviceConfigProxy = TestDeviceConfigProxyImpl()
    private val sessionId = generatePickerSessionId()

    @Before
    fun setup() {
        deviceConfigProxy.reset()
        testLocationSharingManager = TestLocationSharingManagerImpl()
    }

    private fun createViewModel(
        testScheduler: kotlinx.coroutines.test.TestCoroutineScheduler,
        backgroundScope: kotlinx.coroutines.CoroutineScope,
    ): LocationMetadataViewModel {
        configurationManager =
            ConfigurationManager(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                scope = backgroundScope,
                dispatcher = StandardTestDispatcher(testScheduler),
                deviceConfigProxy = deviceConfigProxy,
                sessionId = sessionId,
            )

        return LocationMetadataViewModel(
            scopeOverride = backgroundScope,
            backgroundDispatcher = StandardTestDispatcher(testScheduler),
            configurationManager = configurationManager,
            locationSharingManager = testLocationSharingManager,
        )
    }

    @Test
    fun testUpdateLocationButtonStatus_updatesState() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Initial state is Uninitialized before any background coroutines run
        assertWithMessage("Initial state should be Uninitialized")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Uninitialized)

        // Update state to true
        viewModel.updateLocationButtonStatus(true)
        assertWithMessage("State should be updated to Loaded(true)")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(true))

        // Update state to false
        viewModel.updateLocationButtonStatus(false)
        assertWithMessage("State should be updated to Loaded(false)")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(false))
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsUninitialized_doesNothing() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(LocationSharingState.Uninitialized)
        configurationManager.setCaller(
            callingPackage = "com.android.test.package",
            callingPackageUid = 12345,
            callingPackageLabel = "Test Package",
        )

        // Act
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Assert
        assertWithMessage("Should not have attempted to save to database for Uninitialized state")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsLoading_doesNothing() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(LocationSharingState.Loading)
        configurationManager.setCaller(
            callingPackage = "com.android.test.package",
            callingPackageUid = 12345,
            callingPackageLabel = "Test Package",
        )

        // Act
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Assert
        assertWithMessage("Should not have attempted to save to database for Loading state")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsNoState_doesNothing() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(LocationSharingState.NoState)
        configurationManager.setCaller(
            callingPackage = "com.android.test.package",
            callingPackageUid = 12345,
            callingPackageLabel = "Test Package",
        )

        // Act
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Assert
        assertWithMessage("Should not have attempted to save to database for NoState")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsCrash_doesNothing() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(LocationSharingState.Crash)
        configurationManager.setCaller(
            callingPackage = "com.android.test.package",
            callingPackageUid = 12345,
            callingPackageLabel = "Test Package",
        )

        // Act
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Assert
        assertWithMessage("Should not have attempted to save to database for Crash state")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenMissingCallerIdentity_handlesException() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))
        // Intentionally DO NOT set caller identity on ConfigurationManager
        // to simulate the case where checkNotNull throws an IllegalStateException

        // Act - This shouldn't crash because the ViewModel catches IllegalStateException
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Assert
        assertWithMessage("Should not have attempted to save to database due to missing caller")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_successfulWrite() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(
            LocationSharingState.Loaded(false)
        ) // User chose not to share
        configurationManager.setCaller(
            callingPackage = "com.android.test.package",
            callingPackageUid = 12345,
            callingPackageLabel = "Test Package",
        )

        // Act
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100L)

        // Assert
        assertWithMessage("Manager should have been called once")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(1)

        assertWithMessage("Should save correct uid")
            .that(testLocationSharingManager.savedUid)
            .isEqualTo(12345)

        assertWithMessage("Should save correct package name")
            .that(testLocationSharingManager.savedPackageName)
            .isEqualTo("com.android.test.package")

        assertWithMessage("Should save correct user choice")
            .that(testLocationSharingManager.savedChoice)
            .isFalse()
    }

    @Test
    fun testPersistLocationSharingChoice_databaseTimeout_handlesExceptionGracefully() = runTest {
        val viewModel = createViewModel(this.testScheduler, this.backgroundScope)

        // Arrange
        viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))
        configurationManager.setCaller(
            callingPackage = "com.android.test.package",
            callingPackageUid = 12345,
            callingPackageLabel = "Test Package",
        )

        // Instruct our fake to simulate a long database delay
        testLocationSharingManager.simulateTimeout = true

        // Act - Call the method. It has a withTimeout(...) wrapper inside.
        viewModel.persistLocationSharingChoice()

        advanceTimeBy(100L)

        // Assert
        // The method should catch the TimeoutCancellationException and not crash.
        // Because the timeout triggers, the simulated database write never completes,
        // so our fake's `invokeCount` should be 0.
        assertWithMessage("Database write timed out and should have been abandoned safely")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }
}
