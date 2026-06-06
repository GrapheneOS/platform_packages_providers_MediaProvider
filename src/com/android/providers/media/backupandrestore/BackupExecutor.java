/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.providers.media.backupandrestore;

import static android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY;

import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.BACKUP_COLUMNS;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.BACKUP_DIRECTORY_NAME;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.CURRENT_LEVEL_DB_VERSION_KEY;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.DEFAULT_LEVEL_DB_VERSION;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.FIELD_SEPARATOR;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.KEY_VALUE_SEPARATOR;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.LATEST_LEVEL_DB_VERSION;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.SHARED_PREFERENCE_NAME;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.isBackupAndRestoreSupported;
import static com.android.providers.media.util.Logging.TAG;

import android.annotation.SuppressLint;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.os.CancellationSignal;
import android.provider.MediaStore.Files.FileColumns;
import android.provider.MediaStore.MediaColumns;
import android.util.Log;

import com.android.providers.media.DatabaseHelper;
import com.android.providers.media.leveldb.LevelDBEntry;
import com.android.providers.media.leveldb.LevelDBInstance;
import com.android.providers.media.leveldb.LevelDBManager;
import com.android.providers.media.leveldb.LevelDBResult;

import com.google.common.collect.BiMap;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;

/**
 * Class containing implementation details for backing up files table data to leveldb.
 */
public class BackupExecutor {
    private static final String EXTERNAL_PRIMARY_VOLUME_CLAUSE =
            FileColumns.VOLUME_NAME + " = '" + VOLUME_EXTERNAL_PRIMARY + "'";

    private static final String SCANNER_AS_MODIFIER_CLAUSE = FileColumns._MODIFIER + " = 3";

    private static final String FILE_NOT_PENDING_CLAUSE = FileColumns.IS_PENDING + " = 0";

    private static final String MIME_TYPE_CLAUSE = FileColumns.MIME_TYPE + " IS NOT NULL";

    private static final String AND_CONNECTOR = " AND ";

    /**
     * Key corresponding to which last backed up generation number is stored.
     */
    private static final String LAST_BACKED_GENERATION_NUMBER_KEY = "LAST_BACKED_GENERATION_NUMBER";

    /**
     * Default value for last backed up generation number.
     */
    private static final long DEFAULT_LAST_BACKED_GENERATION_NUMBER = 0;

    /**
     * Name of files table in MediaProvider database.
     */
    private static final String FILES_TABLE_NAME = "files";

    private static final int BACKUP_ROWS_BATCH_LIMIT = 1000;
    private static final int BACKUP_ROWS_FULL_BACKUP_LIMIT = Integer.MAX_VALUE;

    /**
     * Key corresponding to the number of consecutive times the backup has failed.
     */
    static final String BACKUP_FAILURE_COUNT_KEY = "BACKUP_FAILURE_COUNT";

    /**
     * Maximum number of consecutive backup failures before we stop attempting to back up.
     */
    static final int MAX_BACKUP_FAILURES = 10;


    private final Context mContext;

    private final DatabaseHelper mExternalDatabaseHelper;

    public BackupExecutor(Context context, DatabaseHelper databaseHelper) {
        mContext = context;
        mExternalDatabaseHelper = databaseHelper;
    }

    /**
     * Performs a backup of MediaProvider metadata to LevelDB.
     *
     * @param signal a {@link CancellationSignal} to cancel the backup in progress
     * @param doFullBackup if {@code true}, the backup processes all pending files.
     *                     If {@code false}, only a single batch is processed.
     */
    public void doBackup(CancellationSignal signal, boolean doFullBackup) {
        if (!isBackupAndRestoreSupported(mContext)) {
            Log.v(TAG, "Backup is unsupported");
            deleteLevelDbInstanceAndBackDirectory();
            return;
        }

        if (hasReachedMaxBackupFailures()) {
            Log.v(TAG, "Backup has failed repeatedly.");
            deleteLevelDbInstanceAndBackDirectory();
            return;
        }

        Log.v(TAG, "Backup is enabled");
        String backupPath = getBackupFilePath(mContext);
        Optional<LevelDBInstance> instance = LevelDBManager.getInstance(backupPath);

        Optional<Long> startGeneration = Optional.empty();
        if (instance.isPresent()) {
            startGeneration = determineStartGeneration(instance.get());
        }

        if (startGeneration.isEmpty()) {
            // We have determined level db needs to be recreated. This is because either level db
            // instance is not available or there is a version mismatch or data in level db is
            // inconsistent.
            instance = LevelDBManager.recreate(backupPath);
            if (instance.isEmpty()) {
                Log.e(TAG, "LevelDB Instance missing after recreation, skipping backup.");
                incrementBackupFailureCount();
                return;
            }
            startGeneration = Optional.of(DEFAULT_LAST_BACKED_GENERATION_NUMBER);
        }

        try {
            performBackup(instance.get(), startGeneration.get(), signal, doFullBackup);
            resetBackupFailureCount();
        } catch (Exception e) {
            Log.e(TAG, "Failed to perform backup, marking as corrupted", e);
            incrementBackupFailureCount();
        }
    }

