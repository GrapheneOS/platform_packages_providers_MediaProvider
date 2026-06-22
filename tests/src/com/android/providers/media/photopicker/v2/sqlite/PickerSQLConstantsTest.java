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

package com.android.providers.media.photopicker.v2.sqlite;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertThrows;

import android.util.Pair;

import com.android.providers.media.photopicker.v2.model.MediaGroup;

import org.junit.Test;

public class PickerSQLConstantsTest {

    @Test
    public void testGetPredefinedSortOrder_pinnedItems() {
        for (int i = 0; i < PickerSQLConstants.PINNED_CATEGORIES_AND_ALBUMS_ORDER.size(); i++) {
            Pair<MediaGroup, String> pair =
                    PickerSQLConstants.PINNED_CATEGORIES_AND_ALBUMS_ORDER.get(i);
            // Create a new String instance to ensure value/deep equality is tested,
            // rather than reference identity.
            String idCopy = new String(pair.second);
            assertEquals(i, PickerSQLConstants.getPredefinedSortOrder(pair.first, idCopy));
        }
    }

    @Test
    public void testGetPredefinedSortOrder_nonPinnedItems() {
        assertEquals(Integer.MAX_VALUE, PickerSQLConstants.getPredefinedSortOrder(
                MediaGroup.ALBUM, "random_album_id"));
        assertEquals(Integer.MAX_VALUE, PickerSQLConstants.getPredefinedSortOrder(
                MediaGroup.CATEGORY, "random_category_id"));
    }

    @Test
    public void testGetPredefinedSortOrder_nullParameters() {
        assertThrows(NullPointerException.class, () ->
                PickerSQLConstants.getPredefinedSortOrder(null, "some_id"));
        assertThrows(NullPointerException.class, () ->
                PickerSQLConstants.getPredefinedSortOrder(MediaGroup.ALBUM, null));
    }
}
