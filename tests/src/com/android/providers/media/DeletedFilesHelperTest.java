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

import static android.provider.MediaStore.DeletedFiles.DeletedFilesColumns.MEDIA_TYPE;
import static android.provider.MediaStore.DeletedFiles.DeletedFilesColumns.VOLUME_NAME;
import static android.provider.MediaStore.DeletedFiles.DeletedFilesColumns._ID;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
import static android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.os.Bundle;
import android.platform.test.annotations.RequiresFlagsEnabled;
import android.platform.test.flag.junit.CheckFlagsRule;
import android.platform.test.flag.junit.DeviceFlagsValueProvider;
import android.provider.MediaStore.DeletedFiles.DeletedFilesColumns;

import androidx.test.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.media.dao.FileRow;
import com.android.providers.media.flags.Flags;

import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;
import org.mockito.MockitoAnnotations;

@RunWith(AndroidJUnit4.class)
@RequiresFlagsEnabled(Flags.FLAG_ENABLE_DELETED_FILES_API)
public class DeletedFilesHelperTest {
    private static final long TEST_FILE_ID = 5L;
    @Rule
    public final CheckFlagsRule mCheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule();

    private IsolatedContext mIsolatedContext;

    @Before
    public void setUp() throws Exception {
        MockitoAnnotations.initMocks(this);
        Context context = InstrumentationRegistry.getTargetContext();
        mIsolatedContext = new IsolatedContext(context, "deleted_files_test", false);

    }

    @Test
    public void testOnFileDeleted() throws Exception {
        FileRow deletedRow = FileRow.newBuilder(TEST_FILE_ID)
                .setMediaType(MEDIA_TYPE_IMAGE)
                .setVolumeName(VOLUME_EXTERNAL_PRIMARY)
                .build();

        DeletedFilesHelper.onFileDeleted(mIsolatedContext.getExternalDatabase(), deletedRow, 1L);

        // Verify that row was inserted in deleted_files table using helper query
        Bundle queryArgs = new Bundle();
        queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                DeletedFilesColumns._ID + "=?");
        queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                new String[]{String.valueOf(TEST_FILE_ID)});

        LocalCallingIdentity mockCallingIdentity = org.mockito.Mockito.mock(
                LocalCallingIdentity.class);
        when(mockCallingIdentity.hasPermission(
                LocalCallingIdentity.PERMISSION_IS_MANAGER)).thenReturn(true);

        try (Cursor c = DeletedFilesHelper.query(mIsolatedContext.getExternalDatabase(), null,
                queryArgs, null, mockCallingIdentity)) {
            assertTrue("Row was not inserted in deleted_files table", c.moveToFirst());
            assertEquals(MEDIA_TYPE_IMAGE,
                    c.getInt(c.getColumnIndexOrThrow(MEDIA_TYPE)));
            assertEquals(VOLUME_EXTERNAL_PRIMARY,
                    c.getString(c.getColumnIndexOrThrow(VOLUME_NAME)));
        }
    }

    @Test
    public void testOnFileInserted() throws Exception {
        // Record a deletion to populate table
        FileRow deletedRow = FileRow.newBuilder(TEST_FILE_ID)
                .setMediaType(MEDIA_TYPE_IMAGE)
                .setVolumeName(VOLUME_EXTERNAL_PRIMARY)
                .build();
        DeletedFilesHelper.onFileDeleted(mIsolatedContext.getExternalDatabase(), deletedRow, 1L);

        FileRow insertedRow = FileRow.newBuilder(TEST_FILE_ID).build();
        DeletedFilesHelper.onFileInserted(mIsolatedContext.getExternalDatabase(), insertedRow);

        // Verify that row was deleted from deleted_files table using helper query
        Bundle queryArgs = new Bundle();
        queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                DeletedFilesColumns._ID + "=?");
        queryArgs.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                new String[]{String.valueOf(TEST_FILE_ID)});

        LocalCallingIdentity mockCallingIdentity = org.mockito.Mockito.mock(
                LocalCallingIdentity.class);
        when(mockCallingIdentity.hasPermission(
                LocalCallingIdentity.PERMISSION_IS_MANAGER)).thenReturn(true);

        try (Cursor c = DeletedFilesHelper.query(mIsolatedContext.getExternalDatabase(), null,
                queryArgs, null, mockCallingIdentity)) {
            assertEquals("Row was not deleted from deleted_files table", 0, c.getCount());
        }
    }

    @Test
    public void testQuery() throws Exception {
        // Record deletions to populate table
        FileRow deletedRow1 = FileRow.newBuilder(TEST_FILE_ID)
                .setMediaType(MEDIA_TYPE_IMAGE)
                .setVolumeName(VOLUME_EXTERNAL_PRIMARY)
                .build();
        DeletedFilesHelper.onFileDeleted(mIsolatedContext.getExternalDatabase(), deletedRow1, 1L);

        FileRow deletedRow2 = FileRow.newBuilder(TEST_FILE_ID + 1)
                .setMediaType(MEDIA_TYPE_VIDEO)
                .setVolumeName(VOLUME_EXTERNAL_PRIMARY)
                .build();
        DeletedFilesHelper.onFileDeleted(mIsolatedContext.getExternalDatabase(), deletedRow2, 1L);

        LocalCallingIdentity mockCallingIdentity = mock(
                LocalCallingIdentity.class);
        // Mock access check to return full access
        when(mockCallingIdentity.hasPermission(
                LocalCallingIdentity.PERMISSION_IS_MANAGER)).thenReturn(true);

        Bundle queryArgs = new Bundle();
        try (Cursor result = DeletedFilesHelper.query(mIsolatedContext.getExternalDatabase(), null,
                queryArgs, null, mockCallingIdentity)) {

            assertThat(result).isNotNull();
            assertThat(result.getCount()).isEqualTo(2);

            // Verify contents
            assertTrue(result.moveToFirst());
            assertEquals(TEST_FILE_ID, result.getLong(result.getColumnIndexOrThrow(_ID)));

            assertTrue(result.moveToNext());
            assertEquals(TEST_FILE_ID + 1, result.getLong(result.getColumnIndexOrThrow(_ID)));
        }
    }
}
