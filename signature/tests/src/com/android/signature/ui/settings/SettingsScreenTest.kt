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

package com.android.signature.ui.settings

import android.content.Context
import android.graphics.Bitmap
import androidx.activity.compose.setContent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import com.android.signature.HiltTestActivity
import com.android.signature.R
import com.android.signature.data.Signature
import com.android.signature.data.SignatureDao
import com.android.signature.data.SignatureRepository
import com.android.signature.logging.SignatureEventLogger
import com.android.signature.test.TestUtils
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class SettingsScreenTest {
    @get:Rule(order = 0)
    val hiltRule = HiltAndroidRule(this)

    @get:Rule(order = 1)
    val composeTestRule = createComposeRule()

    private val context: Context = ApplicationProvider.getApplicationContext()
    private val testDispatcher = StandardTestDispatcher()

    private val signatureDao: SignatureDao =
        Mockito.mock(SignatureDao::class.java).apply {
            whenever(getAllSignatureIds()).thenReturn(flowOf(emptyList()))
        }

    private val eventLogger: SignatureEventLogger = Mockito.mock(SignatureEventLogger::class.java)
    private val repository: SignatureRepository = SignatureRepository(signatureDao, eventLogger)

    @Before
    fun setup() {
        hiltRule.inject()
        TestUtils.wakeUpDevice()
    }

    private fun launchActivityAndSetContent(content: @androidx.compose.runtime.Composable () -> Unit) {
        ActivityScenario.launch(HiltTestActivity::class.java).onActivity { activity ->
            activity.window.addFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
            activity.setShowWhenLocked(true)
            activity.setTurnScreenOn(true)
            activity.setContent(content = content)
        }
    }

    @Test
    fun settingsScreen_emptyList_displaysPlaceholder() =
        runTest(testDispatcher) {
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(emptyList()))
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            composeTestRule
                .onNodeWithText(context.getString(R.string.no_signatures_saved))
                .assertIsDisplayed()
        }

    @Test
    fun settingsScreen_populatedList_displaysSignatures() =
        runTest(testDispatcher) {
            val signature1 = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            val signature2 = Signature(id = "2", type = Signature.TYPE_TYPED, textData = "Sig 2")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(
                flowOf(listOf("1", "2")),
            )
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature1)
            whenever(signatureDao.getSignatureById("2")).thenReturn(signature2)
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Sig 1").assertIsDisplayed()
            composeTestRule.onNodeWithText("Sig 2").assertIsDisplayed()
        }

    @Test
    fun settingsScreen_drawnSignature_displaysImage() =
        runTest(testDispatcher) {
            // Create dummy bitmap data
            val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            val imageData = stream.toByteArray()

            val signature = Signature(id = "1", type = Signature.TYPE_DRAWN, imageData = imageData)
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            // Verify image content description is displayed
            composeTestRule
                .onNodeWithContentDescription(
                    context.getString(R.string.drawn_signature_content_description),
                ).assertIsDisplayed()
        }

    @Test
    fun settingsScreen_deleteSignature_showsDialog() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            // Click delete icon
            composeTestRule
                .onNodeWithContentDescription(
                    context.getString(R.string.delete_signature_content_description),
                ).performClick()

            // Verify dialog appears
            composeTestRule
                .onNodeWithText(context.getString(R.string.delete_signature_title))
                .assertIsDisplayed()
            composeTestRule
                .onNodeWithText(context.getString(R.string.delete_signature_message))
                .assertIsDisplayed()
        }

    @Test
    fun settingsScreen_confirmDelete_deletesSignature() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            // Click delete icon
            composeTestRule
                .onNodeWithContentDescription(
                    context.getString(R.string.delete_signature_content_description),
                ).performClick()

            // Click Delete in dialog
            composeTestRule.onNodeWithText(context.getString(R.string.delete_action)).performClick()

            // Verify delete called
            verify(signatureDao).deleteSignature(signature)

            // Verify dialog dismissed
            composeTestRule
                .onNodeWithText(context.getString(R.string.delete_signature_title))
                .assertIsNotDisplayed()
        }

    @Test
    fun settingsScreen_dismissDelete_hidesDialog() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            // Click delete icon
            composeTestRule
                .onNodeWithContentDescription(
                    context.getString(R.string.delete_signature_content_description),
                ).performClick()

            // Click Cancel in dialog
            composeTestRule.onNodeWithText(context.getString(R.string.cancel_action)).performClick()

            // Verify delete NOT called
            verify(signatureDao, Mockito.never()).deleteSignature(signature)

            // Verify dialog dismissed
            composeTestRule
                .onNodeWithText(context.getString(R.string.delete_signature_title))
                .assertIsNotDisplayed()
        }

    @Test
    fun settingsScreen_backNavigation_triggersCallback() {
        whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(emptyList()))
        val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
        val viewModel = SettingsViewModel(repository, eventLogger)
        var backClicked = false

        launchActivityAndSetContent {
            SettingsScreen(viewModel = viewModel, onNavigateUp = { backClicked = true })
        }

        composeTestRule
            .onNodeWithContentDescription(
                context.getString(R.string.back_content_description),
            ).performClick()
        assert(backClicked)
    }

    @Test
    fun settingsScreen_scrollableList() =
        runTest(testDispatcher) {
            // Create enough signatures to overflow the screen
            val signatures =
                List(20) { i ->
                    Signature(id = "$i", type = Signature.TYPE_TYPED, textData = "Signature $i")
                }
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(signatures.map { it.id }))
            signatures.forEach {
                whenever(signatureDao.getSignatureById(it.id)).thenReturn(it)
            }
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            // Verify first item is displayed
            composeTestRule.onNodeWithText("Signature 0").assertIsDisplayed()

            // Scroll to the last item using the list's test tag
            composeTestRule.onNodeWithTag("SettingsList").performScrollToNode(hasText("Signature 19"))

            // Verify last item is displayed
            composeTestRule.onNodeWithText("Signature 19").assertIsDisplayed()
        }

    @Test
    fun settingsScreen_unknownSignature_displaysErrorIndicator() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_UNKNOWN)
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger = Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SettingsViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SettingsScreen(viewModel = viewModel, onNavigateUp = {})
            }

            composeTestRule.waitForIdle()
            // Verify the error text is displayedsss
            composeTestRule.onNodeWithTag("Snackbar").assertIsDisplayed()
        }
}
