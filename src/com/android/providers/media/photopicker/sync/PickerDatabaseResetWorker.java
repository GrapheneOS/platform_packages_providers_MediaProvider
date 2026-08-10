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

package com.android.providers.media.photopicker.sync;

import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getCloudAlbumFullSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getCloudAlbumsSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getCloudCategoriesSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getCloudMediaInMediaSetTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getCloudMediaSetsSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getLocalAlbumFullSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getLocalAlbumsSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getLocalCategoriesSyncTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getLocalMediaInMediaSetTracker;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.getLocalMediaSetsSyncTracker;

import static java.util.Objects.requireNonNull;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.ListenableWorker;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.data.PickerDbFacade;
import com.android.providers.media.photopicker.util.exceptions.RequestObsoleteException;
import com.android.providers.media.photopicker.v2.sqlite.CategoriesAndAlbumsCacheUtils;
import com.android.providers.media.photopicker.v2.sqlite.MediaInMediaSetsDatabaseUtil;
import com.android.providers.media.photopicker.v2.sqlite.MediaSetsDatabaseUtil;

/**
 * An idle maintenance {@link Worker} class responsible for clearing picker database cache tables
 * that cannot be reused in newer sessions.
 */
public class PickerDatabaseResetWorker extends Worker {
    private static final String TAG = "PickerDbResetWorker";

    public PickerDatabaseResetWorker(@NonNull Context context,
                                      @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
    }

    @NonNull
    @Override
    public ListenableWorker.Result doWork() {
        Log.i(TAG, "Starting Picker Database Reset Worker");

        PickerDbFacade dbFacade;
        SQLiteDatabase database;

        try {
            PickerSyncController controller =
                    requireNonNull(PickerSyncController.getInstanceOrThrow());
            dbFacade = requireNonNull(controller.getDbFacade());
            database = requireNonNull(dbFacade.getDatabase());
        } catch (IllegalStateException e) {
            Log.e(TAG, "Unable to obtain PickerSyncController", e);
            return ListenableWorker.Result.failure();
        }

        // 1. Clear Categories and Albums Cache
        try {
            clearCategoriesAndAlbumsCache(database);
        } catch (Exception e) {
            Log.e(TAG, "Failed to clear categories and albums cache", e);
        }

        // 2. Clear Media Sets Cache
        try {
            clearMediaSetsCache(database);
        } catch (Exception e) {
            Log.e(TAG, "Failed to clear media sets cache", e);
        }

        // 3. Clear Media in Media Sets Cache
        try {
            clearMediaInMediaSetsCache(database);
        } catch (Exception e) {
            Log.e(TAG, "Failed to clear media in media sets cache", e);
        }

        // 4. Clear Album Media (Local and Cloud)
        try {
            clearAlbumMedia(dbFacade, database);
        } catch (Exception e) {
            Log.e(TAG, "Failed to clear album media", e);
        }

        Log.i(TAG, "Picker Database Reset Worker completed successfully");
        return ListenableWorker.Result.success();
    }

    private void clearCategoriesAndAlbumsCache(SQLiteDatabase database)
            throws RequestObsoleteException {
        // Double-check strategy to avoid unnecessary lock contention and ensuring no sync started
        // while waiting for the lock.
        checkPendingCategoriesAndAlbumsSync();
        throwIfWorkerStopped();

        try {
            database.beginTransaction();

            checkPendingCategoriesAndAlbumsSync();
            throwIfWorkerStopped();

            CategoriesAndAlbumsCacheUtils.clearCache(database);

            if (database.inTransaction()) {
                database.setTransactionSuccessful();
            }
        } finally {
            if (database.inTransaction()) {
                database.endTransaction();
            }
        }
    }

    private void clearMediaSetsCache(SQLiteDatabase database)
            throws RequestObsoleteException {
        // Double-check strategy to avoid unnecessary lock contention and ensuring no sync started
        // while waiting for the lock.
        checkPendingMediaSetsSync();
        throwIfWorkerStopped();

        try {
            database.beginTransaction();

            checkPendingMediaSetsSync();
            throwIfWorkerStopped();

            MediaSetsDatabaseUtil.clearMediaSetsCache(database);

            if (database.inTransaction()) {
                database.setTransactionSuccessful();
            }
        } finally {
            if (database.inTransaction()) {
                database.endTransaction();
            }
        }
    }

    private void clearMediaInMediaSetsCache(SQLiteDatabase database)
            throws RequestObsoleteException {
        // Double-check strategy to avoid unnecessary lock contention and ensuring no sync started
        // while waiting for the lock.
        checkPendingMediaInMediaSetSync();
        throwIfWorkerStopped();

        try {
            database.beginTransaction();

            checkPendingMediaInMediaSetSync();
            throwIfWorkerStopped();

            MediaInMediaSetsDatabaseUtil.clearMediaInMediaSetsCache(database);

            if (database.inTransaction()) {
                database.setTransactionSuccessful();
            }
        } finally {
            if (database.inTransaction()) {
                database.endTransaction();
            }
        }
    }

    private void clearAlbumMedia(PickerDbFacade dbFacade, SQLiteDatabase database)
            throws RequestObsoleteException {
        // Double-check strategy to avoid unnecessary lock contention and ensuring no sync started
        // while waiting for the lock.
        checkPendingAlbumMediaSync();
        throwIfWorkerStopped();

        try {
            database.beginTransaction();

            checkPendingAlbumMediaSync();
            throwIfWorkerStopped();

            try (PickerDbFacade.DbWriteOperation operation =
                         dbFacade.beginClearAllAlbumMediaOperation()) {
                operation.execute(null);
                operation.setSuccess();
            }

            if (database.inTransaction()) {
                database.setTransactionSuccessful();
            }
        } finally {
            if (database.inTransaction()) {
                database.endTransaction();
            }
        }
    }

    private void checkPendingCategoriesAndAlbumsSync() throws RequestObsoleteException {
        if (!getLocalCategoriesSyncTracker().pendingSyncFutures().isEmpty()
                || !getLocalAlbumsSyncTracker().pendingSyncFutures().isEmpty()
                || !getCloudCategoriesSyncTracker().pendingSyncFutures().isEmpty()
                || !getCloudAlbumsSyncTracker().pendingSyncFutures().isEmpty()) {
            throw new RequestObsoleteException("Categories and albums sync is pending.");
        }
    }

    private void checkPendingMediaSetsSync() throws RequestObsoleteException {
        if (!getLocalMediaSetsSyncTracker().pendingSyncFutures().isEmpty()
                || !getCloudMediaSetsSyncTracker().pendingSyncFutures().isEmpty()) {
            throw new RequestObsoleteException("Media sets sync is pending.");
        }
    }

    private void checkPendingMediaInMediaSetSync() throws RequestObsoleteException {
        if (!getLocalMediaInMediaSetTracker().pendingSyncFutures().isEmpty()
                || !getCloudMediaInMediaSetTracker().pendingSyncFutures().isEmpty()) {
            throw new RequestObsoleteException("Media in media sets sync is pending.");
        }
    }

    private void checkPendingAlbumMediaSync() throws RequestObsoleteException {
        if (!getLocalAlbumFullSyncTracker().pendingSyncFutures().isEmpty()
                || !getCloudAlbumFullSyncTracker().pendingSyncFutures().isEmpty()) {
            throw new RequestObsoleteException("Album media sync is pending.");
        }
    }

    private void throwIfWorkerStopped() throws RequestObsoleteException {
        if (isStopped()) {
            throw new RequestObsoleteException("Work is stopped " + getId());
        }
    }
}
