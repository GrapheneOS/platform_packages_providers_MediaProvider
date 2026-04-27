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

import com.android.signature.R
import com.android.signature.data.Signature
import com.android.signature.data.SignatureDao
import com.android.signature.data.SignatureRepository
import com.android.signature.logging.SignatureEventLogger
import kotlinx.coroutines.DelicateCoroutinesApi
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.launch
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

@OptIn(ExperimentalCoroutinesApi::class, DelicateCoroutinesApi::class)
class SettingsViewModelTest {
    private lateinit var signatureDao: SignatureDao
    private lateinit var eventLogger: SignatureEventLogger
    private lateinit var repository: SignatureRepository
    private lateinit var viewModel: SettingsViewModel
    private val signatureIdsFlow = MutableStateFlow<List<String>>(emptyList())
    private val testDispatcher = StandardTestDispatcher()

    @Before
    fun setup() {
        Dispatchers.setMain(testDispatcher)
        signatureDao = Mockito.mock(SignatureDao::class.java)
        eventLogger = Mockito.mock(SignatureEventLogger::class.java)
        whenever(signatureDao.getAllSignatureIds()).thenReturn(signatureIdsFlow)
        repository = SignatureRepository(signatureDao, eventLogger)
        viewModel = SettingsViewModel(repository, eventLogger)
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
    }

    @Test
    fun signatures_initiallyEmpty() =
        runTest {
            val signatures = viewModel.signatures.first()
            assertEquals(emptyList<Signature>(), signatures)
        }

    @Test
    fun signatures_updatesFromRepository() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Test")
            whenever(signatureDao.getSignatureById("1")).thenReturn(signature)
            val job =
                launch {
                    viewModel.signatures.collect {
                        if (it.isNotEmpty()) {
                            assertEquals(listOf(signature), it)
                        }
                    }
                }
            signatureIdsFlow.emit(listOf("1"))
            advanceUntilIdle()
            job.cancel()
        }

    @Test
    fun signatures_errorFromRepository_emitsErrorEvent() =
        runTest(testDispatcher) {
            val errorFlow =
                flow<List<String>> {
                    throw RuntimeException("Database error")
                }
            whenever(signatureDao.getAllSignatureIds()).thenReturn(errorFlow)
            viewModel = SettingsViewModel(repository, eventLogger)

            val errorDeferred = async(UnconfinedTestDispatcher(testScheduler)) { viewModel.errorEvent.first() }

            // Start collecting the signatures flow to trigger the error.
            val sigJob = launch(UnconfinedTestDispatcher(testScheduler)) { viewModel.signatures.collect {} }

            assertEquals(R.string.error_load_signature, errorDeferred.await())

            sigJob.cancel()
        }

    @Test
    fun deleteSignature_delegatesToRepository() =
        runTest(testDispatcher) {
            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Test")

            viewModel.setSignatureToDelete(signature)
            viewModel.deleteSignature(signature, SignatureEventLogger.Screen.SETTINGS)
            advanceUntilIdle()
            verify(signatureDao).deleteSignature(signature)
            verify(eventLogger).logSignatureDeleted(
                signature.type,
                SignatureEventLogger.Screen.SETTINGS,
            )
            assertNull(viewModel.signatureToDelete.value)
        }

    @Test
    fun setSignatureToDelete_updatesState() =
        runTest {
            assertNull(viewModel.signatureToDelete.value)

            val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Test")
            viewModel.setSignatureToDelete(signature)
            assertEquals(signature, viewModel.signatureToDelete.value)

            viewModel.setSignatureToDelete(null)
            assertNull(viewModel.signatureToDelete.value)
        }
}
