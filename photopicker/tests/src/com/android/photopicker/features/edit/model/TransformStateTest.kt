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
class TransformStateTest {

    @Test
    fun testDefaultTransformState_isNotTransformed() {
        val state = TransformState.DEFAULT
        assertThat(state.isTransformed).isFalse()
        assertThat(state.rotationDegrees).isEqualTo(0f)
        assertThat(state.isFlippedHorizontally).isFalse()
        assertThat(state.cropRect).isEqualTo(NormalizedRect.FULL_IMAGE)
        assertThat(state.aspectRatio).isEqualTo(AspectRatioConfig.Custom)
    }

    @Test
    fun testRotateLeft() {
        var state = TransformState.DEFAULT

        state = state.rotateLeft()
        assertThat(state.rotationDegrees).isEqualTo(270f)
        assertThat(state.isTransformed).isTrue()

        state = state.rotateLeft()
        assertThat(state.rotationDegrees).isEqualTo(180f)

        state = state.rotateLeft()
        assertThat(state.rotationDegrees).isEqualTo(90f)

        state = state.rotateLeft()
        assertThat(state.rotationDegrees).isEqualTo(0f)
    }

    @Test
    fun testToggleFlip() {
        var state = TransformState.DEFAULT

        state = state.toggleFlip()
        assertThat(state.isFlippedHorizontally).isTrue()
        assertThat(state.isTransformed).isTrue()

        state = state.toggleFlip()
        assertThat(state.isFlippedHorizontally).isFalse()
    }

    @Test
    fun testUpdateCropBounds() {
        val newBounds = NormalizedRect(left = 0.2f, top = 0.2f, right = 0.8f, bottom = 0.8f)
        val state = TransformState.DEFAULT.updateCropBounds(newBounds)
        assertThat(state.cropRect).isEqualTo(newBounds)
        assertThat(state.isTransformed).isTrue()
    }

    @Test
    fun testApplyAspectRatioConstraint_customPreset_keepsCropRectUnchanged() {
        val rect = NormalizedRect(left = 0.1f, top = 0.2f, right = 0.7f, bottom = 0.8f)
        val state =
            TransformState(cropRect = rect)
                .applyAspectRatioConstraint(AspectRatioConfig.Custom, imageAspectRatio = 1.0f)

        assertThat(state.cropRect).isEqualTo(rect)
        assertThat(state.aspectRatio).isEqualTo(AspectRatioConfig.Custom)
    }

    @Test
    fun testApplyAspectRatioConstraint_offCenterRect_clampsWithinBounds() {
        val rect = NormalizedRect(left = 0.0f, top = 0.1f, right = 0.4f, bottom = 0.9f)
        val state =
            TransformState(cropRect = rect)
                .applyAspectRatioConstraint(
                    AspectRatioConfig.StandardLandscape,
                    imageAspectRatio = 1.0f,
                )

        assertThat(state.cropRect.left).isAtLeast(0.0f)
        assertThat(state.cropRect.right).isAtMost(1.0f)
        assertThat(state.cropRect.top).isAtLeast(0.0f)
        assertThat(state.cropRect.bottom).isAtMost(1.0f)
    }

    @Test
    fun testApplyAspectRatioConstraint_squarePreset_constrainsWideRectToSquare() {
        val wideRect = NormalizedRect(left = 0.1f, top = 0.2f, right = 0.9f, bottom = 0.6f)
        val state =
            TransformState(cropRect = wideRect)
                .applyAspectRatioConstraint(AspectRatioConfig.Square, imageAspectRatio = 1.0f)

        assertThat(state.cropRect.aspectRatio).isWithin(0.001f).of(1.0f)
        assertThat(state.cropRect.normalizedWidth).isWithin(0.001f).of(0.4f)
        assertThat(state.cropRect.normalizedHeight).isWithin(0.001f).of(0.4f)
        assertThat(state.cropRect.normalizedCenterX).isWithin(0.001f).of(wideRect.normalizedCenterX)
        assertThat(state.cropRect.normalizedCenterY).isWithin(0.001f).of(wideRect.normalizedCenterY)
        assertThat(state.aspectRatio).isEqualTo(AspectRatioConfig.Square)
        assertThat(state.isTransformed).isTrue()
    }