    private void deleteLevelDbInstanceAndBackDirectory() {
        String backupPath = getBackupFilePath(mContext);
        if (LevelDBManager.isLevelDbPresentForPath(backupPath)) {
            Log.v(TAG, "Deleting backup directory");
            // deletes the instance as well as the backup directory (and its contents)
            LevelDBManager.delete(backupPath);
            return;
        }

        File backupDir = new File(backupPath);
        if (backupDir.exists() && backupDir.isDirectory()) {
            for (File file : backupDir.listFiles()) {
                file.delete();
            }
            backupDir.delete();
        }
    }

    /**
     * Determines where the backup should start.
     *
     * @return An Optional containing the generation to start from, or an empty Optional
     *         if a full re-sync is required due to version mismatch or data inconsistency.
     */
    private Optional<Long> determineStartGeneration(LevelDBInstance instance) {
        try {
            long lastBackedUpGen = getLastBackedUpGenerationNumber(instance);
            long currentDbGen = mExternalDatabaseHelper.runWithoutTransaction(
                    DatabaseHelper::getGeneration);
            long currentLevelDbVersion = getCurrentLevelDbVersion(instance);

            boolean versionMismatch = currentLevelDbVersion < LATEST_LEVEL_DB_VERSION;
            boolean dataInconsistent = currentDbGen < lastBackedUpGen;

            if (versionMismatch || dataInconsistent) {
                Log.v(TAG, "Full re-sync required. Version mismatch: " + versionMismatch
                        + " Data Inconsistent " + dataInconsistent);
                return Optional.empty();
            }

            return Optional.of(lastBackedUpGen);
        } catch (Exception e) {
            Log.e(TAG, "Failed to determine start generation.", e);
            return Optional.empty();
        }
    }

    private void performBackup(LevelDBInstance instance, long startGen,
            CancellationSignal signal, boolean doFullBackup) {
        if (signal != null && signal.isCanceled()) {
            Log.v(TAG, "Cancellation signal received. Skipping data backup.");
            return;
        }

        Log.v(TAG, "Starting backup from generation: " + startGen);

        long lastBackedUpGen = backupData(instance, startGen, signal, doFullBackup);
        updateLastBackedUpGenerationNumber(instance, lastBackedUpGen);
        setLatestLevelDbVersion(instance);
    }

    @SuppressLint("Range")
    private long backupData(LevelDBInstance instance, long lastBackedUpGenerationNumber,
            CancellationSignal signal, boolean doFullBackup) {
        List<String> queryColumns = new ArrayList<>(BACKUP_COLUMNS);
        queryColumns.addAll(Arrays.asList(FileColumns.DATA, FileColumns.GENERATION_MODIFIED));
        final String selectionClause = prepareSelectionClause(lastBackedUpGenerationNumber);
        int limit = doFullBackup ? BACKUP_ROWS_FULL_BACKUP_LIMIT : getBackupRowsBatchLimit();
        return mExternalDatabaseHelper.runWithTransaction((db) -> {
            long maxGeneration = lastBackedUpGenerationNumber;
            try (Cursor c = db.query(true, FILES_TABLE_NAME,
                    queryColumns.stream().toArray(String[]::new),
                    selectionClause, null, null, null, MediaColumns.GENERATION_MODIFIED + " ASC",
                    String.valueOf(limit), signal)) {
                while (c.moveToNext()) {
                    if (signal != null && signal.isCanceled()) {
                        Log.i(TAG, "Received a cancellation signal during the backup process");
                        break;
                    }

                    backupDataValues(instance, c);
                    maxGeneration = Math.max(maxGeneration,
                            c.getLong(c.getColumnIndex(FileColumns.GENERATION_MODIFIED)));
                }
            } catch (Exception e) {
                Log.e(TAG, "Failure in backing up for B&R ", e);
                // Propagate up to performBackup to set corruption flag
                throw new IllegalStateException("Database query failed", e);
            }

            return maxGeneration;
        });
    }

