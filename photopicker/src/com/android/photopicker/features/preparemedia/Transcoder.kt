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

package com.android.photopicker.features.preparemedia

import android.content.Context
import android.media.ApplicationMediaCapabilities
import android.net.Uri
import com.android.photopicker.data.PICKER_SEGMENT
import com.android.photopicker.data.PICKER_TRANSCODED_SEGMENT
import com.android.photopicker.data.model.Media

/** Provides methods to help video transcode. */
interface Transcoder {

    /** Data class to hold details of the transcoding video. */
    data class VideoInfo(
        val duration: Int,
        val colorStandard: Int,
        val colorTransfer: Int,
        val mimeType: Int,
    )

    /** Data class to hold details of the transcoding image. */
    data class ImageInfo(
        val width: Int,
        val height: Int,
        val sizeBytes: Long,
        val mimeType: Int,
        val transcodedSizeBytes: Long = -1L,
    )

    /** Updates the transcoded output size in bytes for the current image. */
    fun updateTranscodedSizeBytes(sizeBytes: Long)

    /**
     * Checks if a transcode is required for the given video.
     *
     * @param context The context.
     * @param mediaCapabilities The application media capabilities.
     * @param video The video to check.
     * @return True if transcoding is required for the video, false otherwise.
     */
    fun isVideoTranscodeRequired(
        context: Context,
        mediaCapabilities: ApplicationMediaCapabilities?,
        video: Media.Video,
    ): Boolean

    /**
     * Checks if a transcode is required for the given image.
     *
     * @param image The image to check.
     * @param isUserRequested Whether the user explicitly opted into transcoding for this image.
     * @return True if transcoding is required for the image, false otherwise.
     */
    fun isImageTranscodeRequired(image: Media.Image, isUserRequested: Boolean = false): Boolean

    /** Returns details of the video that needs transcoding */
    fun getTranscodingVideoInfo(): VideoInfo?

    /** Returns details of the image that needs transcoding */
    fun getTranscodingImageInfo(): ImageInfo?

    companion object {

        /**
         * Converts a picker provider URI to a transcoded URI.
         *
         * @param pickerUri The picker provider URI.
         * @return The transcoded URI.
         * @throws IllegalArgumentException If the picker provider URI is not valid.
         */
        fun toTranscodedUri(pickerUri: Uri): Uri {
            val segments = pickerUri.pathSegments

            require(segments.size == 5) { "Unexpected picker provider URI: $pickerUri" }

            val builder = Uri.Builder().scheme(pickerUri.scheme).authority(pickerUri.authority)

            for (i in segments.indices) {
                if (PICKER_SEGMENT == segments[i]) {
                    // Replace picker segment with picker transcoded segment.
                    builder.appendPath(PICKER_TRANSCODED_SEGMENT)
                } else {
                    builder.appendPath(segments[i])
                }
            }

            return builder.build()
        }
    }
}
