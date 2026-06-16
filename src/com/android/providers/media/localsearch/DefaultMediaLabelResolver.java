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

import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_DOCUMENT;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_NONE;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO;
import static android.provider.mediaprocessingservice.MediaProcessingService.ProcessingType.DEFAULT_LOCATION_PROCESSING;
import static android.provider.mediaprocessingservice.MediaProcessingService.ProcessingType.DEFAULT_MEDIA_LABELS_PROCESSING;
import static android.provider.mediaprocessingservice.MediaProcessingService.ProcessingType.DEFAULT_METADATA_PROCESSING;

import static com.android.providers.media.localsearch.ProcessingConstants.DEFAULT_IMAGE_DESCRIPTION_PROCESSING_LIMIT;
import static com.android.providers.media.localsearch.ProcessingConstants.DEFAULT_MEDIA_EMBEDDING_PROCESSING_LIMIT;
import static com.android.providers.media.localsearch.ProcessingConstants.MAX_BATCH_SIZE_FOR_IMAGE_DESCRIPTION_PROCESSING;
import static com.android.providers.media.localsearch.ProcessingConstants.MAX_BATCH_SIZE_FOR_MEDIA_EMBEDDING_PROCESSING;

import android.content.Context;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.provider.mediaprocessingservice.EmbeddingVector;
import android.provider.mediaprocessingservice.MediaProcessingRequest;
import android.provider.mediaprocessingservice.MediaProcessingResponse;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.VisibleForTesting;

import com.android.providers.media.R;
import com.android.providers.media.flags.Flags;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;

public class DefaultMediaLabelResolver {
    private static final String TAG = "MediaLabelResolver";
    private static final int MAX_CONCURRENT_PROCESSING_THREADS = 3;
    private static final int SHUTDOWN_EXECUTOR_SERVICE_TIMEOUT_SECONDS = 30;

    private static volatile Map<Integer, Integer> sProcessingRequested;
    private final Context mContext;
    private final ExecutorService mExecutorService;
    private final ODIMWrapper mODIManager;
    private final CancellationSignal mCancellationSignal;

