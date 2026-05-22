/*
 * Copyright 2025 The Android Open Source Project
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

package com.android.photopicker.inject

import android.platform.test.annotations.DisableFlags
import android.platform.test.annotations.EnableFlags
import android.platform.test.flag.junit.SetFlagsRule
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.createSavedStateHandle
import androidx.lifecycle.viewmodel.CreationExtras
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.android.photopicker.core.embedded.EmbeddedLifecycle
import com.android.photopicker.core.embedded.LocalEmbeddedLifecycle
import com.android.photopicker.core.obtainViewModel
import com.android.photopicker.tests.HiltTestActivity
import com.android.providers.media.flags.Flags
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import javax.inject.Inject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
@HiltAndroidTest
class ObtainViewModelTest {

    @get:Rule(order = 0) val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 0)
    val composeTestRule = createAndroidComposeRule(activityClass = HiltTestActivity::class.java)

    @get:Rule(order = 1) val setFlagsRule = SetFlagsRule()

    class TestViewModel : ViewModel()

    class TestViewModelWithArgs(val handle: SavedStateHandle) : ViewModel()

    @HiltViewModel
    class TestHiltViewModel @Inject constructor(val handle: SavedStateHandle) : ViewModel()

    @Before
    fun setup() {
        hiltRule.inject()
    }

    @Test
    fun obtainViewModelForNonActivityScoped() {

        lateinit var testActivity: HiltTestActivity
        composeTestRule.activity.let { activity -> testActivity = activity }

        val testViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }

        var firstObtainedViewModel: TestViewModel? = null
        var secondObtainedViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.ACTIVITY) }
            // Different view model store owners will return different view models unless
            // same view models are requested in the function call
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalContext provides testActivity,
                LocalViewModelStoreOwner provides testViewModelStoreOwner,
                LocalLifecycleOwner provides testActivity,
                LocalSavedStateRegistryOwner provides testActivity,
            ) {
                firstObtainedViewModel = obtainViewModel()
            }

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalContext provides testActivity,
                LocalViewModelStoreOwner provides testActivity,
                LocalLifecycleOwner provides testActivity,
                LocalSavedStateRegistryOwner provides testActivity,
            ) {
                secondObtainedViewModel = obtainViewModel()
            }
        }
        assertNotNull(firstObtainedViewModel)
        assertNotNull(secondObtainedViewModel)

        assertTrue(firstObtainedViewModel != secondObtainedViewModel)
    }

    @Test
    fun obtainViewModelForActivitySessionScoped() {

        lateinit var testActivity: HiltTestActivity
        composeTestRule.activity.let { activity -> testActivity = activity }

        val testViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }

        var firstObtainedViewModel: TestViewModel? = null
        var secondObtainedViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.ACTIVITY) }
            // Different view model store owners will return same view models when requested
            // (session scope)
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalContext provides testActivity,
                LocalViewModelStoreOwner provides testViewModelStoreOwner,
                LocalLifecycleOwner provides testActivity,
                LocalSavedStateRegistryOwner provides testActivity,
            ) {
                firstObtainedViewModel = obtainViewModel(isSessionScoped = true)
            }

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalContext provides testActivity,
                LocalViewModelStoreOwner provides testActivity,
                LocalLifecycleOwner provides testActivity,
                LocalSavedStateRegistryOwner provides testActivity,
            ) {
                secondObtainedViewModel = obtainViewModel(isSessionScoped = true)
            }
        }
        assertNotNull(firstObtainedViewModel)
        assertNotNull(secondObtainedViewModel)

        assertTrue(firstObtainedViewModel == secondObtainedViewModel)
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_LATENCY_IMPROVEMENTS_PHASE_ONE)
    fun obtainViewModelForEmbeddedNonSessionScoped() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(TestViewModel::class.java)) {
                        return TestViewModel() as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        val firstViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }
        val secondViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }

        var firstObtainedViewModel: TestViewModel? = null
        var secondObtainedViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides firstViewModelStoreOwner,
            ) {
                firstObtainedViewModel = obtainViewModel(isSessionScoped = false)
            }

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides secondViewModelStoreOwner,
            ) {
                secondObtainedViewModel = obtainViewModel(isSessionScoped = false)
            }
        }
        assertNotNull(firstObtainedViewModel)
        assertNotNull(secondObtainedViewModel)
        assertTrue(firstObtainedViewModel != secondObtainedViewModel)
    }

    @Test
    @DisableFlags(Flags.FLAG_PHOTOPICKER_LATENCY_IMPROVEMENTS_PHASE_ONE)
    fun obtainViewModelForEmbeddedNonSessionScoped_flagDisabled() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(TestViewModel::class.java)) {
                        return TestViewModel() as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        val firstViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }
        val secondViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }

        var firstObtainedViewModel: TestViewModel? = null
        var secondObtainedViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides firstViewModelStoreOwner,
            ) {
                firstObtainedViewModel = obtainViewModel(isSessionScoped = false)
            }

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides secondViewModelStoreOwner,
            ) {
                secondObtainedViewModel = obtainViewModel(isSessionScoped = false)
            }
        }
        assertNotNull(firstObtainedViewModel)
        assertNotNull(secondObtainedViewModel)
        assertTrue(firstObtainedViewModel == secondObtainedViewModel)
    }

    @Test
    fun obtainViewModelForEmbeddedSessionScoped() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(TestViewModel::class.java)) {
                        return TestViewModel() as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        val testViewModelStoreOwner =
            object : ViewModelStoreOwner {
                override val viewModelStore: ViewModelStore = ViewModelStore()
            }

        var firstObtainedViewModel: TestViewModel? = null
        var secondObtainedViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides testViewModelStoreOwner,
            ) {
                firstObtainedViewModel = obtainViewModel(isSessionScoped = true)
            }

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides embeddedLifecycle,
            ) {
                secondObtainedViewModel = obtainViewModel(isSessionScoped = true)
            }
        }
        assertNotNull(firstObtainedViewModel)
        assertNotNull(secondObtainedViewModel)
        assertTrue(firstObtainedViewModel == secondObtainedViewModel)
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_LATENCY_IMPROVEMENTS_PHASE_ONE)
    fun obtainViewModelWithRealNavHostInEmbedded() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(TestViewModel::class.java)) {
                        return TestViewModel() as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        var firstViewModel: TestViewModel? = null
        var secondViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }
            val navController = rememberNavController()

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides embeddedLifecycle,
                LocalLifecycleOwner provides embeddedLifecycle,
                LocalSavedStateRegistryOwner provides embeddedLifecycle,
            ) {
                NavHost(navController = navController, startDestination = "route1") {
                    composable("route1") {
                        firstViewModel = obtainViewModel(isSessionScoped = false)
                    }
                    composable("route2") {
                        secondViewModel = obtainViewModel(isSessionScoped = false)
                    }
                }
            }

            LaunchedEffect(Unit) { navController.navigate("route2") }
        }

        composeTestRule.waitForIdle()

        assertNotNull(firstViewModel)
        assertNotNull(secondViewModel)
        assertTrue(firstViewModel != secondViewModel)
    }

    @Test
    @DisableFlags(Flags.FLAG_PHOTOPICKER_LATENCY_IMPROVEMENTS_PHASE_ONE)
    fun obtainViewModelWithRealNavHostInEmbedded_flagDisabled() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    if (modelClass.isAssignableFrom(TestViewModel::class.java)) {
                        return TestViewModel() as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        var firstViewModel: TestViewModel? = null
        var secondViewModel: TestViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }
            val navController = rememberNavController()

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides embeddedLifecycle,
                LocalLifecycleOwner provides embeddedLifecycle,
                LocalSavedStateRegistryOwner provides embeddedLifecycle,
            ) {
                NavHost(navController = navController, startDestination = "route1") {
                    composable("route1") {
                        firstViewModel = obtainViewModel(isSessionScoped = false)
                    }
                    composable("route2") {
                        secondViewModel = obtainViewModel(isSessionScoped = false)
                    }
                }
            }

            LaunchedEffect(Unit) { navController.navigate("route2") }
        }

        composeTestRule.waitForIdle()

        assertNotNull(firstViewModel)
        assertNotNull(secondViewModel)
        assertTrue(firstViewModel == secondViewModel)
    }

    @Test
    @EnableFlags(Flags.FLAG_PHOTOPICKER_LATENCY_IMPROVEMENTS_PHASE_ONE)
    fun obtainViewModelWithRealNavHostInEmbedded_hasNavArgs() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(
                    modelClass: Class<T>,
                    extras: CreationExtras,
                ): T {
                    if (modelClass.isAssignableFrom(TestViewModelWithArgs::class.java)) {
                        return TestViewModelWithArgs(extras.createSavedStateHandle()) as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }

                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return create(modelClass, CreationExtras.Empty)
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        var obtainedViewModel: TestViewModelWithArgs? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED) }
            val navController = rememberNavController()

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalEmbeddedLifecycle provides embeddedLifecycle,
                LocalViewModelStoreOwner provides embeddedLifecycle,
                LocalLifecycleOwner provides embeddedLifecycle,
                LocalSavedStateRegistryOwner provides embeddedLifecycle,
            ) {
                NavHost(navController = navController, startDestination = "route1/val1") {
                    composable("route1/{arg_key}") {
                        obtainedViewModel = obtainViewModel(isSessionScoped = false)
                    }
                }
            }
        }

        composeTestRule.waitForIdle()

        assertNotNull(obtainedViewModel)
        assertEquals("val1", obtainedViewModel!!.handle.get<String>("arg_key"))
    }

    @Test
    fun obtainViewModelForActivitySessionScoped_hasIntentExtras() {
        lateinit var testActivity: HiltTestActivity
        composeTestRule.activity.let { activity -> testActivity = activity }

        testActivity.intent.putExtra("intent_key", "intent_value")

        var obtainedViewModel: TestViewModelWithArgs? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.ACTIVITY) }
            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalContext provides testActivity,
                LocalViewModelStoreOwner provides testActivity,
            ) {
                obtainedViewModel = obtainViewModel(isSessionScoped = true)
            }
        }
        assertNotNull(obtainedViewModel)
        assertEquals("intent_value", obtainedViewModel!!.handle.get<String>("intent_key"))
    }

    @Test
    fun obtainViewModelForEmbeddedSessionScoped_throws() {
        val testFactory =
            object : ViewModelProvider.Factory {
                override fun <T : ViewModel> create(
                    modelClass: Class<T>,
                    extras: CreationExtras,
                ): T {
                    if (modelClass.isAssignableFrom(TestViewModelWithArgs::class.java)) {
                        return TestViewModelWithArgs(extras.createSavedStateHandle()) as T
                    }
                    throw IllegalArgumentException("Unknown class")
                }

                override fun <T : ViewModel> create(modelClass: Class<T>): T {
                    return create(modelClass, CreationExtras.Empty)
                }
            }
        lateinit var embeddedLifecycle: EmbeddedLifecycle
        composeTestRule.runOnUiThread { embeddedLifecycle = EmbeddedLifecycle(testFactory) }

        assertThrows(IllegalArgumentException::class.java) {
            composeTestRule.setContent {
                val configuration =
                    TestPhotopickerConfiguration.build {
                        runtimeEnv(PhotopickerRuntimeEnv.EMBEDDED)
                    }
                CompositionLocalProvider(
                    LocalPhotopickerConfiguration provides configuration,
                    LocalEmbeddedLifecycle provides embeddedLifecycle,
                    LocalViewModelStoreOwner provides embeddedLifecycle,
                ) {
                    obtainViewModel<TestViewModelWithArgs>(isSessionScoped = true)
                }
            }
        }
    }

    @Test
    fun obtainViewModelForActivityRouteScoped_hasNavArgs() {
        lateinit var testActivity: HiltTestActivity
        composeTestRule.activity.let { activity -> testActivity = activity }

        var obtainedViewModel: TestHiltViewModel? = null

        composeTestRule.setContent {
            val configuration =
                TestPhotopickerConfiguration.build { runtimeEnv(PhotopickerRuntimeEnv.ACTIVITY) }
            val navController = rememberNavController()

            CompositionLocalProvider(
                LocalPhotopickerConfiguration provides configuration,
                LocalContext provides testActivity,
            ) {
                NavHost(navController = navController, startDestination = "route1/val1") {
                    composable("route1/{arg_key}") {
                        obtainedViewModel = obtainViewModel(isSessionScoped = false)
                    }
                }
            }
        }

        composeTestRule.waitForIdle()

        assertNotNull(obtainedViewModel)
        assertEquals("val1", obtainedViewModel!!.handle.get<String>("arg_key"))
    }
}
