/*
 * Copyright (C) 2023 The Android Open Source Project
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

import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markAlbumMediaSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markAllMediaInMediaSetsSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markAllSearchResultsSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markAlbumsSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markCategoriesSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markMediaInMediaSetSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markMediaSetsSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markSearchResultsSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.trackNewAlbumMediaSyncRequests;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.trackNewCategoriesAndAlbumsSyncRequest;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.trackNewMediaInMediaSetSyncRequest;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.trackNewMediaSetsSyncRequest;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.trackNewSearchResultsSyncRequests;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.trackNewSyncRequests;

import static java.util.Objects.requireNonNull;

import android.content.Context;
import android.content.Intent;
import android.util.Log;

import androidx.annotation.IntDef;
import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.work.Constraints;
import androidx.work.Data;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.ExistingWorkPolicy;
import androidx.work.OneTimeWorkRequest;
import androidx.work.Operation;
import androidx.work.OutOfQuotaPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;
import androidx.work.Worker;

import com.android.modules.utils.BackgroundThread;
import com.android.providers.media.ConfigStore;
import com.android.providers.media.WorkManagerInitializer;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.photopicker.data.PickerSyncRequestExtras;
import com.android.providers.media.photopicker.v2.model.MediaInMediaSetSyncRequestParams;
import com.android.providers.media.photopicker.v2.model.MediaSetsSyncRequestParams;

import com.google.common.util.concurrent.ListenableFuture;

import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.CancellationException;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;


/**
 * This class manages all the triggers for Picker syncs.
 * <p></p>
 * There are different use cases for triggering a sync:
 * <p>
 * 1. Proactive sync - these syncs are proactively performed to minimize the changes that need to be
 *      synced when the user opens the Photo Picker. The sync should only be performed if the device
 *      state allows it.
 * <p>
 * 2. Reactive sync - these syncs are triggered by the user opening the Photo Picker. These should
 *      be run immediately since the user is likely to be waiting for the sync response on the UI.
 */
public class PickerSyncManager {
    private static final String TAG = "SyncWorkManager";
    public static final int SYNC_LOCAL_ONLY = 1;
    public static final int SYNC_CLOUD_ONLY = 2;
    public static final int SYNC_LOCAL_AND_CLOUD = 3;
    public static final int SYNC_MEDIA_GRANTS = 4;

    @IntDef(value = { SYNC_LOCAL_ONLY, SYNC_CLOUD_ONLY, SYNC_LOCAL_AND_CLOUD, SYNC_MEDIA_GRANTS })
    @Retention(RetentionPolicy.SOURCE)
    public @interface SyncSource {}

    public static final int SYNC_RESET_MEDIA = 1;
    public static final int SYNC_RESET_ALBUM = 2;

    @IntDef(value = {SYNC_RESET_MEDIA, SYNC_RESET_ALBUM})
    @Retention(RetentionPolicy.SOURCE)
    public @interface SyncResetType {}

    /** Clears all search requests and search results from the database. */
    public static final int SEARCH_RESULTS_FULL_CACHE_RESET = 1;
    /** Clears search results and suggestions of the local or cloud provider from the database. */
    public static final int SEARCH_PARTIAL_CACHE_RESET = 2;
    /** Clears all expired history and cached suggestions from the database. */
    public static final int EXPIRED_SUGGESTIONS_RESET = 3;

    @IntDef(value = {
            SEARCH_RESULTS_FULL_CACHE_RESET,
            SEARCH_PARTIAL_CACHE_RESET,
            EXPIRED_SUGGESTIONS_RESET})
    @Retention(RetentionPolicy.SOURCE)
    public @interface SearchCacheResetType {}

    @VisibleForTesting(otherwise = VisibleForTesting.PACKAGE_PRIVATE)
    public static final String SYNC_WORKER_INPUT_AUTHORITY = "INPUT_AUTHORITY";
    @VisibleForTesting(otherwise = VisibleForTesting.PACKAGE_PRIVATE)
    public static final String SYNC_WORKER_INPUT_SYNC_SOURCE = "INPUT_SYNC_TYPE";
    static final String SYNC_WORKER_INPUT_RESET_TYPE = "INPUT_RESET_TYPE";
    static final String SYNC_WORKER_INPUT_ALBUM_ID = "INPUT_ALBUM_ID";
    static final String SYNC_WORKER_INPUT_SEARCH_REQUEST_ID = "INPUT_SEARCH_REQUEST_ID";
    static final String SYNC_WORKER_INPUT_CATEGORY_ID = "INPUT_CATEGORY_ID";
    static final String SYNC_WORKER_INPUT_MEDIA_SET_ID = "INPUT_MEDIA_SET_ID";
    static final String SYNC_WORKER_INPUT_MEDIA_SET_PICKER_ID = "INPUT_MEDIA_SET_PICKER_ID";
    @VisibleForTesting(otherwise = VisibleForTesting.PACKAGE_PRIVATE)
    public static final String SYNC_WORKER_INPUT_ALLOWED_PROVIDERS = "INPUT_ALLOWED_PROVIDERS";
    static final String SYNC_WORKER_INPUT_INTENT_ACTION = "INPUT_INTENT_ACTION";
    static final String SYNC_WORKER_INPUT_CALLING_UID = "INPUT_CALLING_UID";
    static final String SYNC_WORKER_TAG_IS_PERIODIC = "PERIODIC";
    static final long PROACTIVE_SYNC_DELAY_MS = 1500;
    private static final int SYNC_MEDIA_PERIODIC_WORK_INTERVAL = 4; // Time unit is hours.
    private static final int RESET_DATABASE_PERIODIC_WORK_INTERVAL = 12; // Time unit is hours.
    private static final int ENQUEUE_MAX_WAIT_TIME_SECONDS = 10;
    // Time unit is days.
    private static final int RESET_SEARCH_SUGGESTIONS_PERIODIC_WORK_INTERVAL = 1;
    static final int SEARCH_RESULTS_RESET_DELAY = 30; // Time unit is minutes.

