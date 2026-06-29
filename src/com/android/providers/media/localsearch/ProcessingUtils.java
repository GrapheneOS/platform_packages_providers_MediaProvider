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

package com.android.providers.media.localsearch;

import static com.android.providers.media.MediaProvider.MEDIAPROVIDER_PREFS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.MEDIA_PROCESSING_STATUS_TABLE;
import static com.android.providers.media.localsearch.MediaProcessingStatus.METADATA_LABEL_STATUS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.STATUS_UNPROCESSED;
import static com.android.providers.media.localsearch.MediaProcessingStatus.STATUS_UNSAFE_MEDIA;
import static com.android.providers.media.localsearch.ProcessingHelper.LAST_GEN_MODIFIED_WITH_METADATA_LABEL;
import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_CHECK_TIMEOUT_MILLIS;
import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_SIMILARITY_THRESHOLD_FOR_PROCESSING;
import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_SIMILARITY_THRESHOLD_FOR_SEARCH;

import android.app.ActivityManager;
import android.app.ondeviceintelligence.OnDeviceIntelligenceException;
import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.provider.mediaprocessingservice.EmbeddingVector;
import android.provider.mediaprocessingservice.MediaProcessingResponse;
import android.provider.mediaprocessingservice.MediaProcessingService;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.RequiresApi;
import androidx.appsearch.app.SearchResult;
import androidx.appsearch.app.SearchResults;
import androidx.appsearch.app.SearchSpec;

import com.android.providers.media.DatabaseHelper;
import com.android.providers.media.R;
import com.android.providers.media.appsearch.AppSearchDbManager;
import com.android.providers.media.appsearch.MediaItem;
import com.android.providers.media.flags.Flags;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.TimeUnit;

public final class ProcessingUtils {
    private static final String TAG = ProcessingUtils.class.getSimpleName();
    private static Optional<Boolean> sIsMediaProcessingSupported = Optional.empty();
    private static Optional<Boolean> sIsDefaultSearchServiceSupported = Optional.empty();

    /**
     * Checks if the embedding vector list represents a safety risk against the standard safety
     * anchors at search time.
     *
     * @param appSearchDbManager  the database manager instance
     * @param appSearchEmbeddings the list of embedding vectors to check
     * @return true if the embeddings do not match the safety anchors, false otherwise
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    public static boolean isEmbeddingSafeForSearch(
            @NonNull AppSearchDbManager appSearchDbManager,
            @NonNull List<androidx.appsearch.app.EmbeddingVector> appSearchEmbeddings)
            throws Exception {
        return checkEmbeddingSafety(appSearchDbManager, appSearchEmbeddings,
                SAFETY_SIMILARITY_THRESHOLD_FOR_SEARCH);
    }

    /**
     * Checks if the embedding vector list represents a safety risk against the standard safety
     * anchors at processing/indexing time.
     *
     * @param appSearchDbManager  the database manager instance
     * @param appSearchEmbeddings the list of embedding vectors to check
     * @return true if the embeddings do not match the safety anchors, false otherwise
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    public static boolean isEmbeddingSafeForProcessing(
            @NonNull AppSearchDbManager appSearchDbManager,
            @NonNull List<androidx.appsearch.app.EmbeddingVector> appSearchEmbeddings)
            throws Exception {
        return checkEmbeddingSafety(appSearchDbManager, appSearchEmbeddings,
                SAFETY_SIMILARITY_THRESHOLD_FOR_PROCESSING);
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private static boolean checkEmbeddingSafety(
            @NonNull AppSearchDbManager appSearchDbManager,
            @NonNull List<androidx.appsearch.app.EmbeddingVector> appSearchEmbeddings,
            double threshold) throws Exception {
        if (appSearchDbManager == null) {
            throw new IllegalArgumentException("AppSearchDbManager should be a non-null instance.");
        }

        if (appSearchEmbeddings == null || appSearchEmbeddings.isEmpty()) {
            return true;
        }

        SearchSpec.Builder builder = new SearchSpec.Builder()
                .addFilterNamespaces(AppSearchDbManager.NAMESPACE)
                .addFilterSchemas(MediaItem.SCHEMA_TYPE)
                .setDefaultEmbeddingSearchMetricType(SearchSpec.EMBEDDING_SEARCH_METRIC_TYPE_COSINE)
                .setNumericSearchEnabled(true)
                .setListFilterQueryLanguageEnabled(true)
                .addEmbeddingParameters(appSearchEmbeddings.get(0))
                .setResultCountPerPage(1);

        StringBuilder queryBuilder = new StringBuilder();
        queryBuilder.append(MediaItem.PROPERTY_FILE_ID)
                .append(" <= -1 AND semanticSearch(getEmbeddingParameter(0), ")
                .append(threshold)
                .append(", 1.0)");

        try (SearchResults searchResults = appSearchDbManager.searchDocuments(
                queryBuilder.toString(), builder.build())) {
            List<SearchResult> page = searchResults.getNextPageAsync()
                    .get(SAFETY_CHECK_TIMEOUT_MILLIS, TimeUnit.MILLISECONDS);
            if (page != null && !page.isEmpty()) {
                return false;
            }
        }

        return true;
    }

    /**
     * Default search media service is supported only when media processing is also
     * supported on the device.
     *
     * @return {@code true} if the default search media service is supported and configured.
     */
    public static boolean isDefaultSearchMediaServiceSupported(Context context) {
        if (sIsDefaultSearchServiceSupported.isPresent()) {
            return sIsDefaultSearchServiceSupported.get();
        }

        if (sIsMediaProcessingSupported.isEmpty()) {
            sIsMediaProcessingSupported = Optional.of(isMediaProcessingSupported(context));
        }

        if (sIsMediaProcessingSupported.get()) {
            String packageName = context.getResources().getString(
                    R.string.config_default_search_media_service_package);
            sIsDefaultSearchServiceSupported = Optional.of(packageName.isEmpty());
        } else {
            sIsDefaultSearchServiceSupported = Optional.of(false);
        }

        return sIsDefaultSearchServiceSupported.get();
    }

