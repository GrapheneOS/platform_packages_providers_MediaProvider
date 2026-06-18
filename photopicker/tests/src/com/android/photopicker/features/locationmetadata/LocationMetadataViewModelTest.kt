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
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestDeviceConfigProxyImpl
import com.android.photopicker.core.database.DatabaseManagerTestImpl
import com.android.photopicker.core.events.generatePickerSessionId
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertWithMessage
import kotlin.coroutines.ContinuationInterceptor
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.MockitoAnnotations

/**
 * Unit tests for the [LocationMetadataViewModel].
 *
 * This test suite verifies the ViewModel's initialization logic, ensuring that the database is
 * appropriately queried based on the caller's configuration (Target SDK, Intent Action, and
 * Metadata Request). It also verifies the persistence of user choices and proper error handling.
 */
@SmallTest
@RunWith(AndroidJUnit4::class)
@OptIn(ExperimentalCoroutinesApi::class)
class LocationMetadataViewModelTest {

    @get:Rule val setFlagsRule = SetFlagsRule()

    private lateinit var configurationManager: ConfigurationManager
    private val deviceConfigProxy = TestDeviceConfigProxyImpl()
    private val sessionId = generatePickerSessionId()
    private val testPackageName = "com.android.test.package"
    private val testUid = 12345
    private val testLabel = "Test Package"

    private lateinit var databaseManager: DatabaseManagerTestImpl
    private lateinit var locationSharingManager: LocationSharingManagerImpl
    private lateinit var testLocationSharingManager: TestLocationSharingManagerImpl

    @Before
    fun setup() {
        deviceConfigProxy.reset()
        MockitoAnnotations.openMocks(this)
        databaseManager = DatabaseManagerTestImpl()
        testLocationSharingManager = TestLocationSharingManagerImpl()
    }

    /**
     * Helper method to construct the [LocationMetadataViewModel]
     *
     * @param testScope The test scope provided by [runTest].
     * @param runtimeEnv The [PhotopickerRuntimeEnv] to simulate (e.g., ACTIVITY or EMBEDDED).
     * @param managerOverride An optional [LocationSharingManager] mock to override the default
     *   database integration.
     * @param setupConfig A lambda to configure the [ConfigurationManager] before ViewModel
     *   initialization.
     */
    private fun createViewModelWithConfig(
        testScope: TestScope,
        runtimeEnv: PhotopickerRuntimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
        managerOverride: LocationSharingManager? = null,
        setupConfig: (ConfigurationManager) -> Unit,
    ): LocationMetadataViewModel {
        val testDispatcher =
            testScope.coroutineContext[ContinuationInterceptor] as CoroutineDispatcher

        locationSharingManager =
            LocationSharingManagerImpl(
                databaseManager = databaseManager,
                backgroundDispatcher = testDispatcher,
            )

        val activeManager = managerOverride ?: locationSharingManager

        configurationManager =
            ConfigurationManager(
                runtimeEnv = runtimeEnv,
                scope = testScope.backgroundScope,
                dispatcher = testDispatcher,
                deviceConfigProxy = deviceConfigProxy,
                sessionId = sessionId,
            )

        // Configuration must be fully set before ViewModel instantiation,
        // as the ViewModel's init block immediately reads the configuration state.
        setupConfig(configurationManager)

        return LocationMetadataViewModel(
            scopeOverride = testScope.backgroundScope,
            backgroundDispatcher = testDispatcher,
            configurationManager = configurationManager,
            locationSharingManager = activeManager,
        )
    }

    @Test
    fun testUpdateLocationButtonStatus_updatesState() = runTest {
        val viewModel = createViewModelWithConfig(this) {}

        assertWithMessage("Initial state should be Uninitialized")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Uninitialized)

