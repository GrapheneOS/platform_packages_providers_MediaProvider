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
package android.widget.photopicker

import android.content.ComponentName
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.content.ServiceConnection
import android.os.Binder
import android.platform.test.annotations.RequiresFlagsEnabled
import android.platform.test.flag.junit.CheckFlagsRule
import android.platform.test.flag.junit.DeviceFlagsValueProvider
import androidx.test.core.app.ApplicationProvider
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.providers.media.flags.Flags
import com.google.common.truth.Truth.assertThat
import java.util.concurrent.Executor
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.mockito.Mock
import org.mockito.MockitoAnnotations

@SmallTest
@RunWith(AndroidJUnit4::class)
@RequiresFlagsEnabled(Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER)
class EmbeddedPhotoPickerProviderFactoryTest {

    @get:Rule val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()

    @Mock lateinit var mockClient: EmbeddedPhotoPickerClient

    private lateinit var context: Context
    private val directExecutor = Executor { it.run() }

    @Before
    fun setup() {
        MockitoAnnotations.openMocks(this)
        context = ApplicationProvider.getApplicationContext()
    }

    @Test
    fun testOpenSession_whenExceptionThrown_clientCallbackMapRemainsEmpty() {
        val testContext =
            object : ContextWrapper(context) {
                override fun bindService(
                    intent: Intent,
                    flags: Int,
                    executor: Executor,
                    conn: ServiceConnection,
                ): Boolean {
                    throw RuntimeException("Simulated bind failure")
                }
            }

        val provider = EmbeddedPhotoPickerProviderFactory.create(testContext)
        assertThat((provider as EmbeddedPhotoPickerProviderFactory).clientCallbackMapSize)
            .isEqualTo(0)

        provider.openSession(
            Binder(),
            /* displayId= */ 0,
            /* width= */ 100,
            /* height= */ 100,
            EmbeddedPhotoPickerFeatureInfo.Builder().build(),
            directExecutor,
            mockClient,
        )

        // Verify map is cleaned up when session creation or binding fails with an exception
        assertThat((provider as EmbeddedPhotoPickerProviderFactory).clientCallbackMapSize)
            .isEqualTo(0)
    }

    @Test
    fun testOpenSession_onServiceDisconnect_itemRemovedFromClientCallbackMap() {
        var capturedConnection: ServiceConnection? = null
        val testContext =
            object : ContextWrapper(context) {
                override fun bindService(
                    intent: Intent,
                    flags: Int,
                    executor: Executor,
                    conn: ServiceConnection,
                ): Boolean {
                    capturedConnection = conn
                    return true
                }
            }

        val provider = EmbeddedPhotoPickerProviderFactory.create(testContext)
        assertThat((provider as EmbeddedPhotoPickerProviderFactory).clientCallbackMapSize)
            .isEqualTo(0)

        provider.openSession(
            Binder(),
            /* displayId= */ 0,
            /* width= */ 100,
            /* height= */ 100,
            EmbeddedPhotoPickerFeatureInfo.Builder().build(),
            directExecutor,
            mockClient,
        )

        // Verify that openSession added the callback item to the map
        assertThat((provider as EmbeddedPhotoPickerProviderFactory).clientCallbackMapSize)
            .isEqualTo(1)
        assertThat(capturedConnection).isNotNull()

        // Simulate service disconnection which should report session error and remove from map
        capturedConnection!!.onServiceDisconnected(
            ComponentName("com.android.photopicker", "EmbeddedService")
        )

        // Verify that the item is cleanly removed from the map after service disconnection
        assertThat((provider as EmbeddedPhotoPickerProviderFactory).clientCallbackMapSize)
            .isEqualTo(0)
    }
}