    /**
     * Returns whether media processing tasks should be scheduled on this device.
     * Processing tasks are scheduled only if default search media service is defined and supported.
     */
    public static boolean isMediaProcessingRequired(Context context) {
        return isDefaultSearchMediaServiceSupported(context);
    }

    /**
     * Default media processing is supported if the following conditions are met -
     * <li>
     *     <ol>Android SDK version is {@link Build.VERSION_CODES#CINNAMON_BUN} or higher.</ol>
     *     <ol>enable_media_processing feature flag is enabled.</ol>
     *     <ol>Overlayable configuration disable_media_processing_for_search is set as false.</ol>
     *     <ol>Device type is one of phones, tablets, and PCs.</ol>
     *     <ol>Device is not a low RAM device.</ol>
     * </li>
     *
     * @return {@code true} if default media processing is supported on this device
     */
    private static boolean isMediaProcessingSupported(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            Log.v(TAG, "Media processing is not supported on this device. "
                    + "Supported only on C+ devices.");
            return false;
        }

        if (!Flags.enableMediaProcessing()) {
            Log.v(TAG, "Media processing feature flag is not enabled.");
            return false;
        }

        boolean disableMediaProcessing = context.getResources().getBoolean(
                R.bool.config_disable_media_processing_for_search);
        if (disableMediaProcessing) {
            Log.v(TAG, "Media processing disabled via overlayable configuration");
            return false;
        }

        // Support media processing only on phones, tablets and PC device types which can possibly
        // support UI for search services.
        PackageManager pm = context.getPackageManager();
        if (pm.hasSystemFeature(PackageManager.FEATURE_WATCH)
                || pm.hasSystemFeature(PackageManager.FEATURE_AUTOMOTIVE)
                || pm.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
                || pm.hasSystemFeature(PackageManager.FEATURE_EMBEDDED)
                || pm.hasSystemFeature(PackageManager.FEATURE_XR_PERIPHERAL)) {
            Log.v(TAG, "Media processing is not supported on this device type.");
            return false;
        }

        if (context.getSystemService(ActivityManager.class).isLowRamDevice()) {
            Log.v(TAG, "Media processing is not supported on low RAM devices");
            return false;
        }

