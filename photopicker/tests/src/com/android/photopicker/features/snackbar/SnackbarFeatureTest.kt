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

package com.android.photopicker.features.snackbar

import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.UserManager
import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import android.provider.MediaStore
import android.test.mock.MockContentResolver
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.ExperimentalTestApi
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.photopicker.R
import com.android.photopicker.core.ActivityModule
import com.android.photopicker.core.ApplicationModule
import com.android.photopicker.core.ApplicationOwned
import com.android.photopicker.core.Background
import com.android.photopicker.core.ConcurrencyModule
import com.android.photopicker.core.EmbeddedServiceModule
import com.android.photopicker.core.Main
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.FeatureToken.CORE
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.glide.GlideTestRule
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.selection.LocalSelection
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
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.mockito.Mock
import org.mockito.Mockito.anyString
import org.mockito.MockitoAnnotations

@UninstallModules(
    ActivityModule::class,
    ApplicationModule::class,
    ConcurrencyModule::class,
    EmbeddedServiceModule::class,
)
@HiltAndroidTest
@OptIn(ExperimentalCoroutinesApi::class, ExperimentalTestApi::class)
class SnackbarFeatureTest : PhotopickerFeatureBaseTest() {

    /* Hilt's rule needs to come first to ensure the DI container is setup for the test. */
    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)

    @get:Rule(order = 2) val glideRule = GlideTestRule()
    @get:Rule(order = 3) val setFlagsRule = SetFlagsRule()

    /* Setup dependencies for the UninstallModules for the test class. */
    @Module @InstallIn(SingletonComponent::class) class TestModule : PhotopickerTestModule()

    val testDispatcher = StandardTestDispatcher()

    /* Overrides for ActivityModule */
    val testScope: TestScope = TestScope(testDispatcher)
    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope

    /* Overrides for the ConcurrencyModule */
    @BindValue @Main val mainDispatcher: CoroutineDispatcher = testDispatcher
    @BindValue @Background val backgroundDispatcher: CoroutineDispatcher = testDispatcher

    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager

    @BindValue @ApplicationOwned lateinit var mockContentResolver: ContentResolver

    @Inject lateinit var mockContext: Context
    @Inject lateinit var selection: Selection<Media>
    @Inject lateinit var featureManager: FeatureManager
    @Inject override lateinit var configurationManager: Lazy<ConfigurationManager>
    @Inject lateinit var events: Events

    private val TEST_MESSAGE = "This is a test message"
    private val TEST_MESSAGE_1 = "This is test message 1"
    private val TEST_MESSAGE_2 = "This is test message 2"
    private val APP_LABEL = "Test App"
    private val CALLING_PACKAGE = "com.example.test"

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        hiltRule.inject()

        whenever(mockContext.resources) { getTestableContext().resources }

        // Stub for MockContentResolver constructor
        whenever(mockContext.getApplicationInfo()) { getTestableContext().getApplicationInfo() }
        whenever(mockContext.packageManager) { mockPackageManager }
        mockContentResolver = MockContentResolver(mockContext)

        val resources = getTestableContext().resources
        whenever(mockPackageManager.getApplicationIcon(anyString())) {
            resources.getDrawable(R.drawable.android, null)
        }

        setupTestForUserMonitor(
            mockContext,
            mockUserManager,
            mockContentResolver,
            mockPackageManager,
        )
    }

    @Test
    fun testSnackbarIsAlwaysEnabled() {

        assertWithMessage("SnackbarFeature is not always enabled for action pick image")
            .that(
                SnackbarFeature.Registration.isEnabled(
                    TestPhotopickerConfiguration.build {
                        action(MediaStore.ACTION_PICK_IMAGES)
                        intent(Intent(MediaStore.ACTION_PICK_IMAGES))
                    }
                )
            )
            .isEqualTo(true)

        assertWithMessage("SnackbarFeature is not always enabled for get content")
            .that(
                SnackbarFeature.Registration.isEnabled(
                    TestPhotopickerConfiguration.build {
                        action(Intent.ACTION_GET_CONTENT)
                        intent(Intent(Intent.ACTION_GET_CONTENT))
                    }
                )
            )
            .isEqualTo(true)

        assertWithMessage("SnackbarFeature is not always enabled for user select images")
            .that(
                SnackbarFeature.Registration.isEnabled(
                    TestPhotopickerConfiguration.build {
                        action(MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP)
                        intent(Intent(MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP))
                        callingPackage(CALLING_PACKAGE)
                        callingPackageUid(1234)
                        callingPackageLabel(APP_LABEL)
                    }
                )
            )
            .isEqualTo(true)
    }

    @Test
    fun testSnackbarDisplaysOnEvent() =
        testScope.runTest {
            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE))
            advanceTimeBy(500)

            // Advance ui clock to allow fade in
            composeTestRule.mainClock.advanceTimeBy(2000L)
            composeTestRule.onNode(hasText(TEST_MESSAGE)).assertIsDisplayed()

            // Advance ui clock to allow fade out
            composeTestRule.mainClock.advanceTimeBy(10_000L)
            composeTestRule.onNode(hasText(TEST_MESSAGE)).assertIsNotDisplayed()
        }

    @Test
    fun testSnackbarDismissesOnDismissEvent() =
        testScope.runTest {
            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE))
            advanceTimeBy(500)

            // Advance ui clock to allow fade in
            composeTestRule.mainClock.advanceTimeBy(2000L)
            composeTestRule.onNode(hasText(TEST_MESSAGE)).assertIsDisplayed()

            events.dispatch(Event.DismissSnackbar(CORE.token))
            advanceTimeBy(100)

            // Advance ui clock to allow fade out
            // The default duration after which snackbar fades out is 4 seconds, that is why we
            // should advance the clock by an amount that just waits for the exit animation to
            // finish and is less than the default timeout.
            composeTestRule.mainClock.advanceTimeBy(500L)
            composeTestRule.onNode(hasText(TEST_MESSAGE)).assertIsNotDisplayed()
        }

    @Test
    fun testSnackbarReplacedOnNewMessage() =
        testScope.runTest {
            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE_1))
            advanceTimeBy(500)

            // Advance ui clock to allow fade in
            composeTestRule.mainClock.advanceTimeBy(2000L)
            composeTestRule.onNode(hasText(TEST_MESSAGE_1)).assertIsDisplayed()

            events.dispatch(Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE_2))
            advanceTimeBy(100)

            // Advance ui clock to allow fade out of first and fade in of second
            // The first one is dismissed immediately, then the second one shows up.
            composeTestRule.mainClock.advanceTimeBy(2000L)
            composeTestRule.onNode(hasText(TEST_MESSAGE_1)).assertIsNotDisplayed()
            composeTestRule.onNode(hasText(TEST_MESSAGE_2)).assertIsDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testSnackbarDismissesOnDismissEvent_withAppIcon() =
        testScope.runTest {
            setupAppIconConfig()

            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(
                Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE, isSelectionParams = true)
            )
            advanceTimeBy(500)

            assertSnackbarWithAppIcon(TEST_MESSAGE)

            events.dispatch(Event.DismissSnackbar(CORE.token))
            advanceTimeBy(100)

            // Advance ui clock to allow fade out
            composeTestRule.mainClock.advanceTimeBy(500L)
            composeTestRule.onNode(hasText(TEST_MESSAGE)).assertIsNotDisplayed()
            composeTestRule
                .onNode(hasContentDescription(APP_LABEL), useUnmergedTree = true)
                .assertIsNotDisplayed()
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testSnackbarReplacedOnNewMessage_withAppIcon() =
        testScope.runTest {
            setupAppIconConfig()

            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(
                Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE_1, isSelectionParams = true)
            )
            advanceTimeBy(500)

            assertSnackbarWithAppIcon(TEST_MESSAGE_1)

            events.dispatch(
                Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE_2, isSelectionParams = true)
            )
            advanceTimeBy(100)

            // Advance ui clock to allow fade out of first and fade in of second
            composeTestRule.mainClock.advanceTimeBy(2000L)
            composeTestRule.onNode(hasText(TEST_MESSAGE_1)).assertIsNotDisplayed()

            assertSnackbarWithAppIcon(TEST_MESSAGE_2)
        }

    @Test
    @EnableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testSnackbar_withAppIcon_flagEnabled() =
        testScope.runTest {
            setupAppIconConfig()

            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(
                Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE, isSelectionParams = true)
            )
            advanceTimeBy(500)

            assertSnackbarWithAppIcon(TEST_MESSAGE)
        }

    @Test
    @DisableFlags(Flags.FLAG_ENABLE_SELECTION_PARAMS_FOLLOW_UPS)
    fun testSnackbar_noAppIcon_flagDisabled() =
        testScope.runTest {
            setupAppIconConfig()

            composeTestRule.setContent { SnackbarTestContent() }

            // Advance the UI clock manually to control for the fade animations on the snackbar.
            composeTestRule.mainClock.autoAdvance = false

            events.dispatch(
                Event.ShowSnackbarMessage(CORE.token, TEST_MESSAGE, isSelectionParams = true)
            )
            advanceTimeBy(500)

            composeTestRule.mainClock.advanceTimeBy(2000L)

            // The snackbar should be displayed
            composeTestRule.onNode(hasText(TEST_MESSAGE)).assertIsDisplayed()

            // Wait for background icon loading to finish
            // Although there should be no background task when flag is disabled
            advanceUntilIdle()
            // Advance UI clock to trigger recomposition after icon is loaded
            composeTestRule.mainClock.advanceTimeBy(100L)

            // Verification of the icon presence using the app label as content description
            composeTestRule
                .onNode(hasContentDescription(APP_LABEL), useUnmergedTree = true)
                .assertIsNotDisplayed()
        }

    /** Helper to set up the snackbar UI with required dependencies and mocks. */
    @Composable
    private fun SnackbarTestContent() {
        val config by configurationManager.get().configuration.collectAsStateWithLifecycle()
        CompositionLocalProvider(
            LocalFeatureManager provides featureManager,
            LocalSelection provides selection,
            LocalEvents provides events,
            LocalNavController provides createNavController(),
            LocalPhotopickerConfiguration provides config,
            LocalContext provides mockContext,
        ) {
            Snackbar(modifier = Modifier, backgroundDispatcher = testDispatcher)
        }
    }

    /** Asserts that a snackbar with the given message and app icon (via app label) is displayed. */
    private fun TestScope.assertSnackbarWithAppIcon(message: String, appLabel: String = APP_LABEL) {
        composeTestRule.mainClock.advanceTimeBy(2000L)

        // The snackbar should be displayed
        composeTestRule.onNode(hasContentDescription(message)).assertIsDisplayed()

        // Wait for background icon loading to finish
        advanceUntilIdle()
        // Advance UI clock to trigger recomposition after icon is loaded
        composeTestRule.mainClock.advanceTimeBy(100L)

        // Verification of the icon presence using the app label as content description
        composeTestRule
            .onNode(hasContentDescription(appLabel), useUnmergedTree = true)
            .assertIsDisplayed()
    }

    /** Helper to set up the photo picker configuration. */
    private fun setupAppIconConfig() {
        configurationManager.get().setCaller(CALLING_PACKAGE, 1234, APP_LABEL)
        configurationManager.get().setIntent(Intent(MediaStore.ACTION_PICK_IMAGES))
    }
}