    DefaultMediaLabelResolver(@NonNull Context context, CancellationSignal signal) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new UnsupportedOperationException("SDK version not supported");
        }

        mContext = context;
        mCancellationSignal = signal;
        mExecutorService = Executors.newFixedThreadPool(MAX_CONCURRENT_PROCESSING_THREADS);
        mODIManager = new ODIMWrapper(context, mExecutorService);
    }

    @VisibleForTesting
    DefaultMediaLabelResolver(@NonNull Context context, @NonNull ExecutorService executorService,
            @NonNull ODIMWrapper odiManager, CancellationSignal signal) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new UnsupportedOperationException("SDK version not supported");
        }

        mContext = context;
        mCancellationSignal = signal;
        mExecutorService = executorService;
        mODIManager = odiManager;
    }

    /**
     * Returns default processing types requested per media type
     */
    @NonNull
    public static synchronized Map<Integer, Integer> getProcessingRequestedPerMediaType() {
        if (sProcessingRequested == null) {
            sProcessingRequested = new HashMap<>();

            if (Flags.enableMediaProcessing()) {
                sProcessingRequested.put(MEDIA_TYPE_IMAGE,
                        DEFAULT_MEDIA_LABELS_PROCESSING | DEFAULT_LOCATION_PROCESSING
                                | DEFAULT_METADATA_PROCESSING);
                sProcessingRequested.put(MEDIA_TYPE_VIDEO,
                        DEFAULT_LOCATION_PROCESSING | DEFAULT_METADATA_PROCESSING);
                sProcessingRequested.put(MEDIA_TYPE_AUDIO, DEFAULT_METADATA_PROCESSING);
                sProcessingRequested.put(MEDIA_TYPE_DOCUMENT, DEFAULT_METADATA_PROCESSING);
                sProcessingRequested.put(MEDIA_TYPE_NONE, DEFAULT_METADATA_PROCESSING);
            }
        }

        return Collections.unmodifiableMap(sProcessingRequested);
    }

    /**
     * Returns processing limit for default image description processing
     */
    public static int getProcessingLimitForImageDescriptions(Context context) {
        try {
            int limitConfig = context.getResources().getInteger(
                    R.integer.config_default_image_description_processing_batch_size);

            if (limitConfig > MAX_BATCH_SIZE_FOR_IMAGE_DESCRIPTION_PROCESSING) {
                Log.w(TAG, "Batch size for image description processing is too large. "
                        + "Expected: <=" + MAX_BATCH_SIZE_FOR_IMAGE_DESCRIPTION_PROCESSING
                        + " but found: " + limitConfig + ".");
                return MAX_BATCH_SIZE_FOR_IMAGE_DESCRIPTION_PROCESSING;
            }

            return limitConfig;
        } catch (Resources.NotFoundException e) {
            Log.e(TAG, "Default config for image description processing batch size not found. Using"
                    + " default value " + DEFAULT_IMAGE_DESCRIPTION_PROCESSING_LIMIT, e);
            return DEFAULT_IMAGE_DESCRIPTION_PROCESSING_LIMIT;
        }
    }

    /**
     * Returns processing limit for default media embedding processing
     */
    public static int getProcessingLimitForMediaEmbeddings(Context context) {
        try {
            int limitConfig = context.getResources().getInteger(
                    R.integer.config_default_media_embedding_processing_batch_size);

            if (limitConfig > MAX_BATCH_SIZE_FOR_MEDIA_EMBEDDING_PROCESSING) {
                Log.w(TAG, "Batch size for media embedding processing is too large. "
                        + "Expected: <=" + MAX_BATCH_SIZE_FOR_MEDIA_EMBEDDING_PROCESSING
                        + " but found: " + limitConfig + ".");
                return MAX_BATCH_SIZE_FOR_MEDIA_EMBEDDING_PROCESSING;
            }

            return limitConfig;
        } catch (Resources.NotFoundException e) {
            Log.e(TAG, "Default config for media embedding processing batch size not found. Using"
                    + " default value " + DEFAULT_MEDIA_EMBEDDING_PROCESSING_LIMIT, e);
            return DEFAULT_MEDIA_EMBEDDING_PROCESSING_LIMIT;
        }
    }

    /**
     * Generates embeddings for the provided media requests using an on-device embedding model.
     *
     * @param requests                the list of media items for which embeddings
     *                                are to be generated.
     * @param failedUriToErrorCodeMap a map populated with error codes for URIs that
     *                                fail processing.
     * @return a list of {@link MediaProcessingResponse} objects containing the results of the
     * embedding generation.
     * @throws UnsupportedOperationException if the device's SDK version is below
     *                                       {@link Build.VERSION_CODES#CINNAMON_BUN}
     */
    @NonNull
    public List<MediaProcessingResponse> generateEmbeddingsForMedia(
            @NonNull List<MediaProcessingRequest> requests,
            @NonNull Map<Uri, Integer> failedUriToErrorCodeMap) {
        try {
            Map<Uri, List<String>> uriToDescriptionMap =
                    generateImageDescriptionsForMedia(requests, failedUriToErrorCodeMap);

            return generateEmbeddingsForMedia(uriToDescriptionMap, requests,
                    failedUriToErrorCodeMap);
        } catch (IllegalStateException e) {
            Log.e(TAG, "Unable to generate embeddings for media files. " + e.getMessage());
            return new ArrayList<>();
        }
    }

    /**
     * Generates image descriptions for the provided media requests.
     *
     * @param requests                the list of media items to generate descriptions for.
     * @param failedUriToErrorCodeMap a map populated with error codes for URIs that fail.
     * @return a map of media URIs to their generated list of text descriptions.
     * @throws UnsupportedOperationException if the device's SDK version is below
     *                                       {@link Build.VERSION_CODES#CINNAMON_BUN}
     */
    @NonNull
    public Map<Uri, List<String>> generateImageDescriptionsForMedia(
            @NonNull List<MediaProcessingRequest> requests,
            @NonNull Map<Uri, Integer> failedUriToErrorCodeMap) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new UnsupportedOperationException("SDK version not supported");
        }

        if (requests == null || requests.isEmpty()) {
            Log.d(TAG, "No requests to process for image descriptions.");
            return new HashMap<>();
        }

        List<Uri> requestedUris = new ArrayList<>();
        for (MediaProcessingRequest request : requests) {
            requestedUris.add(request.getUri());
        }

        return mODIManager.generateImageDescriptionForMedia(requestedUris,
                failedUriToErrorCodeMap, mCancellationSignal);
    }

    /**
     * Generates embeddings for the provided media descriptions.
     *
     * @param uriToDescriptionMap a map of media URIs to their corresponding text descriptions.
     * @param requests the original list of media requests (used to get generation numbers).
     * @param failedUriToErrorCodeMap a map populated with error codes for URIs that fail.
     * @return a list of {@link MediaProcessingResponse} objects containing the results.
     * @throws UnsupportedOperationException if the device's SDK version is below
     *                                       {@link Build.VERSION_CODES#CINNAMON_BUN}
     */
    @NonNull
    public List<MediaProcessingResponse> generateEmbeddingsForMedia(
            @NonNull Map<Uri, List<String>> uriToDescriptionMap,
            @NonNull List<MediaProcessingRequest> requests,
            @NonNull Map<Uri, Integer> failedUriToErrorCodeMap) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new UnsupportedOperationException("SDK version not supported");
        }

        if (uriToDescriptionMap == null || uriToDescriptionMap.isEmpty()) {
            Log.d(TAG, "No descriptions to generate embeddings for.");
            return new ArrayList<>();
        }

        HashMap<Uri, Long> uriToGenModifiedMap = new HashMap<>();
        for (MediaProcessingRequest request : requests) {
            uriToGenModifiedMap.put(request.getUri(), request.getProcessingGenerationNumber());
        }

        Map<Uri, List<EmbeddingVector>> uriToEmbeddingVectorMap =
                mODIManager.generateEmbeddingsForMedia(uriToDescriptionMap,
                        failedUriToErrorCodeMap, mCancellationSignal);

        List<MediaProcessingResponse> responses = new ArrayList<>();
        for (Map.Entry<Uri, List<EmbeddingVector>> entry : uriToEmbeddingVectorMap.entrySet()) {
            Uri uri = entry.getKey();
            MediaProcessingResponse response = new MediaProcessingResponse.Builder(uri,
                    uriToGenModifiedMap.get(uri)).setEmbeddingVectorList(
                    entry.getValue()).build();
            responses.add(response);
        }

        return responses;
    }

    /**
     * Generates embedding for the given search text.
     */
    @NonNull
    public List<androidx.appsearch.app.EmbeddingVector> generateEmbeddingForText(
            @NonNull String text) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new UnsupportedOperationException("SDK version not supported");
        }

        try {
            return mODIManager.generateEmbeddingForSearchText(text, mCancellationSignal,
                    /* isProcessingJob */ true);
        } catch (Exception e) {
            Log.e(TAG, "Unable to generate embedding for text string.", e);
            return new ArrayList<>();
        }
    }

    /**
     * Shuts down the executor service. Wait up to 30 seconds for existing tasks to complete
     * before terminating.
     */
    public void shutdown() {
        if (mExecutorService == null) {
            return;
        }

        if (!mExecutorService.isShutdown()) {
            mExecutorService.shutdown();
            try {
                if (!mExecutorService.awaitTermination(
                        SHUTDOWN_EXECUTOR_SERVICE_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                    mExecutorService.shutdownNow();
                }
            } catch (InterruptedException e) {
                mExecutorService.shutdownNow();
                Thread.currentThread().interrupt();
            }
        }
    }
}