    @Test
    fun testApplyAspectRatioConstraint_squarePreset_constrainsTallRectToSquare() {
        val tallRect = NormalizedRect(left = 0.2f, top = 0.1f, right = 0.6f, bottom = 0.9f)
        val state =
            TransformState(cropRect = tallRect)
                .applyAspectRatioConstraint(AspectRatioConfig.Square, imageAspectRatio = 1.0f)

        assertThat(state.cropRect.aspectRatio).isWithin(0.001f).of(1.0f)
        assertThat(state.cropRect.normalizedWidth).isWithin(0.001f).of(0.4f)
        assertThat(state.cropRect.normalizedHeight).isWithin(0.001f).of(0.4f)
        assertThat(state.cropRect.normalizedCenterX).isWithin(0.001f).of(tallRect.normalizedCenterX)
        assertThat(state.cropRect.normalizedCenterY).isWithin(0.001f).of(tallRect.normalizedCenterY)
    }

    @Test
    fun testApplyAspectRatioConstraint_squareImage_constrainsToStandardPortrait() {
        val full = NormalizedRect.FULL_IMAGE
        val state =
            TransformState(cropRect = full)
                .applyAspectRatioConstraint(
                    AspectRatioConfig.StandardPortrait,
                    imageAspectRatio = 1.0f,
                )

        assertThat(state.cropRect.aspectRatio).isWithin(0.001f).of(3f / 4f)
        assertThat(state.cropRect.normalizedCenterX).isWithin(0.001f).of(full.normalizedCenterX)
        assertThat(state.cropRect.normalizedCenterY).isWithin(0.001f).of(full.normalizedCenterY)
    }

    @Test
    fun testApplyAspectRatioConstraint_squareImage_constrainsToStandardLandscape() {
        val full = NormalizedRect.FULL_IMAGE
        val state =
            TransformState(cropRect = full)
                .applyAspectRatioConstraint(
                    AspectRatioConfig.StandardLandscape,
                    imageAspectRatio = 1.0f,
                )

        assertThat(state.cropRect.aspectRatio).isWithin(0.001f).of(4f / 3f)
        assertThat(state.cropRect.normalizedCenterX).isWithin(0.001f).of(full.normalizedCenterX)
        assertThat(state.cropRect.normalizedCenterY).isWithin(0.001f).of(full.normalizedCenterY)
    }

    @Test
    fun testApplyAspectRatioConstraint_squareImage_constrainsToWidescreen() {
        val full = NormalizedRect.FULL_IMAGE
        val state =
            TransformState(cropRect = full)
                .applyAspectRatioConstraint(AspectRatioConfig.Widescreen, imageAspectRatio = 1.0f)

        assertThat(state.cropRect.aspectRatio).isWithin(0.001f).of(16f / 9f)
        assertThat(state.cropRect.normalizedCenterX).isWithin(0.001f).of(full.normalizedCenterX)
        assertThat(state.cropRect.normalizedCenterY).isWithin(0.001f).of(full.normalizedCenterY)
    }

    @Test
    fun testApplyAspectRatioConstraint_nonSquareImage_constrainsToSquareCorrectly() {
        val imageAspectRatio = 16f / 9f
        val state =
            TransformState(cropRect = NormalizedRect.FULL_IMAGE)
                .applyAspectRatioConstraint(
                    AspectRatioConfig.Square,
                    imageAspectRatio = imageAspectRatio,
                )

        // In normalized space, width must be 9/16 ~ 0.5625 to produce a 1:1 physical crop
        assertThat(state.cropRect.normalizedWidth).isWithin(0.001f).of(9f / 16f)
        assertThat(state.cropRect.normalizedHeight).isWithin(0.001f).of(1.0f)
        assertThat(state.cropRect.normalizedCenterX).isWithin(0.001f).of(0.5f)
        assertThat(state.cropRect.normalizedCenterY).isWithin(0.001f).of(0.5f)
    }

    @Test
    fun testApplyAspectRatioConstraint_invalidImageAspectRatio_throwsException() {
        assertThrows(IllegalArgumentException::class.java) {
            TransformState.DEFAULT.applyAspectRatioConstraint(
                AspectRatioConfig.Square,
                imageAspectRatio = 0f,
            )
        }
    }

    @Test
    fun testTransformState_chainedMutations_accumulatesChanges() {
        val state =
            TransformState.DEFAULT.rotateLeft()
                .toggleFlip()
                .updateCropBounds(NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f))

        assertThat(state.rotationDegrees).isEqualTo(270f)
        assertThat(state.isFlippedHorizontally).isTrue()
        assertThat(state.cropRect).isEqualTo(NormalizedRect(0.1f, 0.1f, 0.9f, 0.9f))
        assertThat(state.isTransformed).isTrue()
    }
}
