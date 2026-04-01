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

import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;

import static com.android.providers.media.MediaProvider.MEDIAPROVIDER_PREFS;
import static com.android.providers.media.flags.Flags.enableGainmapDetection;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.media.ExifInterface;
import android.os.CancellationSignal;
import android.provider.MediaStore.Files;
import android.provider.MediaStore.Files.FileColumns;
import android.provider.MediaStore.Images.ImageColumns;
import android.provider.MediaStore.MediaColumns;
import android.text.TextUtils;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.android.modules.utils.build.SdkLevel;
import com.android.providers.media.DatabaseHelper;

import java.io.File;
import java.util.ArrayList;
import java.util.List;

/**
 * Utility class for handling gain map backfill of image files
 */
public class GainmapBackfill {
    private static final String TAG = "GainmapBackfill";

    private static final String GAINMAP_BACKFILL_COMPLETED_SHARED_PREFERENCE =
            "gainmap_backfill_completed";

    private static final String LAST_PROCESSED_ID_WITH_GAINMAP =
            "last_processed_id_with_gainmap";

    private static final String MAX_ID_BEFORE_GAINMAP_BACKFILL =
            "max_id_before_gainmap_backfill";

    private static final int GAINMAP_BACKFILL_BATCH_SIZE = 100;

    private static final int MAX_FILES_PER_IDLE_MAINTENANCE_RUN = 1000;

