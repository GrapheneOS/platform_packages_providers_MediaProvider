/*
 * Copyright (C) 2026 The Android Open Source Project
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

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.CheckFlagsRule
import android.platform.test.flag.junit.DeviceFlagsValueProvider
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import android.test.mock.MockContentResolver
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.filters.SdkSuppress
import com.android.photopicker.R
import com.android.photopicker.core.ActivityModule
import com.android.photopicker.core.ApplicationModule
import com.android.photopicker.core.ApplicationOwned
import com.android.photopicker.core.Background
import com.android.photopicker.core.ConcurrencyModule
import com.android.photopicker.core.EmbeddedServiceModule
import com.android.photopicker.core.Main
import com.android.photopicker.core.ViewModelModule
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.android.photopicker.core.embedded.EmbeddedState
import com.android.photopicker.core.embedded.LocalEmbeddedState
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.generatePickerSessionId
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.glide.GlideTestRule
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.data.model.Media
import com.android.photopicker.features.PhotopickerFeatureBaseTest
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.tests.HiltTestActivity
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertWithMessage
import dagger.Lazy
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.testing.BindValue
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import dagger.hilt.android.testing.UninstallModules
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.Mock
import org.mockito.MockitoAnnotations

@UninstallModules(
    ActivityModule::class,
    ApplicationModule::class,
    ConcurrencyModule::class,
    EmbeddedServiceModule::class,
    ViewModelModule::class,
)
@HiltAndroidTest
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class LocationMetadataFeatureTest : PhotopickerFeatureBaseTest() {
    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)
    @get:Rule(order = 1)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)
    @get:Rule(order = 2) val glideRule = GlideTestRule()
    @get:Rule(order = 3) var setFlagsRule = SetFlagsRule()
    @get:Rule(order = 4)
    val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()

    @Module @InstallIn(SingletonComponent::class) class TestModule : PhotopickerTestModule()

    val testDispatcher = StandardTestDispatcher()
    val sessionId = generatePickerSessionId()

    val testScope: TestScope = TestScope(testDispatcher)
    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope
    @BindValue @Main val mainDispatcher: CoroutineDispatcher = testDispatcher
    @BindValue @Background val backgroundDispatcher: CoroutineDispatcher = testDispatcher
    @BindValue val viewModelScopeOverride: CoroutineScope? = testScope.backgroundScope

    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager
    @BindValue @ApplicationOwned lateinit var mockContentResolver: ContentResolver

    @Inject lateinit var mockContext: Context
    @Inject lateinit var selection: Lazy<Selection<Media>>
    @Inject lateinit var featureManager: Lazy<FeatureManager>
    @Inject override lateinit var configurationManager: Lazy<ConfigurationManager>
    @Inject lateinit var events: Lazy<Events>

    private val LOCATION_BUTTON_TEST_TAG = "location_button_test_tag"

    private lateinit var locationIncludedText: String
    private lateinit var locationNotIncludedText: String
    private lateinit var locationEnabledDesc: String
    private lateinit var locationDisabledDesc: String
    private lateinit var testLocationSharingManager: TestLocationSharingManagerImpl

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        hiltRule.inject()

        whenever(mockContext.applicationInfo) { getTestableContext().applicationInfo }
        mockContentResolver = MockContentResolver(mockContext)

        setupTestForUserMonitor(
            mockContext,
            mockUserManager,
            mockContentResolver,
            mockPackageManager,
        )

        val resources = getTestableContext().resources
        locationIncludedText = resources.getString(R.string.photopicker_location_included)
        locationNotIncludedText = resources.getString(R.string.photopicker_location_not_included)
        locationEnabledDesc = resources.getString(R.string.photopicker_location_enabled_description)
        locationDisabledDesc =
            resources.getString(R.string.photopicker_location_disabled_description)
        testLocationSharingManager = TestLocationSharingManagerImpl()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationMetadataFeature_isEnabledInActivityMode() {
        val config =
            PhotopickerConfiguration(action = MediaStore.ACTION_PICK_IMAGES, sessionId = sessionId)
        assertWithMessage("Feature should be enabled in standard Activity mode")
            .that(LocationMetadataFeature.Registration.isEnabled(config))
            .isTrue()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationMetadataFeature_isEnabledForGetContent() {
        val config =
            PhotopickerConfiguration(action = Intent.ACTION_GET_CONTENT, sessionId = sessionId)
        assertWithMessage("Feature should be enabled for GET_CONTENT")
            .that(LocationMetadataFeature.Registration.isEnabled(config))
            .isTrue()
    }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationMetadataFeature_isDisabledWhenFlagIsOff() {
        val config =
            PhotopickerConfiguration(action = MediaStore.ACTION_PICK_IMAGES, sessionId = sessionId)
        assertWithMessage("Feature must be disabled when the Flag is disabled")
            .that(LocationMetadataFeature.Registration.isEnabled(config))
            .isFalse()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationMetadataFeature_isEnabledInEmbeddedMode() {
        val config =
            PhotopickerConfiguration(
                action = "",
                runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED,
                sessionId = sessionId,
            )
        assertWithMessage("Feature should be enabled in embedded mode")
            .that(LocationMetadataFeature.Registration.isEnabled(config))
            .isTrue()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationMetadataFeature_isDisabledInPermissionMode() {
        val config =
            PhotopickerConfiguration(
                action = MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP,
                sessionId = sessionId,
                callingPackageUid = 1234,
            )
        assertWithMessage(
                "Feature must be disabled during Permission Mode / Grants Aware Selection"
            )
            .that(LocationMetadataFeature.Registration.isEnabled(config))
            .isFalse()
    }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_isVisibleInActivityMode() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )

            // Button is visible when state is NoState (or Loaded, or Crash)
            viewModel.updateLocationSharingState(LocationSharingState.NoState)

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }

            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_isNotVisible_whenStateIsUninitialized() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Set state to Uninitialized to hide the button
            viewModel.updateLocationSharingState(LocationSharingState.Uninitialized)

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }

            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_isNotVisible_whenStateIsLoading() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Set state to Loading to hide the button
            viewModel.updateLocationSharingState(LocationSharingState.Loading)

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }

            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_isVisibleInEmbeddedMode_Collapsed() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }

            // 1. Test Collapsed State
            val collapsedViewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            collapsedViewModel.updateLocationSharingState(LocationSharingState.NoState)

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                    LocalEmbeddedState provides EmbeddedState(isExpanded = false),
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = collapsedViewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_isVisibleInEmbeddedMode_Expanded() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }

            // 2. Test Expanded State
            val expandedViewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            expandedViewModel.updateLocationSharingState(LocationSharingState.NoState)

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                    LocalEmbeddedState provides EmbeddedState(isExpanded = true),
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = expandedViewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_showsEnabledIcon_whenStateIsLoadedWithTrue() =
        testScope.runTest {
            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Make visible and enabled
            viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

            composeTestRule.setContent {
                LocationButton(
                    viewModel = viewModel,
                    params =
                        object : LocationParams.WithLocationMetadata {
                            override fun onLocationButtonExpansionStateChange(
                                isExpanded: Boolean
                            ) {}
                        },
                )
            }
            composeTestRule.onNode(hasContentDescription(locationEnabledDesc)).assertIsDisplayed()
            composeTestRule.onNode(hasContentDescription(locationDisabledDesc)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_showsDisabledIcon_whenStateIsLoadedWithFalse() =
        testScope.runTest {
            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Make visible and disabled
            viewModel.updateLocationSharingState(LocationSharingState.Loaded(false))

            composeTestRule.setContent {
                LocationButton(
                    viewModel = viewModel,
                    params =
                        object : LocationParams.WithLocationMetadata {
                            override fun onLocationButtonExpansionStateChange(
                                isExpanded: Boolean
                            ) {}
                        },
                )
            }
            composeTestRule.onNode(hasContentDescription(locationDisabledDesc)).assertIsDisplayed()
            composeTestRule.onNode(hasContentDescription(locationEnabledDesc)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_showsEnabledIcon_whenStateIsNoState() =
        testScope.runTest {
            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // State is NoState (user hasn't made a choice, dialog will be blocking but button shows
            // enabled)
            viewModel.updateLocationSharingState(LocationSharingState.NoState)

            composeTestRule.setContent {
                LocationButton(
                    viewModel = viewModel,
                    params =
                        object : LocationParams.WithLocationMetadata {
                            override fun onLocationButtonExpansionStateChange(
                                isExpanded: Boolean
                            ) {}
                        },
                )
            }
            composeTestRule.onNode(hasContentDescription(locationEnabledDesc)).assertIsDisplayed()
            composeTestRule.onNode(hasContentDescription(locationDisabledDesc)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_showsEnabledIcon_whenStateIsCrash() =
        testScope.runTest {
            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // State is Crash (database failed, dialog will be blocking but button shows enabled)
            viewModel.updateLocationSharingState(LocationSharingState.Crash)

            composeTestRule.setContent {
                LocationButton(
                    viewModel = viewModel,
                    params =
                        object : LocationParams.WithLocationMetadata {
                            override fun onLocationButtonExpansionStateChange(
                                isExpanded: Boolean
                            ) {}
                        },
                )
            }
            composeTestRule.onNode(hasContentDescription(locationEnabledDesc)).assertIsDisplayed()
            composeTestRule.onNode(hasContentDescription(locationDisabledDesc)).assertDoesNotExist()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_togglesFromEnabledToDisabled_andShowsText() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Starts enabled
            viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }

            // Pause compose auto-advance to explicitly test intermediate animation states
            composeTestRule.mainClock.autoAdvance = false

            // Initial state: Text should not exist
            composeTestRule.onNode(hasText(locationNotIncludedText)).assertDoesNotExist()

            // Click to toggle to disabled
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).performClick()

            // Wait for collapsed dwell time + start of expansion
            val collapseDelay =
                LocationMetadataViewModel.COLLAPSED_STATE_POST_TOGGLE_DURATION_MS.toLong() + 50L
            advanceTimeBy(collapseDelay)
            composeTestRule.mainClock.advanceTimeBy(collapseDelay)
            composeTestRule.waitForIdle()

            // Now "location not included" text should be visibly animating in
            composeTestRule.onNode(hasText(locationNotIncludedText)).assertIsDisplayed()

            // Wait for the full EXPANDED_STATE_DWELL_MS + ANIMATION_DURATION_MS to collapse
            val totalWaitTime =
                LocationMetadataViewModel.EXPANDED_STATE_DWELL_MS.toLong() +
                    LocationMetadataViewModel.ANIMATION_DURATION_MS.toLong() +
                    100L

            advanceTimeBy(totalWaitTime)
            composeTestRule.mainClock.advanceTimeBy(totalWaitTime)
            composeTestRule.waitForIdle()

            // Text should be cleanly removed from the composition hierarchy again
            composeTestRule.onNode(hasText(locationNotIncludedText)).assertDoesNotExist()

            // Reset clock
            composeTestRule.mainClock.autoAdvance = true
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_togglesFromDisabledToEnabled_andShowsText() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Starts disabled
            viewModel.updateLocationSharingState(LocationSharingState.Loaded(false))

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }

            composeTestRule.mainClock.autoAdvance = false

            // Click to toggle back to enabled
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).performClick()

            // Wait for collapse delay to pass and expansion to start
            val collapseDelay =
                LocationMetadataViewModel.COLLAPSED_STATE_POST_TOGGLE_DURATION_MS.toLong() + 50L
            advanceTimeBy(collapseDelay)
            composeTestRule.mainClock.advanceTimeBy(collapseDelay)
            composeTestRule.waitForIdle()

            // "Location included" text should be visible during the sequence
            composeTestRule.onNode(hasText(locationIncludedText)).assertIsDisplayed()

            // Wait for sequence to complete
            val totalWaitTime =
                LocationMetadataViewModel.EXPANDED_STATE_DWELL_MS.toLong() +
                    LocationMetadataViewModel.ANIMATION_DURATION_MS.toLong() +
                    100L

            advanceTimeBy(totalWaitTime)
            composeTestRule.mainClock.advanceTimeBy(totalWaitTime)
            composeTestRule.waitForIdle()

            // Check text disappears
            composeTestRule.onNode(hasText(locationIncludedText)).assertDoesNotExist()

            composeTestRule.mainClock.autoAdvance = true
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_cannotBeToggledDuringAnimation() =
        testScope.runTest {
            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Starts enabled
            viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params =
                            object : LocationParams.WithLocationMetadata {
                                override fun onLocationButtonExpansionStateChange(
                                    isExpanded: Boolean
                                ) {}
                            },
                    )
                }
            }

            // Disable auto-advance to trap the button in the middle of its sequence lock
            composeTestRule.mainClock.autoAdvance = false

            // First click triggers the lock (isSequenceRunning = true)
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).performClick()

            // Advance time just enough to enter the sequence (1 frame)
            composeTestRule.mainClock.advanceTimeByFrame()
            composeTestRule.waitForIdle()

            // The clickable modifier should be disabled during the sequence to prevent spam
            // clicking
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).assertIsNotEnabled()

            composeTestRule.mainClock.autoAdvance = true
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
    fun testLocationButton_onClick_invokesViewModelUpdateAndExpansionCallback() =
        testScope.runTest {
            var latestExpansionState: Boolean? = null
            val mockParams =
                object : LocationParams.WithLocationMetadata {
                    override fun onLocationButtonExpansionStateChange(isExpanded: Boolean) {
                        latestExpansionState = isExpanded
                    }
                }

            val config =
                TestPhotopickerConfiguration.build { action(MediaStore.ACTION_PICK_IMAGES) }

            val viewModel =
                LocationMetadataViewModel(
                    scopeOverride = testBackgroundScope,
                    backgroundDispatcher = backgroundDispatcher,
                    configurationManager = configurationManager.get(),
                    locationSharingManager = testLocationSharingManager,
                )
            // Initialize button to visible and enabled
            viewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

            composeTestRule.setContent {
                CompositionLocalProvider(
                    LocalFeatureManager provides featureManager.get(),
                    LocalPhotopickerConfiguration provides config,
                ) {
                    LocationButton(
                        modifier = Modifier.testTag(LOCATION_BUTTON_TEST_TAG),
                        viewModel = viewModel,
                        params = mockParams,
                    )
                }
            }

            // Prevent Compose from auto-advancing virtual time through the delay
            composeTestRule.mainClock.autoAdvance = false

            // Perform click to toggle location state
            composeTestRule.onNode(hasTestTag(LOCATION_BUTTON_TEST_TAG)).performClick()
            composeTestRule.mainClock.advanceTimeByFrame() // Step forward to process the click

            // 1. Verify ViewModel update was called immediately natively checking the StateFlow
            assertWithMessage("ViewModel state should be updated to disabled")
                .that(viewModel.locationSharingState.value)
                .isEqualTo(LocationSharingState.Loaded(false))

            // 2. Verify Expansion callback is NOT called immediately (it waits for the transition
            // delay)
            assertWithMessage("Expansion callback should not be invoked before delay")
                .that(latestExpansionState)
                .isNull()

            // 3. Advance time to let the COLLAPSED_STATE_POST_TOGGLE_DURATION_MS finish
            val delayTime =
                LocationMetadataViewModel.COLLAPSED_STATE_POST_TOGGLE_DURATION_MS.toLong() + 50L
            advanceTimeBy(delayTime)
            composeTestRule.mainClock.advanceTimeBy(delayTime)
            composeTestRule.waitForIdle()

            // 4. Verify Expansion callback is successfully invoked exactly after the delay
            assertWithMessage("Expansion callback should be invoked after delay")
                .that(latestExpansionState)
                .isTrue()

            composeTestRule.mainClock.autoAdvance = true
        }
}
