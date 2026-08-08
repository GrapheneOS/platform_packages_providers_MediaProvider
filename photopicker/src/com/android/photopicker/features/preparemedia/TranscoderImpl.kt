/*
 * Copyright 2024 The Android Open Source Project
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
import android.media.MediaFeature.HdrType
import android.media.MediaFormat
import android.media.MediaFormat.COLOR_STANDARD_BT2020
import android.media.MediaFormat.COLOR_STANDARD_BT709
import android.media.MediaFormat.COLOR_TRANSFER_HLG
import android.media.MediaFormat.COLOR_TRANSFER_ST2084
import android.media.MediaFormat.MIMETYPE_VIDEO_DOLBY_VISION
import android.media.MediaFormat.MIMETYPE_VIDEO_HEVC
import android.util.Log
import androidx.annotation.VisibleForTesting
import androidx.media3.common.util.MediaFormatUtil.createFormatFromMediaFormat
import androidx.media3.common.util.MediaFormatUtil.isVideoFormat
import androidx.media3.inspector.MediaExtractorCompat
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.data.model.Media

/** A class that help video transcode. */
class TranscoderImpl : Transcoder {

    private var needsTranscodingVideoInfo: Transcoder.VideoInfo? = null
    private var needsTranscodingImageInfo: Transcoder.ImageInfo? = null

    override fun isVideoTranscodeRequired(
        context: Context,
        mediaCapabilities: ApplicationMediaCapabilities?,
        video: Media.Video,
    ): Boolean {
        if (mediaCapabilities == null) {
            return false
        }

        if (video.duration > DURATION_LIMIT_MS) {
            Log.w(TAG, "Duration (${video.duration} ms) is over limit ($DURATION_LIMIT_MS).")
            return false
        }

        // Check if any video tracks need to be transcoded.
        val videoTrackMediaFormats = getVideoTrackMediaFormats(context, video)
        for (mediaFormat in videoTrackMediaFormats) {
            if (isVideoTranscodeRequired(mediaFormat, mediaCapabilities, video.duration)) {
                return true
            }
        }

        return false
    }

    /**
     * Gets the [MediaFormat]s of the video tracks in the given video.
     *
     * @param context The context.
     * @param video The video to check.
     * @return The [MediaFormat]s of the video tracks in the given video.
     */
    private fun getVideoTrackMediaFormats(context: Context, video: Media.Video): List<MediaFormat> {
        val mediaFormats = mutableListOf<MediaFormat>()

        try {
            val extractor = MediaExtractorCompat(context)
            extractor.setDataSource(video.mediaUri, 0)

            for (index in 0..<extractor.trackCount) {
                val mediaFormat = extractor.getTrackFormat(index)
                if (isVideoFormat(mediaFormat)) {
                    mediaFormats.add(mediaFormat)
                }
            }
        } catch (e: Exception) {
            Log.e(TAG, "Failed to get MediaFormat of URI (${video.mediaUri}).", e)
        }

        return mediaFormats
    }

    /**
     * Checks if a transcode is required for the given [MediaFormat].
     *
     * @param mediaFormat The [MediaFormat] to check.
     * @return True if a transcode is required for the given [MediaFormat], false otherwise.
     */
    @VisibleForTesting
    fun isVideoTranscodeRequired(
        mediaFormat: MediaFormat,
        mediaCapabilities: ApplicationMediaCapabilities,
        duration: Int = 0,
    ): Boolean {
        val format = createFormatFromMediaFormat(mediaFormat)
        val mimeType = format.sampleMimeType
        val colorStandard = format.colorInfo?.colorSpace
        val colorTransfer = format.colorInfo?.colorTransfer

        with(mediaCapabilities) {
            if (isHevc(mimeType)) {
                // Not to transcode when App does not support HEVC, as it is indistinguishable
                // from the 'unset' case. Transcode for "HEVC -> AVC for SDR content" might not be
                // what the caller intended.

                if (isHlg10(colorStandard, colorTransfer) && !isHdrTypeSupported(HdrType.HLG)) {
                    needsTranscodingVideoInfo =
                        Transcoder.VideoInfo(
                            duration,
                            colorStandard ?: 0,
                            colorTransfer ?: 0,
                            Telemetry.VideoMimeType.HEVC.type,
                        )
                    return true
                }

                if (
                    isHdr10OrHdr10Plus(colorStandard, colorTransfer) &&
                        (!isHdrTypeSupported(HdrType.HDR10) ||
                            !isHdrTypeSupported(HdrType.HDR10_PLUS))
                ) {
                    needsTranscodingVideoInfo =
                        Transcoder.VideoInfo(
                            duration,
                            colorStandard ?: 0,
                            colorTransfer ?: 0,
                            Telemetry.VideoMimeType.HEVC.type,
                        )
                    return true
                }
            }

            if (
                isHdrDolbyVision(mimeType, colorStandard, colorTransfer) &&
                    !isHdrTypeSupported(HdrType.DOLBY_VISION)
            ) {
                needsTranscodingVideoInfo =
                    Transcoder.VideoInfo(
                        duration,
                        colorStandard ?: 0,
                        colorTransfer ?: 0,
                        Telemetry.VideoMimeType.DOLBY.type,
                    )
                return true
            }
        }
        return false
    }

