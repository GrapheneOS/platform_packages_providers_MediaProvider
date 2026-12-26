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
import static org.junit.Assume.assumeTrue;

import androidx.test.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;

@RunWith(AndroidJUnit4.class)
public class FileTrashManagerTest {

    @Test
    public void testIsAllowedToTrash_PathTraversalBypass_Blocked() {
        // Path starts with DCIM (allowed) but uses '..' to traverse into Android/data
        File fileToTrash = new File(
                "/storage/emulated/0/DCIM/../Android/data/com.example/files/foo.txt");

        // Should be blocked if isAllowedToTrash properly resolves canonical paths
        assertFalse(FileTrashManager.isAllowedToTrash(fileToTrash));
    }

    @Test
    public void testIsAllowedToTrash_AllRestrictedSystemLocations_Blocked() {
        assertFalse(
                FileTrashManager.isAllowedToTrash(new File("/storage/emulated/0/Android/data")));
        assertFalse(FileTrashManager.isAllowedToTrash(new File("/storage/emulated/0/Android/obb")));
        assertFalse(
                FileTrashManager.isAllowedToTrash(new File("/storage/emulated/0/Android/sandbox")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Android/data/com.example/files/foo.txt")));
        assertFalse(FileTrashManager.isAllowedToTrash(new File("/storage/emulated/0/.transforms")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/.transforms/hello.jpeg")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/.picker_transcoded")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/.picker_transcoded/foo.mp4")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Pictures/.thumbnails")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Pictures/.thumbnails/foo.jpg")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Movies/.thumbnails/foo.jpg")));
        assertFalse(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Music/.thumbnails/foo.jpg")));
    }

    @Test
    public void testIsAllowedToTrash_StandardPublicAndInnocentLocations_Allowed() {
        assertTrue(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Pictures/foo.jpg")));
        assertTrue(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Download/foo.txt")));
        assertTrue(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Android/media/com.example/foo.mp4")));
        assertTrue(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Pictures/.thumbnails_backup/foo.jpg")));
        assertTrue(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/My.transforms.folder/foo.jpg")));
    }

    @Test
    public void testIsAllowedToTrash_otherNamesOfDirectories() {
        for (String name : new String[] {"Andr\u200boid", "Android/da\u200bta", "Down\u200bload"}) {
            final File dir = new File("/storage/emulated/0", name);
            assumeTrue(dir.exists());
            assertFalse(FileTrashManager.isAllowedToTrash(dir));
        }
        assertTrue(FileTrashManager.isAllowedToTrash(
                new File("/storage/emulated/0/Down\u200bload/foo.txt")));
        assertTrue(FileTrashManager.isAllowedToTrash(InstrumentationRegistry.getTargetContext()
                .getExternalMediaDirs()[0]));
    }
}
