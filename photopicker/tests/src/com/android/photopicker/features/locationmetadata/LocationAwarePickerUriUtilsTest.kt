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
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.filters.SmallTest
import com.android.photopicker.data.PICKER_GET_CONTENT_SEGMENT
import com.android.photopicker.data.PICKER_SEGMENT
import com.android.photopicker.data.PICKER_TRANSCODED_SEGMENT
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Test
import org.junit.runner.RunWith

/**
 * Unit tests for [LocationAwarePickerUriUtils].
 *
 * This test suite verifies the URI modification rules for Location Metadata sharing, covering
 * Intent action / Picker segment (picker, picker_get_content, picker_transcoded).
 */
@SmallTest
@RunWith(AndroidJUnit4::class)
class LocationAwarePickerUriUtilsTest {

    companion object {
        // A standard valid picker URI has exactly 5 path segments:
        // content://authority/segment/user_id/package_name/media/media_id
        private const val BASE_URI_FORMAT =
            "content://media/%s/0/com.android.providers.media.photopicker/media/123"
    }

    /** Helper method to create a valid test URI with 5 segments for a given segment type. */
    private fun createValidTestUri(segment: String): Uri {
        return Uri.parse(String.format(BASE_URI_FORMAT, segment))
    }

    // Edge Cases: Invalid URIs & Unknown Segments

    @Test
    fun testModifyUriForLocation_invalidUriSegmentCount_returnsUnmodified() {
        // Arrange: Create a URI with fewer than 5 segments
        val invalidUri = Uri.parse("content://media/picker/0/media/123")

        // Act
        val resultUri = LocationAwarePickerUriUtils.modifyUriForLocation(pickerUri = invalidUri)

        // Assert
        assertWithMessage("Invalid URIs without exactly 5 segments should remain unmodified")
            .that(resultUri)
            .isEqualTo(invalidUri)
    }

    @Test
    fun testModifyUriForLocation_unknownSegment_returnsUnmodified() {
        // Arrange: Create a valid 5-segment URI but with an unknown segment type
        val unknownSegmentUri = createValidTestUri("picker_internal")

        // Act
        val resultUri =
            LocationAwarePickerUriUtils.modifyUriForLocation(pickerUri = unknownSegmentUri)

        // Assert
        assertWithMessage("Unknown picker segments should remain unmodified")
            .that(resultUri)
            .isEqualTo(unknownSegmentUri)
    }

    // Tests for ACTION_PICK_IMAGES ("picker/")

    @Test
    fun testModifyUriForLocation_picker_appendsLocationTrue() {
        val baseUri = createValidTestUri(PICKER_SEGMENT)
        val expectedUri = createValidTestUri("$PICKER_SEGMENT.location-true")

        val resultUri = LocationAwarePickerUriUtils.modifyUriForLocation(pickerUri = baseUri)

        assertWithMessage("picker/ should become picker.location-true/")
            .that(resultUri)
            .isEqualTo(expectedUri)
    }

    // Tests for ACTION_GET_CONTENT ("picker_get_content/")

    @Test
    fun testModifyUriForLocation_getContent_returnsUnmodified() {
        val baseUri = createValidTestUri(PICKER_GET_CONTENT_SEGMENT)

        val resultUri = LocationAwarePickerUriUtils.modifyUriForLocation(pickerUri = baseUri)

        assertWithMessage("For GET_CONTENT, picker_get_content/ should remain unmodified")
            .that(resultUri)
            .isEqualTo(baseUri)
    }

    // Tests for Transcoded Requests ("picker_transcoded/")

    @Test
    fun testModifyUriForLocation_transcoded_appendsLocationTrue() {
        val baseUri = createValidTestUri(PICKER_TRANSCODED_SEGMENT)
        val expectedUri = createValidTestUri("$PICKER_TRANSCODED_SEGMENT.location-true")

        val resultUri = LocationAwarePickerUriUtils.modifyUriForLocation(pickerUri = baseUri)

        assertWithMessage(
                "For transcoded requests, picker_transcoded/ should become picker_transcoded.location-true/"
            )
            .that(resultUri)
            .isEqualTo(expectedUri)
    }
}
