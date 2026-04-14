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

import android.content.ContentValues;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.provider.MediaStore.DeletedFiles;
import android.provider.MediaStore.DeletedFiles.DeletedFilesColumns;
import android.util.Log;

import androidx.annotation.NonNull;

import com.android.providers.media.dao.FileRow;

/**
 * Helper class to handle deleted files tracking.
 */
public class DeletedFilesHelper {
    private static final String TAG = "DeletedFilesHelper";

    private DeletedFilesHelper() {
    }

    /**
     * Handles cleanup of the deleted files table when a file is re-inserted.
     *
     * @param helper      The DatabaseHelper for the volume.
     * @param insertedRow The row that was inserted.
     */
    public static void onFileInserted(@NonNull DatabaseHelper helper,
            @NonNull FileRow insertedRow) {
        if (!helper.isExternal()) {
            return;
        }
        helper.runWithoutTransaction((db) -> {
            db.delete(DeletedFiles.TABLE, /* whereClause= */ DeletedFilesColumns._ID + "=?",
                    /* whereArgs= */ new String[]{String.valueOf(insertedRow.getId())});
            return null;
        });
    }

    /**
     * Records a file deletion in the deleted files table.
     *
     * @param helper     The DatabaseHelper for the volume.
     * @param deletedRow The row that was deleted.
     */
    public static void onFileDeleted(@NonNull DatabaseHelper helper, @NonNull FileRow deletedRow) {
        if (!helper.isExternal()) {
            return;
        }
        helper.runWithoutTransaction((db) -> {
            ContentValues values = new ContentValues();
            values.put(DeletedFilesColumns._ID, deletedRow.getId());
            values.put(DeletedFilesColumns.MEDIA_TYPE, deletedRow.getMediaType());
            values.put(DeletedFilesColumns.VOLUME_NAME, deletedRow.getVolumeName());
            values.put(DeletedFilesColumns.DELETED_GENERATION, DatabaseHelper.getGeneration(db));

            try {
                db.insertWithOnConflict(DeletedFiles.TABLE, /* nullColumnHack= */ null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
            } catch (SQLException e) {
                Log.w(TAG, "Failed to record deletion tracking for row " + deletedRow.getId(), e);
            }
            return null;
        });
    }
}
