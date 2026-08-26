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
import static com.android.providers.media.localsearch.DefaultMediaLabelResolver.getProcessingRequestedPerMediaType;
import static com.android.providers.media.localsearch.ODIUtils.createAppSearchEmbeddingVectorFromResponse;
import static com.android.providers.media.localsearch.ODIUtils.createEmbeddingRequestForText;
import static com.android.providers.media.localsearch.ODIUtils.createEmbeddingVectorListFromResponse;
import static com.android.providers.media.localsearch.ODIUtils.createImageDescriptionFromResponse;
import static com.android.providers.media.localsearch.ODIUtils.createImageDescriptionRequestForMedia;
import static com.android.providers.media.localsearch.ODIUtils.EmbeddingModelConfig;
import static com.android.providers.media.localsearch.ODIUtils.loadEmbeddingModelConfigs;
import static com.android.providers.media.localsearch.ProcessingUtils.getMediaTypesWithEmbeddingsRequested;

import android.annotation.NonNull;
import android.app.ondeviceintelligence.ModelDownloadCallback;
import android.app.ondeviceintelligence.OnDeviceIntelligenceException;
import android.app.ondeviceintelligence.OnDeviceIntelligenceManager;
import android.app.ondeviceintelligence.embedding.EmbeddingModel;
import android.app.ondeviceintelligence.embedding.EmbeddingRequest;
import android.app.ondeviceintelligence.embedding.EmbeddingResponse;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionCallback;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionModel;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionRequest;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionResponse;
import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.OperationCanceledException;
import android.os.OutcomeReceiver;
import android.os.SystemClock;
import android.provider.mediaprocessingservice.EmbeddingVector;
import android.provider.mediaprocessingservice.MediaProcessingRequest;
import android.util.Log;

import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;
import androidx.annotation.VisibleForTesting;
import androidx.concurrent.futures.CallbackToFutureAdapter;

import com.android.providers.media.appsearch.AppSearchDbManager;

import com.google.common.util.concurrent.FutureCallback;
import com.google.common.util.concurrent.Futures;
import com.google.common.util.concurrent.ListenableFuture;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.Executor;
import java.util.concurrent.TimeUnit;

/**
 * Wrapper class for {@link OnDeviceIntelligenceManager} to handle embedding-related tasks
 * synchronously.
 */
@RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
public class ODIMWrapper {
    private static final String TAG = "ODIMWrapper";

    // TODO(b/492016263) : Fine tune timeout durations
    private static final int LIST_EMBEDDING_MODELS_TIMEOUT_SECONDS = 60;
    private static final int FETCH_EMBEDDING_MODEL_TIMEOUT_SECONDS = 10;
    private static final int GET_MODEL_STATUS_TIMEOUT_SECONDS = 5;
    private static final int GENERATE_EMBEDDINGS_FOR_MEDIA_TIMEOUT_SECONDS = 300;
    private static final int GENERATE_EMBEDDING_FOR_TEXT_TIMEOUT_MILLIS = 1500;
    private static final int GENERATE_EMBEDDINGS_REQUEST_LIMIT = 100;
    private static final int FETCH_IMAGE_DESCRIPTION_MODEL_TIMEOUT_SECONDS = 60;
    private static final int GENERATE_DESCRIPTION_FOR_MEDIA_TIMEOUT_SECONDS = 300;
    private static final int GENERATE_DESCRIPTION_REQUEST_LIMIT = 100;
    public static final String EMBEDDING_MODEL_SIGNATURE_SHARED_PREF = "embedding_model_signature";

    private static final String PROMPT = "Generate a description of the image for a visually "
            + "impaired person in English. Focus on the main subject, action, or overall scene. "
            + "Prioritize clarity in your description. The description should be "
            + "of 40 to 45 words.";

    private static final Object sEmbeddingModelLock = new Object();
    private static final Object sImageDescriptionModelLock = new Object();

    private static volatile Optional<EmbeddingModel> sEmbeddingModel = Optional.empty();
    private static volatile int sEmbeddingModelStatus = EmbeddingModel.MODEL_STATUS_UNAVAILABLE;

    private static volatile Optional<ImageDescriptionModel> sImageDescriptionModel =
            Optional.empty();
    private static volatile int sImageDescriptionModelStatus =
            ImageDescriptionModel.MODEL_STATUS_UNAVAILABLE;

    private final Map<String, EmbeddingModelConfig> mEmbeddingModelConfigs;

    private final OnDeviceIntelligenceManager mIntelligenceManager;
    private final Executor mExecutor;
    private final Context mContext;

    public ODIMWrapper(@NonNull Context context, @NonNull Executor executor) {
        mContext = context;
        mIntelligenceManager = context.getSystemService(OnDeviceIntelligenceManager.class);
        mExecutor = executor;
        mEmbeddingModelConfigs = loadEmbeddingModelConfigs(context);
    }

