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

import static android.app.ondeviceintelligence.embedding.EmbeddingModel.MODALITY_IMAGE;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.when;

import android.app.ondeviceintelligence.Feature;
import android.app.ondeviceintelligence.embedding.EmbeddingModel;
import android.app.ondeviceintelligence.imagedescription.ImageDescriptionModel;
import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.LocaleList;
import android.provider.mediaprocessingservice.EmbeddingVector;
import android.provider.mediaprocessingservice.MediaProcessingRequest;

import androidx.annotation.NonNull;

import com.google.common.util.concurrent.MoreExecutors;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;

public class TestDefaultMediaLabelResolver extends DefaultMediaLabelResolver {
    public static final String MODEL_SIG = "test_model_sig";

    private static final ExecutorService sDirectExecutor = MoreExecutors.newDirectExecutorService();
    private final ODIMWrapper mODIMWrapper;
    Feature mTestFeature = new Feature.Builder(/* id */ 1).build();
    EmbeddingModel mTestModel = new EmbeddingModel(mTestFeature, /* modelSignature */ MODEL_SIG,
            /* dimension */ 1, /* supportedModalities */ List.of(MODALITY_IMAGE),
            /* maxTokenLimit */ 100, /* supportedLocales */ new LocaleList(Locale.ENGLISH));

    ImageDescriptionModel mTestDescModel = new ImageDescriptionModel(mTestFeature,
            /* modelSignature */ "test_desc_model_sig", /* maxTokenLimit */ 100,
            /* supportedLocales */ new LocaleList(Locale.ENGLISH));

    private final Map<Uri, List<String>> mMockedDescriptions = new ConcurrentHashMap<>();
    private final Map<Uri, Integer> mMockedFailures = new ConcurrentHashMap<>();
    private final Map<Uri, List<EmbeddingVector>> mMockedEmbeddings = new ConcurrentHashMap<>();
    private final Map<Uri, Integer> mMockedEmbeddingFailures = new ConcurrentHashMap<>();

    TestDefaultMediaLabelResolver(@NonNull Context context, @NonNull ODIMWrapper mockWrapper) {
        super(context, sDirectExecutor, mockWrapper, new CancellationSignal());
        mODIMWrapper = mockWrapper;
        setUpMockODIMWrapper();
    }

    private void setUpMockODIMWrapper() {
        // Mock EmbeddingModel
        when(mODIMWrapper.listEmbeddingModels()).thenReturn(List.of(mTestModel));
        when(mODIMWrapper.getEmbeddingModelStatus(any())).thenReturn(
                EmbeddingModel.MODEL_STATUS_AVAILABLE);

        // Mock ImageDescriptionModel
        when(mODIMWrapper.fetchImageDescriptionModel()).thenReturn(mTestDescModel);
        when(mODIMWrapper.getImageDescriptionModelStatus(any())).thenReturn(
                ImageDescriptionModel.MODEL_STATUS_AVAILABLE);

        // Single robust handler for image descriptions and failures
        doAnswer(invocation -> {
            List<MediaProcessingRequest> requestedRequests = invocation.getArgument(0);
            Map<Uri, Integer> failedUriToErrorCodeMap = invocation.getArgument(1);
            Map<Uri, List<String>> result = new HashMap<>();

            for (MediaProcessingRequest request : requestedRequests) {
                Uri uri = request.getUri();
                if (mMockedFailures.containsKey(uri)) {
                    failedUriToErrorCodeMap.put(uri, mMockedFailures.get(uri));
                } else if (mMockedDescriptions.containsKey(uri)) {
                    result.put(uri, mMockedDescriptions.get(uri));
                }
            }
            return result;
        }).when(mODIMWrapper).generateImageDescriptionForMedia(any(), any(), any());

        // Single robust handler for embeddings and failures
        doAnswer(invocation -> {
            Map<Uri, List<String>> uriToDescriptionMap = invocation.getArgument(0);
            Map<Uri, Integer> failedUriToErrorCodeMap = invocation.getArgument(1);
            Map<Uri, List<EmbeddingVector>> result = new HashMap<>();

            for (Uri uri : uriToDescriptionMap.keySet()) {
                if (mMockedEmbeddingFailures.containsKey(uri)) {
                    failedUriToErrorCodeMap.put(uri, mMockedEmbeddingFailures.get(uri));
                } else if (mMockedEmbeddings.containsKey(uri)) {
                    result.put(uri, mMockedEmbeddings.get(uri));
                }
            }
            return result;
        }).when(mODIMWrapper).generateEmbeddingsForMedia(any(), any(), any());
    }

    /**
     * Mocks the embedding generation for a specific media URI.
     *
     * @param testUri               the URI for which embeddings are to be generated.
     * @param testEmbeddingResponse the mocked embedding response to return.
     */
    public void mockGenerateEmbeddingsForMedia(Uri testUri,
            List<EmbeddingVector> testEmbeddingResponse) {
        mMockedEmbeddings.put(testUri, testEmbeddingResponse);
        mMockedEmbeddingFailures.remove(testUri);
    }

    /**
     * Mocks the embedding generation failure for a specific media URI with an error code.
     */
    public void mockGenerateEmbeddingsForMediaFailure(Uri testUri, int errorCode) {
        mMockedEmbeddingFailures.put(testUri, errorCode);
        mMockedEmbeddings.remove(testUri);
    }

    /**
     * Mocks the image description generation for a specific media URI.
     *
     * @param testUri             the URI for which image descriptions are to be generated.
     * @param descriptionResponse the mocked image description response to return.
     */
    public void mockGenerateImageDescriptionForMedia(Uri testUri,
            List<String> descriptionResponse) {
        mMockedDescriptions.put(testUri, descriptionResponse);
        mMockedFailures.remove(testUri);
    }

    /**
     * Mocks the embedding generation for a text string.
     *
     * @param text       the string for which embeddings should be generated
     * @param embeddings the mocked embeddings to return
     */
    public void mockGenerateEmbeddingForText(String text,
            List<androidx.appsearch.app.EmbeddingVector> embeddings) {
        when(mODIMWrapper.generateEmbeddingForSearchText(eq(text), any(), anyBoolean()))
                .thenReturn(embeddings);
    }

    /**
     * Mocks the image description generation failure for a specific media URI with an error code.
     */
    public void mockGenerateImageDescriptionForMediaFailure(Uri testUri, int errorCode) {
        mMockedFailures.put(testUri, errorCode);
        mMockedDescriptions.remove(testUri);
    }
}
