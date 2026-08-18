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

package com.android.photopicker.features.edit.model

import androidx.test.ext.junit.runners.AndroidJUnit4
import com.google.common.truth.Truth.assertThat
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith

@RunWith(AndroidJUnit4::class)
class NormalizedRectTest {

    @Test
    fun testNormalizedRect_dimensionsAndCenterCalculations_areCorrect() {
        val rect = NormalizedRect(left = 0.2f, top = 0.3f, right = 0.8f, bottom = 0.9f)
        assertThat(rect.left).isEqualTo(0.2f)
        assertThat(rect.top).isEqualTo(0.3f)
        assertThat(rect.right).isEqualTo(0.8f)
        assertThat(rect.bottom).isEqualTo(0.9f)
        assertThat(rect.normalizedWidth).isWithin(0.001f).of(0.6f)
        assertThat(rect.normalizedHeight).isWithin(0.001f).of(0.6f)
        assertThat(rect.aspectRatio).isWithin(0.001f).of(1.0f)
        assertThat(rect.normalizedCenterX).isWithin(0.001f).of(0.5f)
        assertThat(rect.normalizedCenterY).isWithin(0.001f).of(0.6f)
    }

    @Test
    fun testNormalizedRect_invalidBounds_throwsException() {
        // left >= right
        assertThrows(IllegalArgumentException::class.java) {
            NormalizedRect(left = 0.8f, top = 0.1f, right = 0.2f, bottom = 0.9f)
        }
        // top >= bottom
        assertThrows(IllegalArgumentException::class.java) {
            NormalizedRect(left = 0.1f, top = 0.9f, right = 0.8f, bottom = 0.2f)
        }
    }

    @Test
    fun testNormalizedRect_FULL_IMAGE_hasFullBounds() {
        val full = NormalizedRect.FULL_IMAGE
        assertThat(full.left).isEqualTo(0.0f)
        assertThat(full.top).isEqualTo(0.0f)
        assertThat(full.right).isEqualTo(1.0f)
        assertThat(full.bottom).isEqualTo(1.0f)
        assertThat(full.normalizedWidth).isEqualTo(1.0f)
        assertThat(full.normalizedHeight).isEqualTo(1.0f)
    }
}
