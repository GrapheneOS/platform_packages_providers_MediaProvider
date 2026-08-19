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

/** Representation of fixed or free-form aspect ratio crop constraints. */
sealed interface AspectRatioConfig {

    /** Free-form cropping with no aspect ratio constraint. */
    data object Custom : AspectRatioConfig

    /** 1:1 Square aspect ratio constraint. */
    data object Square : AspectRatioConfig

    /** 3:4 Standard portrait aspect ratio constraint. */
    data object StandardPortrait : AspectRatioConfig

    /** 4:3 Standard landscape aspect ratio constraint. */
    data object StandardLandscape : AspectRatioConfig

    /** 16:9 Widescreen aspect ratio constraint. */
    data object Widescreen : AspectRatioConfig

    /**
     * Resolves the physical target ratio defined as (Width / Height). Returns `null` if the aspect
     * ratio is unconstrained ([Custom]) allowing free-form cropping.
     */
    val targetRatio: Float?
        get() =
            when (this) {
                is Custom -> null
                is Square -> 1.0f
                is StandardPortrait -> 3f / 4f
                is StandardLandscape -> 4f / 3f
                is Widescreen -> 16f / 9f
            }
}
