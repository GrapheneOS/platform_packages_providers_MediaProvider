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

import android.content.ContentResolver
import android.content.Intent
import android.content.pm.PackageManager
import android.os.UserManager
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.CheckFlagsRule
import android.platform.test.flag.junit.DeviceFlagsValueProvider
import android.platform.test.flag.junit.SetFlagsRule
import android.test.mock.MockContentResolver
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.click
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performTouchInput
import androidx.test.ext.junit.runners.AndroidJUnit4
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
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.features.FeatureToken
import com.android.photopicker.core.theme.PhotopickerTheme
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.tests.HiltTestActivity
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
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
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
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
@RunWith(AndroidJUnit4::class)
@EnableFlags(Flags.FLAG_ENABLE_PHOTOPICKER_LOCATION_METADATA)
class LocationConsentDialogOverlayTest {

    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1) val composeTestRule = createAndroidComposeRule<HiltTestActivity>()

    @get:Rule(order = 2) var setFlagsRule = SetFlagsRule()

    @get:Rule(order = 3)
    val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()

    @Module @InstallIn(SingletonComponent::class) class TestModule : PhotopickerTestModule()

    val testDispatcher = StandardTestDispatcher()
    val testScope = TestScope(testDispatcher)

    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope
    @BindValue val viewModelScopeOverride: CoroutineScope? = testScope.backgroundScope
    @BindValue @Main val mainDispatcher: CoroutineDispatcher = testDispatcher
    @BindValue @Background val backgroundDispatcher: CoroutineDispatcher = testDispatcher

    @BindValue @ApplicationOwned val contentResolver: ContentResolver = MockContentResolver()
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager
    @Mock lateinit var mockLocationSharingManager: LocationSharingManager

    @Inject lateinit var configurationManager: Lazy<ConfigurationManager>
    @Inject lateinit var events: Lazy<Events>

    private lateinit var locationMetadataViewModel: LocationMetadataViewModel

    private val TEST_TAG_DIALOG_OVERLAY = "location_consent_dialog_overlay"
    private val TEST_UID = 1234
    private val APP_NAME = "TestApp"

    private val textHeading: String
        get() =
            composeTestRule.activity.getString(R.string.photopicker_location_consent_dialog_heading)

    private val textBody: String
        get() =
            composeTestRule.activity.getString(
                R.string.photopicker_location_consent_request_desc,
                APP_NAME,
            )

    private val textInclude: String
        get() = composeTestRule.activity.getString(R.string.photopicker_location_include)

    private val textDontInclude: String
        get() = composeTestRule.activity.getString(R.string.photopicker_location_dont_include)

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        hiltRule.inject()

        locationMetadataViewModel =
            LocationMetadataViewModel(
                scopeOverride = viewModelScopeOverride,
                backgroundDispatcher = backgroundDispatcher,
                configurationManager = configurationManager.get(),
                locationSharingManager = mockLocationSharingManager,
            )
    }

    private fun setContentWithLocals(
        isEmbedded: Boolean = false,
        isExpanded: Boolean = true,
        content: @Composable () -> Unit = {
            LocationConsentDialogOverlay(
                viewModel = locationMetadataViewModel,
                modifier = Modifier.testTag(TEST_TAG_DIALOG_OVERLAY),
            )
        },
    ) {
        val photopickerConfiguration: PhotopickerConfiguration =
            TestPhotopickerConfiguration.build {
                action("TEST_ACTION")
                intent(Intent("TEST_ACTION"))
                runtimeEnv(
                    if (isEmbedded) PhotopickerRuntimeEnv.EMBEDDED
                    else PhotopickerRuntimeEnv.ACTIVITY
                )
                callingPackageLabel(APP_NAME)
                sessionId(configurationManager.get().configuration.value.sessionId)
                callingPackageUid(TEST_UID)
            }

        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides photopickerConfiguration,
                LocalEmbeddedState provides
                    if (isEmbedded) EmbeddedState(isExpanded = isExpanded) else null,
                LocalEvents provides events.get(),
            ) {
                PhotopickerTheme(isDarkTheme = false, config = photopickerConfiguration) {
                    content()
                }
            }
        }

        composeTestRule.waitForIdle()
    }

    @Test
    fun testDialogNotVisible_whenStateIsUninitialized() = runTest {
        // Given: locationSharingState as Uninitialized
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.Uninitialized)

        setContentWithLocals()

        // Then: The dialog overlay should not exist
        composeTestRule.onNodeWithTag(TEST_TAG_DIALOG_OVERLAY).assertDoesNotExist()
    }

    @Test
    fun testDialogNotVisible_whenStateIsLoading() = runTest {
        // Given: locationSharingState as Loading
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.Loading)

        setContentWithLocals()

        // Then: The dialog overlay should not exist
        composeTestRule.onNodeWithTag(TEST_TAG_DIALOG_OVERLAY).assertDoesNotExist()
    }

    @Test
    fun testDialogNotVisible_whenStateIsLoadedWithTrue() = runTest {
        // Given: locationSharingState is Loaded(true)
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.Loaded(true))

        setContentWithLocals()

        // Then: The dialog should not be visible
        composeTestRule.onNodeWithTag(TEST_TAG_DIALOG_OVERLAY).assertDoesNotExist()
    }

    @Test
    fun testDialogNotVisible_whenStateIsLoadedWithFalse() = runTest {
        // Given: locationSharingState is Loaded(false)
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.Loaded(false))

        setContentWithLocals()

        // Then: The dialog should not be visible
        composeTestRule.onNodeWithTag(TEST_TAG_DIALOG_OVERLAY).assertDoesNotExist()
    }

    @Test
    fun testDialogVisible_whenStateIsNoState() =
        testScope.runTest {
            val eventDispatches = mutableListOf<Event>()
            backgroundScope.launch { events.get().flow.toList(eventDispatches) }
            runCurrent()

            // Given: locationSharingState is NoState
            locationMetadataViewModel.updateLocationSharingState(LocationSharingState.NoState)

            setContentWithLocals()

            // Then: The dialog is visible and its texts are displayed correctly
            composeTestRule.onNodeWithTag(TEST_TAG_DIALOG_OVERLAY).assertIsDisplayed()
            composeTestRule.onNodeWithText(textHeading).assertIsDisplayed()
            composeTestRule.onNodeWithText(textBody).assertIsDisplayed()

            composeTestRule.waitForIdle()
            advanceTimeBy(100)

            val expectedEvent =
                Event.LogPhotopickerUIEvent(
                    dispatcherToken = FeatureToken.LOCATION_METADATA.token,
                    sessionId = configurationManager.get().configuration.value.sessionId,
                    packageUid = TEST_UID,
                    uiEvent = Telemetry.UiEvent.LOCATION_CONSENT_DIALOG_SHOWN,
                )
            assertWithMessage("Expected LOCATION_CONSENT_DIALOG_SHOWN event to be dispatched")
                .that(eventDispatches)
                .contains(expectedEvent)
        }

    @Test
    fun testDialogVisible_whenStateIsCrash() = runTest {
        // Given: locationSharingState is Crash
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.Crash)

        setContentWithLocals()

        // Then: The dialog is visible and its texts are displayed correctly
        composeTestRule.onNodeWithTag(TEST_TAG_DIALOG_OVERLAY).assertIsDisplayed()
        composeTestRule.onNodeWithText(textHeading).assertIsDisplayed()
        composeTestRule.onNodeWithText(textBody).assertIsDisplayed()
    }

    @Test
    fun testClickIncludeLocation_updatesStateToLoadedTrue() =
        testScope.runTest {
            val eventDispatches = mutableListOf<Event>()
            backgroundScope.launch { events.get().flow.toList(eventDispatches) }
            runCurrent()

            // Given: Dialog is visible with locationSharingState is NoState
            locationMetadataViewModel.updateLocationSharingState(LocationSharingState.NoState)

            setContentWithLocals()

            // When: User clicks "Include location"
            composeTestRule.onNodeWithText(textInclude).performClick()
            composeTestRule.waitForIdle()

            // Then: Assert the state inside the ViewModel changed to TRUE
            val currentState = locationMetadataViewModel.locationSharingState.value

            assertWithMessage(
                    "Expected location status to update to Loaded(true) after clicking 'Include location'"
                )
                .that(currentState)
                .isEqualTo(LocationSharingState.Loaded(true))

            advanceTimeBy(100)
            val expectedEvent =
                Event.LogPhotopickerUIEvent(
                    dispatcherToken = FeatureToken.LOCATION_METADATA.token,
                    sessionId = configurationManager.get().configuration.value.sessionId,
                    packageUid = TEST_UID,
                    uiEvent = Telemetry.UiEvent.LOCATION_CONSENT_DIALOG_ALLOWED,
                )
            assertWithMessage("Expected LOCATION_CONSENT_DIALOG_ALLOWED event to be dispatched")
                .that(eventDispatches)
                .contains(expectedEvent)
        }

    @Test
    fun testClickDontInclude_updatesStateToLoadedFalse() =
        testScope.runTest {
            val eventDispatches = mutableListOf<Event>()
            backgroundScope.launch { events.get().flow.toList(eventDispatches) }
            runCurrent()

            // Given: Dialog is visible with locationSharingState is NoState
            locationMetadataViewModel.updateLocationSharingState(LocationSharingState.NoState)

            setContentWithLocals()

            // When: User clicks "Don't include"
            composeTestRule.onNodeWithText(textDontInclude).performClick()
            composeTestRule.waitForIdle()

            // Then: Assert the state inside the ViewModel changed to Loaded(false)
            val currentState = locationMetadataViewModel.locationSharingState.value
            assertWithMessage(
                    "Expected location status to update to Loaded(false) after clicking 'Don't include'"
                )
                .that(currentState)
                .isEqualTo(LocationSharingState.Loaded(false))

            advanceTimeBy(100)
            val expectedEvent =
                Event.LogPhotopickerUIEvent(
                    dispatcherToken = FeatureToken.LOCATION_METADATA.token,
                    sessionId = configurationManager.get().configuration.value.sessionId,
                    packageUid = TEST_UID,
                    uiEvent = Telemetry.UiEvent.LOCATION_CONSENT_DIALOG_DECLINED,
                )
            assertWithMessage("Expected LOCATION_CONSENT_DIALOG_DECLINED event to be dispatched")
                .that(eventDispatches)
                .contains(expectedEvent)
        }

    @Test
    fun testHeadingHidden_inEmbeddedCollapsedMode() = runTest {
        // Given: Dialog is visible with locationSharingState is NoState
        // in EMBEDDED COLLAPSED mode
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.NoState)

        setContentWithLocals(isEmbedded = true, isExpanded = false)

        // Then: The heading should be hidden to save space
        composeTestRule.onNodeWithText(textHeading).assertDoesNotExist()

        // But the rest of the dialog should still exist
        composeTestRule.onNodeWithText(textBody).assertIsDisplayed()
    }

    @Test
    fun testHeadingVisible_inEmbeddedExpandedMode() = runTest {
        // Given: Dialog is visible with locationSharingState is NoState
        // in EMBEDDED EXPANDED mode
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.NoState)

        setContentWithLocals(isEmbedded = true, isExpanded = true)

        // Then: The heading should be fully visible
        composeTestRule.onNodeWithText(textHeading).assertIsDisplayed()
    }

    @Test
    fun testDialogScrim_blocksInteractionsWithBackground() = runTest {
        // Given: locationSharingState is Loading
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.Loading)
        var backgroundClicked = false

        setContentWithLocals {
            Box(modifier = Modifier.fillMaxSize()) {
                // Fake background element
                Button(
                    onClick = { backgroundClicked = true },
                    modifier = Modifier.testTag("background_button"),
                ) {
                    Text("Background Item")
                }

                // The overlay sitting on top
                LocationConsentDialogOverlay(
                    viewModel = locationMetadataViewModel,
                    modifier = Modifier.testTag(TEST_TAG_DIALOG_OVERLAY),
                )
            }
        }

        // Verify background IS clickable when dialog is hidden
        composeTestRule.onNodeWithTag("background_button").performTouchInput { click(center) }
        composeTestRule.waitForIdle()
        assertWithMessage("Expected background to be clickable when dialog is hidden")
            .that(backgroundClicked)
            .isTrue()

        // Reset tracker
        backgroundClicked = false

        // Trigger the dialog to become VISIBLE
        // Update locationSharingState to NoState
        locationMetadataViewModel.updateLocationSharingState(LocationSharingState.NoState)
        composeTestRule.waitForIdle()

        // Verify background is NOT clickable when dialog is visible
        composeTestRule.onNodeWithTag("background_button").performTouchInput { click(center) }
        composeTestRule.waitForIdle()
        assertWithMessage("Expected background interactions to be blocked by the dialog scrim")
            .that(backgroundClicked)
            .isFalse()
    }
}