    public static final String PERIODIC_SYNC_WORK_NAME;
    private static final String PROACTIVE_LOCAL_SYNC_WORK_NAME;
    private static final String PROACTIVE_SYNC_WORK_NAME;
    public static final String IMMEDIATE_LOCAL_SYNC_WORK_NAME;
    private static final String IMMEDIATE_CLOUD_SYNC_WORK_NAME;
    public static final String IMMEDIATE_ALBUM_SYNC_WORK_NAME;
    public static final String IMMEDIATE_LOCAL_SEARCH_SYNC_WORK_NAME;
    public static final String IMMEDIATE_CLOUD_SEARCH_SYNC_WORK_NAME;
    public static final String IMMEDIATE_LOCAL_MEDIA_SETS_SYNC_WORK_NAME;
    public static final String IMMEDIATE_CLOUD_MEDIA_SETS_SYNC_WORK_NAME;
    public static final String IMMEDIATE_LOCAL_MEDIA_IN_MEDIA_SET_SYNC_WORK_NAME;
    public static final String IMMEDIATE_CLOUD_MEDIA_IN_MEDIA_SET_SYNC_WORK_NAME;
    public static final String IMMEDIATE_LOCAL_CATEGORIES_AND_ALBUMS_SYNC_WORK_NAME;
    public static final String IMMEDIATE_CLOUD_CATEGORIES_AND_ALBUMS_SYNC_WORK_NAME;
    public static final String SEARCH_CACHE_RESET_WORK_NAME;
    public static final String PERIODIC_SEARCH_SUGGESTIONS_RESET_WORK_NAME;
    public static final String PERIODIC_ALBUM_RESET_WORK_NAME;
    public static final String PERIODIC_DATABASE_RESET_WORK_NAME;
    private static final String ENDLESS_WORK_NAME;
    public static final String IMMEDIATE_GRANTS_SYNC_WORK_NAME;
    public static final String SHOULD_SYNC_GRANTS;
    public static final String EXTRA_MIME_TYPES;

    static {
        final String syncPeriodicPrefix = "SYNC_MEDIA_PERIODIC_";
        final String syncProactivePrefix = "SYNC_MEDIA_PROACTIVE_";
        final String syncImmediatePrefix = "SYNC_MEDIA_IMMEDIATE_";
        final String syncSearchResultsImmediatePrefix = "SYNC_SEARCH_RESULTS_IMMEDIATE_";
        final String syncMediaSetsImmediatePrefix = "SYNC_MEDIA_SETS_IMMEDIATE_";
        final String syncMediaInMediaSetImmediatePrefix = "SYNC_MEDIA_IN_MEDIA_SET_IMMEDIATE";
        final String syncCategoriesAndAlbumsImmediatePrefix =
                "SYNC_CATEGORIES_AND_ALBUMS_IMMEDIATE_";
        final String syncAllSuffix = "ALL";
        final String syncLocalSuffix = "LOCAL";
        final String syncCloudSuffix = "CLOUD";
        final String syncGrantsSuffix = "GRANTS";

        PERIODIC_ALBUM_RESET_WORK_NAME = "RESET_ALBUM_MEDIA_PERIODIC";
        PERIODIC_DATABASE_RESET_WORK_NAME = "RESET_DATABASE_PERIODIC";
        PERIODIC_SYNC_WORK_NAME = syncPeriodicPrefix + syncAllSuffix;
        PROACTIVE_LOCAL_SYNC_WORK_NAME = syncProactivePrefix + syncLocalSuffix;
        PROACTIVE_SYNC_WORK_NAME = syncProactivePrefix + syncAllSuffix;
        IMMEDIATE_GRANTS_SYNC_WORK_NAME = syncImmediatePrefix + syncGrantsSuffix;
        IMMEDIATE_LOCAL_SYNC_WORK_NAME = syncImmediatePrefix + syncLocalSuffix;
        IMMEDIATE_CLOUD_SYNC_WORK_NAME = syncImmediatePrefix + syncCloudSuffix;
        IMMEDIATE_ALBUM_SYNC_WORK_NAME = "SYNC_ALBUM_MEDIA_IMMEDIATE";
        IMMEDIATE_LOCAL_SEARCH_SYNC_WORK_NAME = syncSearchResultsImmediatePrefix + syncLocalSuffix;
        // Use this work name to schedule cloud search results sync and cloud search results
        // reset both.
        IMMEDIATE_CLOUD_SEARCH_SYNC_WORK_NAME = syncSearchResultsImmediatePrefix + syncCloudSuffix;
        IMMEDIATE_LOCAL_MEDIA_SETS_SYNC_WORK_NAME = syncMediaSetsImmediatePrefix + syncLocalSuffix;
        IMMEDIATE_CLOUD_MEDIA_SETS_SYNC_WORK_NAME = syncMediaSetsImmediatePrefix + syncCloudSuffix;
        IMMEDIATE_LOCAL_MEDIA_IN_MEDIA_SET_SYNC_WORK_NAME =
                syncMediaInMediaSetImmediatePrefix + syncLocalSuffix;
        IMMEDIATE_CLOUD_MEDIA_IN_MEDIA_SET_SYNC_WORK_NAME =
                syncMediaInMediaSetImmediatePrefix + syncCloudSuffix;
        IMMEDIATE_LOCAL_CATEGORIES_AND_ALBUMS_SYNC_WORK_NAME =
                syncCategoriesAndAlbumsImmediatePrefix + syncLocalSuffix;
        IMMEDIATE_CLOUD_CATEGORIES_AND_ALBUMS_SYNC_WORK_NAME =
                syncCategoriesAndAlbumsImmediatePrefix + syncCloudSuffix;
        SEARCH_CACHE_RESET_WORK_NAME = "SEARCH_CACHE_FULL_RESET";
        PERIODIC_SEARCH_SUGGESTIONS_RESET_WORK_NAME = "RESET_SEARCH_SUGGESTIONS";
        ENDLESS_WORK_NAME = "ENDLESS_WORK";
        SHOULD_SYNC_GRANTS = "SHOULD_SYNC_GRANTS";
        EXTRA_MIME_TYPES = "mime_types";
    }