        viewModel.updateLocationButtonStatus(true)
        assertWithMessage("State should be updated to Loaded(true)")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(true))

        viewModel.updateLocationButtonStatus(false)
        assertWithMessage("State should be updated to Loaded(false)")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(false))
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsUninitialized_doesNothing() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.Uninitialized)

        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        assertWithMessage("Should not have attempted to save to database for Uninitialized state")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsLoading_doesNothing() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.Loading)

        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        assertWithMessage("Should not have attempted to save to database for Loading state")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsNoState_doesNothing() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.NoState)

        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        assertWithMessage("Should not have attempted to save to database for NoState")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenStateIsCrash_doesNothing() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.Crash)

        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        assertWithMessage("Should not have attempted to save to database for Crash state")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_whenMissingCallerIdentity_handlesException() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                // Intentionally DO NOT set caller identity correctly (null UID)
                config.setCaller(testPackageName, null, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

        // This shouldn't crash because the ViewModel catches IllegalStateException
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        assertWithMessage("Should not have attempted to save to database due to missing caller")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_successfulWrite() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.Loaded(false))

        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        assertWithMessage("Manager should have been called once")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(1)

        assertWithMessage("Should save correct uid")
            .that(testLocationSharingManager.savedUid)
            .isEqualTo(testUid)

        assertWithMessage("Should save correct package name")
            .that(testLocationSharingManager.savedPackageName)
            .isEqualTo(testPackageName)

        assertWithMessage("Should save correct user choice")
            .that(testLocationSharingManager.savedChoice)
            .isFalse()
    }

    @Test
    fun testPersistLocationSharingChoice_databaseTimeout_handlesExceptionGracefully() = runTest {
        testLocationSharingManager.simulateTimeout = true

        val viewModel =
            createViewModelWithConfig(
                testScope = this,
                managerOverride = testLocationSharingManager,
            ) { config ->
                config.setCaller(testPackageName, testUid, testLabel)
            }
        viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

        // Call the method. It has a withTimeout(...) wrapper inside.
        viewModel.persistLocationSharingChoice()

        advanceTimeBy(LocationMetadataViewModel.DB_WRITE_TIMEOUT_MS + 100L)

        // The method should catch the TimeoutCancellationException and not crash.
        // Because the timeout triggers, the simulated database write never completes,
        // so our fake's `invokeCount` should be 0.
        assertWithMessage("Database write should time out and should have been abandoned safely")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(0)
    }

    @Test
    fun testPersistLocationSharingChoice_skipsRedundantWrite_afterSuccessfulWrite() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }

        // 1. User toggles the location button to TRUE
        viewModel.updateLocationButtonStatus(true)

        // 2. Perform the first save
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Verify the first write succeeded and saved the correct value
        assertWithMessage("First save should write to the database")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(1)
        assertWithMessage("First save should have recorded TRUE")
            .that(testLocationSharingManager.savedChoice)
            .isTrue()

        // 3. Try to persist again without changing the state (e.g. user goes to home screen again)
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Verify the second write was skipped because the internal tracker was updated
        assertWithMessage("Second save should be skipped because the state hasn't changed")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(1) // Still 1
        assertWithMessage("The saved choice should remain TRUE")
            .that(testLocationSharingManager.savedChoice)
            .isTrue()
    }

    @Test
    fun testPersistLocationSharingChoice_writesAgain_ifStateChanges() = runTest {
        val viewModel =
            createViewModelWithConfig(this, managerOverride = testLocationSharingManager) { config
                ->
                config.setCaller(testPackageName, testUid, testLabel)
            }

        // 1. User sets the initial state to TRUE
        viewModel.updateLocationButtonStatus(true)
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Verify the first write succeeded and saved the correct value
        assertWithMessage("First save should write to the database")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(1)
        assertWithMessage("First save should have recorded TRUE")
            .that(testLocationSharingManager.savedChoice)
            .isTrue()

        // 2. User changes their mind and toggles the button back to FALSE
        viewModel.updateLocationButtonStatus(false)

        // 3. Persist again
        viewModel.persistLocationSharingChoice()
        advanceTimeBy(100)

        // Verify the second write occurred because the state was different
        assertWithMessage("Second save should write to the database because state changed")
            .that(testLocationSharingManager.invokeCount)
            .isEqualTo(2)
        assertWithMessage("Second save should have recorded the new choice FALSE")
            .that(testLocationSharingManager.savedChoice)
            .isFalse()
    }

    // --- ACTION_PICK_IMAGES ---

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testDatabaseIsNotQueried_whenActionPickImages_locationMetadataNotRequested() = runTest {
        val viewModel =
            createViewModelWithConfig(this) { config ->
                val intent = Intent(MediaStore.ACTION_PICK_IMAGES)
                config.setIntent(intent)
                config.setCaller("pkg", 123, "label")
            }
        advanceTimeBy(100)

        verifyNoInteractions(databaseManager.locationButtonDefaultState)
        assertWithMessage("State should remain Uninitialized because location was not requested")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Uninitialized)
    }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testDatabaseIsQueried_whenActionPickImages_locationMetadataRequested_validCaller() =
        runTest {
            whenever(databaseManager.locationButtonDefaultState.getState(testUid, testPackageName))
                .thenReturn(LocationButtonDefaultState(testUid, testPackageName, true))

            val viewModel =
                createViewModelWithConfig(this) { config ->
                    val intent =
                        Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                            putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                        }
                    config.setIntent(intent)
                    config.setCaller(testPackageName, testUid, testLabel)
                }
            advanceTimeBy(100)

            verify(databaseManager.locationButtonDefaultState).getState(testUid, testPackageName)
            assertWithMessage("State should resolve to Loaded(true)")
                .that(viewModel.locationSharingState.value)
                .isEqualTo(LocationSharingState.Loaded(true))
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testStateIsCrash_databaseIsNotQueried_whenActionPickImages_locationMetadataRequested_missingCallerUid() =
        runTest {
            val viewModel =
                createViewModelWithConfig(this) { config ->
                    val intent =
                        Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                            putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                        }
                    config.setIntent(intent)
                    // Missing UID
                    config.setCaller(testPackageName, null, "label")
                }
            advanceTimeBy(100)

            verifyNoInteractions(databaseManager.locationButtonDefaultState)
            assertWithMessage("State should be Crash due to missing caller UID")
                .that(viewModel.locationSharingState.value)
                .isEqualTo(LocationSharingState.Crash)
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testStateIsCrash_whenDatabaseThrowsException_actionPickImages() = runTest {
        // Mock the database to throw an exception when queried
        whenever(databaseManager.locationButtonDefaultState.getState(testUid, testPackageName))
            .thenThrow(RuntimeException("Simulated database error"))

        val viewModel =
            createViewModelWithConfig(this) { config ->
                val intent =
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    }
                config.setIntent(intent)
                config.setCaller(testPackageName, testUid, testLabel)
            }
        advanceTimeBy(100)

        // Verify the database was indeed queried
        verify(databaseManager.locationButtonDefaultState).getState(testUid, testPackageName)

        // Verify state resolves to Crash due to the handled exception
        assertWithMessage("State should be Crash due to database exception")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Crash)
    }

    // --- EMBEDDED MODE ---

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testDatabaseIsQueried_whenEmbeddedMode_locationMetadataRequested_validCaller() = runTest {
        whenever(databaseManager.locationButtonDefaultState.getState(testUid, testPackageName))
            .thenReturn(LocationButtonDefaultState(testUid, testPackageName, false))

        val viewModel =
            createViewModelWithConfig(this, runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED) { config ->
                val featureInfo =
                    android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo.Builder()
                        .setRequestLocationMetadata(true)
                        .build()

                config.setEmbeddedPhotopickerFeatureInfo(featureInfo)
                config.setCaller(testPackageName, testUid, "label")
            }
        advanceTimeBy(100)

        verify(databaseManager.locationButtonDefaultState).getState(testUid, testPackageName)
        assertWithMessage("State should resolve to Loaded(false) for Embedded Mode")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(false))
    }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testDatabaseIsNotQueried_whenEmbeddedMode_locationMetadataNotRequested() = runTest {
        val viewModel =
            createViewModelWithConfig(this, runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED) { config ->
                val featureInfo =
                    android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo.Builder().build()

                config.setEmbeddedPhotopickerFeatureInfo(featureInfo)
                config.setCaller("pkg", 123, "label")
            }
        advanceTimeBy(100)

        verifyNoInteractions(databaseManager.locationButtonDefaultState)
        assertWithMessage(
                "State should remain Uninitialized because location was not requested in Embedded mode"
            )
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Uninitialized)
    }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testStateIsCrash_databaseIsNotQueried_whenEmbeddedMode_locationMetadataRequested_missingCallerUid() =
        runTest {
            val viewModel =
                createViewModelWithConfig(this, runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED) {
                    config ->
                    val featureInfo =
                        android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo.Builder()
                            .setRequestLocationMetadata(true)
                            .build()

                    config.setEmbeddedPhotopickerFeatureInfo(featureInfo)
                    // Intentionally set missing caller identity (null UID)
                    config.setCaller(testPackageName, null, "label")
                }
            advanceTimeBy(100)

            // Verify database was NOT queried because checkNotNull threw an exception
            verifyNoInteractions(databaseManager.locationButtonDefaultState)

            // Verify state is Crash
            assertWithMessage("State should be Crash due to missing caller UID")
                .that(viewModel.locationSharingState.value)
                .isEqualTo(LocationSharingState.Crash)
        }

    @Test
    @EnableFlags(
        Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA,
        Flags.FLAG_ENABLE_PICKER_LOCATION_METADATA_API,
    )
    fun testLocationSharingInitialState_doesNotChangeWhenButtonToggled() = runTest {
        whenever(databaseManager.locationButtonDefaultState.getState(testUid, testPackageName))
            .thenReturn(LocationButtonDefaultState(testUid, testPackageName, true))

        val viewModel =
            createViewModelWithConfig(this) { config ->
                val intent =
                    Intent(MediaStore.ACTION_PICK_IMAGES).apply {
                        putExtra(MediaStore.EXTRA_REQUEST_LOCATION_METADATA_ACCESS, true)
                    }
                config.setIntent(intent)
                config.setCaller(testPackageName, testUid, testLabel)
            }
        advanceTimeBy(100)

        assertWithMessage("Initial state should resolve to Loaded(true)")
            .that(viewModel.locationSharingInitialState.value)
            .isEqualTo(LocationSharingState.Loaded(true))
        assertWithMessage("Current state should resolve to Loaded(true)")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(true))

        // Toggle the button (simulating user clicking to disable sharing)
        viewModel.updateLocationButtonStatus(false)

        assertWithMessage("Initial state should REMAIN Loaded(true)")
            .that(viewModel.locationSharingInitialState.value)
            .isEqualTo(LocationSharingState.Loaded(true))
        assertWithMessage("Current state should update to Loaded(false)")
            .that(viewModel.locationSharingState.value)
            .isEqualTo(LocationSharingState.Loaded(false))
    }
}
