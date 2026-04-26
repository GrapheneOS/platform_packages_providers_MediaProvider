/*
 * Copyright (C) 2026 The Android Open Source Project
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

package com.android.providers.media;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.net.Uri;
import android.provider.MediaStore;

import androidx.test.filters.SmallTest;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.junit.runners.JUnit4;

import java.util.Arrays;
import java.util.List;

@RunWith(JUnit4.class)
@SmallTest
public class MediaStorePickerTest {

    @Test
    public void testIsNonCloudPickerUri_returnsTrue() throws Exception {
        List<Uri> nonCloudUris = Arrays.asList(
                // Standard media URI
                Uri.parse("content://media/external/images/media/1"),

                // Local picker URI (without location)
                Uri.parse("content://media/picker"
                        + "/0/com.android.providers.media.photopicker/media/1"),
                // Local picker URI (with location)
                Uri.parse("content://media/picker.location-true/"
                                + "0/com.android.providers.media.photopicker/media/1"),

                // Local picker get content URI
                Uri.parse("content://media/picker_get_content"
                                + "/0/com.android.providers.media.photopicker/media/1"),

                // --- TRANSCODED URIs (Framework defaults to true for NO_MATCH) ---
                // Local picker transcoded URI (without location)
                Uri.parse("content://media/picker_transcoded"
                                + "/0/com.android.providers.media.photopicker/media/1"),
                // Local picker transcoded URI (with location)
                Uri.parse("content://media/picker_transcoded.location-true"
                                + "/0/com.android.providers.media.photopicker/media/1"),
                // Cloud picker transcoded URI (without location) - Evaluates true due to NO_MATCH
                Uri.parse("content://media/picker_transcoded"
                        + "/0/com.google.android.apps.photos.cloudpicker/media/1"),
                // Cloud picker transcoded URI (with location) - Evaluates to true due to NO_MATCH
                Uri.parse("content://media/picker_transcoded.location-true"
                        + "/0/com.google.android.apps.photos.cloudpicker/media/1")
        );

        for (Uri uri : nonCloudUris) {
            assertTrue("Expected true for: " + uri, MediaStore.isNonCloudPickerUri(uri));
        }
    }

    @Test
    public void testIsNonCloudPickerUri_returnsFalse() throws Exception {
        List<Uri> cloudUris = Arrays.asList(
                // Cloud picker URI (without location)
                Uri.parse("content://media/picker"
                        + "/0/com.google.android.apps.photos.cloudpicker/media/1"),
                // Cloud picker URI (with location)
                Uri.parse("content://media/picker.location-true"
                        + "/0/com.google.android.apps.photos.cloudpicker/media/1"),

                // Cloud picker get content URI
                Uri.parse("content://media/picker_get_content"
                        + "/0/com.google.android.apps.photos.cloudpicker/media/1")
        );

        for (Uri uri : cloudUris) {
            assertFalse("Expected false for: " + uri, MediaStore.isNonCloudPickerUri(uri));
        }
    }


}