    /**
     * Backfill HAS_GAIN_MAP column for db rows with no gain map information
     */
    public static void backfillGainmap(Context context, DatabaseHelper externalDatabase,
            @NonNull CancellationSignal signal) {
        if (!SdkLevel.isAtLeastU() || !enableGainmapDetection()) {
            return;
        }

        SharedPreferences preferences = context.getSharedPreferences(MEDIAPROVIDER_PREFS,
                Context.MODE_PRIVATE);

        // If the backfill has already been completed in a previous run, there is no need to do
        // it again.
        if (preferences.getBoolean(GAINMAP_BACKFILL_COMPLETED_SHARED_PREFERENCE, false)) {
            return;
        }

        long maxIdBeforeGainmapBackfill = getMaxIdBeforeGainmapBackfill(
                externalDatabase, preferences);
        long lastProcessedIdWithGainmap = preferences.getLong(
                LAST_PROCESSED_ID_WITH_GAINMAP, 0);

        int totalFilesProcessed = 0;
        try {
            while (lastProcessedIdWithGainmap < maxIdBeforeGainmapBackfill
                    && totalFilesProcessed < MAX_FILES_PER_IDLE_MAINTENANCE_RUN) {
                if (signal.isCanceled()) {
                    Log.w(TAG, "Received cancellation signal while backfilling gain map");
                    break;
                }

                final long currentUpdatedId = lastProcessedIdWithGainmap;

                BackfillResult result = backfillGainmapColumns(externalDatabase, currentUpdatedId,
                        maxIdBeforeGainmapBackfill, signal);

                lastProcessedIdWithGainmap = result.mNextIdToBeProcessed;
                totalFilesProcessed += result.mProcessedCount;

                if (result.mProcessedCount == 0) {
                    break;
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Error while backfilling gainmap column", e);
        } finally {
            SharedPreferences.Editor editor = preferences.edit();
            editor.putLong(LAST_PROCESSED_ID_WITH_GAINMAP,
                    lastProcessedIdWithGainmap);
            if (lastProcessedIdWithGainmap >= maxIdBeforeGainmapBackfill) {
                editor.putBoolean(GAINMAP_BACKFILL_COMPLETED_SHARED_PREFERENCE, true);
            }
            editor.apply();
        }
    }

    /**
     * Returns latest _id which has gain map metadata after HAS_GAIN_MAP column is
     * enabled
     */
    private static long getMaxIdBeforeGainmapBackfill(DatabaseHelper externalDatabase,
            SharedPreferences preferences) {
        long maxIdBeforeGainmapBackfill = preferences.getLong(
                MAX_ID_BEFORE_GAINMAP_BACKFILL, -1);
        if (maxIdBeforeGainmapBackfill != -1) {
            return maxIdBeforeGainmapBackfill;
        }

        long latestIdInDb = externalDatabase.runWithTransaction((db) -> {
            String orderByClause = FileColumns._ID + " DESC ";
            try (Cursor c = db.query(Files.TABLE, new String[]{FileColumns._ID},
                    null, null, null,
                    null, orderByClause, /* limit */ "1")) {
                if (c.moveToFirst()) {
                    return c.getLong(0);
                }
                return 0L;
            }
        });

        SharedPreferences.Editor editor = preferences.edit();
        editor.putLong(MAX_ID_BEFORE_GAINMAP_BACKFILL, latestIdInDb);
        editor.apply();

        return latestIdInDb;
    }

    /**
     * Update gain map columns for files existing in MediaProvider db after
     * has_gain_map column update at scanItem is enabled.
     *
     * @return a BackfillResult containing the next bookmark and the count of files updated.
     */
    @VisibleForTesting
    static BackfillResult backfillGainmapColumns(DatabaseHelper externalDatabase,
            long lastProcessedId, long maxIdBeforeGainmapBackfill,
            @NonNull CancellationSignal signal) {
        ArrayList<FileInfo> filesToUpdate = new ArrayList<>();

        final long currentIdForQuery = lastProcessedId;

        externalDatabase.runWithTransaction((db) -> {
            try (Cursor c = queryForUnprocessedGainmaps(db, currentIdForQuery,
                    maxIdBeforeGainmapBackfill)) {
                while (c.moveToNext()) {
                    long fileId = c.getLong(c.getColumnIndexOrThrow(FileColumns._ID));
                    String data = c.getString(c.getColumnIndexOrThrow(FileColumns.DATA));
                    String mimeType = c.getString(c.getColumnIndexOrThrow(MediaColumns.MIME_TYPE));

                    filesToUpdate.add(new FileInfo(fileId, data, mimeType));
                }
            }
            return null;
        });

        if (filesToUpdate.isEmpty()) {
            return new BackfillResult(maxIdBeforeGainmapBackfill + 1, /* processedCount */ 0);
        }

        int evaluatedRows = 0;
        List<Long> filesWithGainmap = new ArrayList<>();

        for (FileInfo fileToUpdate : filesToUpdate) {

            if (signal != null && signal.isCanceled()) {
                Log.d(TAG, "Gain map backfill canceled due to signal. Saving progress.");
                break;
            }

            try {
                File file = new File(fileToUpdate.mFilepath);
                if (file.exists()) {
                    final ExifInterface exif = new ExifInterface(file.getAbsolutePath());
                    final XmpInterface xmp = XmpDataParser.createXmpInterface(exif);
                    final boolean hasGainmap = GainmapUtils.hasGainmap(file, fileToUpdate.mMimeType,
                            xmp);

                    if (hasGainmap) {
                        filesWithGainmap.add(fileToUpdate.mId);
                    }
                }
                evaluatedRows++;
            } catch (Exception e) {
                Log.e(TAG, "Couldn't update gain map column for " + fileToUpdate.mId, e);
            } finally {
                // Ensure the bookmark advances even if scanning the file threw an exception
                lastProcessedId = fileToUpdate.mId;
            }
        }

        if (!filesWithGainmap.isEmpty()) {
            externalDatabase.runWithTransaction((db) -> {
                ContentValues values = new ContentValues();
                values.put(ImageColumns.HAS_GAIN_MAP, 1);

                String selection = FileColumns._ID + " IN (" + TextUtils.join(",", filesWithGainmap)
                        + ")";
                db.update(Files.TABLE, values, selection, null);
                return null;
            });
        }

        Log.d(TAG, "Scanned " + evaluatedRows + " files. Expected : " + filesToUpdate.size());
        return new BackfillResult(lastProcessedId, evaluatedRows);
    }

    /**
     * Query _id, mime_type, and filepath for 100 rows where _id is
     * greater than lastProcessedId, media type is image in the order of increasing
     * _id.
     */
    private static Cursor queryForUnprocessedGainmaps(SQLiteDatabase db,
            long lastProcessedId, long maxId) {
        final String[] projection = new String[]{FileColumns._ID, FileColumns.DATA,
                MediaColumns.MIME_TYPE};
        final String selection = getSelectionString(lastProcessedId, maxId);
        final String orderByClause = FileColumns._ID + " ASC";
        return db.query(/* distinct */ true, Files.TABLE, projection, selection,
                /* selectionArgs */ null, /* groupBy */ null, /* having */ null, orderByClause,
                String.valueOf(GAINMAP_BACKFILL_BATCH_SIZE));
    }

    @NonNull
    private static String getSelectionString(long lastProcessedId, long maxId) {
        String selectRowsAfter = FileColumns._ID + " > " + lastProcessedId;
        String selectRowsBefore = FileColumns._ID + " <= " + maxId;
        String selectImages = FileColumns.MEDIA_TYPE + "=" + MEDIA_TYPE_IMAGE;
        String selectGainmapIsZero = ImageColumns.HAS_GAIN_MAP + " = 0";
        String selectModifier = FileColumns._MODIFIER + "=" + FileColumns._MODIFIER_MEDIA_SCAN;

        return selectRowsAfter + " AND " + selectRowsBefore + " AND (" + selectImages + ") AND ("
                + selectGainmapIsZero + ") AND (" + selectModifier + ")";
    }

    private static class FileInfo {
        final long mId;
        final String mFilepath;
        final String mMimeType;

        FileInfo(long id, String filepath, String mimeType) {
            this.mId = id;
            this.mFilepath = filepath;
            this.mMimeType = mimeType;
        }
    }

    static class BackfillResult {
        final long mNextIdToBeProcessed;
        final int mProcessedCount;

        /**
         * @param nextIdToBeProcessed bookmark to track progress.
         * @param processedCount total number of files processed in this batch.
         */
        BackfillResult(long nextIdToBeProcessed, int processedCount) {
            this.mNextIdToBeProcessed = nextIdToBeProcessed;
            this.mProcessedCount = processedCount;
        }
    }
}