    @Nullable private final WorkManager mWorkManager;
    private final Context mContext;

    public PickerSyncManager(@Nullable WorkManager workManager, @NonNull Context context) {
        mWorkManager = workManager;
        mContext = requireNonNull(context);
    }

    @Nullable
    private WorkManager getWorkManager() {
        if (mWorkManager != null) {
            return mWorkManager;
        }
        return WorkManagerInitializer.getWorkManager(mContext);
    }

    /**
     * Schedule proactive periodic media syncs.
     *
     * @param configStore And instance of {@link ConfigStore} that holds all config info.
     */
    public void schedulePeriodicSync(@NonNull ConfigStore configStore) {
        schedulePeriodicSync(configStore, /* periodicSyncInitialDelay */10000L);
    }

    /**
     * Schedule proactive periodic media syncs.
     *
     * @param configStore And instance of {@link ConfigStore} that holds all the config info.
     * @param periodicSyncInitialDelay Initial delay of periodic sync in milliseconds.
     */
    public void schedulePeriodicSync(
            @NonNull ConfigStore configStore,
            long periodicSyncInitialDelay) {
        requireNonNull(configStore);

        // Move to a background thread to remove from MediaProvider boot path.
        BackgroundThread.getHandler().postDelayed(
                () -> {
                    try {
                        setUpEndlessWork();
                        setUpPeriodicWork(configStore);
                    } catch (RuntimeException e) {
                        Log.e(TAG, "Could not schedule workers", e);
                    }
                },
                periodicSyncInitialDelay
        );

        // Subscribe to device config changes so we can enable periodic workers if Cloud
        // Photopicker is enabled.
        configStore.addOnChangeListener(
                BackgroundThread.getExecutor(),
                () -> setUpPeriodicWork(configStore));
    }

