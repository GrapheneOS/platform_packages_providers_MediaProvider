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
 * Represents the different states of the image editing workspace as the user enters the workspace,
 * interacts with the different editing tools and then commits the edit. Governs the interactive
 * state of the UI, touch input interception and background saving operations.
 */
sealed interface EditUiState {

    /**
     * Transient initial state while the bitmap of the image to be edited is extracted. Action
     * buttons and editing tools remain disabled during this state.
     */
    data object Initializing : EditUiState

    /**
     * Fully active interactive edit state. The UI accepts and processes user's touch gestures,
     * allows rotate, flip and crop actions and enables the 'Done' button to commit the edit.
     *
     * @property payload The active [EditPayload] containing the bitmap and transform state.
     */
    data class Ready(val payload: EditPayload) : EditUiState

    /**
     * Indicates that the background operation of committing the edits is in progress. Touch events
     * are dropped and action buttons are disabled to lock the workspace.
     *
     * @property payload The active [EditPayload] containing the bitmap and transform state retained
     *   to keep rendering the canvas.
     */
    data class Saving(val payload: EditPayload) : EditUiState

    /**
     * Transient state signalling successful edit. The user is navigated away from the edit screen.
     *
     * @property payload The final [EditPayload] containing the committed transformation state.
     */
    data class Success(val payload: EditPayload) : EditUiState

    /**
     * Error state emitted when the edit fails at some step.
     *
     * @property errorMessage The human-readable error description.
     */
    data class Error(val errorMessage: String) : EditUiState
}
