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
 * Determines the currently active tool mode the user is interacting with in the image editor
 * workspace. Controls the active toolbar configuration and whether Canvas touch input gestures are
 * intercepted.
 */
enum class EditMode {
    /**
     * Represents standard transform operations (rotate and flip) which apply instantly to the
     * image. Touch inputs on the canvas are ignored in this mode to prevent accidental cropping
     * gestures.
     */
    TRANSFORM,

    /**
     * Represents crop mode where the editor intercepts user touch inputs and drag gestures on the
     * crop handles.
     */
    CROP,
}
