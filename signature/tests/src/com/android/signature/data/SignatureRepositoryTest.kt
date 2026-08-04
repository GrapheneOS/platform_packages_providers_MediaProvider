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

package com.android.signature.data

import com.android.signature.logging.SignatureEventLogger
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.mockito.Mockito
import org.mockito.kotlin.mock
import org.mockito.kotlin.verify
import org.mockito.kotlin.whenever

class SignatureRepositoryTest {

    private lateinit var signatureDao: SignatureDao
    private lateinit var repository: SignatureRepository
    private val eventLogger: SignatureEventLogger = mock()

    @Before
    fun setup() {
        signatureDao = Mockito.mock(SignatureDao::class.java)
        repository = SignatureRepository(signatureDao, eventLogger)
    }

    /**
     * Verifies that [SignatureRepository.getAllSignatures] correctly delegates to [SignatureDao]
     * when using an injected [CoroutineDispatcher].
     *
     * Injected test dispatchers ensure background operations in the flow execute synchronously
     * within the test scope, preventing flakiness caused by cross-thread
     * cancellation during tearDown.
     */
    @Test
    fun getAllSignatures_delegatesToDao() = runTest {
        val testDispatcher = UnconfinedTestDispatcher(testScheduler)
        val repositoryWithDispatcher = SignatureRepository(
            signatureDao = signatureDao,
            eventLogger = eventLogger,
            ioDispatcher = testDispatcher
        )

        val signature = Signature(id = "1", type = Signature.TYPE_TYPED, textData = "Test")
        whenever(signatureDao.getAllSignatureIds()).thenReturn(flowOf(listOf("1")))
        whenever(signatureDao.getSignatureById("1")).thenReturn(signature)

        val result = repositoryWithDispatcher.getAllSignatures().toList()

        assertEquals(1, result.size)
        assertEquals(listOf(signature), result[0])
        verify(signatureDao).getAllSignatureIds()
        verify(signatureDao).getSignatureById("1")
    }

    @Test
    fun saveSignature_delegatesToDao() = runTest {
        val signature = Signature(type = Signature.TYPE_TYPED, textData = "Test")

        repository.saveSignature(signature)

        verify(signatureDao).insertSignature(signature)
    }

    @Test
    fun deleteSignature_delegatesToDao() = runTest {
        val signature = Signature(type = Signature.TYPE_TYPED, textData = "Test")

        repository.deleteSignature(signature)

        verify(signatureDao).deleteSignature(signature)
    }

    @Test
    fun getSignatureCount_delegatesToDao() = runTest {
        whenever(signatureDao.getSignatureCount()).thenReturn(5)

        val count = repository.getSignatureCount()

        assertEquals(5, count)
        verify(signatureDao).getSignatureCount()
    }
}