        return true;
    }

    /**
     * Filters the configuration to find which media types require media embedding processing.
     *
     * @param processingRequestedPerMediaType A map of media types to their requested processing
     *                                        types.
     * @return A list of media types that have the DEFAULT_MEDIA_LABELS_PROCESSING flag set.
     * @throws IllegalArgumentException if processingRequestedPerMediaType is null.
     */
    public static List<Integer> getMediaTypesWithEmbeddingsRequested(
            Map<Integer, Integer> processingRequestedPerMediaType) {
        if (processingRequestedPerMediaType == null) {
            throw new IllegalArgumentException("Processing Requested map is null");
        }

        List<Integer> requestedMediaTypes = new ArrayList<>();
        for (int mediaType : processingRequestedPerMediaType.keySet()) {
            if ((processingRequestedPerMediaType.get(mediaType)
                    & MediaProcessingService.ProcessingType.DEFAULT_MEDIA_LABELS_PROCESSING) != 0) {
                requestedMediaTypes.add(mediaType);
            }
        }
        return requestedMediaTypes;
    }

    /**
     * Converts a {@link MediaProcessingResponse} into a list of AppSearch-compatible
     * {@link androidx.appsearch.app.EmbeddingVector} objects.
     *
     * @param response the media processing response containing the generated embeddings.
     * @return a list of AppSearch-compatible embedding vectors.
     */
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    public static List<androidx.appsearch.app.EmbeddingVector> createAppSearchEmbeddingFromResponse(
            @NonNull MediaProcessingResponse response) {
        if (response == null) {
            throw new IllegalArgumentException("Argument expected to be non-null");
        }

        List<EmbeddingVector> embeddingVectorList = response.getEmbeddingVectorList();
        if (embeddingVectorList.isEmpty()) {
            return new ArrayList<>();
        }

        List<androidx.appsearch.app.EmbeddingVector> appSearchEmbeddings = new ArrayList<>();
        for (EmbeddingVector embedding : embeddingVectorList) {
            appSearchEmbeddings.add(
                    new androidx.appsearch.app.EmbeddingVector(embedding.getValues(),
                            embedding.getModelSignature()));
        }

        return appSearchEmbeddings;
    }

    /**
     * Returns whether the provided ODIM error code is non-retryable (permanent failure).
     */
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    public static boolean isNonRetryableError(int errorCode) {
        return errorCode == OnDeviceIntelligenceException.PROCESSING_ERROR_BAD_DATA
                || errorCode == OnDeviceIntelligenceException.PROCESSING_ERROR_BAD_REQUEST
                || errorCode == OnDeviceIntelligenceException.PROCESSING_ERROR_REQUEST_TOO_LARGE;
    }

    /**
     * Returns whether the provided ODIM error code is unsafe (permanent failure).
     */
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    public static boolean isUnsafeError(int errorCode) {
        return errorCode == OnDeviceIntelligenceException.PROCESSING_ERROR_REQUEST_NOT_SAFE
                || errorCode == OnDeviceIntelligenceException.PROCESSING_ERROR_RESPONSE_NOT_SAFE
                || errorCode == OnDeviceIntelligenceException.PROCESSING_ERROR_SAFETY_ERROR;
    }

    /**
     * Reset processing state for all media files in the media_processing_status table. This
     * includes updating metadata label gen-modified tracker and processing status column.
     * This allows for metadata labels to be reprocessed on the next processing job run.
     */
    public static void resetProcessingStateOnLocaleChange(Context context,
            DatabaseHelper externalDb) {
        externalDb.runWithTransaction((db) -> {
            ContentValues values = new ContentValues();
            values.put(METADATA_LABEL_STATUS, STATUS_UNPROCESSED);

            String whereClause = METADATA_LABEL_STATUS + " != ?";
            String[] whereArgs = new String[]{String.valueOf(STATUS_UNSAFE_MEDIA)};

            int rowsAffected = db.update(MEDIA_PROCESSING_STATUS_TABLE, values,
                    whereClause, whereArgs);

            SharedPreferences prefs = context.getSharedPreferences(MEDIAPROVIDER_PREFS,
                    Context.MODE_PRIVATE);
            prefs.edit().putLong(LAST_GEN_MODIFIED_WITH_METADATA_LABEL, 0L).apply();

            Log.d(TAG, "Reset processing state on device locale change. "
                    + "Rows affected = " + rowsAffected);
            return null;
        });
    }
}
