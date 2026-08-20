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

package com.android.photopicker.features.edit

import android.content.ContentProvider
import android.content.ContentResolver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.ConnectivityManager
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
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.performClick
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
import com.android.photopicker.core.configuration.PhotopickerFlags
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.provideTestConfigurationFlow
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.features.Location
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.glide.GlideTestRule
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.core.selection.LocalSelection
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.data.TestPrefetchDataService
import com.android.photopicker.data.createMediaImage
import com.android.photopicker.data.createMediaVideo
import com.android.photopicker.data.model.Media
import com.android.photopicker.extensions.navigateToEdit
import com.android.photopicker.extensions.navigateToPreviewMedia
import com.android.photopicker.features.PhotopickerFeatureBaseTest
import com.android.photopicker.features.cloudmedia.CloudMediaFeature
import com.android.photopicker.features.simpleuifeature.SimpleUiFeature
import com.android.photopicker.inject.PhotopickerTestModule
import com.android.photopicker.tests.HiltTestActivity
import com.android.photopicker.util.test.MockContentProviderWrapper
import com.android.photopicker.util.test.mockSystemService
import com.android.photopicker.util.test.whenever
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertThat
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
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.MockitoAnnotations

@UninstallModules(
    ActivityModule::class,
    EmbeddedServiceModule::class,
    ApplicationModule::class,
    ConcurrencyModule::class,
    ViewModelModule::class,
)
@HiltAndroidTest
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(AndroidJUnit4::class)
@EnableFlags()
class EditFeatureTest : PhotopickerFeatureBaseTest() {

    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)
    @get:Rule(order = 1)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)
    @get:Rule(order = 2) val glideRule = GlideTestRule()
    @get:Rule(order = 3) var setFlagsRule = SetFlagsRule()
    @get:Rule(order = 4)
    val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()

    @Module @InstallIn(SingletonComponent::class) class TestModule : PhotopickerTestModule()

    val testDispatcher = StandardTestDispatcher()
    val testScope: TestScope = TestScope(testDispatcher)
    @BindValue @Main val mainScope: CoroutineScope = testScope
    @BindValue @Background var testBackgroundScope: CoroutineScope = testScope.backgroundScope
    @BindValue val viewModelScopeOverride: CoroutineScope? = testScope.backgroundScope
    @BindValue @Main val mainDispatcher: CoroutineDispatcher = testDispatcher
    @BindValue @Background val backgroundDispatcher: CoroutineDispatcher = testDispatcher

    @BindValue @ApplicationOwned lateinit var contentResolver: ContentResolver
    private lateinit var provider: MockContentProviderWrapper
    @Mock lateinit var mockContentProvider: ContentProvider
    @Mock lateinit var mockUserManager: UserManager
    @Mock lateinit var mockPackageManager: PackageManager
    @Mock lateinit var mockConnectivityManager: ConnectivityManager

    @Inject override lateinit var configurationManager: Lazy<ConfigurationManager>
    @Inject lateinit var mockContext: Context
    @Inject lateinit var selection: Lazy<Selection<Media>>
    @Inject lateinit var featureManager: Lazy<FeatureManager>
    @Inject lateinit var events: Lazy<Events>

    private val TEST_MEDIA_IMAGE = createMediaImage(1000L)
    private val TEST_MEDIA_VIDEO = createMediaVideo(1001L)

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        hiltRule.inject()
        whenever(mockContext.getApplicationInfo()) { getTestableContext().getApplicationInfo() }
        val mockContentResolver = MockContentResolver(mockContext)
        provider = MockContentProviderWrapper(mockContentProvider)
        mockContentResolver.addProvider(MockContentProviderWrapper.AUTHORITY, provider)
        contentResolver = mockContentResolver
        setupTestForUserMonitor(mockContext, mockUserManager, contentResolver, mockPackageManager)
        mockSystemService(mockContext, ConnectivityManager::class.java) { mockConnectivityManager }
        navController = createNavController()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testEditFeatureIsEnabled_withStandardConfig() {
        val testConfig =
            PhotopickerConfiguration(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                action = MediaStore.ACTION_PICK_IMAGES,
                flags = PhotopickerFlags(),
                sessionId = 1234,
            )
        val result = EditFeature.Registration.isEnabled(testConfig, emptyMap())
        assertThat(result).isTrue()
    }

    @Test
    @DisableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testEditFeatureIsDisabled_whenFlagIsDisabled() {
        val testConfig =
            PhotopickerConfiguration(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                action = MediaStore.ACTION_PICK_IMAGES,
                flags = PhotopickerFlags(),
                sessionId = 1234,
            )
        val result = EditFeature.Registration.isEnabled(testConfig, emptyMap())
        assertThat(result).isFalse()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testEditFeatureIsDisabled_whenPreviewFeatureIsDisabled() {
        // PreviewFeature is disabled in EMBEDDED runtime
        val testConfig =
            PhotopickerConfiguration(
                runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED,
                action = MediaStore.ACTION_PICK_IMAGES,
                flags = PhotopickerFlags(),
                sessionId = 1234,
            )
        val result = EditFeature.Registration.isEnabled(testConfig, emptyMap())
        assertThat(result).isFalse()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testEditFeatureIsDisabled_whenActionIsNotEligible() {
        // ACTION_USER_SELECT_IMAGES_FOR_APP (Picker Choice) is not eligible
        val testConfig =
            PhotopickerConfiguration(
                runtimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
                action = MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP,
                flags = PhotopickerFlags(),
                sessionId = 1234,
            )
        val result = EditFeature.Registration.isEnabled(testConfig, emptyMap())
        assertThat(result).isFalse()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testNavigateToEdit() = testScope.runTest {
        // Set intent to standard picker so feature is enabled
        val testIntent = Intent(MediaStore.ACTION_PICK_IMAGES)
        configurationManager.get().setIntent(testIntent)

        composeTestRule.setContent {
            callPhotopickerMain(
                navController = navController,
                featureManager = featureManager.get(),
                selection = selection.get(),
                events = events.get(),
            )
        }

        advanceTimeBy(100)

        // Start at PHOTO_GRID
        assertThat(navController.currentBackStackEntry?.destination?.route)
            .isEqualTo(PhotopickerDestinations.PHOTO_GRID.route)

        // Navigate to Edit route
        composeTestRule.runOnUiThread { navController.navigateToEdit(TEST_MEDIA_IMAGE) }
        composeTestRule.waitForIdle()

        assertThat(navController.currentBackStackEntry?.destination?.route)
            .isEqualTo(PhotopickerDestinations.EDIT_MEDIA.route)

        // Verify arguments passed via SavedStateHandle
        val passedMedia =
            navController.currentBackStackEntry
                ?.savedStateHandle
                ?.get<Media>(EditFeature.EDIT_MEDIA_KEY)
        assertThat(passedMedia).isEqualTo(TEST_MEDIA_IMAGE)
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreviewEditButton_isDisplayed_forImage() = testScope.runTest {
        val featureManager = featureManager.get()
        composeTestRule.setContent {
            CompositionLocalProvider(
                LocalFeatureManager provides featureManager,
                LocalNavController provides navController,
            ) {
                featureManager.composeLocation(
                    Location.PREVIEW_TOP_BAR_ACTIONS,
                    modifier = Modifier,
                    params =
                        object : LocationParams.WithMedia {
                            override val media = TEST_MEDIA_IMAGE
                        },
                )
            }
        }

        val label = getTestableContext().getString(R.string.photopicker_preview_edit_button)
        composeTestRule.onNode(hasText(label)).assertIsDisplayed()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreviewEditButton_isHidden_forVideo() = testScope.runTest {
        val featureManager = featureManager.get()
        composeTestRule.setContent {
            CompositionLocalProvider(LocalFeatureManager provides featureManager) {
                featureManager.composeLocation(
                    Location.PREVIEW_TOP_BAR_ACTIONS,
                    modifier = Modifier,
                    params =
                        object : LocationParams.WithMedia {
                            override val media = TEST_MEDIA_VIDEO
                        },
                )
            }
        }

        val label = getTestableContext().getString(R.string.photopicker_preview_edit_button)
        composeTestRule.onNode(hasText(label)).assertDoesNotExist()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreviewDownloadMenuItem_isDisplayed() = testScope.runTest {
        val testIntent = Intent(MediaStore.ACTION_PICK_IMAGES)
        configurationManager.get().setIntent(testIntent)

        composeTestRule.setContent {
            callPhotopickerMain(
                navController = navController,
                featureManager = featureManager.get(),
                selection = selection.get(),
                events = events.get(),
            )
        }
        advanceTimeBy(100)

        composeTestRule.runOnUiThread { navController.navigateToPreviewMedia(TEST_MEDIA_IMAGE) }

        val overflowMenuDescription =
            getTestableContext().resources.getString(R.string.photopicker_preview_overflow_menu_description)

        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            advanceTimeBy(100)
            composeTestRule
                .onAllNodes(hasContentDescription(overflowMenuDescription))
                .fetchSemanticsNodes()
                .isNotEmpty()
        }

        composeTestRule
            .onNode(hasContentDescription(overflowMenuDescription))
            .assertIsDisplayed()
            .performClick()
        composeTestRule.waitForIdle()

        val label = getTestableContext().getString(R.string.photopicker_preview_menu_download)
        composeTestRule.onNode(hasText(label)).assertIsDisplayed()
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_IMAGE_EDITING)
    fun testPreviewDownloadMenuItem_isHidden_forVideo() = testScope.runTest {
        val testIntent = Intent(MediaStore.ACTION_PICK_IMAGES)
        configurationManager.get().setIntent(testIntent)

        composeTestRule.setContent {
            callPhotopickerMain(
                navController = navController,
                featureManager = featureManager.get(),
                selection = selection.get(),
                events = events.get(),
            )
        }
        advanceTimeBy(100)

        // Navigate to preview video
        composeTestRule.runOnUiThread { navController.navigateToPreviewMedia(TEST_MEDIA_VIDEO) }
        composeTestRule.waitForIdle()

        val overflowMenuDescription =
            getTestableContext().resources.getString(R.string.photopicker_preview_overflow_menu_description)
        composeTestRule
            .onNode(hasContentDescription(overflowMenuDescription))
            .assertDoesNotExist()
    }
}
