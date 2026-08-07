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

/**
 * Atomic representation of all user image edits.
 *
 * Encapsulates the complete mathematical state of the transformations applied to the image
 * including rotation angle, horizontal mirroring, crop bounds and aspect ratio constraints.
 *
 * @property rotationDegrees Rotation angle in degrees (0, 90, 180, 270) represented as a float.
 * @property isFlippedHorizontally Boolean indicating if the image is horizontally mirrored.
 * @property cropRect Normalized bounding box for cropping of type [NormalizedRect]
 * @property aspectRatio Active crop aspect ratio constraint of type [AspectRatioConfig]
 */
data class TransformState(
    val rotationDegrees: Float = 0f,
    val isFlippedHorizontally: Boolean = false,
    val cropRect: NormalizedRect = NormalizedRect.FULL_IMAGE,
    val aspectRatio: AspectRatioConfig = AspectRatioConfig.Custom,
) {
    companion object {
        val DEFAULT = TransformState()
    }

    /**
     * Indicates whether the image has been transformed (rotated, flipped, cropped, or
     * ratio-constrained) from its default state.
     */
    val isTransformed: Boolean
        get() = this != DEFAULT

    /**
     * Creates a new [TransformState] rotated 90 degrees counter-clockwise, normalized in [0, 360).
     */
    fun rotateLeft(): TransformState {
        val newDegrees = (rotationDegrees - 90f + 360f) % 360f
        return copy(rotationDegrees = newDegrees)
    }

    /** Creates a new [TransformState] with horizontal flip toggled. */
    fun toggleFlip(): TransformState {
        return copy(isFlippedHorizontally = !isFlippedHorizontally)
    }

    /** Creates a new [TransformState] with updated crop bounds. */
    fun updateCropBounds(newRect: NormalizedRect): TransformState {
        return copy(cropRect = newRect)
    }

    /**
     * Creates a new [TransformState] with the user's chosen aspect ratio constraint and
     * re-constrained crop bounds in accordance with the required aspect ratio constraint.
     *
     * @param newConfig The [AspectRatioConfig] to apply.
     * @param imageAspectRatio The physical aspect ratio of the underlying image (W_image / H_image)
     */
    fun applyAspectRatioConstraint(
        newConfig: AspectRatioConfig,
        imageAspectRatio: Float,
    ): TransformState {
        val constrainedRect = calculateConstrainedRect(newConfig, imageAspectRatio)
        return copy(aspectRatio = newConfig, cropRect = constrainedRect)
    }

    /**
     * Calculates a new [NormalizedRect] centered inside the current [cropRect] that satisfies the
     * chosen physical [aspectRatioConfig] selected by the user.
     *
     * Since [NormalizedRect] uses percentage-based coordinates relative to image dimensions, a 1%
     * horizontal delta represents a different physical pixel distance than a 1% vertical delta on
     * non-square images. To account for this, the physical `targetRatio` is transformed into the
     * normalized coordinate space (R_norm = R_target / R_image) using the image's inherent aspect
     * ratio [imageAspectRatio].
     *
     * This method symmetrically shrinks either the normalized width or height around the current
     * center pivot point (centerX, centerY) so that the resulting physical crop matches
     * `targetRatio`.
     *
     * @param aspectRatioConfig The aspect ratio constraint to apply.
     * @param imageAspectRatio The physical aspect ratio of the underlying image(W_image / H_image).
     * @return A new [NormalizedRect] centered inside [cropRect] matching the target ratio.
     */
    private fun calculateConstrainedRect(
        aspectRatioConfig: AspectRatioConfig,
        imageAspectRatio: Float,
    ): NormalizedRect {
        val target = aspectRatioConfig.targetRatio ?: return cropRect
        require(imageAspectRatio > 0f) { "imageAspectRatio must be positive: $imageAspectRatio" }

        // Transform physical target ratio into normalized coordinate space
        // (R_norm = R_target / R_image)
        val normalizedRatio = target / imageAspectRatio
        val currentWidth = cropRect.normalizedWidth
        val currentHeight = cropRect.normalizedHeight
        val currentAspectRatio = cropRect.aspectRatio

        var newWidth = currentWidth
        var newHeight = currentHeight

        if (currentAspectRatio > normalizedRatio) {
            // Current selection is too wide in normalized space: constrain width
            // relative to height
            newWidth = currentHeight * normalizedRatio
        } else {
            // Current selection is too tall in normalized space: constrain height
            // relative to width
            newHeight = currentWidth / normalizedRatio
        }

        val centerX = cropRect.normalizedCenterX
        val centerY = cropRect.normalizedCenterY

        // Guard against floating-point rounding errors causing negative upper bounds in coerceIn
        val maxLeft = (1f - newWidth).coerceAtLeast(0f)
        val maxTop = (1f - newHeight).coerceAtLeast(0f)
        val left = (centerX - newWidth / 2f).coerceIn(0f, maxLeft)
        val top = (centerY - newHeight / 2f).coerceIn(0f, maxTop)

        return NormalizedRect(
            left = left,
            top = top,
            right = (left + newWidth).coerceAtMost(1f),
            bottom = (top + newHeight).coerceAtMost(1f),
        )
    }
}
