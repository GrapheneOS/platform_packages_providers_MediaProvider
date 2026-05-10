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

package com.android.photopicker.features.locationmetadata

import android.net.Uri
import com.android.photopicker.data.PICKER_GET_CONTENT_SEGMENT
import com.android.photopicker.data.PICKER_SEGMENT
import com.android.photopicker.data.PICKER_TRANSCODED_SEGMENT

/** Provides methods to help modify Picker URIs for Location Metadata sharing. */
object LocationAwarePickerUriUtils {

    private const val LOCATION_ENABLED_ATTRIBUTE = ".location-true"

    /**
     * Modifies a picker URI to include the location metadata attribute if the URI type supports it.
     *
     * Note: This method should only be called when the caller has verified that location metadata
     * access was requested and the user has shared their location.
     */
    fun modifyUriForLocation(pickerUri: Uri): Uri {
        val segments = pickerUri.pathSegments

        // A valid picker provider URI always has exactly 5 segments.
        // If not, we return the unmodified URI.
        if (segments.size != 5) {
            return pickerUri
        }

        return when (segments[0]) {
            // Modifies URIs for ACTION_PICK_IMAGES / Embedded ("picker/").
            // Rule:
            // - If location metadata is requested by the caller and the user approved location
            // sharing ->
            //   return picker.location-true/
            // - If location metadata is not requested by the caller or the user denied location
            // sharing ->
            //   return unmodified picker/ (location always redacted)
            PICKER_SEGMENT,

            // Modifies URIs for Transcoded requests ("picker_transcoded/").
            // Rule:
            // - If location metadata is requested by the caller and the user approved location
            // sharing ->
            //   return picker_transcoded.location-true/
            // - Else -> return unmodified picker_transcoded/
            //
            // TODO(b/506765299): Modify picker_transcoded/ URIs for new callers
            PICKER_TRANSCODED_SEGMENT ->
                appendLocationAttributeToUri(pickerUri, LOCATION_ENABLED_ATTRIBUTE)

            // Does not modify URIs for ACTION_GET_CONTENT ("picker_get_content/").
            // Rule:
            // - Always return unmodified URI (location sharing relies on A_M_L permission check).
            //
            // TODO(b/506765299): Modify picker_get_content/ URIs for new callers
            PICKER_GET_CONTENT_SEGMENT -> pickerUri

            else -> pickerUri
        }
    }

    /** Helper method to safely append an attribute to the first segment of the URI. */
    private fun appendLocationAttributeToUri(pickerUri: Uri, attribute: String): Uri {
        val segments = pickerUri.pathSegments
        val builder = pickerUri.buildUpon().path(null)

        // Modify the first segment (e.g., "picker" -> "picker.location-true")
        builder.appendPath(segments[0] + attribute)

        // Append the remaining 4 segments unmodified
        for (i in 1 until segments.size) {
            builder.appendPath(segments[i])
        }

        return builder.build()
    }
}