    /**
     * Will register new unique {@link Worker} for periodic sync and picker database maintenance if
     * the cloud photopicker experiment is currently enabled.
     */
    private void setUpPeriodicWork(@NonNull ConfigStore configStore) {
        requireNonNull(configStore);
        WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, "
                    + "cannot proceed with scheduling or cancelling periodic work.");
            return;
        }
        try {
            if (configStore.isCloudMediaInPhotoPickerEnabled()) {
                PickerSyncNotificationHelper.createNotificationChannel(mContext);

                schedulePeriodicSyncs();
            } else {
                // Disable any scheduled ongoing work if the feature is disabled.
                workManager.cancelUniqueWork(PERIODIC_SYNC_WORK_NAME);
            }

            // Cancel legacy worker for purging stale rows from the database.
            workManager.cancelUniqueWork(PERIODIC_ALBUM_RESET_WORK_NAME);
            schedulePeriodicDatabaseReset();

            if (Flags.enablePhotopickerSearch()) {
                schedulePeriodicSearchSuggestionsReset();
            } else {
                workManager.cancelUniqueWork(PERIODIC_SEARCH_SUGGESTIONS_RESET_WORK_NAME);
            }
        } catch (RuntimeException e) {
            Log.e(TAG, "Could not schedule periodic work", e);
        }
    }

    /**
     * Will register a new {@link Worker} for 1 year in the future. This is to prevent the {@link
     * androidx.work.impl.background.systemalarm.RescheduleReceiver} from being disabled by WM
     * internals, which triggers PACKAGE_CHANGED broadcasts every time a new worker is scheduled. As
     * a work around to prevent these broadcasts, we enqueue a worker here very far in the future to
     * prevent the component from being disabled by work manager.
     *
     * <p>{@see b/314863434 for additional context.}
     */
    private void setUpEndlessWork() {
        WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, skipping setUpEndlessWork");
            return;
        }

        OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(EndlessWorker.class)
                        .setInitialDelay(365, TimeUnit.DAYS)
                        .build();

        workManager.enqueueUniqueWork(
                ENDLESS_WORK_NAME, ExistingWorkPolicy.KEEP, request);
        Log.d(TAG, "EndlessWorker has been enqueued");
    }

    private void schedulePeriodicSyncs() {
        Log.i(TAG, "Scheduling periodic proactive syncs");

        final Data inputData =
                new Data(Map.of(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_AND_CLOUD));
        final PeriodicWorkRequest periodicSyncRequest = getPeriodicProactiveSyncRequest(inputData);

        try {
            // Note that the first execution of periodic work happens immediately or as soon as the
            // given Constraints are met.
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue periodic syncs");
                return;
            }
            final Operation enqueueOperation = workManager
                    .enqueueUniquePeriodicWork(
                            PERIODIC_SYNC_WORK_NAME,
                            ExistingPeriodicWorkPolicy.KEEP,
                            periodicSyncRequest
                    );

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | CancellationException
                 | TimeoutException e) {
            Log.e(TAG, "Could not enqueue periodic proactive picker sync request", e);
        }
    }

    private void schedulePeriodicAlbumReset() {
        Log.i(TAG, "Scheduling periodic picker album data resets");

        final Data inputData =
                new Data(
                        Map.of(
                                SYNC_WORKER_INPUT_SYNC_SOURCE,
                                SYNC_LOCAL_AND_CLOUD,
                                SYNC_WORKER_INPUT_RESET_TYPE,
                                SYNC_RESET_ALBUM));
        final PeriodicWorkRequest periodicAlbumResetRequest =
                getPeriodicAlbumResetRequest(inputData);

        try {
            // Note that the first execution of periodic work happens immediately or as soon
            // as the given Constraints are met.
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue periodic album reset");
                return;
            }
            Operation enqueueOperation =
                    workManager.enqueueUniquePeriodicWork(
                            PERIODIC_ALBUM_RESET_WORK_NAME,
                            ExistingPeriodicWorkPolicy.KEEP,
                            periodicAlbumResetRequest);

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | CancellationException
                 | TimeoutException e) {
            Log.e(TAG, "Could not enqueue periodic picker album resets request", e);
        }
    }

    /**
     * Enqueues a request to reset cache from database that cannot be re-used in new Photopicker
     * sessions. Only run when the device is idle.
     */
    public void schedulePeriodicDatabaseReset() {
        Log.i(TAG, "Scheduling Picker Database Reset");

        final PeriodicWorkRequest resetRequest = getPeriodicDatabaseResetRequest();

        try {
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue periodic database reset");
                return;
            }

            workManager.enqueueUniquePeriodicWork(
                    PERIODIC_DATABASE_RESET_WORK_NAME,
                    ExistingPeriodicWorkPolicy.KEEP,
                    resetRequest);
        } catch (CancellationException e) {
            Log.e(TAG, "Could not enqueue periodic picker database resets request", e);
        }
    }


    /**
     * Use this method for proactive syncs. The sync might take a while to start. Some device state
     * conditions may apply before the sync can start like battery level etc.
     *
     * @param localOnly - whether the proactive sync should only sync with the local provider.
     */
    public void syncMediaProactively(Boolean localOnly) {
        WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, cannot enqueue proactive sync");
            return;
        }

        final int syncSource = localOnly ? SYNC_LOCAL_ONLY : SYNC_LOCAL_AND_CLOUD;
        final String workName =
                localOnly ? PROACTIVE_LOCAL_SYNC_WORK_NAME : PROACTIVE_SYNC_WORK_NAME;

        final Data inputData = new Data(Map.of(SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource));
        final OneTimeWorkRequest syncRequest = getOneTimeProactiveSyncRequest(inputData);

        // Don't wait for the sync operation to enqueue so that Picker sync enqueue
        // requests in order to avoid adding latency to critical MP code paths.
        workManager.enqueueUniqueWork(workName, ExistingWorkPolicy.KEEP, syncRequest);
    }

    /**
     * Use this method for reactive syncs which are user triggered.
     *
     * @param pickerSyncRequestExtras extras used to figure out which all syncs to trigger.
     */
    public void syncMediaImmediately(
            @NonNull PickerSyncRequestExtras pickerSyncRequestExtras,
            @NonNull ConfigStore configStore) {
        requireNonNull(pickerSyncRequestExtras);
        requireNonNull(configStore);

        if (configStore.isModernPickerEnabled()) {
            // sync for grants is only required for the modern picker, the java picker uses
            // MediaStore to directly fetch the grants for all purposes of selection.
            syncGrantsImmediately(
                    IMMEDIATE_GRANTS_SYNC_WORK_NAME,
                    pickerSyncRequestExtras.getCallingPackageUid(),
                    pickerSyncRequestExtras.isShouldSyncGrants(),
                    pickerSyncRequestExtras.getMimeTypes());
        }

        syncMediaImmediately(PickerSyncManager.SYNC_LOCAL_ONLY, IMMEDIATE_LOCAL_SYNC_WORK_NAME);
        if (!pickerSyncRequestExtras.shouldSyncLocalOnlyData()) {
            syncMediaImmediately(PickerSyncManager.SYNC_CLOUD_ONLY, IMMEDIATE_CLOUD_SYNC_WORK_NAME);
        }

    }

    /**
     * Use this method for reactive syncs for grants from the external database.
     */
    private void syncGrantsImmediately(@NonNull String workName, int callingPackageUid,
            boolean shouldSyncGrants, String[] mimeTypes) {
        final Data inputData = new Data(
                Map.of(
                        Intent.EXTRA_UID, callingPackageUid,
                        SHOULD_SYNC_GRANTS, shouldSyncGrants,
                        EXTRA_MIME_TYPES, mimeTypes
                )
        );

        // If shouldSyncGrants is false, this is only for clearing the table and doesn't need to
        // be expedited.
        final OneTimeWorkRequest syncRequestForGrants =
                buildOneTimeWorkerRequest(
                        ImmediateGrantsSyncWorker.class, inputData, shouldSyncGrants);

        // Track the new sync request(s)
        trackNewSyncRequests(PickerSyncManager.SYNC_MEDIA_GRANTS, syncRequestForGrants.getId());

        // Enqueue grants sync request
        try {
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue picker grants sync request");
                markSyncAsComplete(PickerSyncManager.SYNC_MEDIA_GRANTS,
                        syncRequestForGrants.getId());
                return;
            }
            final Operation enqueueOperation = workManager
                    .enqueueUniqueWork(workName, ExistingWorkPolicy.APPEND_OR_REPLACE,
                            syncRequestForGrants);

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue picker grants sync request", e);
            markSyncAsComplete(PickerSyncManager.SYNC_MEDIA_GRANTS,
                    syncRequestForGrants.getId());
        }
    }

    /**
     * Use this method for reactive syncs with either, local and cloud providers, or both.
     */
    private void syncMediaImmediately(@SyncSource int syncSource, @NonNull String workName) {
        final Data inputData = new Data(Map.of(SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource));
        final OneTimeWorkRequest syncRequest =
                buildOneTimeWorkerRequest(
                        ImmediateSyncWorker.class, inputData, /* isExpedited= */ true);

        // Track the new sync request(s)
        trackNewSyncRequests(syncSource, syncRequest.getId());

        // Enqueue local or cloud sync request
        try {
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue expedited picker sync request");
                markSyncAsComplete(syncSource, syncRequest.getId());
                return;
            }
            final Operation enqueueOperation = workManager
                    .enqueueUniqueWork(workName, ExistingWorkPolicy.APPEND_OR_REPLACE, syncRequest);

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue expedited picker sync request", e);
            markSyncAsComplete(syncSource, syncRequest.getId());
        }
    }

    /**
     * Use this method for reactive syncs which are user action triggered.
     *
     * @param albumId is the id of the album that needs to be synced.
     * @param authority The authority of the album media.
     * @param isLocal is {@code true} iff the album authority is of the local provider.
     */
    public void syncAlbumMediaForProviderImmediately(
            @NonNull String albumId, @NonNull String authority, boolean isLocal) {
        syncAlbumMediaForProviderImmediately(albumId, getSyncSource(isLocal), authority);
    }

    /**
     * Use this method for reactive syncs which are user action triggered.
     *
     * @param albumId is the id of the album that needs to be synced.
     * @param syncSource indicates if the sync is required with local provider or cloud provider or
     *     both.
     */
    private void syncAlbumMediaForProviderImmediately(
            @NonNull String albumId, @SyncSource int syncSource, String authority) {
        final Data inputData =
                new Data(
                        Map.of(
                                SYNC_WORKER_INPUT_AUTHORITY, authority,
                                SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource,
                                SYNC_WORKER_INPUT_RESET_TYPE, SYNC_RESET_ALBUM,
                                SYNC_WORKER_INPUT_ALBUM_ID, albumId));
        final OneTimeWorkRequest resetRequest =
                buildOneTimeWorkerRequest(
                        MediaResetWorker.class, inputData, /* isExpedited= */ true);
        final OneTimeWorkRequest syncRequest =
                buildOneTimeWorkerRequest(
                        ImmediateAlbumSyncWorker.class, inputData, /* isExpedited= */ true);

        // Track the new sync request(s)
        trackNewAlbumMediaSyncRequests(syncSource, resetRequest.getId());
        trackNewAlbumMediaSyncRequests(syncSource, syncRequest.getId());

        // Enqueue local or cloud sync requests
        try {
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue expedited picker sync request");
                markAlbumMediaSyncAsComplete(syncSource, resetRequest.getId());
                markAlbumMediaSyncAsComplete(syncSource, syncRequest.getId());
                return;
            }
            final Operation enqueueOperation =
                    workManager
                            .beginUniqueWork(
                                    IMMEDIATE_ALBUM_SYNC_WORK_NAME,
                                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                                    resetRequest)
                            .then(syncRequest).enqueue();

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue expedited picker sync request", e);
            markAlbumMediaSyncAsComplete(syncSource, resetRequest.getId());
            markAlbumMediaSyncAsComplete(syncSource, syncRequest.getId());
        }
    }

    /**
     * Use this method for reactive search results sync which are user action triggered.
     *
     * @param searchRequestId Identifier for the search request.
     * @param syncSource indicates if the sync is required with local provider or cloud provider.
     *                   Sync source cannot be both in this case.
     * @param authority Authority of the provider.
     */
    public void syncSearchResultsForProvider(
            int searchRequestId, @SyncSource int syncSource, String authority) {
        final Data inputData =
                new Data(
                        Map.of(
                                SYNC_WORKER_INPUT_AUTHORITY, authority,
                                SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource,
                                SYNC_WORKER_INPUT_SEARCH_REQUEST_ID, searchRequestId));

        final String workName = syncSource == SYNC_LOCAL_ONLY
                ? IMMEDIATE_LOCAL_SEARCH_SYNC_WORK_NAME
                : IMMEDIATE_CLOUD_SEARCH_SYNC_WORK_NAME;

        final String tag = String.format(Locale.ROOT, "%s-%s-%s",
                workName, authority, searchRequestId);

        final OneTimeWorkRequest syncRequest =
                new OneTimeWorkRequest.Builder(SearchResultsSyncWorker.class)
                        .setInputData(inputData)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .addTag(tag)
                        .build();

        synchronized (PickerSyncManager.class) {
            // Check if this work is already in progress. This logic is inside a class level
            // synchronized block to avoid race conditions.
            try {
                if (isWorkPendingForTag(tag)) {
                    Log.d(TAG, "Sync work is already in progress. Ignoring sync request " + tag);
                    return;
                }
            } catch (InterruptedException | ExecutionException | TimeoutException
                     | RuntimeException e) {
                Log.e(TAG, "Error occurred in fetching work info - scheduling sync work " + tag, e);
            }

            // Clear all existing requests since there can be only one unique work running and our
            // new sync work will replace the existing work (if any).
            markAllSearchResultsSyncAsComplete(syncSource);

            // Track the new sync request
            trackNewSearchResultsSyncRequests(syncSource, syncRequest.getId());

            // Enqueue local or cloud sync request
            try {
                WorkManager workManager = getWorkManager();
                if (workManager == null) {
                    Log.e(TAG, "WorkManager is null, "
                            + "cannot enqueue expedited search results sync request");
                    markSearchResultsSyncAsComplete(syncSource, syncRequest.getId());
                    return;
                }
                final Operation enqueueOperation = workManager.enqueueUniqueWork(
                        workName,
                        ExistingWorkPolicy.REPLACE,
                        syncRequest);

                // Check that the request has been successfully enqueued.
                enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
            } catch (Exception e) {
                Log.e(TAG, "Could not enqueue expedited search results sync request", e);
                markSearchResultsSyncAsComplete(syncSource, syncRequest.getId());
            }
        }
    }

    /**
     * Schedules work to reset all cloud search results and suggestions synced in the database.
     * This is used when the cloud media provider changes or the collection id of the cloud media
     * provider changes indicating that a full reset of cloud media is required.
     *
     * @param cloudAuthority Cloud authority might be null if there was an error in getting it.
     */
    public void resetCloudSearchCache(@Nullable String cloudAuthority) {
        WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, cannot enqueue search results cloud reset request");
            return;
        }

        final Map<String, Object> inputMap = new HashMap<>();
        inputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY);
        inputMap.put(SYNC_WORKER_INPUT_RESET_TYPE, SEARCH_PARTIAL_CACHE_RESET);
        if (cloudAuthority != null) {
            inputMap.put(SYNC_WORKER_INPUT_AUTHORITY, cloudAuthority);
        }
        final Data inputData = new Data(inputMap);

        final OneTimeWorkRequest syncRequest =
                buildOneTimeWorkerRequest(
                        SearchResetWorker.class, inputData, /* isExpedited= */ true);

        try {
            Log.d(TAG, "Scheduling cloud search results reset request.");

            // Enqueue cloud search reset request with the ExistingWorkPolicy as REPLACE so
            // that any currently running synced will be cancelled. Don't wait to check the
            // results of the enqueue operation because this runs the critical path.
            workManager.enqueueUniqueWork(
                    IMMEDIATE_CLOUD_SEARCH_SYNC_WORK_NAME,
                    ExistingWorkPolicy.REPLACE,
                    syncRequest);
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue search results cloud reset request", e);
        }
    }

    /**
     * Schedules work to reset all search results cache after some delay from the search database.
     */
    public void delayedResetSearchCache() {
        WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, "
                    + "cannot enqueue search results full cache reset request");
            return;
        }

        final Data inputData =
                new Data(Map.of(
                        SYNC_WORKER_INPUT_RESET_TYPE, SEARCH_RESULTS_FULL_CACHE_RESET,
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_AND_CLOUD));
        final OneTimeWorkRequest syncRequest =
                getDelayedSearchResetRequest(inputData);

        // Enqueue full cache reset request. Ensure that this runs when the device is idle to
        // prevent search requests from clearing when the user is using PhotoPicker search feature.
        try {
            Log.d(TAG, "Scheduling delayed search results full cache reset request.");
            workManager.enqueueUniqueWork(
                    SEARCH_CACHE_RESET_WORK_NAME,
                    ExistingWorkPolicy.KEEP,
                    syncRequest);
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue search results full cache reset request", e);
        }
    }

    /**
     * Schedules periodic syncs that clears expired search history and cached suggestions from the
     * Picker database when the search feature is turned on.
     */
    public void schedulePeriodicSearchSuggestionsReset() {
        final Data inputData =
                new Data(Map.of(
                        SYNC_WORKER_INPUT_RESET_TYPE, EXPIRED_SUGGESTIONS_RESET,
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_AND_CLOUD));
        final PeriodicWorkRequest syncRequest =
                getPeriodicSearchSuggestionsResetRequest(inputData);

        try {
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, "
                        + "cannot enqueue periodic search suggestions request");
                return;
            }
            Operation enqueueOperation =
                    workManager.enqueueUniquePeriodicWork(
                            PERIODIC_SEARCH_SUGGESTIONS_RESET_WORK_NAME,
                            ExistingPeriodicWorkPolicy.KEEP,
                            syncRequest);

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | CancellationException
                 | TimeoutException e) {
            Log.e(TAG, "Could not enqueue periodic search suggestions request", e);
        }
    }

    /**
     * Creates OneTimeWork request for syncing media sets with the given provider.
     * The existing media sets cache and the media sets content cache for the given categoryId
     * is cleared before a new media sets sync is triggered to ensure accuracy of the media sets
     * metadata stored in the database. The reset cache and sync requests are chained to ensure
     * correctness of the entire operation.
     * @param requestParams The MediaSetsSyncRequestsParams object containing all input parameters
     *                      for creating a sync request
     * @param syncSource Indicates whether the sync is required with the local provider or
     *                   the cloud provider.
     */
    public void syncMediaSetsForProvider(
            MediaSetsSyncRequestParams requestParams, @SyncSource int syncSource) {
        // Create media sets sync request
        final Map<String, Object> syncRequestInputMap = new HashMap<>();
        syncRequestInputMap.put(SYNC_WORKER_INPUT_AUTHORITY, requestParams.getAuthority());
        syncRequestInputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource);
        syncRequestInputMap.put(SYNC_WORKER_INPUT_CATEGORY_ID, requestParams.getCategoryId());
        if (requestParams.getMimeTypes() != null) {
            syncRequestInputMap.put(EXTRA_MIME_TYPES, requestParams.getMimeTypes().toArray(
                    new String[0]
            ));
        }
        final Data syncRequestInputData = new Data(syncRequestInputMap);
        final OneTimeWorkRequest syncRequest =
                buildOneTimeWorkerRequest(
                        MediaSetsSyncWorker.class, syncRequestInputData, /* isExpedited= */ true);

        // Create media sets reset request. MediaSets sync are non-resumable.
        // It's fine to delete the entire cache before a new set is triggered for the given
        // categoryId.
        // The media sets content cache for media sets belonging to the given categoryId
        // is also cleared before we start syncing any particular media set for its content.
        // These tables are cleared once per picker session before the media sets sync for this
        // session is triggered. This ensures that the data read from the cache in every session
        // is always in sync with the cloud provider.
        final Map<String, Object> resetRequestInputMap = new HashMap<>();
        resetRequestInputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource);
        resetRequestInputMap.put(SYNC_WORKER_INPUT_CATEGORY_ID, requestParams.getCategoryId());
        resetRequestInputMap.put(SYNC_WORKER_INPUT_AUTHORITY, requestParams.getAuthority());
        final Data resetRequestInputData = new Data(resetRequestInputMap);
        final OneTimeWorkRequest resetRequest =
                buildOneTimeWorkerRequest(
                        MediaSetsResetWorker.class, resetRequestInputData, /* isExpedited= */ true);

        // Track the new requests
        trackNewMediaSetsSyncRequest(syncSource, resetRequest.getId());
        trackNewMediaSetsSyncRequest(syncSource, syncRequest.getId());

        final String workName = syncSource == SYNC_LOCAL_ONLY
                ? IMMEDIATE_LOCAL_MEDIA_SETS_SYNC_WORK_NAME
                : IMMEDIATE_CLOUD_MEDIA_SETS_SYNC_WORK_NAME;
        // Enqueue local or cloud sync request
        try {
            WorkManager workManager = getWorkManager();
            if (workManager == null) {
                Log.e(TAG, "WorkManager is null, cannot enqueue expedited media sets sync request");
                markMediaSetsSyncAsComplete(syncSource, resetRequest.getId());
                markMediaSetsSyncAsComplete(syncSource, syncRequest.getId());
                return;
            }
            final Operation enqueueOperation = workManager
                    .beginUniqueWork(
                            workName,
                            ExistingWorkPolicy.APPEND_OR_REPLACE,
                            resetRequest)
                    .then(syncRequest).enqueue();

            // Check that the request has been successfully enqueued.
            enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue expedited media sets sync request", e);
            markMediaSetsSyncAsComplete(syncSource, resetRequest.getId());
            markMediaSetsSyncAsComplete(syncSource, syncRequest.getId());
        }
    }

    /**
     * Creates OneTimeWork request for syncing media in media set with the given provider
     * @param requestParams The MediaInMediaSetSyncRequestParams object containing all input
     *                      parameters for creating a sync request
     * @param syncSource Indicates whether the sync is required with the local provider or
     *                   the cloud provider.
     */
    public void syncMediaInMediaSetForProvider(
            MediaInMediaSetSyncRequestParams requestParams,
            @SyncSource int syncSource) {
        final Data inputData =
                new Data(
                        Map.of(
                                SYNC_WORKER_INPUT_AUTHORITY, requestParams.getAuthority(),
                                SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource,
                                SYNC_WORKER_INPUT_MEDIA_SET_PICKER_ID,
                                requestParams.getMediaSetPickerId()));

        final String workName = syncSource == SYNC_LOCAL_ONLY
                ? IMMEDIATE_LOCAL_MEDIA_IN_MEDIA_SET_SYNC_WORK_NAME
                : IMMEDIATE_CLOUD_MEDIA_IN_MEDIA_SET_SYNC_WORK_NAME;

        final String tag = String.format(Locale.ROOT, "%s-%s-%s",
                workName, requestParams.getAuthority(), requestParams.getMediaSetPickerId());

        final OneTimeWorkRequest syncRequest =
                new OneTimeWorkRequest.Builder(MediaInMediaSetsSyncWorker.class)
                        .setInputData(inputData)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .addTag(tag)
                        .build();

        synchronized (PickerSyncManager.class) {
            // Check if this work is already in progress. This logic is inside a class level
            // synchronized block to avoid race conditions.
            try {
                if (isWorkPendingForTag(tag)) {
                    Log.d(TAG, "Sync work is already in progress. Ignoring sync request " + tag);
                    return;
                }
            } catch (InterruptedException | ExecutionException | TimeoutException
                     | RuntimeException e) {
                Log.e(TAG, "Error occurred in fetching work info - scheduling sync work " + tag, e);
            }

            markAllMediaInMediaSetsSyncAsComplete(syncSource);

            // track the new request
            trackNewMediaInMediaSetSyncRequest(syncSource, syncRequest.getId());

            // Enqueue local or cloud sync request
            try {
                WorkManager workManager = getWorkManager();
                if (workManager == null) {
                    Log.e(TAG, "WorkManager is null, "
                            + "cannot enqueue expedited media in media set sync request");
                    markMediaInMediaSetSyncAsComplete(syncSource, syncRequest.getId());
                    return;
                }
                final Operation enqueueOperation = workManager.enqueueUniqueWork(
                        workName,
                        ExistingWorkPolicy.REPLACE,
                        syncRequest
                );

                // Check that the request has been successfully enqueued.
                enqueueOperation.getResult().get(ENQUEUE_MAX_WAIT_TIME_SECONDS, TimeUnit.SECONDS);
            } catch (Exception e) {
                Log.e(TAG, "Could not enqueue expedited media in media set sync request", e);
                markMediaInMediaSetSyncAsComplete(syncSource, syncRequest.getId());
            }
        }
    }

    /**
     * Creates OneTimeWork request for syncing categories and albums immediately in
     * background.
     */
    public void syncCategoriesAndAlbumsImmediately(boolean isLocal, @NonNull String authority,
            @NonNull List<String> providers, @Nullable String[] mimeTypes,
            @Nullable String intentAction, int callingUid) {
        requireNonNull(authority);
        requireNonNull(providers);

        final WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, cannot enqueue categories and albums sync request.");
            return;
        }

        final int syncSource = isLocal ? SYNC_LOCAL_ONLY : SYNC_CLOUD_ONLY;
        final String workName = isLocal ? IMMEDIATE_LOCAL_CATEGORIES_AND_ALBUMS_SYNC_WORK_NAME
                : IMMEDIATE_CLOUD_CATEGORIES_AND_ALBUMS_SYNC_WORK_NAME;

        final Map<String, Object> inputMap = new HashMap<>();
        inputMap.put(SYNC_WORKER_INPUT_AUTHORITY, authority);
        inputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, syncSource);
        inputMap.put(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS, providers.toArray(new String[0]));
        if (mimeTypes != null) {
            inputMap.put(EXTRA_MIME_TYPES, mimeTypes);
        }
        if (intentAction != null) {
            inputMap.put(SYNC_WORKER_INPUT_INTENT_ACTION, intentAction);
        }
        inputMap.put(SYNC_WORKER_INPUT_CALLING_UID, callingUid);
        final Data inputData = new Data(inputMap);

        final OneTimeWorkRequest syncRequest =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(inputData)
                        .setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST)
                        .build();

        trackNewCategoriesAndAlbumsSyncRequest(syncSource, syncRequest.getId());

        try {
            // Deliberately do not wait for enqueue to finish to return early
            workManager.enqueueUniqueWork(
                    workName,
                    ExistingWorkPolicy.APPEND_OR_REPLACE,
                    syncRequest
            );
        } catch (Exception e) {
            Log.e(TAG, "Could not enqueue categories and albums sync request. syncSource: "
                    + syncSource, e);
            markAlbumsSyncAsComplete(syncSource, syncRequest.getId());
            markCategoriesSyncAsComplete(syncSource, syncRequest.getId());
        }
    }


    private boolean isWorkPendingForTag(@NonNull String tag)
            throws InterruptedException, ExecutionException,
            CancellationException, TimeoutException {
        WorkManager workManager = getWorkManager();
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, assuming no work is pending for tag: " + tag);
            return false;
        }
        ListenableFuture<List<WorkInfo>> future = workManager.getWorkInfosByTag(tag);
        List<WorkInfo> workInfos = future.get(10, TimeUnit.SECONDS);
        for (WorkInfo workInfo : workInfos) {
            if (!workInfo.getState().isFinished()) {
                return true;
            }
        }
        return false;
    }

    @NonNull
    private OneTimeWorkRequest buildOneTimeWorkerRequest(
            @NonNull Class<? extends Worker> workerClass, Data inputData, boolean isExpedited) {
        OneTimeWorkRequest.Builder builder = new OneTimeWorkRequest.Builder(workerClass);
        if (inputData != null) {
            builder.setInputData(inputData);
        }
        if (isExpedited) {
            builder.setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST);
        }
        return builder.build();
    }

    @NonNull
    private PeriodicWorkRequest getPeriodicProactiveSyncRequest(@NonNull Data inputData) {
        return new PeriodicWorkRequest.Builder(
                ProactiveSyncWorker.class, SYNC_MEDIA_PERIODIC_WORK_INTERVAL, TimeUnit.HOURS)
                .setInputData(inputData)
                .setConstraints(getRequiresChargingAndIdleConstraints())
                .build();
    }

    @NonNull
    private PeriodicWorkRequest getPeriodicAlbumResetRequest(@NonNull Data inputData) {

        return new PeriodicWorkRequest.Builder(
                        MediaResetWorker.class,
                        RESET_DATABASE_PERIODIC_WORK_INTERVAL,
                        TimeUnit.HOURS)
                .setInputData(inputData)
                .setConstraints(getRequiresChargingAndIdleConstraints())
                .addTag(SYNC_WORKER_TAG_IS_PERIODIC)
                .build();
    }

    @NonNull
    private PeriodicWorkRequest getPeriodicDatabaseResetRequest() {

        return new PeriodicWorkRequest.Builder(
                    PickerDatabaseResetWorker.class,
                    RESET_DATABASE_PERIODIC_WORK_INTERVAL,
                    TimeUnit.HOURS)
                .setConstraints(getRequiresChargingAndIdleConstraints())
                .build();
    }

    /**
     * @param inputData Input data required by the Worker.
     * @return A PeriodicWorkRequest for periodically clearing expired search suggestions from
     * the database.
     */
    @NonNull
    private PeriodicWorkRequest getPeriodicSearchSuggestionsResetRequest(@NonNull Data inputData) {

        return new PeriodicWorkRequest.Builder(
                SearchResetWorker.class,
                RESET_SEARCH_SUGGESTIONS_PERIODIC_WORK_INTERVAL,
                TimeUnit.DAYS)
                .setInputData(inputData)
                .setConstraints(getRequiresChargingAndIdleConstraints())
                .build();
    }

    /**
     * @param inputData Input data required by the Worker.
     * @return A OneTimeWorkRequest for clearing all search results cache after an initial delay.
     */
    @NonNull
    private OneTimeWorkRequest getDelayedSearchResetRequest(@NonNull Data inputData) {
        Constraints constraints =  new Constraints.Builder()
                .setRequiresDeviceIdle(true)
                .build();

        return new OneTimeWorkRequest
                .Builder(SearchResetWorker.class)
                .setConstraints(constraints)
                .setInitialDelay(SEARCH_RESULTS_RESET_DELAY, TimeUnit.MINUTES)
                .setInputData(inputData)
                .build();
    }

    @NonNull
    private OneTimeWorkRequest getOneTimeProactiveSyncRequest(@NonNull Data inputData) {
        Constraints constraints =  new Constraints.Builder()
                .setRequiresBatteryNotLow(true)
                .build();

        return new OneTimeWorkRequest.Builder(ProactiveSyncWorker.class)
                .setInputData(inputData)
                .setConstraints(constraints)
                .setInitialDelay(PROACTIVE_SYNC_DELAY_MS, TimeUnit.MILLISECONDS)
                .build();
    }

    @NonNull
    private static Constraints getRequiresChargingAndIdleConstraints() {
        return new Constraints.Builder()
                .setRequiresCharging(true)
                .setRequiresDeviceIdle(true)
                .build();
    }

    @SyncSource
    private static int getSyncSource(boolean isLocal) {
        return isLocal
                ? SYNC_LOCAL_ONLY
                : SYNC_CLOUD_ONLY;
    }
}
