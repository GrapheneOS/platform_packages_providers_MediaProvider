/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.photopicker.core.configuration

import android.os.Build
import android.platform.test.annotations.RequiresFlagsEnabled
import android.platform.test.flag.junit.CheckFlagsRule
import android.platform.test.flag.junit.DeviceFlagsValueProvider
import android.widget.photopicker.EmbeddedPhotoPickerUiCustomizationParams
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SdkSuppress
import com.android.photopicker.core.events.generatePickerSessionId
import com.android.providers.media.flags.Flags
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/** Unit tests for the [PhotopickerConfiguration] */
@RunWith(AndroidJUnit4::class)
class PhotopickerConfigurationTest {

    @get:Rule val checkFlagsRule: CheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule()

    val sessionId = generatePickerSessionId()

    @Test
    fun hasOnlyVideoMimeTypes_onlyVideoMimeTypes_returnsTrue() {
        val config =
            PhotopickerConfiguration(
                action = "test",
                mimeTypes = arrayListOf("video/*"),
                sessionId = sessionId,
            )
        assertTrue(config.hasOnlyVideoMimeTypes())
    }

    @Test
    fun hasOnlyVideoMimeTypes_mixedMimeTypes_returnsFalse() {
        val config =
            PhotopickerConfiguration(
                action = "test",
                mimeTypes = arrayListOf("video/*", "image/*"),
                sessionId = sessionId,
            )
        assertFalse(config.hasOnlyVideoMimeTypes())
    }

    @Test
    fun hasOnlyVideoMimeTypes_onlyImageMimeTypes_returnsFalse() {
        val config =
            PhotopickerConfiguration(
                action = "test",
                mimeTypes = arrayListOf("image/*", "image/png"),
                sessionId = sessionId,
            )

        assertFalse(config.hasOnlyVideoMimeTypes())
    }

    @Test
    fun hasOnlyVideoMimeTypes_allMimeTypes_returnsFalse() {
        val config =
            PhotopickerConfiguration(
                action = "test",
                mimeTypes = arrayListOf("*/*"),
                sessionId = sessionId,
            )
        assertFalse(config.hasOnlyVideoMimeTypes())
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    @RequiresFlagsEnabled(
        Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER,
        Flags.FLAG_ENABLE_EMBEDDED_PICKER_V2_APIS,
    )
    fun selectionBarVisibility_noEmbeddedUiCustomizationParams_returnsTrue() {
        val config =
            PhotopickerConfiguration(
                action = "test",
                runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED,
                sessionId = sessionId,
            )
        assertTrue(config.getSelectionBarVisibilityInExpanded())
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    @RequiresFlagsEnabled(
        Flags.FLAG_ENABLE_EMBEDDED_PHOTOPICKER,
        Flags.FLAG_ENABLE_EMBEDDED_PICKER_V2_APIS,
    )
    fun selectionBarVisibility_withEmbeddedUiCustomizationParamSet_returnsSetValue() {
        val expectedVisibility = false
        val config =
            PhotopickerConfiguration(
                action = "test",
                runtimeEnv = PhotopickerRuntimeEnv.EMBEDDED,
                sessionId = sessionId,
                embeddedUiCustomizationParams =
                    EmbeddedPhotoPickerUiCustomizationParams.Builder()
                        .setSelectionBarVisibleInExpandedMode(expectedVisibility)
                        .build(),
            )
        assertFalse(config.getSelectionBarVisibilityInExpanded())
    }
}
