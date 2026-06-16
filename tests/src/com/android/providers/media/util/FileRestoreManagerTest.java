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

package com.android.providers.media.util;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import androidx.test.runner.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;

@RunWith(AndroidJUnit4.class)
public class FileRestoreManagerTest {

    @Test
    public void testIsFileAllowedToRestore_AllRestrictedSystemLocations_Blocked() throws Exception {
        File dummyTrash = new File("/storage/emulated/0/.trash-storage/dummy/.trashed-123-foo.jpg");

        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Android/data")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Android/obb")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Android/sandbox")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Android/data/com.example/files")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/.transforms")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/.transforms/subfolder")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/.picker_transcoded")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/.picker_transcoded/subfolder")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Pictures/.thumbnails")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Movies/.thumbnails")));
        assertFalse(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Music/.thumbnails")));
    }

    @Test
    public void testIsFileAllowedToRestore_StandardPublicAndInnocentLocations_Allowed()
            throws Exception {
        File dummyTrash = new File("/storage/emulated/0/.trash-storage/dummy/.trashed-123-foo.jpg");

        assertTrue(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Pictures")));
        assertTrue(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Download")));
        assertTrue(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Android/media/com.example")));
        assertTrue(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/Pictures/.thumbnails_backup")));
        assertTrue(FileRestoreManager.isFileAllowedToRestore(dummyTrash,
                new File("/storage/emulated/0/My.transforms.folder")));
    }

    @Test
    public void testIsValidRestoreOperation_OriginalLocation_Allowed() {
        String trashedPath = "/storage/emulated/0/.trash-storage/Pictures/.trashed-123-photo.jpg";
        String restoredPath = "/storage/emulated/0/Pictures/photo.jpg";

        // Must pass
        assertTrue(FileRestoreManager.isValidRestoreOperation(trashedPath, restoredPath));
    }

    @Test
    public void testIsValidRestoreOperation_CustomPublicLocation_Allowed() {
        String trashedPath = "/storage/emulated/0/.trash-storage/Pictures/.trashed-123-photo.jpg";
        String customRestoredPath = "/storage/emulated/0/Download/photo.jpg";

        // Must now successfully pass with our updated validator logic
        assertTrue(FileRestoreManager.isValidRestoreOperation(trashedPath, customRestoredPath));
    }

    @Test
    public void testIsValidRestoreOperation_CustomRestrictedLocation_Blocked() {
        String trashedPath = "/storage/emulated/0/.trash-storage/Pictures/.trashed-123-photo.jpg";
        String restrictedRestoredPath = "/storage/emulated/0/Android/data/com.example/photo.jpg";

        // Must be blocked because the target is restricted
        assertFalse(
                FileRestoreManager.isValidRestoreOperation(trashedPath, restrictedRestoredPath));
    }


}
