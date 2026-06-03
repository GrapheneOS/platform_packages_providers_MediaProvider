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

import static com.android.providers.media.flags.Flags.enableDeletedFilesApi;
import static com.android.providers.media.util.DatabaseUtils.bindList;

import android.content.ContentResolver;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.MediaStore.DeletedFiles;
import android.provider.MediaStore.DeletedFiles.DeletedFilesColumns;
import android.text.TextUtils;
import android.util.ArrayMap;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.providers.media.dao.FileRow;
import com.android.providers.media.util.SQLiteQueryBuilder;

import java.util.Set;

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
     * @param generation The generation number at the time of deletion.
     */
    public static void onFileDeleted(@NonNull DatabaseHelper helper, @NonNull FileRow deletedRow,
            long generation) {
        if (!helper.isExternal()) {
            return;
        }
        helper.runWithoutTransaction((db) -> {
            ContentValues values = new ContentValues();
            values.put(DeletedFilesColumns._ID, deletedRow.getId());
            values.put(DeletedFilesColumns.MEDIA_TYPE, deletedRow.getMediaType());
            values.put(DeletedFilesColumns.VOLUME_NAME, deletedRow.getVolumeName());
            values.put(DeletedFilesColumns.DELETED_GENERATION, generation);

            try {
                db.insertWithOnConflict(DeletedFiles.TABLE, /* nullColumnHack= */ null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);
            } catch (SQLException e) {
                Log.w(TAG, "Failed to record deletion tracking for row " + deletedRow.getId(), e);
            }
            return null;
        });
    }

    /**
     * Removes all recorded deletions for a specific volume.
     *
     * @param db         The writable database.
     * @param volumeName The name of the volume to remove entries for.
     */
    public static void removeDeletedFilesForVolume(@NonNull SQLiteDatabase db,
            @NonNull String volumeName) {
        db.delete(DeletedFiles.TABLE, DeletedFilesColumns.VOLUME_NAME + "=?",
                new String[]{volumeName});
    }

    /**
     * Queries the deleted files table, applying permission and volume filters.
     *
     * @param helper          The DatabaseHelper for the volume.
     * @param projection      The columns to return.
     * @param queryArgs       The query arguments.
     * @param signal          The cancellation signal.
     * @param callingIdentity The identity of the caller.
     * @return A cursor containing the results.
     */
    public static Cursor query(@NonNull DatabaseHelper helper, @Nullable String[] projection,
            @Nullable Bundle queryArgs, @Nullable CancellationSignal signal,
            @NonNull LocalCallingIdentity callingIdentity) {
        if (!enableDeletedFilesApi()) {
            throw new UnsupportedOperationException("Deleted files API is disabled");
        }
        if (!helper.isExternal()) {
            throw new UnsupportedOperationException(
                    "Deleted files only supported for external volume");
        }

        queryArgs = (queryArgs != null) ? new Bundle(queryArgs) : new Bundle();

        if (!callingIdentity.hasPermission(LocalCallingIdentity.PERMISSION_IS_MANAGER)
                && !callingIdentity.isCallingPackageLegacyWrite()) {
            // Apply filtering logic for other callers.
            final Set<Integer> allowedMediaTypes = AccessChecker.getFilteringMediaType(
                    callingIdentity,
                    /* forWrite= */ false);
            if (allowedMediaTypes.isEmpty()) {
                return new MatrixCursor(projection != null ? projection
                        : new String[]{DeletedFilesColumns._ID, DeletedFilesColumns.MEDIA_TYPE,
                                DeletedFilesColumns.DELETED_GENERATION,
                                DeletedFilesColumns.VOLUME_NAME});
            }

            String selection = DeletedFilesColumns.MEDIA_TYPE + " IN " + bindList(
                    allowedMediaTypes.toArray());
            String existingSelection = queryArgs.getString(ContentResolver.QUERY_ARG_SQL_SELECTION);
            if (TextUtils.isEmpty(existingSelection)) {
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION, selection);
            } else {
                queryArgs.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                        "(" + existingSelection + ") AND (" + selection + ")");
            }
        }
        SQLiteQueryBuilder qb = new SQLiteQueryBuilder();
        qb.setStrict(true);
        qb.setStrictColumns(true);
        qb.setStrictGrammar(true);

        ArrayMap<String, String> projectionMap = new ArrayMap<>();
        projectionMap.put(DeletedFilesColumns._ID, DeletedFilesColumns._ID);
        projectionMap.put(DeletedFilesColumns.MEDIA_TYPE, DeletedFilesColumns.MEDIA_TYPE);
        projectionMap.put(DeletedFilesColumns.DELETED_GENERATION,
                DeletedFilesColumns.DELETED_GENERATION);
        projectionMap.put(DeletedFilesColumns.VOLUME_NAME, DeletedFilesColumns.VOLUME_NAME);
        qb.setProjectionMap(projectionMap);

        qb.setTables(DeletedFiles.TABLE);

        synchronized (helper.mFilterVolumeNames) {
            qb.appendWhereStandalone(DeletedFilesColumns.VOLUME_NAME + " IN " + bindList(
                    helper.mFilterVolumeNames.toArray()));
        }
        return qb.query(helper, projection, queryArgs, signal);
    }
}
