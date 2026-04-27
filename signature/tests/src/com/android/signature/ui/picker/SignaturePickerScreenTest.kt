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

package com.android.signature.ui.picker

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
import com.android.signature.ui.SignatureViewModel
import dagger.hilt.android.testing.HiltAndroidRule
import dagger.hilt.android.testing.HiltAndroidTest
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mockito
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@HiltAndroidTest
@RunWith(AndroidJUnit4::class)
class SignaturePickerScreenTest {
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
    fun signaturePickerScreen_populatedList_displaysSignatures() =
        runTest(testDispatcher) {
            val signature1 = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            val signature2 = Signature(id = "2", type = Signature.TYPE_TYPED, textData = "Sig 2")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(
                flowOf(listOf("1", "2")),
            )
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature1)
            whenever(signatureDao.getSignatureById("2")).thenReturn(signature2)
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Sig 1").assertIsDisplayed()
            composeTestRule.onNodeWithText("Sig 2").assertIsDisplayed()
        }

    @Test
    fun signaturePickerScreen_addNew_triggersCallback() {
        val eventLogger =
            Mockito.mock(SignatureEventLogger::class.java)
        val viewModel = SignatureViewModel(repository, eventLogger)
        var addClicked = false

        launchActivityAndSetContent {
            SignaturePickerScreen(
                viewModel = viewModel,
                onAddSignature = { addClicked = true },
                onSignatureSelected = { _, _ -> },
                onCancel = {},
            )
        }

        composeTestRule.onNodeWithText(context.getString(R.string.picker_add_new)).performClick()
        assert(addClicked)
    }

    @Test
    fun signaturePickerScreen_selectSignature_triggersCallback() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)

            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)
            var selectedSignature: Signature? = null

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { sig, _ -> selectedSignature = sig },
                    onCancel = {},
                )
            }

            composeTestRule.waitForIdle()
            composeTestRule.onNodeWithText("Sig 1").performClick()
            assert(selectedSignature == signature)
        }

    @Test
    fun signaturePickerScreen_deleteSignature_showsDialog() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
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
    fun signaturePickerScreen_confirmDelete_deletesSignature() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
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
    fun signaturePickerScreen_dismissDelete_hidesDialog() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Sig 1")
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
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
    fun signaturePickerScreen_drawnSignature_displaysImage() =
        runTest(testDispatcher) {
            // Create dummy bitmap data
            val bitmap = Bitmap.createBitmap(10, 10, Bitmap.Config.ARGB_8888)
            val stream = ByteArrayOutputStream()
            bitmap.compress(Bitmap.CompressFormat.PNG, 100, stream)
            val imageData = stream.toByteArray()

            val signature = Signature(id = "1", type = Signature.TYPE_DRAWN, imageData = imageData)
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
            }

            composeTestRule.waitForIdle()
            // Verify image content description is displayed
            composeTestRule
                .onNodeWithContentDescription(
                    context.getString(R.string.drawn_signature_content_description),
                ).assertIsDisplayed()
        }

    @Test
    fun signaturePickerScreen_scrollableList() =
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
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
            }

            composeTestRule.waitForIdle()
            // Verify first item is displayed
            composeTestRule.onNodeWithText("Signature 0").assertIsDisplayed()

            // Scroll to the last item using the list's test tag
            composeTestRule
                .onNodeWithTag("SignaturePickerList")
                .performScrollToNode(hasText("Signature 19"))

            // Verify last item is displayed
            composeTestRule.onNodeWithText("Signature 19").assertIsDisplayed()
        }

    @Test
    fun signaturePickerScreen_newSignature_scrollsToItem() =
        runTest(testDispatcher) {
            val signatures =
                List(20) { i ->
                    Signature(id = "$i", type = Signature.TYPE_TYPED, textData = "Signature $i")
                }
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(signatures.map { it.id }))
            signatures.forEach {
                whenever(signatureDao.getSignatureById(it.id)).thenReturn(it)
            }
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
            }

            composeTestRule.waitForIdle()
            // Ensure list is populated
            composeTestRule.onNodeWithText("Signature 0").assertIsDisplayed()

            // Set new signature ID to the last item
            viewModel.setNewSignatureId("19")

            // Use mainClock to advance time for animation
            composeTestRule.mainClock.autoAdvance = false
            // Advance time enough for scroll animation to complete
            composeTestRule.mainClock.advanceTimeBy(200)
            composeTestRule.mainClock.autoAdvance = true

            composeTestRule.waitForIdle()

            // Verify last item is displayed
            composeTestRule.onNodeWithText("Signature 19").assertIsDisplayed()

            // Verify ID is reset
            assertNull(viewModel.newSignatureId.value)
        }

    @Test
    fun signaturePickerScreen_unknownSignature_displaysErrorIndicator() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_UNKNOWN)
            whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val eventLogger =
                Mockito.mock(SignatureEventLogger::class.java)
            val viewModel = SignatureViewModel(repository, eventLogger)

            launchActivityAndSetContent {
                SignaturePickerScreen(
                    viewModel = viewModel,
                    onAddSignature = {},
                    onSignatureSelected = { _, _ -> },
                    onCancel = {},
                )
            }

            composeTestRule.waitForIdle()
            // Verify the error text is displayed
            composeTestRule.onNodeWithTag("Snackbar").assertIsDisplayed()
        }
}
