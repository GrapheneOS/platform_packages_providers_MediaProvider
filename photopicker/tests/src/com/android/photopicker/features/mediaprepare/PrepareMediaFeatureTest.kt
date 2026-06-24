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

package com.android.photopicker.features.preparemedia

import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.core.configuration.PhotopickerFlags
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.configuration.TestPhotopickerConfiguration
import com.google.common.truth.Truth.assertThat
import org.junit.Test
import org.junit.runner.RunWith

/** Unit tests for the [PrepareMediaFeature] startup logic. */
@SmallTest
@RunWith(AndroidJUnit4::class)
class PrepareMediaFeatureTest {

    @Test
    fun testIsEnabled_whenHeifFlagEnabled_returnsTrue() {
        // Step 1: Retrieve the feature enabled state with the HEIF transcoding flag turned ON.
        val isEnabled = getFeatureIsEnabled(heifTranscodingEnabled = true)

        // Step 2: Assert that the feature is successfully enabled.
        assertThat(isEnabled).isTrue()
    }

    @Test
    fun testIsEnabled_whenHeifFlagDisabled_returnsFalse() {
        // Step 1: Retrieve the feature enabled state with the HEIF transcoding flag turned OFF.
        val isEnabled = getFeatureIsEnabled(heifTranscodingEnabled = false)

        // Step 2: Assert that the feature remains disabled.
        assertThat(isEnabled).isFalse()
    }

    /**
     * Builds a [TestPhotopickerConfiguration] and queries [PrepareMediaFeature.isEnabled].
     *
     * @param heifTranscodingEnabled The state to configure for the HEIF transcoding flag.
     * @return The enabled state of the PrepareMediaFeature under the built configuration.
     */
    private fun getFeatureIsEnabled(heifTranscodingEnabled: Boolean): Boolean {
        // Build mock configuration
        val config =
            TestPhotopickerConfiguration.build {
                // Feature requires ACTIVITY runtime env to be active
                runtimeEnv(PhotopickerRuntimeEnv.ACTIVITY)
                // Feature is only active for selection intent flows
                action(MediaStore.ACTION_PICK_IMAGES)
                flags(
                    PhotopickerFlags(
                        // Configure target HEIF flag state
                        ENABLE_PICKER_HEIF_IMAGE_TRANSCODING = heifTranscodingEnabled,
                        // Explicitly disable Cloud preloader to isolate testing to the HEIF flag.
                        // (If CLOUD_MEDIA_ENABLED is true, it might force the feature to be
                        // enabled).
                        CLOUD_MEDIA_ENABLED = false,
                    )
                )
            }
        // Query enabled state with emptyMap() to represent that the caller app does not
        // support any special capabilities (like video transcoding).
        return PrepareMediaFeature.isEnabled(config, emptyMap())
    }
}