    /**
     * Checks if transcoding is required for the given image by enforcing the following rules:
     * 1. The image MIME type must be HEIF or HEIC format ([Media.isHeifOrHeicMimeType]).
     * 2. The image file size must not exceed the safety limit ([MAX_TRANSCODING_IMAGE_SIZE_BYTES]).
     * 3. The user explicitly requested transcoding for this image item ([isUserRequested]).
     *
     * @param image The image item to evaluate for transcoding.
     * @param isUserRequested Whether the user explicitly opted into transcoding for this image.
     * @return `true` if transcoding is required and safe for the image, `false` otherwise.
     */
    override fun isImageTranscodeRequired(image: Media.Image, isUserRequested: Boolean): Boolean {
        needsTranscodingImageInfo = null
        if (!Media.isHeifOrHeicMimeType(image.mimeType)) {
            return false
        }

        if (image.sizeInBytes > MAX_TRANSCODING_IMAGE_SIZE_BYTES) {
            Log.w(
                TAG,
                "Skipping image transcode due to file size safety limit " +
                    "(${image.sizeInBytes} bytes > $MAX_TRANSCODING_IMAGE_SIZE_BYTES): $image",
            )
            return false
        }

        if (isUserRequested) {
            val imageMimeType =
                when (image.mimeType.lowercase()) {
                    Media.MIME_TYPE_HEIC -> Telemetry.ImageMimeType.HEIC.type
                    Media.MIME_TYPE_HEIF -> Telemetry.ImageMimeType.HEIF.type
                    else -> Telemetry.ImageMimeType.UNKNOWN.type
                }
            needsTranscodingImageInfo =
                Transcoder.ImageInfo(
                    width = image.width,
                    height = image.height,
                    sizeBytes = image.sizeInBytes,
                    mimeType = imageMimeType,
                )
            return true
        }

        return false
    }

    /** Returns details of the video that needs transcoding */
    override fun getTranscodingVideoInfo(): Transcoder.VideoInfo? {
        return needsTranscodingVideoInfo
    }

    /** Returns details of the image that needs transcoding */
    override fun getTranscodingImageInfo(): Transcoder.ImageInfo? {
        return needsTranscodingImageInfo
    }

    /** Updates the transcoded output size in bytes for the current image */
    override fun updateTranscodedSizeBytes(sizeBytes: Long) {
        needsTranscodingImageInfo = needsTranscodingImageInfo?.copy(transcodedSizeBytes = sizeBytes)
    }

    companion object {
        private const val TAG = "Transcoder"
        @VisibleForTesting const val DURATION_LIMIT_MS = 60_000L // 1 min

        // Maximum file size limit (30 MB) allowed for HEIF image transcoding. Safely accommodates
        // high-resolution mobile photos (which can reach up to ~28 MB) while protecting against
        // OutOfMemory (OOM) crashes and skipping excessively large or corrupted files.
        @VisibleForTesting const val MAX_TRANSCODING_IMAGE_SIZE_BYTES = 30 * 1024 * 1024L // 30 MB

        /**
         * Checks if the mime type is HEVC.
         *
         * @param mimeType The mime type.
         * @return True if the mime type is HEVC, false otherwise.
         */
        private fun isHevc(mimeType: String?): Boolean {
            return MIMETYPE_VIDEO_HEVC.equals(mimeType, ignoreCase = true)
        }

        /**
         * Checks if the given parameters represent HLG.
         *
         * @param colorStandard The color standard.
         * @param colorTransfer The color transfer.
         * @return True if the parameters represent HLG, false otherwise.
         */
        private fun isHlg10(colorStandard: Int?, colorTransfer: Int?): Boolean {
            return (colorStandard == COLOR_STANDARD_BT709 ||
                colorStandard == COLOR_STANDARD_BT2020) && colorTransfer == COLOR_TRANSFER_HLG
        }

        /**
         * Checks if the given parameters represent HDR10 or HDR10+.
         *
         * @param colorStandard The color standard.
         * @param colorTransfer The color transfer.
         * @return True if the parameters represent HDR10 or HDR10+, false otherwise.
         */
        private fun isHdr10OrHdr10Plus(colorStandard: Int?, colorTransfer: Int?): Boolean {
            return colorStandard == COLOR_STANDARD_BT2020 && colorTransfer == COLOR_TRANSFER_ST2084
        }

        /**
         * Checks if the given parameters represent HDR Dolby Vision.
         *
         * @param mimeType The mime type.
         * @param colorStandard The color standard.
         * @param colorTransfer The color transfer.
         * @return True if the parameters represent HDR Dolby Vision, false otherwise.
         */
        private fun isHdrDolbyVision(
            mimeType: String?,
            colorStandard: Int?,
            colorTransfer: Int?,
        ): Boolean {
            return (MIMETYPE_VIDEO_DOLBY_VISION.equals(mimeType, ignoreCase = true)) &&
                COLOR_STANDARD_BT2020 == colorStandard &&
                (colorTransfer == COLOR_TRANSFER_ST2084 || colorTransfer == COLOR_TRANSFER_HLG)
        }
    }
}
