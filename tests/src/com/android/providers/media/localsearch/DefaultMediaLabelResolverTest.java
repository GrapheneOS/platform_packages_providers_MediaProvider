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

import static android.app.ondeviceintelligence.OnDeviceIntelligenceException.PROCESSING_ERROR_BAD_DATA;
import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;

import static com.android.providers.media.MediaProvider.MEDIAPROVIDER_PREFS;
import static com.android.providers.media.localsearch.ODIMWrapper.EMBEDDING_MODEL_SIGNATURE_SHARED_PREF;
import static com.android.providers.media.localsearch.ProcessingUtils.isDefaultSearchMediaServiceSupported;
import static com.android.providers.media.localsearch.TestDefaultMediaLabelResolver.MODEL_SIG;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assume.assumeNoException;
import static org.junit.Assume.assumeNotNull;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.mediaprocessingservice.EmbeddingVector;
import android.provider.mediaprocessingservice.MediaProcessingRequest;
import android.provider.mediaprocessingservice.MediaProcessingResponse;

import androidx.annotation.RequiresApi;
import androidx.appsearch.app.SearchResult;
import androidx.appsearch.app.SearchResults;
import androidx.appsearch.app.SearchSpec;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.android.providers.media.IsolatedContext;
import com.android.providers.media.appsearch.AppSearchDbManager;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@RunWith(AndroidJUnit4.class)
@RequiresApi(Build.VERSION_CODES.CINNAMON_BUN)
public class DefaultMediaLabelResolverTest {
    private IsolatedContext mIsolatedContext;
    private TestDefaultMediaLabelResolver mMediaLabelResolver;
    private AppSearchDbManager mAppSearchDbManager;

    @Before
    public void setUp() throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mIsolatedContext = new IsolatedContext(context, "test", false);
        assumeTrue(isDefaultSearchMediaServiceSupported(mIsolatedContext));

        cleanUpSharedPrefKey();

        // Ensure AppSearch is clean
        try {
            mAppSearchDbManager = new AppSearchDbManager(mIsolatedContext);
            assumeNotNull(mAppSearchDbManager);
            deleteAllDocuments();
        } catch (UnsupportedOperationException e) {
            // Required appSearch features are not supported.
            assumeNoException("AppSearch features are not supported on this device", e);
        }

        mMediaLabelResolver = new TestDefaultMediaLabelResolver(mIsolatedContext,
                mock(ODIMWrapper.class));
    }

    private void cleanUpSharedPrefKey() {
        SharedPreferences prefs = mIsolatedContext.getSharedPreferences(MEDIAPROVIDER_PREFS,
                Context.MODE_PRIVATE);
        prefs.edit().remove(EMBEDDING_MODEL_SIGNATURE_SHARED_PREF).apply();
    }

    @After
    public void tearDown() throws Exception {
        if (!isDefaultSearchMediaServiceSupported(mIsolatedContext)) {
            return;
        }

        if (mAppSearchDbManager != null) {
            deleteAllDocuments();
            mAppSearchDbManager.disconnect();
        }
    }

    @Test
    public void testGenerateEmbeddingsForMedia_success() throws Exception {
        File tempFile = File.createTempFile("test_media_file", ".jpg");
        Uri testUri = new Uri.Builder().path(tempFile.getPath()).authority(
                MediaStore.AUTHORITY).build();

        // Mock ImageDescription generation
        String testDescription = "A test image description";
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(testUri, List.of(testDescription));

        // Mock Embedding generation
        float[] vectorValues = {0.1f, 0.2f};
        EmbeddingVector testEmbeddings = new EmbeddingVector(vectorValues, MODEL_SIG);
        mMediaLabelResolver.mockGenerateEmbeddingsForMedia(testUri, List.of(testEmbeddings));

        MediaProcessingRequest request = new MediaProcessingRequest(testUri, MEDIA_TYPE_IMAGE,
                100L);
        List<MediaProcessingResponse> responses = mMediaLabelResolver.generateEmbeddingsForMedia(
                List.of(request), /* failedUriToErrorCodeMap */ new HashMap<>());
        assertThat(responses).hasSize(1);

        MediaProcessingResponse response = responses.get(0);
        assertThat(response.getUri()).isEqualTo(testUri);
        assertThat(response.getProcessingGenerationNumber()).isEqualTo(100L);
        assertThat(response.getEmbeddingVectorList()).hasSize(1);
        assertThat(response.getEmbeddingVectorList().get(0).getModelSignature()).isEqualTo(
                MODEL_SIG);
        assertThat(response.getEmbeddingVectorList().get(0).getValues()).isEqualTo(vectorValues);
    }

    @Test
    public void testGenerateEmbeddingsForMedia_failure() throws Exception {
        Uri testUri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, 12345L);

        // Mock ImageDescription generation
        String testDescription = "A test image description";
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(testUri, List.of(testDescription));

        // Mock Embedding generation permanent failure
        mMediaLabelResolver.mockGenerateEmbeddingsForMediaFailure(testUri,
                PROCESSING_ERROR_BAD_DATA);

        MediaProcessingRequest request = new MediaProcessingRequest(testUri, MEDIA_TYPE_IMAGE,
                100L);
        Map<Uri, Integer> failedUriToErrorCodeMap = new HashMap<>();
        List<MediaProcessingResponse> responses = mMediaLabelResolver.generateEmbeddingsForMedia(
                List.of(request), failedUriToErrorCodeMap);

        // DefaultMediaLabelResolver only returns successful responses
        assertThat(responses).isEmpty();
        assertThat(failedUriToErrorCodeMap.getOrDefault(testUri, 0))
                .isEqualTo(PROCESSING_ERROR_BAD_DATA);
    }

    @Test
    public void testGenerateEmbeddingsForMedia_emptyRequests() {
        List<MediaProcessingResponse> responses = mMediaLabelResolver.generateEmbeddingsForMedia(
                Collections.emptyList(),  /* failedUriToErrorCodeMap */ new HashMap<>());
        assertThat(responses).isEmpty();
    }

    private void deleteAllDocuments() throws Exception {
        SearchSpec searchSpec = new SearchSpec.Builder().addFilterNamespaces(
                AppSearchDbManager.NAMESPACE).setResultCountPerPage(1000).build();

        List<Long> fileIdsToDelete = new ArrayList<>();
        try (SearchResults searchResults = mAppSearchDbManager.searchDocuments("", searchSpec)) {
            List<SearchResult> page = searchResults.getNextPageAsync().get();
            while (page != null && !page.isEmpty()) {
                for (SearchResult result : page) {
                    fileIdsToDelete.add(result.getGenericDocument().getPropertyLong(
                            com.android.providers.media.appsearch.MediaItem.PROPERTY_FILE_ID));
                }
                page = searchResults.getNextPageAsync().get();
            }
        }

        if (!fileIdsToDelete.isEmpty()) {
            mAppSearchDbManager.deleteDocumentsByFileIds(fileIdsToDelete);
        }
    }
}