    @SuppressLint("Range")
    private void backupDataValues(LevelDBInstance instance, Cursor c) {
        String data = c.getString(c.getColumnIndex(FileColumns.DATA));
        // Skip backing up directories
        if (new File(data).isDirectory()) {
            return;
        }

        LevelDBResult result = instance.insert(new LevelDBEntry(data, serialiseValueString(c)));
        if (!result.isSuccess()) {
            throw new IllegalStateException("Failed to insert backup data into LevelDB: "
                    + result.getErrorMessage());
        }
    }

    private static String serialiseValueString(Cursor c) {
        StringBuilder sb = new StringBuilder();
        BiMap<String, String> columnToIdBiMap =  BackupAndRestoreUtils.sIdToColumnBiMap.inverse();
        for (String backupColumn : BACKUP_COLUMNS) {
            Optional<String> optionalValue = extractValue(c, backupColumn);
            if (optionalValue.isEmpty()) {
                continue;
            }

            sb.append(columnToIdBiMap.get(backupColumn)).append(KEY_VALUE_SEPARATOR).append(
                    optionalValue.get());
            sb.append(FIELD_SEPARATOR);
        }
        return sb.toString();
    }

    @SuppressLint("Range")
    static Optional<String> extractValue(Cursor c, String col) {
        int columnIndex = c.getColumnIndex(col);
        int fieldType = c.getType(columnIndex);
        switch (fieldType) {
            case Cursor.FIELD_TYPE_STRING -> {
                String stringValue = c.getString(columnIndex);
                if (stringValue == null || stringValue.isEmpty()) {
                    return Optional.empty();
                }
                return Optional.of(stringValue);
            }
            case Cursor.FIELD_TYPE_INTEGER -> {
                long longValue = c.getLong(columnIndex);
                return Optional.of(String.valueOf(longValue));
            }
            case Cursor.FIELD_TYPE_FLOAT -> {
                float floatValue = c.getFloat(columnIndex);
                return Optional.of(String.valueOf(floatValue));
            }
            case Cursor.FIELD_TYPE_BLOB -> {
                byte[] bytes = c.getBlob(columnIndex);
                if (bytes == null || bytes.length == 0) {
                    return Optional.empty();
                }
                return Optional.of(new String(bytes));
            }
            case Cursor.FIELD_TYPE_NULL -> {
                return Optional.empty();
            }
            default -> {
                Log.e(TAG, "Column type not supported for backup: " + col);
                return Optional.empty();
            }
        }
    }

    private String prepareSelectionClause(long lastBackedUpGenerationNumber) {
        // Last scan might have not finished for last gen number if cancellation signal is triggered
        final String generationClause = FileColumns.GENERATION_MODIFIED + " >= "
                + lastBackedUpGenerationNumber;
        // Only scanned files are expected to have corresponding metadata in DB, hence this check.
        return generationClause
                + AND_CONNECTOR
                + EXTERNAL_PRIMARY_VOLUME_CLAUSE
                + AND_CONNECTOR
                + FILE_NOT_PENDING_CLAUSE
                + AND_CONNECTOR
                + MIME_TYPE_CLAUSE
                + AND_CONNECTOR
                + SCANNER_AS_MODIFIER_CLAUSE;
    }

