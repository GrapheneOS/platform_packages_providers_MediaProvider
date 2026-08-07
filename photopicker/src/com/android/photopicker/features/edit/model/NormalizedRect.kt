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
 * Represents a resolution-independent crop bounding box using normalized percentages. Using
 * normalized percentages instead of physical pixels ensures crop boundaries remain visually
 * consistent across different screen sizes.
 *
 * @property left Normalized left boundary percentage [0.0f...1.0f].
 * @property top Normalized top boundary percentage [0.0f...1.0f].
 * @property right Normalized right boundary percentage [0.0f...1.0f].
 * @property bottom Normalized bottom boundary percentage [0.0f...1.0f].
 */
data class NormalizedRect(val left: Float, val top: Float, val right: Float, val bottom: Float) {
    init {
        require(left in 0f..1f && right in 0f..1f && left < right) {
            "Invalid horizontal bounds: left=$left, right=$right"
        }
        require(top in 0f..1f && bottom in 0f..1f && top < bottom) {
            "Invalid vertical bounds: top=$top, bottom=$bottom"
        }
    }

    /** The normalized width percentage [0.0f...1.0f] of the bounding box. */
    val normalizedWidth: Float
        get() = right - left

    /** The normalized height percentage [0.0f...1.0f] of the bounding box. */
    val normalizedHeight: Float
        get() = bottom - top

    /** The aspect ratio (width / height) of the current normalized selection. */
    val aspectRatio: Float
        get() = normalizedWidth / normalizedHeight

    /** The normalized horizontal center pivot coordinate [0.0f...1.0f]. */
    val normalizedCenterX: Float
        get() = (left + right) / 2f

    /** The normalized vertical center pivot coordinate [0.0f...1.0f]. */
    val normalizedCenterY: Float
        get() = (top + bottom) / 2f

    companion object {
        /** Represents an uncropped full-image bounding box. */
        val FULL_IMAGE = NormalizedRect(left = 0f, top = 0f, right = 1f, bottom = 1f)
    }
}
