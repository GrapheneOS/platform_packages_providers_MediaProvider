/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.providers.media.localsearch;

import static com.android.providers.media.DatabaseHelper.EXTERNAL_DATABASE_NAME;
import static com.android.providers.media.MediaProvider.MEDIAPROVIDER_PREFS;
import static com.android.providers.media.localsearch.ProcessingConstants.WORKER_LOCK;
import static com.android.providers.media.localsearch.ProcessingHelper.isNetworkAvailable;
import static com.android.providers.media.localsearch.ProcessingUtils.isMediaProcessingRequired;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.res.Resources;
import android.os.Trace;
import android.provider.MediaStore;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.work.Constraints;
import androidx.work.ExistingPeriodicWorkPolicy;
import androidx.work.PeriodicWorkRequest;
import androidx.work.WorkManager;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.android.providers.media.DatabaseHelper;
import com.android.providers.media.MediaProvider;
import com.android.providers.media.R;
import com.android.providers.media.WorkManagerInitializer;
import com.android.providers.media.flags.Flags;

import java.util.Optional;
import java.util.concurrent.TimeUnit;

public class MediaProcessingWorkScheduler extends Worker {
    public static final String TAG = "MediaProcessingWorker";
    static final String PERIODIC_WORK_NAME = "MediaProcessingJob";
    static final String MEDIA_PROCESSING_JOB_INTERVAL_PREF =
            "media_processing_job_interval_hours";
    private static final int DEFAULT_WORK_INTERVAL_HOURS = 6;
    private Optional<ProcessingHelper> mProcessingHelper = Optional.empty();
    private final Context mContext;

    public MediaProcessingWorkScheduler(@NonNull Context context,
            @NonNull WorkerParameters workerParams) {
        super(context, workerParams);
        mContext = context;
    }

    private static int getWorkIntervalHoursConfig(Context context) {
        try {
            return context.getResources().getInteger(
                    R.integer.config_default_media_processing_job_interval_hours);
        } catch (Resources.NotFoundException e) {
            Log.e(TAG, "Overlayable config for media processing job interval not found. Using "
                    + "default value " + DEFAULT_WORK_INTERVAL_HOURS, e);
            return DEFAULT_WORK_INTERVAL_HOURS;
        }
    }

    private static boolean hasWorkIntervalChanged(Context context, int workIntervalHours) {
        SharedPreferences prefs = context.getSharedPreferences(MEDIAPROVIDER_PREFS,
                Context.MODE_PRIVATE);
        int previousWorkInterval = prefs.getInt(MEDIA_PROCESSING_JOB_INTERVAL_PREF, -1);

        if (previousWorkInterval == -1 || previousWorkInterval != workIntervalHours) {
            prefs.edit().putInt(MEDIA_PROCESSING_JOB_INTERVAL_PREF, workIntervalHours).apply();
            return true;
        }

        return false;
    }

    private static PeriodicWorkRequest createPeriodicWorkRequest(int workIntervalHours) {
        return new PeriodicWorkRequest.Builder(MediaProcessingWorkScheduler.class,
                workIntervalHours, TimeUnit.HOURS)
                .setConstraints(new Constraints.Builder()
                        .setRequiresCharging(true)
                        .setRequiresBatteryNotLow(true)
                        .setRequiresDeviceIdle(true)
                        .build())
                .build();
    }

    /**
     * Enqueue unique periodic work to schedule media processing tasks for local search.
     */
    public static void enqueueWork(Context context) {
        WorkManager workManager = WorkManagerInitializer.getWorkManager(context);
        if (workManager == null) {
            Log.e(TAG, "WorkManager is null, cannot proceed with work scheduling/cancellation.");
            return;
        }
        if (isMediaProcessingRequired(context)) {
            int workIntervalHours = getWorkIntervalHoursConfig(context);
            if (hasWorkIntervalChanged(context, workIntervalHours)) {
                // Use ExistingPeriodicWorkPolicy.REPLACE to accommodate changes in the work
                // interval overlayable config.
                workManager.enqueueUniquePeriodicWork(
                        PERIODIC_WORK_NAME, ExistingPeriodicWorkPolicy.REPLACE,
                        createPeriodicWorkRequest(workIntervalHours));
            }
        } else {
            // Disable any scheduled work if processing job no longer required.
            workManager.cancelUniqueWork(PERIODIC_WORK_NAME);
        }
    }

    @NonNull
    @Override
    public Result doWork() {
        Trace.beginSection("MediaProcessing.doWork");
        try {
            if (isMediaProcessingRequired(mContext)) {
                return doProcessingWork();
            }

            // If processing job is not required, return successfully
            return Result.success();
        } finally {
            Trace.endSection();
        }
    }

    /**
     * Media Processing work is scheduled only for Android C+ devices.
     */
    @SuppressWarnings("NewApi")
    private Result doProcessingWork() {
        Log.v(TAG, "Media processing job run started.");

        synchronized (WORKER_LOCK) {
            DatabaseHelper externalDb;
            try (ContentProviderClient cpc =
                         mContext.getContentResolver().acquireContentProviderClient(
                                 MediaStore.AUTHORITY)) {
                MediaProvider provider = (MediaProvider) cpc.getLocalContentProvider();
                if (provider == null) {
                    Log.e(TAG, "Failed to get MediaProvider instance");
                    return Result.failure();
                }

                Optional<DatabaseHelper> dbHelper = provider.getDatabaseHelper(
                        EXTERNAL_DATABASE_NAME);
                if (dbHelper.isEmpty()) {
                    Log.e(TAG, "Failed to get DatabaseHelper instance");
                    return Result.failure();
                }

                externalDb = dbHelper.get();
            }

            try (ProcessingHelper helper = new ProcessingHelper(mContext, externalDb)) {
                mProcessingHelper = Optional.of(helper);

                if (mProcessingHelper.isEmpty()) {
                    Log.v(TAG, "Failed to initialize ProcessingHelper instance");
                    return Result.failure();
                }

                ProcessingHelper processingHelper = mProcessingHelper.get();

                if (processingHelper.getProcessingRequestedPerMediaType().isEmpty()) {
                    Log.v(TAG, "No processing config available or Service unreachable. "
                            + "Skip job run.");
                    return Result.failure();
                }

                processingHelper.runProcessMetadataLabels();

                if (Flags.enableLocationProcessingForSearch() && isNetworkAvailable(mContext)) {
                    processingHelper.runProcessLocationLabels();
                } else {
                    Log.v(TAG, "Location processing disabled or no network connection. "
                            + "Skip location label processing");
                }

                if (Flags.enableMediaLabelProcessing()) {
                    processingHelper.runProcessImageDescriptions();
                    processingHelper.runProcessMediaEmbeddings();
                }

                return Result.success();
            } catch (IllegalStateException e) {
                Log.e(TAG, "Failed to initialize ProcessingHelper instance", e);
                return Result.failure();
            } catch (Exception e) {
                Log.e(TAG, "Failed to complete all requested processing in this job run", e);
                return Result.failure();
            } finally {
                mProcessingHelper = Optional.empty();
            }
        }
    }

    @Override
    public void onStopped() {
        Log.v(TAG, "MediaProcessingWorkScheduler stopped.");
        if (mProcessingHelper.isPresent()) {
            mProcessingHelper.get().cancelOutstandingWork();
        }
    }
}