    private long getLastBackedUpGenerationNumber(LevelDBInstance instance) {
        LevelDBResult levelDBResult = instance.query(LAST_BACKED_GENERATION_NUMBER_KEY);
        if (!levelDBResult.isSuccess() && !levelDBResult.isNotFound()) {
            throw new IllegalStateException("Error in fetching last backed up generation number : "
                    + levelDBResult.getErrorMessage());
        }

        String value = levelDBResult.getValue();
        if (levelDBResult.isNotFound() || value == null || value.isEmpty()) {
            return DEFAULT_LAST_BACKED_GENERATION_NUMBER;
        }

        return Long.parseLong(value);
    }

    private long getCurrentLevelDbVersion(LevelDBInstance instance) {
        LevelDBResult levelDBResult = instance.query(CURRENT_LEVEL_DB_VERSION_KEY);
        if (!levelDBResult.isSuccess() && !levelDBResult.isNotFound()) {
            throw new IllegalStateException("Error in fetching current level db version : "
                    + levelDBResult.getErrorMessage());
        }

        String value = levelDBResult.getValue();

        if (levelDBResult.isNotFound() || value == null || value.isEmpty()) {
            return DEFAULT_LEVEL_DB_VERSION;
        }

        return Long.parseLong(value);
    }

    private void updateLastBackedUpGenerationNumber(LevelDBInstance instance,
            long lastGenerationNumber) {
        LevelDBResult levelDBResult = instance.insert(
                new LevelDBEntry(LAST_BACKED_GENERATION_NUMBER_KEY,
                        String.valueOf(lastGenerationNumber)));
        if (!levelDBResult.isSuccess()) {
            throw new IllegalStateException("Error in inserting last backed up generation number : "
                    + levelDBResult.getErrorMessage());
        }
    }

    private void setLatestLevelDbVersion(LevelDBInstance instance) {
        LevelDBResult levelDBResult = instance.insert(
                new LevelDBEntry(CURRENT_LEVEL_DB_VERSION_KEY,
                        String.valueOf(LATEST_LEVEL_DB_VERSION)));
        if (!levelDBResult.isSuccess()) {
            throw new IllegalStateException("Error in inserting level db version : "
                    + levelDBResult.getErrorMessage());
        }
    }

    /**
     * Returns backup file path based on the volume name.
     */
    static String getBackupFilePath(Context context) {
        String backupDirectory =
                context.getFilesDir().getAbsolutePath() + "/" + BACKUP_DIRECTORY_NAME + "/";
        File backupDir = new File(backupDirectory + VOLUME_EXTERNAL_PRIMARY + "/");
        if (!backupDir.exists()) {
            backupDir.mkdirs();
        }

        return backupDir.getAbsolutePath();
    }

    /**
     * Removes entry for given file path from Backup.
     */
    public void deleteBackupForPath(String path) {
        if (isBackupAndRestoreSupported(mContext) && path != null) {
            if (hasReachedMaxBackupFailures()) {
                return;
            }

            Optional<LevelDBInstance> instance =
                    LevelDBManager.getInstance(getBackupFilePath(mContext));
            if (instance.isEmpty()) {
                Log.e(TAG, "LevelDB Instance is missing, skipping delete path from backup.");
                return;
            }
            try {
                instance.get().delete(path);
            } catch (Exception e) {
                Log.e(TAG,  "Failure in path delete from backup", e);
            }
        }
    }

    /**
     * @return true if the backup has failed for more than or equal to the max threshold.
     */
    private boolean hasReachedMaxBackupFailures() {
        return mContext.getSharedPreferences(SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE)
                .getInt(BACKUP_FAILURE_COUNT_KEY, 0) >= MAX_BACKUP_FAILURES;
    }

    /**
     * Increments the backup failure counter in SharedPreferences.
     */
    private void incrementBackupFailureCount() {
        SharedPreferences prefs = mContext.getSharedPreferences(
                SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE);
        int currentCount = prefs.getInt(BACKUP_FAILURE_COUNT_KEY, 0);
        prefs.edit().putInt(BACKUP_FAILURE_COUNT_KEY, currentCount + 1).apply();
    }

    /**
     * Resets the backup failure counter in SharedPreferences upon a successful backup.
     */
    private void resetBackupFailureCount() {
        mContext.getSharedPreferences(SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE)
                .edit().remove(BACKUP_FAILURE_COUNT_KEY).apply();
    }

    protected int getBackupRowsBatchLimit() {
        return BACKUP_ROWS_BATCH_LIMIT;
    }
}