    /**
     * Synchronously lists the available embedding models.
     *
     * @return a list of available {@link EmbeddingModel}s.
     */
    @VisibleForTesting
    @NonNull
    public List<EmbeddingModel> listEmbeddingModels() {
        if (mIntelligenceManager == null) {
            throw new UnsupportedOperationException("OnDeviceIntelligenceManager is not available");
        }

        ListenableFuture<List<EmbeddingModel>> future = CallbackToFutureAdapter.getFuture(
                completer -> {
                    mIntelligenceManager.listEmbeddingModels(mExecutor,
                            new OutcomeReceiver<List<EmbeddingModel>,
                                    OnDeviceIntelligenceException>() {
                                @Override
                                public void onResult(List<EmbeddingModel> result) {
                                    if (result == null || result.isEmpty()) {
                                        completer.setException(new UnsupportedOperationException(
                                                "Embedding models list is null or empty"));
                                        return;
                                    }
                                    completer.set(result);
                                }

                                @Override
                                public void onError(OnDeviceIntelligenceException error) {
                                    completer.setException(error);
                                }
                            });
                    return "listEmbeddingModels";
                });

        try {
            return future.get(LIST_EMBEDDING_MODELS_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "listEmbeddingModels: Error getting embedding models", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Synchronously fetches a specific embedding model by its signature.
     *
     * @param modelSignature the signature of the model to fetch.
     * @return the requested {@link EmbeddingModel}.
     */
    @NonNull
    private EmbeddingModel fetchEmbeddingModel(String modelSignature) {
        if (modelSignature == null) {
            throw new IllegalArgumentException("Model Signature is null");
        }

        if (mIntelligenceManager == null) {
            throw new UnsupportedOperationException("OnDeviceIntelligenceManager is not available");
        }

        ListenableFuture<EmbeddingModel> future = CallbackToFutureAdapter.getFuture(completer -> {
            mIntelligenceManager.fetchEmbeddingModel(modelSignature, mExecutor,
                    new OutcomeReceiver<EmbeddingModel, OnDeviceIntelligenceException>() {
                        @Override
                        public void onResult(EmbeddingModel result) {
                            if (result == null) {
                                completer.setException(new UnsupportedOperationException(
                                        "Embedding Model is null"));
                                return;
                            }

                            completer.set(result);
                        }

                        @Override
                        public void onError(@NonNull OnDeviceIntelligenceException error) {
                            completer.setException(error);
                        }
                    });
            return "fetchEmbeddingModel: " + modelSignature;
        });

        try {
            return future.get(FETCH_EMBEDDING_MODEL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "fetchEmbeddingModel: Error fetching embedding model", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Synchronously fetches the status of a specific embedding model.
     *
     * @param model the embedding model whose status is to be fetched.
     * @return the status of the model.
     */
    @VisibleForTesting
    @NonNull
    public Integer getEmbeddingModelStatus(EmbeddingModel model) {
        if (model == null) {
            throw new IllegalArgumentException("Embedding Model is null");
        }

        ListenableFuture<Integer> future = CallbackToFutureAdapter.getFuture(completer -> {
            model.getStatus(mExecutor,
                    new OutcomeReceiver<Integer, OnDeviceIntelligenceException>() {
                        @Override
                        public void onResult(Integer result) {
                            if (result == null) {
                                completer.setException(new UnsupportedOperationException(
                                        "Embedding Model status is null"));
                                return;
                            }

                            completer.set(result);
                        }

                        @Override
                        public void onError(@NonNull OnDeviceIntelligenceException error) {
                            completer.setException(error);
                        }
                    });
            return "getEmbeddingModelStatus: " + model.getModelSignature();
        });

        try {
            return future.get(GET_MODEL_STATUS_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "getEmbeddingModelStatus: Error fetching model status", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Asynchronously downloads a specific embedding model.
     *
     * @param model  the embedding model to be downloaded.
     * @param signal a cancellation signal to stop the download.
     * @return a {@link ListenableFuture} that resolves to {@code true} if the download was
     * successful, {@code false} otherwise.
     */
    private ListenableFuture<Boolean> downloadEmbeddingModel(EmbeddingModel model,
            CancellationSignal signal) {
        if (model == null) {
            throw new IllegalArgumentException("Embedding Model is null");
        }

        long downloadStartTime = SystemClock.elapsedRealtime();

        return CallbackToFutureAdapter.getFuture(completer -> {
            model.download(signal, mExecutor, new ModelDownloadCallback() {
                @Override
                public void onDownloadStarted(long bytesToDownload) {
                    Log.d(TAG, "Download started for " + model.getModelSignature()
                            + ", Total bytes to download: " + bytesToDownload);
                }

                @Override
                public void onDownloadProgress(long bytesDownloaded) {
                    Log.d(TAG, "Download in progress for " + model.getModelSignature()
                            + ", bytes downloaded: " + bytesDownloaded + " Time elapsed: "
                            + (SystemClock.elapsedRealtime() - downloadStartTime) + "ms");
                }

                @Override
                public void onDownloadFailed(int failureStatus, @Nullable String errorMessage) {
                    Log.d(TAG, "Download failed for " + model.getModelSignature()
                            + ". Failure Status: " + failureStatus + " Error: " + errorMessage
                            + " Time elapsed: "
                            + (SystemClock.elapsedRealtime() - downloadStartTime) + "ms");
                    completer.set(false);
                }

                @Override
                public void onDownloadCompleted() {
                    Log.d(TAG, "Download completed for " + model.getModelSignature()
                            + " Time elapsed: "
                            + (SystemClock.elapsedRealtime() - downloadStartTime) + "ms");
                    completer.set(true);
                }
            });

            return "downloadEmbeddingModel: " + model.getModelSignature();
        });
    }

    /**
     * Synchronously generates embeddings for a list of media files identified by their Uris.
     *
     * @param uriToDescriptionMap a map of media URIs to their corresponding text descriptions.
     * @param uriToErrorCodeMap   a map populated with error codes for URIs that fail embedding
     *                            generation.
     * @param signal              a cancellation signal to stop the generation.
     * @return a map of media URIs to their generated list of {@link EmbeddingVector}s.
     * @throws IllegalArgumentException if model is null or the requests batch exceeds size limit.
     * @throws IllegalStateException    if there is an error generating the embeddings.
     */
    @NonNull
    public Map<Uri, List<EmbeddingVector>> generateEmbeddingsForMedia(
            Map<Uri, List<String>> uriToDescriptionMap, Map<Uri, Integer> uriToErrorCodeMap,
            CancellationSignal signal) {
        Optional<EmbeddingModel> model = getEmbeddingModel(signal, /*isProcessingJob*/ true);
        if (model.isEmpty()) {
            return new HashMap<>();
        }

        if (uriToDescriptionMap == null || uriToDescriptionMap.isEmpty()) {
            Log.d(TAG, "No media files provided for embedding generation");
            return new HashMap<>();
        }

        if (uriToDescriptionMap.size() > GENERATE_EMBEDDINGS_REQUEST_LIMIT) {
            throw new IllegalArgumentException("Requests batch exceeded size limit. Limit: "
                    + GENERATE_EMBEDDINGS_REQUEST_LIMIT + " Actual: " + uriToDescriptionMap.size());
        }

        try {
            HashMap<Uri, ListenableFuture<EmbeddingResponse>> uriToEmbeddingFutureMap =
                    new HashMap<>();

            for (Map.Entry<Uri, List<String>> descriptionResponseEntry :
                    uriToDescriptionMap.entrySet()) {
                signal.throwIfCanceled();
                List<String> descriptionResponse = descriptionResponseEntry.getValue();
                if (descriptionResponse != null && !descriptionResponse.isEmpty()) {
                    Uri uri = descriptionResponseEntry.getKey();
                    EmbeddingRequest request = createEmbeddingRequestForText(
                            descriptionResponse, /*isProcessingJob*/ true);

                    ListenableFuture<EmbeddingResponse> future =
                            CallbackToFutureAdapter.getFuture(completer -> {
                                try {
                                    model.get().generateEmbeddings(request, signal, mExecutor,
                                            new OutcomeReceiver<EmbeddingResponse,
                                                    OnDeviceIntelligenceException>() {
                                                @Override
                                                public void onResult(EmbeddingResponse result) {
                                                    completer.set(result);
                                                }

                                                @Override
                                                public void onError(
                                                        OnDeviceIntelligenceException error) {
                                                    uriToErrorCodeMap.put(
                                                            uri, error.getErrorCode());
                                                    completer.setException(error);
                                                }
                                            });
                                } catch (RuntimeException e) {
                                    completer.setException(e);
                                }
                                return "generateEmbeddingsForMedia uri: " + uri;
                            });

                    uriToEmbeddingFutureMap.put(uri, future);
                }
            }

            ListenableFuture<List<EmbeddingResponse>> combinedFuture =
                    Futures.successfulAsList(uriToEmbeddingFutureMap.values());

            try {
                combinedFuture.get(GENERATE_EMBEDDINGS_FOR_MEDIA_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (Exception e) {
                Log.e(TAG, "Failed to get embedding results", e);
            }

            HashMap<Uri, List<EmbeddingVector>> uriToEmbeddingsMap = new HashMap<>();
            for (Map.Entry<Uri, ListenableFuture<EmbeddingResponse>> response :
                    uriToEmbeddingFutureMap.entrySet()) {
                ListenableFuture<EmbeddingResponse> future = response.getValue();
                if (future.isDone() && !future.isCancelled()) {
                    try {
                        EmbeddingResponse embeddingResponse = future.get();
                        if (embeddingResponse != null) {
                            uriToEmbeddingsMap.put(response.getKey(),
                                    createEmbeddingVectorListFromResponse(embeddingResponse,
                                            model.get().getModelSignature()));
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to generate embedding for uri : "
                                + response.getKey(), e);
                    }
                }
            }

            return uriToEmbeddingsMap;
        } catch (OperationCanceledException e) {
            throw e;
        } catch (Exception e) {
            Log.e(TAG, "generateEmbeddingsForMedia: Error generating embeddings", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Synchronously generates embeddings for the provided text string.
     *
     * @param text            the text to generate embeddings for.
     * @param signal          a cancellation signal to stop the generation.
     * @param isProcessingJob whether the generation is invoked as part of a background processing
     *                        job.
     * @return a list of generated {@link EmbeddingVector}s, or an empty list if input is empty.
     * @throws IllegalArgumentException if model is null.
     * @throws IllegalStateException    if there is an error generating the embeddings for search
     *                                  text.
     */
    @NonNull
    public List<androidx.appsearch.app.EmbeddingVector> generateEmbeddingForSearchText(
            String text, CancellationSignal signal, boolean isProcessingJob) {
        Optional<EmbeddingModel> model = getEmbeddingModel(signal, isProcessingJob);
        if (model.isEmpty()) {
            return new ArrayList<>();
        }

        if (text == null || text.isEmpty()) {
            Log.d(TAG, "Empty string provided for embedding generation");
            return new ArrayList<>();
        }

        try {
            EmbeddingRequest request =
                    createEmbeddingRequestForText(List.of(text), isProcessingJob);
            ListenableFuture<EmbeddingResponse> future =
                    CallbackToFutureAdapter.getFuture(completer -> {
                        model.get().generateEmbeddings(request, signal, mExecutor,
                                new OutcomeReceiver<EmbeddingResponse,
                                        OnDeviceIntelligenceException>() {
                                    @Override
                                    public void onResult(EmbeddingResponse result) {
                                        completer.set(result);
                                    }

                                    @Override
                                    public void onError(
                                            @NonNull OnDeviceIntelligenceException error) {
                                        completer.setException(error);
                                    }
                                });
                        return "generateEmbeddingForSearchText";
                    });

            EmbeddingResponse response = future.get(GENERATE_EMBEDDING_FOR_TEXT_TIMEOUT_MILLIS,
                    TimeUnit.MILLISECONDS);

            return createAppSearchEmbeddingVectorFromResponse(response,
                    model.get().getModelSignature());
        } catch (Exception e) {
            Log.e(TAG, "generateEmbeddingForSearchText: "
                    + "Error generating embeddings for search text", e);
            throw new IllegalStateException(e);
        }
    }


    /**
     * Synchronously fetches the first available image description model.
     *
     * <p> ImageDescription is updated under the hood. There is a single version available at any
     * time per Locale. Currently only English locale is supported.
     *
     * @return the {@link ImageDescriptionModel} instance.
     */
    @VisibleForTesting
    @NonNull
    public ImageDescriptionModel fetchImageDescriptionModel() {
        if (mIntelligenceManager == null) {
            throw new UnsupportedOperationException("OnDeviceIntelligenceManager is not available");
        }

        ListenableFuture<ImageDescriptionModel> future =
                CallbackToFutureAdapter.getFuture(completer -> {
                    mIntelligenceManager.listImageDescriptionModels(
                            mExecutor,
                            new OutcomeReceiver<List<ImageDescriptionModel>,
                                    OnDeviceIntelligenceException>() {
                                @Override
                                public void onResult(List<ImageDescriptionModel> result) {
                                    if (result == null || result.isEmpty() || result.get(0)
                                            == null) {
                                        completer.setException(new UnsupportedOperationException(
                                                "No image description models found"));
                                        return;
                                    }

                                    completer.set(result.get(0));
                                }

                                @Override
                                public void onError(OnDeviceIntelligenceException error) {
                                    completer.setException(error);
                                }
                            });
                    return "fetchImageDescriptionModel";
                });

        try {
            return future.get(FETCH_IMAGE_DESCRIPTION_MODEL_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (Exception e) {
            Log.e(TAG, "fetchImageDescriptionModel: Error getting image description model", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Synchronously fetches the status of a specific image description model.
     *
     * @param model the image description model whose status is to be fetched.
     * @return the status of the model.
     */
    @VisibleForTesting
    @NonNull
    public Integer getImageDescriptionModelStatus(@NonNull ImageDescriptionModel model) {
        if (model == null) {
            throw new IllegalArgumentException("Image Description Model is null");
        }

        ListenableFuture<Integer> future = CallbackToFutureAdapter.getFuture(completer -> {
            model.getStatus(mExecutor,
                    new OutcomeReceiver<Integer, OnDeviceIntelligenceException>() {
                        @Override
                        public void onResult(Integer result) {
                            completer.set(result);
                        }

                        @Override
                        public void onError(@NonNull OnDeviceIntelligenceException error) {
                            completer.setException(error);
                        }
                    });
            return "getImageDescriptionModelStatus: " + model.getModelSignature();
        });

        try {
            Integer status = future.get(GET_MODEL_STATUS_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            if (status == null) {
                throw new UnsupportedOperationException("ImageDescriptionModel status is null");
            }
            return status;
        } catch (Exception e) {
            Log.e(TAG, "getImageDescriptionModelStatus: Error fetching model status", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Asynchronously downloads a specific image description model.
     *
     * @param model  the image description model to be downloaded.
     * @param signal a cancellation signal to stop the download.
     * @return a {@link ListenableFuture} that resolves to {@code true} if the download was
     * successful, {@code false} otherwise.
     */
    private ListenableFuture<Boolean> downloadImageDescriptionModel(ImageDescriptionModel model,
            CancellationSignal signal) {
        if (model == null) {
            return Futures.immediateFailedFuture(
                    new IllegalArgumentException("Image Description Model is null"));
        }

        final long downloadStartTime = SystemClock.elapsedRealtime();

        return CallbackToFutureAdapter.getFuture(completer -> {
            model.download(signal, mExecutor, new ModelDownloadCallback() {
                @Override
                public void onDownloadStarted(long bytesToDownload) {
                    Log.d(TAG, "Download started for " + model.getModelSignature() + ", Total "
                            + "bytes to download: " + bytesToDownload);
                }

                @Override
                public void onDownloadProgress(long bytesDownloaded) {
                    Log.d(TAG, "Download in progress for " + model.getModelSignature()
                            + ", bytes downloaded: " + bytesDownloaded + " Time elapsed: " + (
                            SystemClock.elapsedRealtime() - downloadStartTime) + "ms");
                }

                @Override
                public void onDownloadFailed(int failureStatus, @Nullable String errorMessage) {
                    Log.d(TAG, "Download failed for " + model.getModelSignature()
                            + ". Failure status: " + failureStatus
                            + " Error: " + errorMessage + " Time elapsed: "
                            + (SystemClock.elapsedRealtime() - downloadStartTime) + "ms");
                    completer.set(false);
                }

                @Override
                public void onDownloadCompleted() {
                    Log.d(TAG, "Download completed for " + model.getModelSignature()
                            + " Time elapsed: "
                            + (SystemClock.elapsedRealtime() - downloadStartTime) + "ms");
                    completer.set(true);
                }
            });

            return "downloadImageDescriptionModel: " + model.getModelSignature();
        });
    }

    private ListenableFuture<List<String>> generateImageDescriptionAsync(
            @NonNull ImageDescriptionModel model, @NonNull ImageDescriptionRequest request,
            @NonNull CancellationSignal signal, @NonNull Uri uri,
            Map<Uri, Integer> uriToErrorCodeMap) {
        return CallbackToFutureAdapter.getFuture(completer -> {
            try {
                model.generateImageDescription(request, signal, mExecutor,
                        new ImageDescriptionCallback() {
                            @Override
                            public void onNewText(@NonNull String text) {
                                // Do nothing. Wait for complete result.
                            }

                            @Override
                            public void onResult(@NonNull ImageDescriptionResponse result) {
                                if (result != null && !result.getImageDescriptions().isEmpty()) {
                                    completer.set(createImageDescriptionFromResponse(result));
                                } else {
                                    completer.set(new ArrayList<>());
                                }
                            }

                            @Override
                            public void onError(@NonNull OnDeviceIntelligenceException error) {
                                uriToErrorCodeMap.put(uri, error.getErrorCode());
                                completer.setException(error);
                            }
                        });
            } catch (RuntimeException e) {
                completer.setException(e);
            }
            return "generateImageDescription_" + uri;
        });
    }

    /**
     * Synchronously generates image descriptions for a list of media files identified by their
     * URIs.
     *
     * @param uris              a list of URIs to generate image descriptions for.
     * @param uriToErrorCodeMap a map populated with error codes for URIs that fail image
     *                          description generation.
     * @param signal            a cancellation signal to stop the generation.
     * @return a map of URIs to their generated list of image descriptions.
     */
    @NonNull
    public Map<Uri, List<String>> generateImageDescriptionForMedia(
            List<MediaProcessingRequest> requests, Map<Uri, Integer> uriToErrorCodeMap,
            CancellationSignal signal) {
        Optional<ImageDescriptionModel> model = getImageDescriptionModel(signal);
        if (model.isEmpty()) {
            return new HashMap<>();
        }

        if (requests == null || requests.isEmpty()) {
            Log.d(TAG, "No media files provided for image description generation");
            return new HashMap<>();
        }

        if (requests.size() > GENERATE_DESCRIPTION_REQUEST_LIMIT) {
            throw new IllegalArgumentException("Requests batch exceeded size limit. Limit: "
                    + GENERATE_DESCRIPTION_REQUEST_LIMIT + " Actual: " + requests.size());
        }

        try {
            HashMap<Uri, ListenableFuture<List<String>>> uriToDescriptionFutureMap =
                    new HashMap<>();

            for (MediaProcessingRequest request : requests) {
                Uri uri = request.getUri();
                try {
                    ImageDescriptionRequest descRequest =
                            createImageDescriptionRequestForMedia(mContext, uri,
                                    request.getMediaType(), PROMPT);
                    if (descRequest != null) {
                        ListenableFuture<List<String>> future = generateImageDescriptionAsync(
                                model.get(), descRequest, signal, uri, uriToErrorCodeMap);
                        uriToDescriptionFutureMap.put(uri, future);
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Failed to create image description request for " + uri
                                    + ". Skipping.", e);
                }
            }

            ListenableFuture<List<List<String>>> combinedFuture = Futures.successfulAsList(
                    uriToDescriptionFutureMap.values());

            try {
                combinedFuture.get(GENERATE_DESCRIPTION_FOR_MEDIA_TIMEOUT_SECONDS,
                        TimeUnit.SECONDS);
            } catch (Exception e) {
                Log.e(TAG, "Failed to get image description results", e);
            }

            HashMap<Uri, List<String>> uriToDescriptionMap = new HashMap<>();
            for (Map.Entry<Uri, ListenableFuture<List<String>>> entry :
                    uriToDescriptionFutureMap.entrySet()) {
                Uri uri = entry.getKey();
                ListenableFuture<List<String>> future = entry.getValue();
                if (future.isDone() && !future.isCancelled()) {
                    try {
                        List<String> descriptions = future.get();
                        if (descriptions != null && !descriptions.isEmpty()) {
                            uriToDescriptionMap.put(uri, descriptions);
                        }
                    } catch (Exception e) {
                        Log.e(TAG, "Failed to generate image description for uri : " + uri, e);
                    }
                }
            }

            return uriToDescriptionMap;
        } catch (OperationCanceledException e) {
            throw e;
        } catch (Exception e) {
            Log.e(TAG, "generateImageDescriptionForMedia: Error generating image descriptions", e);
            throw new IllegalStateException(e);
        }
    }

    /**
     * Synchronously retrieves the embedding model using a lazy-initialization pattern.
     *
     * <p> Checks if the model is already available in the static cache.
     *
     * <p> If not available, Attempts to fetch the model using an existing signature or by listing
     * all available models. Defaults to the first available model if multiple are found.
     * <li> Checks the current status of the model. If it is already available, updates the cache
     * and returns it.</li>
     * <li>If the model is downloadable, initiates an asynchronous download using
     * {@link #downloadEmbeddingModel(EmbeddingModel, CancellationSignal)}.
     * The cache and status are updated asynchronously upon completion.</li>
     *
     * @param signal          a cancellation signal to stop the download if it's initiated.
     * @param isProcessingJob whether the request originates from a background processing job.
     * @return the {@link EmbeddingModel} if it's currently available.
     * @throws IllegalStateException if SDK version is not supported, download is in progress,
     *                               failed to download or if model is not available.
     */
    @NonNull
    public Optional<EmbeddingModel> getEmbeddingModel(CancellationSignal signal,
            boolean isProcessingJob) {
        if (sEmbeddingModel.isPresent()
                && sEmbeddingModelStatus == EmbeddingModel.MODEL_STATUS_AVAILABLE) {
            return sEmbeddingModel;
        }

        if (!isProcessingJob) {
            // Do not attempt to download embedding model if embedding generation is required by
            // the default Search service.
            Log.d(TAG, "Embedding Model is not available");
            return Optional.empty();
        }

        return loadEmbeddingModel(signal);
    }

    private Optional<EmbeddingModel> loadEmbeddingModel(CancellationSignal signal) {
        signal.throwIfCanceled();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new IllegalStateException(
                    "SDK version " + Build.VERSION.SDK_INT + " is not supported");
        }

        synchronized (sEmbeddingModelLock) {
            if (sEmbeddingModelStatus == EmbeddingModel.MODEL_STATUS_DOWNLOADING) {
                Log.d(TAG, "Embedding Model download is in progress");
            }

            Optional<String> modelSignature = fetchExistingEmbeddingModelSig();
            EmbeddingModel model = null;

            if (modelSignature.isPresent()) {
                model = fetchEmbeddingModel(modelSignature.get());
            }

            if (model == null) {
                signal.throwIfCanceled();

                Optional<String> preferredModelSignature = getPreferredModelSignature();
                if (preferredModelSignature.isPresent()) {
                    model = fetchEmbeddingModel(preferredModelSignature.get());
                }
            }

            if (model == null) {
                throw new UnsupportedOperationException("No embedding models found.");
            }

            sEmbeddingModelStatus = getEmbeddingModelStatus(model);

            if (sEmbeddingModelStatus == EmbeddingModel.MODEL_STATUS_AVAILABLE) {
                sEmbeddingModel = Optional.of(model);
                storeModelSignatureInSharedPref(model.getModelSignature());
                return sEmbeddingModel;
            } else if (sEmbeddingModelStatus == EmbeddingModel.MODEL_STATUS_DOWNLOADABLE) {
                signal.throwIfCanceled();

                sEmbeddingModelStatus = EmbeddingModel.MODEL_STATUS_DOWNLOADING;
                final EmbeddingModel finalModel = model;
                ListenableFuture<Boolean> future = downloadEmbeddingModel(model, signal);
                Futures.addCallback(future, new FutureCallback<Boolean>() {
                    @Override
                    public void onSuccess(Boolean success) {
                        synchronized (sEmbeddingModelLock) {
                            if (success) {
                                sEmbeddingModel = Optional.of(finalModel);
                                sEmbeddingModelStatus = EmbeddingModel.MODEL_STATUS_AVAILABLE;
                                storeModelSignatureInSharedPref(finalModel.getModelSignature());
                                Log.i(TAG, "Successfully downloaded embedding model.");
                            } else {
                                Log.e(TAG, "Failed to download embedding model.");
                                sEmbeddingModelStatus = EmbeddingModel.MODEL_STATUS_UNAVAILABLE;
                            }
                        }
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        synchronized (sEmbeddingModelLock) {
                            sEmbeddingModelStatus = EmbeddingModel.MODEL_STATUS_UNAVAILABLE;
                            Log.e(TAG, "Failed to download embedding model.", t);
                        }
                    }
                }, mExecutor);
            }
        }

        Log.w(TAG, "Embedding Model is not available");
        return Optional.empty();
    }

    /**
     * Fetch signature of the existing Embedding model from SharedPreferences.
     * If the model signature is not present, check AppSearch for the model signature for existing
     * embeddings and update the SharedPreferences to store the correct model signature string.
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private Optional<String> fetchExistingEmbeddingModelSig() {
        // SharedPrefs is the first source of truth for embedding model signature
        SharedPreferences prefs = mContext.getSharedPreferences(MEDIAPROVIDER_PREFS,
                Context.MODE_PRIVATE);
        Optional<String> modelSignature = Optional.ofNullable(
                prefs.getString(EMBEDDING_MODEL_SIGNATURE_SHARED_PREF, null));

        if (modelSignature.isEmpty()) {
            // Check AppSearchDb for any Document with model signature specified.
            AppSearchDbManager appSearchDb = null;
            try {
                List<Integer> supportedMediaTypes = getMediaTypesWithEmbeddingsRequested(
                        getProcessingRequestedPerMediaType());
                appSearchDb = new AppSearchDbManager(mContext);
                modelSignature = appSearchDb.getModelSignatureForEmbeddings(supportedMediaTypes);
                if (modelSignature.isPresent()) {
                    storeModelSignatureInSharedPref(modelSignature.get());
                }
            } catch (Exception e) {
                throw new RuntimeException(e);
            } finally {
                if (appSearchDb != null) {
                    appSearchDb.disconnect();
                }
            }
        }

        return modelSignature;
    }

    private void storeModelSignatureInSharedPref(String modelSignature) {
        if (modelSignature == null || modelSignature.isEmpty()) {
            return;
        }

        SharedPreferences prefs = mContext.getSharedPreferences(MEDIAPROVIDER_PREFS,
                Context.MODE_PRIVATE);
        prefs.edit().putString(EMBEDDING_MODEL_SIGNATURE_SHARED_PREF, modelSignature).apply();
    }

    /**
     * Synchronously retrieves the image description model using a lazy-initialization pattern.
     *
     * <p> Checks if the model is already available in the static cache.
     *
     * <p> If not available, attempts to fetch the first available image description model.
     * <li> Checks the current status of the model. If it is already available, updates the cache
     * and returns it.</li>
     * <li>If the model is downloadable, initiates an asynchronous download using
     * {@link #downloadImageDescriptionModel(ImageDescriptionModel, CancellationSignal)}.
     * The cache and status are updated asynchronously upon completion.</li>
     *
     * @param signal a cancellation signal to stop the download if it's initiated.
     * @return the {@link ImageDescriptionModel} if it's currently available.
     * @throws IllegalStateException if SDK version is not supported, download is in progress,
     *                               failed to download or if model is not available.
     */
    @NonNull
    public Optional<ImageDescriptionModel> getImageDescriptionModel(CancellationSignal signal) {
        if (sImageDescriptionModel.isPresent()
                && sImageDescriptionModelStatus == ImageDescriptionModel.MODEL_STATUS_AVAILABLE) {
            return sImageDescriptionModel;
        }

        return loadImageDescriptionModel(signal);
    }

    private Optional<ImageDescriptionModel> loadImageDescriptionModel(CancellationSignal signal) {
        signal.throwIfCanceled();

        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) {
            throw new IllegalStateException(
                    "SDK version " + Build.VERSION.SDK_INT + " is not supported");
        }

        synchronized (sImageDescriptionModelLock) {
            if (sImageDescriptionModelStatus == ImageDescriptionModel.MODEL_STATUS_DOWNLOADING) {
                Log.d(TAG, "Image Description Model download is in progress");
            }

            ImageDescriptionModel model = fetchImageDescriptionModel();

            sImageDescriptionModelStatus = getImageDescriptionModelStatus(model);

            if (sImageDescriptionModelStatus == ImageDescriptionModel.MODEL_STATUS_AVAILABLE) {
                sImageDescriptionModel = Optional.of(model);
                return sImageDescriptionModel;
            } else if (sImageDescriptionModelStatus
                    == ImageDescriptionModel.MODEL_STATUS_DOWNLOADABLE) {
                signal.throwIfCanceled();

                sImageDescriptionModelStatus = ImageDescriptionModel.MODEL_STATUS_DOWNLOADING;

                ListenableFuture<Boolean> future = downloadImageDescriptionModel(model, signal);
                Futures.addCallback(future, new FutureCallback<Boolean>() {
                    @Override
                    public void onSuccess(Boolean success) {
                        synchronized (sImageDescriptionModelLock) {
                            if (success) {
                                sImageDescriptionModel = Optional.of(model);
                                sImageDescriptionModelStatus =
                                        ImageDescriptionModel.MODEL_STATUS_AVAILABLE;
                                Log.i(TAG, "Successfully downloaded image description model.");
                            } else {
                                sImageDescriptionModelStatus =
                                        ImageDescriptionModel.MODEL_STATUS_UNAVAILABLE;
                                Log.e(TAG, "Failed to download image description model.");
                            }
                        }
                    }

                    @Override
                    public void onFailure(Throwable t) {
                        synchronized (sImageDescriptionModelLock) {
                            sImageDescriptionModelStatus =
                                    ImageDescriptionModel.MODEL_STATUS_UNAVAILABLE;
                            Log.e(TAG, "Failed to download image description model.", t);
                        }
                    }
                }, mExecutor);
            }
        }

        Log.d(TAG, "Image Description Model is not available");
        return Optional.empty();
    }



    /**
     * Resolves and returns the signature of the preferred available embedding model based on:
     * 1. Configuration matching (model signature must exist in config.xml).
     * 2. Sort eligible models in descending order of shutdown date (farthest first)
     *
     * @return the preferred model's signature, if any eligible model is found.
     */
    @NonNull
    public Optional<String> getPreferredModelSignature() {
        List<EmbeddingModel> availableModels = listEmbeddingModels();

        if (availableModels == null || availableModels.isEmpty()) {
            return Optional.empty();
        }

        if (mEmbeddingModelConfigs.isEmpty()) {
            Log.w(TAG, "No embedding model configurations found in MediaProvider config");
            return Optional.empty();
        }

        // TODO(b/515345454): Sort eligible models in descending order of shutdown date
        //  (farthest first) once getShutdownDate() API is available.

        for (EmbeddingModel model : availableModels) {
            String sig = model.getModelSignature();
            EmbeddingModelConfig config = mEmbeddingModelConfigs.get(sig);
            if (config == null) {
                Log.w(TAG, "Skipping model " + sig
                        + ": No configured thresholds found in overlayable configs");
                continue;
            }

            int status = getEmbeddingModelStatus(model);
            if (status == EmbeddingModel.MODEL_STATUS_UNAVAILABLE) {
                continue;
            }

            // Return the first matching available model.
            return Optional.of(sig);
        }

        return Optional.empty();
    }
}
