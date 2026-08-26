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

import android.annotation.NonNull;
import android.annotation.Nullable;
import android.annotation.RequiresApi;
import android.app.ondeviceintelligence.Content;
import android.app.ondeviceintelligence.Part;
import android.app.ondeviceintelligence.embedding.EmbeddingRequest;
import android.app.ondeviceintelligence.embedding.EmbeddingResponse;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionRequest;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionResponse;
import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore.Files.FileColumns;
import android.util.Log;
import android.util.Size;

import androidx.appsearch.app.EmbeddingVector;

import com.android.providers.media.R;

import com.google.common.annotations.VisibleForTesting;

import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

public final class ODIUtils {
    private static final String TAG = "ODIUtils";
    private static final Size VIDEO_THUMBNAIL_SIZE = new Size(512, 512);

    /**
     * Creates an ondeviceintelligence supported {@link EmbeddingRequest} object for the provided
     * list of text strings.
     *
     * @param textList the list of text strings to generate embeddings for.
     * @return an {@link EmbeddingRequest} object.
     * @throws IllegalArgumentException if textList is null or empty.
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    public static EmbeddingRequest createEmbeddingRequestForText(@NonNull List<String> textList,
            boolean isProcessingJob) {
        if (textList == null || textList.isEmpty()) {
            throw new IllegalArgumentException("String argument should be non-null");
        }

        List<Part> parts = new ArrayList<>();
        for (String text : textList) {
            parts.add(Part.createText(formatEmbeddingRequestPrompt(text, isProcessingJob)));
        }
        Content content = new Content(parts);
        return new EmbeddingRequest(List.of(content));
    }

    @VisibleForTesting
    static String formatEmbeddingRequestPrompt(String content, boolean isProcessingJob) {
        if (isProcessingJob) {
            // task type RETRIEVAL_DOCUMENT
            return "title: \"none\" | text: " + content;
        } else {
            // task type RETRIEVAL_QUERY
            return "task: search result | query: " + content;
        }
    }

    /**
     * Creates an AppSearch compatible {@link EmbeddingVector} list from the
     * provided {@link EmbeddingResponse} and the embedding model signature
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    public static List<EmbeddingVector> createAppSearchEmbeddingVectorFromResponse(
            @NonNull EmbeddingResponse response, @NonNull String modelSignature) {
        if (response == null || modelSignature == null) {
            throw new IllegalArgumentException(
                    "Argument should be non-null. EmbeddingResponse: " + response
                            + " Model Signature: " + modelSignature);
        }

        if (response.getEmbeddings().isEmpty()) {
            return new ArrayList<>();
        }

        List<android.app.ondeviceintelligence.embedding.EmbeddingVector> embeddingVectors =
                response.getEmbeddings();
        List<EmbeddingVector> resultVectors = new ArrayList<>();

        for (android.app.ondeviceintelligence.embedding.EmbeddingVector embeddingVector :
                embeddingVectors) {
            resultVectors.add(new EmbeddingVector(embeddingVector.getVector(), modelSignature));
        }

        return resultVectors;
    }

    /**
     * Creates a list of {@link android.provider.mediaprocessingservice.EmbeddingVector}s from the
     * provided {@link EmbeddingResponse} and the embedding model signature.
     *
     * @param response       the {@link EmbeddingResponse} from the on-device intelligence service.
     * @param modelSignature the signature of the model used to generate the embeddings.
     * @return a list of {@link android.provider.mediaprocessingservice.EmbeddingVector}s.
     * @throws IllegalArgumentException if the provided response or modelSignature is null.
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    public static List<android.provider.mediaprocessingservice.EmbeddingVector>
            createEmbeddingVectorListFromResponse(
                    @NonNull EmbeddingResponse response, String modelSignature) {
        if (response == null || modelSignature == null) {
            throw new IllegalArgumentException(
                    "Argument should be non-null. EmbeddingResponse: " + response
                            + " Model Signature: " + modelSignature);
        }

        if (response.getEmbeddings().isEmpty()) {
            return new ArrayList<>();
        }

        List<android.app.ondeviceintelligence.embedding.EmbeddingVector> embeddingVectors =
                response.getEmbeddings();
        List<android.provider.mediaprocessingservice.EmbeddingVector> resultVectors =
                new ArrayList<>();

        for (android.app.ondeviceintelligence.embedding.EmbeddingVector embeddingVector :
                embeddingVectors) {
            resultVectors.add(new android.provider.mediaprocessingservice.EmbeddingVector(
                    embeddingVector.getVector(), modelSignature));
        }

        return resultVectors;
    }

    /**
     * Creates an {@link ImageDescriptionRequest} for the provided media URI.
     *
     * @param context the application context.
     * @param uri     the URI of the image to generate a description for.
     * @param prompt  the prompt to be used for generating the image description.
     * @return an {@link ImageDescriptionRequest} containing the image bitmap and prompt.
     * @throws IOException if the image could not be decoded.
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
    public static ImageDescriptionRequest createImageDescriptionRequestForMedia(
            @NonNull Context context, @NonNull Uri uri, int mediaType, @Nullable String prompt)
            throws IOException {
        Bitmap imageBitmap;
        if (mediaType == FileColumns.MEDIA_TYPE_VIDEO) {
            imageBitmap = context.getContentResolver().loadThumbnail(uri, VIDEO_THUMBNAIL_SIZE,
                    /*signal*/ null);
        } else {
            imageBitmap = ImageDecoder.decodeBitmap(
                    ImageDecoder.createSource(context.getContentResolver(), uri));
        }
        return new ImageDescriptionRequest(imageBitmap, prompt);
    }

    /**
     * Creates a list of image descriptions from the provided {@link ImageDescriptionResponse}.
     *
     * @param response the {@link ImageDescriptionResponse} from the on-device intelligence service.
     * @return a list of generated image descriptions.
     */
    @NonNull
    @RequiresApi(Build.VERSION_CODES.VANILLA_ICE_CREAM)
    public static List<String> createImageDescriptionFromResponse(
            @NonNull ImageDescriptionResponse response) {
        List<String> description = new ArrayList<>();
        for (ImageDescriptionResponse.ImageDescription desc : response.getImageDescriptions()) {
            description.add(desc.getDescription().toString());
        }
        return description;
    }

    /**
     * Configuration for an embedding model, including its signature and associated thresholds.
     */
    public static class EmbeddingModelConfig {
        @NonNull
        private final String mModelSignature;
        private final float mSearchThreshold;
        private final float mSafetyThresholdForSearch;
        private final float mSafetyThresholdForProcessing;

        EmbeddingModelConfig(@NonNull String modelSignature, float searchThreshold,
                float safetyThresholdForSearch, float safetyThresholdForProcessing) {
            this.mModelSignature = modelSignature;
            this.mSearchThreshold = searchThreshold;
            this.mSafetyThresholdForSearch = safetyThresholdForSearch;
            this.mSafetyThresholdForProcessing = safetyThresholdForProcessing;
        }

        /**
         * Returns the unique signature of the embedding model.\
         */
        @NonNull
        public String getModelSignature() {
            return mModelSignature;
        }

        /**
         * Returns the minimum threshold required for search results.
         */
        public float getSearchThreshold() {
            return mSearchThreshold;
        }

        /**
         * Returns the safety threshold based on the model's role.
         *
         * @param isProcessingModel true if the threshold is for media processing, false if for
         *                          search.
         * @return the appropriate safety threshold.
         */
        public float getSafetyThreshold(boolean isProcessingModel) {
            return isProcessingModel ? mSafetyThresholdForProcessing : mSafetyThresholdForSearch;
        }
    }

    @NonNull
    static Map<String, EmbeddingModelConfig> loadEmbeddingModelConfigs(
            @NonNull Context context) {
        try {
            String[] configs = context.getResources().getStringArray(
                    R.array.config_embedding_models);
            Map<String, EmbeddingModelConfig> modelConfigs = new HashMap<>();
            for (String configCsv : configs) {
                String[] parts = configCsv.split(",");
                if (parts.length >= 4) {
                    String sig = parts[0].trim();
                    if (!sig.isEmpty()) {
                        try {
                            float searchThreshold = Float.parseFloat(parts[1].trim());
                            float safetyThresholdForSearch = Float.parseFloat(parts[2].trim());
                            float safetyThresholdForProcessing = Float.parseFloat(parts[3].trim());
                            modelConfigs.put(sig, new EmbeddingModelConfig(sig, searchThreshold,
                                    safetyThresholdForSearch, safetyThresholdForProcessing));
                        } catch (NumberFormatException e) {
                            Log.e(TAG, "Error parsing configuration values for model: " + sig, e);
                        }
                    }
                } else {
                    Log.e(TAG, "Invalid embedding model config format (must contain signature, "
                            + "searchThreshold, safetyThresholdForSearch and "
                            + "safetyThresholdForProcessing): " + configCsv);
                }
            }
            return Collections.unmodifiableMap(modelConfigs);
        } catch (Resources.NotFoundException e) {
            Log.e(TAG, "Embedding model configuration resource not found");
            return Collections.emptyMap();
        }
    }
}
