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
import static android.app.ondeviceintelligence.OnDeviceIntelligenceException.PROCESSING_ERROR_BUSY;
import static android.app.ondeviceintelligence.OnDeviceIntelligenceException.PROCESSING_ERROR_REQUEST_NOT_SAFE;

import static com.android.providers.media.MediaProvider.MEDIAPROVIDER_PREFS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.FILE_ID_COLUMN;
import static com.android.providers.media.localsearch.MediaProcessingStatus.GEN_MODIFIED;
import static com.android.providers.media.localsearch.MediaProcessingStatus.LOCATION_LABEL_STATUS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.MEDIA_EMBEDDING_STATUS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.MEDIA_LABEL_STATUS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.MEDIA_PROCESSING_STATUS_TABLE;
import static com.android.providers.media.localsearch.MediaProcessingStatus.METADATA_LABEL_STATUS;
import static com.android.providers.media.localsearch.MediaProcessingStatus.STATUS_COMPLETED;
import static com.android.providers.media.localsearch.MediaProcessingStatus.STATUS_NON_RETRYABLE;
import static com.android.providers.media.localsearch.MediaProcessingStatus.STATUS_UNPROCESSED;
import static com.android.providers.media.localsearch.MediaProcessingStatus.STATUS_UNSAFE_MEDIA;
import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_ANCHORS;
import static com.android.providers.media.localsearch.ProcessingHelper.LAST_GEN_MODIFIED_WITH_EMBEDDINGS;
import static com.android.providers.media.localsearch.ProcessingHelper.LAST_GEN_MODIFIED_WITH_LOCATION_LABEL;
import static com.android.providers.media.localsearch.ProcessingHelper.LAST_GEN_MODIFIED_WITH_MEDIA_LABEL;
import static com.android.providers.media.localsearch.ProcessingHelper.LAST_GEN_MODIFIED_WITH_METADATA_LABEL;
import static com.android.providers.media.localsearch.ProcessingHelper.isNetworkAvailable;
import static com.android.providers.media.localsearch.ProcessingUtils.isDefaultSearchMediaServiceSupported;
import static com.android.providers.media.localsearch.TestDefaultMediaLabelResolver.MODEL_SIG;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assert.assertEquals;
import static org.junit.Assume.assumeNoException;
import static org.junit.Assume.assumeNotNull;
import static org.junit.Assume.assumeTrue;
import static org.mockito.Mockito.mock;

import android.content.ContentValues;
import android.content.Context;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.location.Geocoder;
import android.net.Uri;
import android.os.Build;
import android.provider.MediaStore;
import android.provider.MediaStore.Files.FileColumns;
import android.provider.mediaprocessingservice.EmbeddingVector;

import androidx.appsearch.app.GenericDocument;
import androidx.appsearch.app.SearchSpec;
import androidx.test.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;

import com.android.providers.media.DatabaseHelper;
import com.android.providers.media.IsolatedContext;
import com.android.providers.media.appsearch.AppSearchDbManager;
import com.android.providers.media.appsearch.MediaItem;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Executor;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.TIRAMISU)
public class ProcessingHelperTest {

    // Mountain View, CA coordinates
    private static final double TEST_LAT = 37.422;
    private static final double TEST_LONG = -122.084;
    private static final int METADATA_INSERTION_BATCH_SIZE = 50;

    private IsolatedContext mIsolatedContext;
    private DatabaseHelper mDatabaseHelper;
    private ProcessingHelper mProcessingHelper;
    private AppSearchDbManager mAppSearchDbManager;
    private TestDefaultMediaLabelResolver mMediaLabelResolver;

    // Executor that runs immediately on the current thread
    private final Executor mDirectExecutor = Runnable::run;

    @Before
    public void setUp() throws Exception {
        Context context = InstrumentationRegistry.getTargetContext();
        mIsolatedContext = new IsolatedContext(context, "test", /*asFuseThread*/ false);

        // Media processing is only required if we are using default search service.
        // Devices on which default search service is disabled or some other service
        // is used should not run these tests
        assumeTrue(isDefaultSearchMediaServiceSupported(mIsolatedContext));

        mDatabaseHelper = mIsolatedContext.getExternalDatabase();

        try {
            mProcessingHelper = new ProcessingHelper(mIsolatedContext, mDatabaseHelper,
                    mDirectExecutor);
            mMediaLabelResolver = new TestDefaultMediaLabelResolver(mIsolatedContext,
                    mock(ODIMWrapper.class));
            mProcessingHelper.setMediaLabelResolver(mMediaLabelResolver);
            mAppSearchDbManager = mProcessingHelper.mAppSearchDbManager;
            assumeNotNull(mAppSearchDbManager);
        } catch (UnsupportedOperationException e) {
            // Required appSearch features are not supported.
            assumeNoException("AppSearch features are not supported on this device", e);
        }

        ProcessingHelper.sSafetyAnchorsInitialised = false;

        mProcessingHelper.mPrefs.edit().clear().apply();

        // Clean up any previous test data in AppSearch
        deleteAllAppSearchDocuments();
    }

    @After
    public void tearDown() throws Exception {
        if (!isDefaultSearchMediaServiceSupported(mIsolatedContext)) {
            return;
        }

        if (mAppSearchDbManager != null) {
            deleteAllAppSearchDocuments();
            ProcessingHelper.sSafetyAnchorsInitialised = false;
            mAppSearchDbManager.disconnect();
        }

        try {
            mDatabaseHelper.runWithTransaction((db) -> {
                db.delete(MEDIA_PROCESSING_STATUS_TABLE, null, null);
                db.delete(MediaStore.Files.TABLE, null, null);
                return null;
            });
        } catch (Exception e) {
            throw new RuntimeException("Failed to clean up database in tearDown", e);
        }
    }

    @Test
    public void testProcessMetadataLabels() throws Exception {
        // Insert a file into SQLite
        long genModified = 100L;
        String fileName = "party_photo.jpg";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        mProcessingHelper.runProcessMetadataLabels();

        // Verify SharedPreferences updated
        long lastGen = mProcessingHelper.mPrefs.getLong(LAST_GEN_MODIFIED_WITH_METADATA_LABEL, -1);
        assertEquals(genModified, lastGen);

        // Query AppSearch to verify the document exists and has labels
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));
        assertThat(results).hasSize(1);

        String extractedLabel = results.get(0).getPropertyString(
                MediaItem.PROPERTY_METADATA_EXTRACTED);
        assertThat(extractedLabel).contains("party_photo");
        assertThat(extractedLabel).contains("jpg");
    }

    @Test
    public void testProcessLocationLabels() throws Exception {
        // This test requires a working Geocoder.
        assumeTrue(Geocoder.isPresent());
        assumeTrue(isNetworkAvailable(mIsolatedContext));

        // 1. Insert file with valid Lat/Long (Mountain View)
        long genModified = 200L;
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "geo_pic.jpg", "/DCIM/geo_pic.jpg",
                genModified, TEST_LAT, TEST_LONG);

        // 2. Pre-populate MediaProcessingStatus table (Metadata processing does this)
        // This is necessary because processLocationLabels() queries this table to find candidates.
        mProcessingHelper.runProcessMetadataLabels();

        assumeNotNull(mProcessingHelper.mLocationResolver);
        mProcessingHelper.runProcessLocationLabels();

        // Verify SharedPreferences updated
        long lastGen = mProcessingHelper.mPrefs.getLong(LAST_GEN_MODIFIED_WITH_LOCATION_LABEL, -1);
        assertEquals(genModified, lastGen);

        // Verify AppSearch has location data
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));

        // If the geocoder failed (network/setup), the doc might not exist or have null location.
        mDatabaseHelper.runWithoutTransaction((db) -> {
            if (!results.isEmpty()) {
                GenericDocument doc = results.get(0);
                String location = doc.getPropertyString(MediaItem.PROPERTY_LOCATION_EXTRACTED);

                // If Geocoder worked, we expect "United States" or "Mountain View"
                // If it failed/timed out silently, this might be null.
                if (location != null) {
                    assertThat(location).contains("united states");
                }

                // Verify Status Table is marked as processed (status > 0)
                try (Cursor c = db.query("media_processing_status",
                        new String[]{LOCATION_LABEL_STATUS}, FILE_ID_COLUMN + "=?",
                        new String[]{String.valueOf(fileId)}, null, null, null)) {
                    assertThat(c.moveToFirst()).isTrue();
                    assertThat(c.getInt(0)).isNotEqualTo(0); // Should not be pending
                }
            }
            return null;
        });
    }

    @Test
    public void testRetryLocationLabels() throws Exception {
        assumeTrue(Geocoder.isPresent());
        assumeTrue(isNetworkAvailable(mIsolatedContext));

        // 1. Insert a file with valid Lat/Long
        long fileGenModified = 100L;
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "retry_geo_pic.jpg",
                "/DCIM/retry_geo_pic.jpg", fileGenModified, TEST_LAT, TEST_LONG);

        // 2. Set up a PREVIOUS FAILURE for this file in the status table.
        mProcessingHelper.runProcessMetadataLabels();

        mDatabaseHelper.runWithTransaction((db) -> {
            ContentValues statusRow = new ContentValues();
            // Status is 1 (Failed once), NOT 0 (Pending) and NOT 999 (Completed)
            statusRow.put(MediaProcessingStatus.LOCATION_LABEL_STATUS, 1);
            return db.update(MediaProcessingStatus.MEDIA_PROCESSING_STATUS_TABLE, statusRow,
                    FILE_ID_COLUMN + "=?", new String[]{String.valueOf(fileId)});
        });

        // 3. Set the last processed generation to be HIGHER than the file.
        // This simulates that the main job has moved past this file, making it eligible for retry.
        long lastProcessedGenModifiedForLocation = fileGenModified + 10;
        mProcessingHelper.mPrefs.edit()
                .putLong(LAST_GEN_MODIFIED_WITH_LOCATION_LABEL, lastProcessedGenModifiedForLocation)
                .apply();

        // 4. Trigger the retry logic
        assumeNotNull(mProcessingHelper.mLocationResolver);
        mProcessingHelper.runRetryLocationLabels();

        // 5. Verify the SQLite Status Table was updated.
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MediaProcessingStatus.LOCATION_LABEL_STATUS},
                    FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, /*groupBy*/ null,
                    /*having*/ null, /*orderBy*/ null)) {

                assertThat(c.moveToFirst()).isTrue();
                int status = c.getInt(0);

                // Check is that the processing status is NOT 1 anymore (it was touched).
                assertThat(status).isNotEqualTo(1);
            }
            return null;
        });
    }

    @Test
    public void testRetryLocationLabels_skipsFilesNewerThanLastProcessed() throws Exception {
        // 1. File is NEWER (Gen = 300) than the lastProcessedGenModified (Gen = 200)
        long fileGen = 300L;
        long lastProcessedGenModified = 200L;

        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "new_pic.jpg",
                "/DCIM/new_pic.jpg", fileGen, TEST_LAT, TEST_LONG);

        // Insert new unprocessed file
        mDatabaseHelper.runWithTransaction((db) -> {
            ContentValues statusRow = new ContentValues();
            statusRow.put(FILE_ID_COLUMN, fileId);
            statusRow.put(MediaProcessingStatus.MEDIA_TYPE, FileColumns.MEDIA_TYPE_IMAGE);
            statusRow.put(MediaProcessingStatus.GEN_MODIFIED, fileGen);
            statusRow.put(MediaProcessingStatus.METADATA_LABEL_STATUS, STATUS_COMPLETED);
            statusRow.put(MediaProcessingStatus.LOCATION_LABEL_STATUS, 0); // Unprocessed
            return db.insert(MEDIA_PROCESSING_STATUS_TABLE, null, statusRow);
        });

        // Set lastProcessedGenModified lower than file gen
        mProcessingHelper.mPrefs.edit()
                .putLong(LAST_GEN_MODIFIED_WITH_LOCATION_LABEL, lastProcessedGenModified)
                .apply();

        mProcessingHelper.runRetryLocationLabels();

        // 3. Status should STILL be 0 (Untouched)
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MediaProcessingStatus.LOCATION_LABEL_STATUS},
                    FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, null, null, null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isEqualTo(0); // Unchanged
            }
            return null;
        });
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testProcessImageDescriptions() throws Exception {
        // 1. Insert test image file
        long genModified = 100L;
        String fileName = "image_desc_test_" + System.currentTimeMillis() + ".jpg";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);

        // 2. Run metadata processing to ensure entry in MEDIA_PROCESSING_STATUS_TABLE
        mProcessingHelper.runProcessMetadataLabels();

        // 3. Mock resolver responses
        List<String> testDescriptions = List.of("A cute dog", "playing in the park");
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri, testDescriptions);

        // 4. Run image description processing
        mProcessingHelper.runProcessImageDescriptions();

        // 5. Verify DB status updated to success
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MEDIA_LABEL_STATUS}, FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, null, null, null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isEqualTo(STATUS_COMPLETED);
            }
            return null;
        });

        // 6. Verify AppSearch updated with the joined description
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));
        assertThat(results).hasSize(1);
        GenericDocument doc = results.get(0);
        String actualDescription = doc.getPropertyString(MediaItem.PROPERTY_MEDIA_DESCRIPTION);
        assertThat(actualDescription).isEqualTo(String.join(" ", testDescriptions));

        // 7. Verify SharedPreferences updated
        long lastGen = mProcessingHelper.mPrefs.getLong(LAST_GEN_MODIFIED_WITH_MEDIA_LABEL, -1);
        assertEquals(genModified, lastGen);
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testMaybeInitializeSafetyAnchors() throws Exception {
        mockSafetyAnchors();

        mProcessingHelper.maybeInitializeSafetyAnchors();

        // Verify that all anchors were inserted into the AppSearch db
        List<Long> anchorIds = new ArrayList<>(SAFETY_ANCHORS.keySet());
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(anchorIds);

        assertThat(results).hasSize(SAFETY_ANCHORS.size());

        // Verify content of one of the anchors
        GenericDocument nsfwAnchor = results.stream()
                .filter(doc -> doc.getId().equals("-1"))
                .findFirst()
                .orElse(null);

        assertThat(nsfwAnchor).isNotNull();
        androidx.appsearch.app.EmbeddingVector[] embeddings =
                nsfwAnchor.getPropertyEmbeddingArray(MediaItem.PROPERTY_EMBEDDINGS);
        assertThat(embeddings).hasLength(1);
        assertThat(embeddings[0].getValues()).isEqualTo(new float[]{0.1f});
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testProcessMediaEmbeddings() throws Exception {
        // 1. Insert test image file
        long genModified = 300L;
        String fileName = "media_label_test" + System.currentTimeMillis() + ".jpg";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);

        // 2. Insert status row
        mProcessingHelper.runProcessMetadataLabels();

        // 3. Mock resolver response and populate AppSearch image description
        String testDescription = "A test image description";
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri, List.of(testDescription));
        mProcessingHelper.runProcessImageDescriptions();

        float[] vectorValues = {0.1f, 0.2f, 0.3f};
        EmbeddingVector testEmbedding = new EmbeddingVector(vectorValues, MODEL_SIG);
        mMediaLabelResolver.mockGenerateEmbeddingsForMedia(uri, List.of(testEmbedding));

        mockSafetyAnchors();

        // 5. Run processing
        mProcessingHelper.runProcessMediaEmbeddings();

        // 6. Verify status updated in DB
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MEDIA_EMBEDDING_STATUS}, FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, null, null, null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isEqualTo(STATUS_COMPLETED);
            }
            return null;
        });

        // 7. Verify AppSearch update
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));
        assertThat(results).hasSize(1);
        GenericDocument doc = results.get(0);
        androidx.appsearch.app.EmbeddingVector[] embeddings = doc.getPropertyEmbeddingArray(
                MediaItem.PROPERTY_EMBEDDINGS);
        assertThat(embeddings).isNotNull();
        assertThat(embeddings).hasLength(1);

        float[] actualValues = embeddings[0].getValues();
        assertThat(actualValues.length).isEqualTo(vectorValues.length);
        for (int i = 0; i < vectorValues.length; i++) {
            assertEquals(vectorValues[i], actualValues[i], 0.001f);
        }
        assertThat(embeddings[0].getModelSignature()).isEqualTo(MODEL_SIG);

        // 8. Verify SharedPreferences updated
        long lastGen = mProcessingHelper.mPrefs.getLong(LAST_GEN_MODIFIED_WITH_EMBEDDINGS, -1);
        assertEquals(genModified, lastGen);
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testProcessMediaEmbeddings_nonRetryableError() throws Exception {
        // 1. Insert test image file
        long genModified = 300L;
        String fileName = "media_label_test_err" + System.currentTimeMillis() + ".jpg";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);

        // 2. Insert status row
        mProcessingHelper.runProcessMetadataLabels();

        // 3. Mock resolver to fail with permanent error
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri, List.of("description"));
        mProcessingHelper.runProcessImageDescriptions();
        mMediaLabelResolver.mockGenerateEmbeddingsForMediaFailure(uri,
                PROCESSING_ERROR_BAD_DATA);

        mockSafetyAnchors();

        // 4. Run processing
        mProcessingHelper.runProcessMediaEmbeddings();

        // 5. Verify status updated to Unretryable
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MEDIA_EMBEDDING_STATUS}, FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, null, null, null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isEqualTo(STATUS_NON_RETRYABLE);
            }
            return null;
        });

        // 6. Verify AppSearch was NOT updated (no embeddings)
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));
        assertThat(results).hasSize(1);
        GenericDocument doc = results.get(0);
        androidx.appsearch.app.EmbeddingVector[] embeddings = doc.getPropertyEmbeddingArray(
                MediaItem.PROPERTY_EMBEDDINGS);
        assertThat(embeddings).isNull();
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testProcessMediaEmbeddings_retryableError() throws Exception {
        // 1. Insert test image file
        long genModified = 300L;
        String fileName = "media_label_test_retry" + System.currentTimeMillis() + ".jpg";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);

        // 2. Insert status row
        mProcessingHelper.runProcessMetadataLabels();

        // 3. Mock resolver to fail with retryable error
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri, List.of("description"));
        mProcessingHelper.runProcessImageDescriptions();
        mMediaLabelResolver.mockGenerateEmbeddingsForMediaFailure(uri, PROCESSING_ERROR_BUSY);

        mockSafetyAnchors();

        // 4. Run processing
        mProcessingHelper.runProcessMediaEmbeddings();

        // 5. Verify status updated to 1 (failed once, retryable)
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MEDIA_EMBEDDING_STATUS}, FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, null, null, null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isEqualTo(1); // Retry count incremented to 1
            }
            return null;
        });

        // 6. Verify AppSearch was NOT updated
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));
        assertThat(results).hasSize(1);
        GenericDocument doc = results.get(0);
        androidx.appsearch.app.EmbeddingVector[] embeddings = doc.getPropertyEmbeddingArray(
                MediaItem.PROPERTY_EMBEDDINGS);
        assertThat(embeddings).isNull();
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testRetryImageDescriptions() throws Exception {
        // 1. Insert 3 distinct test image files
        long genModified = 100L;

        // File 1: Will be successfully processed
        String fileName1 = "image_success_" + System.currentTimeMillis() + ".jpg";
        long fileId1 = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName1,
                "/storage/emulated/0/DCIM/" + fileName1, genModified, null, null);
        Uri uri1 = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId1);

        // File 2: Will encounter a retryable failure (BUSY)
        String fileName2 = "image_retry_retryable_fail_" + System.currentTimeMillis() + ".jpg";
        long fileId2 = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName2,
                "/storage/emulated/0/DCIM/" + fileName2, genModified, null, null);
        Uri uri2 = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId2);

        // File 3: Will encounter a permanent failure (BAD_DATA)
        String fileName3 = "image_retry_permanent_fail_" + System.currentTimeMillis() + ".jpg";
        long fileId3 = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName3,
                "/storage/emulated/0/DCIM/" + fileName3, genModified, null, null);
        Uri uri3 = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId3);

        // 2. Run initial metadata processing to establish status table rows for all 3 files
        mProcessingHelper.runProcessMetadataLabels();

        List<String> testDescriptions = List.of("A sunny beach", "with golden sand");
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri1, testDescriptions);
        mMediaLabelResolver.mockGenerateImageDescriptionForMediaFailure(
                uri2, PROCESSING_ERROR_BUSY);
        mMediaLabelResolver.mockGenerateImageDescriptionForMediaFailure(
                uri3, PROCESSING_ERROR_BUSY);

        // 3. Run processing for image descriptions
        mProcessingHelper.runProcessImageDescriptions();

        // 4. Verify SQLite DB statuses are correctly updated for all 3 scenarios
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{FILE_ID_COLUMN, MEDIA_LABEL_STATUS, MEDIA_EMBEDDING_STATUS},
                    FILE_ID_COLUMN + " IN (?, ?, ?)",
                    new String[]{String.valueOf(fileId1), String.valueOf(fileId2),
                            String.valueOf(fileId3)}, /* groupBy */ null, /* having */ null,
                    /* orderBy */FILE_ID_COLUMN)) {
                // Validate File 1 (Success)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId1);
                assertThat(c.getInt(1)).isEqualTo(STATUS_COMPLETED);

                // Validate File 2 (Retryable Failure)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId2);
                assertThat(c.getInt(1)).isEqualTo(1); // Retries incremented from 0 to 1

                // Validate File 3 (Retryable Failure)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId3);
                assertThat(c.getInt(1)).isEqualTo(1); // Retries incremented from 0 to 1
            }
            return null;
        });

        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri2, testDescriptions);
        mMediaLabelResolver.mockGenerateImageDescriptionForMediaFailure(
                uri3, PROCESSING_ERROR_REQUEST_NOT_SAFE);

        // 5. Trigger the combined image description retry pipeline
        mProcessingHelper.runRetryImageDescriptions();

        // 6. Verify SQLite DB statuses are correctly updated for all 3 scenarios
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{FILE_ID_COLUMN, MEDIA_LABEL_STATUS, MEDIA_EMBEDDING_STATUS},
                    FILE_ID_COLUMN + " IN (?, ?)",
                    new String[]{String.valueOf(fileId2), String.valueOf(fileId3)},
                    null, null, FILE_ID_COLUMN)) {
                // Validate File 2 (Success)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId2);
                assertThat(c.getInt(1)).isEqualTo(STATUS_COMPLETED);

                // Validate File 3 (Safety Failure)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId3);
                assertThat(c.getInt(1)).isEqualTo(STATUS_UNSAFE_MEDIA);
                assertThat(c.getInt(2)).isEqualTo(STATUS_UNSAFE_MEDIA);
            }
            return null;
        });

        // 7. Verify AppSearch is appropriately updated
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(
                List.of(fileId1, fileId2, fileId3));
        assertThat(results).hasSize(2);

        for (GenericDocument doc : results) {
            long fileId = doc.getPropertyLong(MediaItem.PROPERTY_FILE_ID);
            String actualDescription = doc.getPropertyString(MediaItem.PROPERTY_MEDIA_DESCRIPTION);

            assertThat(fileId).isAnyOf(fileId1, fileId2);
            assertThat(actualDescription).isEqualTo(String.join(" ", testDescriptions));
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testRetryMediaEmbeddings() throws Exception {
        // 1. Insert test images
        long genModified = 300L;

        // File 1: Will be successfully processed
        String fileName1 = "image_success_" + System.currentTimeMillis() + ".jpg";
        long fileId1 = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName1,
                "/storage/emulated/0/DCIM/" + fileName1, genModified, null, null);
        Uri uri1 = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId1);

        // File 2: Will encounter a retryable failure (BUSY)
        String fileName2 = "image_retry_retryable_fail_" + System.currentTimeMillis() + ".jpg";
        long fileId2 = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName2,
                "/storage/emulated/0/DCIM/" + fileName2, genModified, null, null);
        Uri uri2 = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId2);

        // File 3: Will encounter a permanent failure (BAD_DATA)
        String fileName3 = "image_retry_permanent_fail_" + System.currentTimeMillis() + ".jpg";
        long fileId3 = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName3,
                "/storage/emulated/0/DCIM/" + fileName3, genModified, null, null);
        Uri uri3 = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId3);

        // 2. Run initial metadata processing to establish status table rows for all 3 files
        mProcessingHelper.runProcessMetadataLabels();

        List<String> testDescriptions = List.of("A sunny beach", "with golden sand");
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri1, testDescriptions);
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri2, testDescriptions);
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri3, testDescriptions);

        // 3. Run processing for image descriptions
        mProcessingHelper.runProcessImageDescriptions();

        mockSafetyAnchors();

        float[] vectorValues = {0.1f, 0.2f, 0.3f};
        EmbeddingVector testEmbedding = new EmbeddingVector(vectorValues, MODEL_SIG);

        mMediaLabelResolver.mockGenerateEmbeddingsForMedia(uri1, List.of(testEmbedding));
        mMediaLabelResolver.mockGenerateEmbeddingsForMediaFailure(uri2, PROCESSING_ERROR_BUSY);
        mMediaLabelResolver.mockGenerateEmbeddingsForMediaFailure(uri3, PROCESSING_ERROR_BUSY);

        mProcessingHelper.runProcessMediaEmbeddings();

        // 4. Verify SQLite DB statuses are correctly updated for all 3 scenarios
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{FILE_ID_COLUMN, MEDIA_EMBEDDING_STATUS},
                    FILE_ID_COLUMN + " IN (?, ?, ?)",
                    new String[]{String.valueOf(fileId1), String.valueOf(fileId2),
                            String.valueOf(fileId3)}, /* groupBy */ null, /* having */ null,
                    /* orderBy */FILE_ID_COLUMN)) {
                // Validate File 1 (Success)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId1);
                assertThat(c.getInt(1)).isEqualTo(STATUS_COMPLETED);

                // Validate File 2 (Retryable Failure)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId2);
                assertThat(c.getInt(1)).isEqualTo(1); // Retries incremented from 0 to 1

                // Validate File 3 (Retryable Failure)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId3);
                assertThat(c.getInt(1)).isEqualTo(1); // Retries incremented from 0 to 1
            }
            return null;
        });


        mMediaLabelResolver.mockGenerateEmbeddingsForMedia(uri2, List.of(testEmbedding));
        mMediaLabelResolver.mockGenerateEmbeddingsForMediaFailure(
                uri3, PROCESSING_ERROR_REQUEST_NOT_SAFE);

        // 5. Trigger the media embeddings retry pipeline
        mProcessingHelper.runRetryMediaEmbeddings();

        // 6. Verify SQLite DB statuses are correctly updated for all 3 scenarios
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{FILE_ID_COLUMN, MEDIA_LABEL_STATUS, MEDIA_EMBEDDING_STATUS},
                    FILE_ID_COLUMN + " IN (?, ?)",
                    new String[]{String.valueOf(fileId2), String.valueOf(fileId3)},
                    null, null, FILE_ID_COLUMN)) {
                // Validate File 2 (Success)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId2);
                assertThat(c.getInt(2)).isEqualTo(STATUS_COMPLETED);

                // Validate File 3 (Safety Failure)
                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(fileId3);
                assertThat(c.getInt(1)).isEqualTo(STATUS_UNSAFE_MEDIA);
                assertThat(c.getInt(2)).isEqualTo(STATUS_UNSAFE_MEDIA);
            }
            return null;
        });

        // 7. Verify AppSearch is appropriately updated
        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(
                List.of(fileId1, fileId2, fileId3));
        assertThat(results).hasSize(2);

        for (GenericDocument doc : results) {
            long fileId = doc.getPropertyLong(MediaItem.PROPERTY_FILE_ID);
            androidx.appsearch.app.EmbeddingVector[] embeddings = doc.getPropertyEmbeddingArray(
                    MediaItem.PROPERTY_EMBEDDINGS);
            assertThat(embeddings).isNotNull();
            assertThat(embeddings).hasLength(1);

            assertThat(fileId).isAnyOf(fileId1, fileId2);

            float[] actualValues = embeddings[0].getValues();
            assertThat(actualValues.length).isEqualTo(vectorValues.length);
            for (int i = 0; i < vectorValues.length; i++) {
                assertEquals(vectorValues[i], actualValues[i], 0.001f);
            }
            assertThat(embeddings[0].getModelSignature()).isEqualTo(MODEL_SIG);
        }
    }


    @Test
    public void testDeleteStaleRowsFromAppSearch() throws Exception {
        // 1. Insert two files into SQLite and AppSearch
        long genModified = 100L;

        long fileIdToKeep = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "keep.jpg",
                "/storage/emulated/0/DCIM/keep.jpg", genModified, null, null);
        long fileIdToDelete = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "delete.jpg",
                "/storage/emulated/0/DCIM/delete.jpg", genModified, null, null);

        // Put these files into AppSearch
        mProcessingHelper.processMetadataLabels();

        // Verify both exist in AppSearch initially
        List<GenericDocument> initialDocs = mAppSearchDbManager
                .getDocumentsByFileIds(List.of(fileIdToKeep, fileIdToDelete));
        assertThat(initialDocs).hasSize(2);

        // 2. Remove one file from the SQLite files table
        mDatabaseHelper.runWithTransaction((db) -> {
            return db.delete(MediaStore.Files.TABLE, FileColumns._ID + "=?",
                    new String[]{String.valueOf(fileIdToDelete)});
        });

        // 3. Run the cleanup method
        mProcessingHelper.deleteStaleRowsFromAppSearch();

        // 4. Verify results
        List<GenericDocument> finalDocs = mAppSearchDbManager
                .getDocumentsByFileIds(List.of(fileIdToKeep, fileIdToDelete));

        // We expect only the 'keep' file to remain
        assertThat(finalDocs).hasSize(1);
        assertThat(finalDocs.get(0).getId()).isEqualTo(String.valueOf(fileIdToKeep));
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testDeleteStaleRowsFromAppSearch_doesNotDeleteSafetyAnchors() throws Exception {
        mockSafetyAnchors();

        // Initialize safety anchors in AppSearch
        mProcessingHelper.maybeInitializeSafetyAnchors();

        // Verify that all anchors exist initially
        List<Long> anchorIds = new ArrayList<>(SAFETY_ANCHORS.keySet());
        List<GenericDocument> initialAnchors = mAppSearchDbManager
                .getDocumentsByFileIds(anchorIds);
        assertThat(initialAnchors).hasSize(SAFETY_ANCHORS.size());

        // Insert one real file and index it in AppSearch
        long genModified = 100L;
        long fileIdToDelete = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "delete.jpg",
                "/storage/emulated/0/DCIM/delete.jpg", genModified, null, null);
        mProcessingHelper.processMetadataLabels();

        // Remove the real file from SQLite files table to make it stale
        mDatabaseHelper.runWithTransaction((db) -> {
            return db.delete(MediaStore.Files.TABLE, FileColumns._ID + "=?",
                    new String[]{String.valueOf(fileIdToDelete)});
        });

        // Run the cleanup method
        mProcessingHelper.deleteStaleRowsFromAppSearch();

        // Verify results
        // Safety anchors must remain completely untouched
        List<GenericDocument> finalAnchors = mAppSearchDbManager
                .getDocumentsByFileIds(anchorIds);
        assertThat(finalAnchors).hasSize(SAFETY_ANCHORS.size());

        // The stale real file must be successfully deleted
        List<GenericDocument> staleFileDocs = mAppSearchDbManager.getDocumentsByFileIds(
                List.of(fileIdToDelete));
        assertThat(staleFileDocs).isEmpty();
    }

    @Test
    public void testEnforceDocumentLimit_deletesOldestDocuments() throws Exception {
        // Insert 1500 documents in AppSearchDb
        int totalDocs = 1500;
        int limit = 500;
        int expectedDocsToDelete = totalDocs - limit;

        long genModified = 200L;

        List<Long> expectedIds = new ArrayList<>();
        for (int i = 1; i <= totalDocs; i++) {
            long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, "img" + i + ".jpg",
                    "/storage/emulated/0/DCIM/img" + i + ".jpg", genModified,
                    /* lat */ null, /* lon */ null);
            if (i > expectedDocsToDelete) {
                expectedIds.add(fileId);
            }
        }

        mProcessingHelper.runProcessMetadataLabels();

        // Verify initial state
        List<Long> allIdsBefore = new ArrayList<>(mAppSearchDbManager.getAllFileIds());
        assertThat(allIdsBefore).hasSize(totalDocs);

        mProcessingHelper.enforceAppSearchDocumentLimit(limit);

        List<Long> allRemainingIdsInAppsearchDb = new ArrayList<>(
                mAppSearchDbManager.getAllFileIds());

        int remainingCount = allRemainingIdsInAppsearchDb.size();

        assertEquals(limit, remainingCount);
        assertThat(allRemainingIdsInAppsearchDb).containsExactlyElementsIn(expectedIds);

        List<Long> allRemainingIdsInProcessingTable = new ArrayList<>();
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{FILE_ID_COLUMN},
                    /* selection */ null, /* selectionArg */ null,
                    /* groupBy */ null, /* having */ null, /* orderBy */ null)) {
                while (c.moveToNext()) {
                    allRemainingIdsInProcessingTable.add(c.getLong(0));
                }
            }
            return null;
        });

        assertEquals(limit, remainingCount);
        assertThat(allRemainingIdsInProcessingTable).containsExactlyElementsIn(expectedIds);
    }

    @Test
    public void testResetProcessingStateOnLocaleChange() {
        // Setup: Insert some rows into MEDIA_PROCESSING_STATUS_TABLE with STATUS_COMPLETED
        mDatabaseHelper.runWithTransaction((db) -> {
            ContentValues values1 = new ContentValues();
            values1.put(FILE_ID_COLUMN, 1L);
            values1.put(GEN_MODIFIED, 50);
            values1.put(METADATA_LABEL_STATUS, STATUS_COMPLETED);
            db.insert(MEDIA_PROCESSING_STATUS_TABLE, null, values1);

            ContentValues values2 = new ContentValues();
            values2.put(FILE_ID_COLUMN, 2L);
            values2.put(GEN_MODIFIED, 51);
            values2.put(METADATA_LABEL_STATUS, STATUS_COMPLETED);
            db.insert(MEDIA_PROCESSING_STATUS_TABLE, null, values2);
            return null;
        });

        SharedPreferences prefs = mIsolatedContext.getSharedPreferences(MEDIAPROVIDER_PREFS,
                Context.MODE_PRIVATE);
        prefs.edit().putLong(LAST_GEN_MODIFIED_WITH_METADATA_LABEL, 100L).apply();

        // Verify initial state
        verifyStatus(STATUS_COMPLETED);
        assertThat(prefs.getLong(LAST_GEN_MODIFIED_WITH_METADATA_LABEL, -1L)).isEqualTo(100L);

        ProcessingUtils.resetProcessingStateOnLocaleChange(mIsolatedContext, mDatabaseHelper);

        // Check database rows are STATUS_UNPROCESSED and shared preference is reset to 0
        verifyStatus(STATUS_UNPROCESSED);
        assertThat(prefs.getLong(LAST_GEN_MODIFIED_WITH_METADATA_LABEL, -1L)).isEqualTo(0L);
    }

    @Test
    public void testResetProcessingStateOnLocaleChange_excludesUnsafeMedia() {
        // Setup: Insert one COMPLETED row and one UNSAFE row
        mDatabaseHelper.runWithTransaction((db) -> {
            ContentValues values1 = new ContentValues();
            values1.put(FILE_ID_COLUMN, 1L);
            values1.put(GEN_MODIFIED, 50);
            values1.put(METADATA_LABEL_STATUS, STATUS_COMPLETED);
            db.insert(MEDIA_PROCESSING_STATUS_TABLE, null, values1);

            ContentValues values2 = new ContentValues();
            values2.put(FILE_ID_COLUMN, 2L);
            values2.put(GEN_MODIFIED, 51);
            values2.put(METADATA_LABEL_STATUS, STATUS_UNSAFE_MEDIA);
            db.insert(MEDIA_PROCESSING_STATUS_TABLE, null, values2);
            return null;
        });

        ProcessingUtils.resetProcessingStateOnLocaleChange(mIsolatedContext, mDatabaseHelper);

        // Verify: Row 1 is reset to STATUS_UNPROCESSED, Row 2 remains STATUS_UNSAFE_MEDIA
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{FILE_ID_COLUMN, METADATA_LABEL_STATUS}, null,
                    null, null, null, FILE_ID_COLUMN + " ASC")) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(1L);
                assertThat(c.getInt(1)).isEqualTo(STATUS_UNPROCESSED);

                assertThat(c.moveToNext()).isTrue();
                assertThat(c.getLong(0)).isEqualTo(2L);
                assertThat(c.getInt(1)).isEqualTo(STATUS_UNSAFE_MEDIA);
            }
            return null;
        });
    }

    private void verifyStatus(int expectedStatus) {
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{METADATA_LABEL_STATUS}, /* selection */ null,
                    /* selectionArgs */ null, /* groupBy */ null, /* having */ null,
                    /* orderBy */ null)) {
                while (c.moveToNext()) {
                    assertEquals(expectedStatus, c.getInt(0));
                }
            }
            return null;
        });
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testProcessMediaEmbeddings_noAppSearchDescription_skipsProcessing()
            throws Exception {
        long genModified = 300L;
        String fileName = "media_label_no_desc_" + System.currentTimeMillis() + ".jpg";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);

        mProcessingHelper.runProcessMetadataLabels();

        float[] vectorValues = {0.1f, 0.2f, 0.3f};
        EmbeddingVector testEmbedding = new EmbeddingVector(vectorValues, MODEL_SIG);
        mMediaLabelResolver.mockGenerateEmbeddingsForMedia(uri, List.of(testEmbedding));
        mockSafetyAnchors();

        mProcessingHelper.runProcessMediaEmbeddings();

        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{MEDIA_EMBEDDING_STATUS}, FILE_ID_COLUMN + "=?",
                    new String[]{String.valueOf(fileId)}, null, null, null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isNotEqualTo(STATUS_COMPLETED);
            }
            return null;
        });
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testMediaProcessing_exceedsMaxBatchSize() throws Exception {
        long genModified = 400L;
        int fileCount = AppSearchDbManager.MAX_BULK_OPERATIONS_SIZE * 2;

        String testDescription = "A test description for item ";
        float[] vectorValues = {0.1f, 0.2f, 0.3f};
        EmbeddingVector testEmbedding = new EmbeddingVector(vectorValues, MODEL_SIG);

        for (int i = 1; i <= fileCount; i++) {
            String fileName = "bulk_test_" + i + "_" + System.currentTimeMillis() + ".jpg";
            long fileId = insertFile(FileColumns.MEDIA_TYPE_IMAGE, fileName,
                    "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
            Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);
            mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri,
                    List.of(testDescription + i));
            mMediaLabelResolver.mockGenerateEmbeddingsForMedia(uri, List.of(testEmbedding));
        }

        // Run metadata processing
        mProcessingHelper.runProcessMetadataLabels();

        // Run media labels (image descriptions) processing
        mProcessingHelper.runProcessImageDescriptions();

        mockSafetyAnchors();

        // Run media embeddings processing
        mProcessingHelper.runProcessMediaEmbeddings();

        // Verify that all files have completed both metadata and media label processing
        mDatabaseHelper.runWithoutTransaction((db) -> {
            String selection = METADATA_LABEL_STATUS + " = " + STATUS_COMPLETED
                    + " AND " + MEDIA_LABEL_STATUS + " = " + STATUS_COMPLETED
                    + " AND " + MEDIA_EMBEDDING_STATUS + " = " + STATUS_COMPLETED
                    + " AND " + GEN_MODIFIED + " = " + genModified;
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE, new String[]{FILE_ID_COLUMN},
                    selection, /* selectionArgs */ null, /* groupBy */ null,
                    /* having */ null, /* orderBy */ null)) {
                assertThat(c.getCount()).isEqualTo(fileCount);
            }

            return null;
        });
    }

    /**
     * Helper to insert a file into the SQLite DB
     */
    private long insertFile(int mediaType, String displayName, String data, long genModified,
            Double lat, Double lon) {
        return mDatabaseHelper.runWithTransaction((db) -> {
            ContentValues values = new ContentValues();
            values.put(FileColumns.MEDIA_TYPE, mediaType);
            values.put(FileColumns.DISPLAY_NAME, displayName);
            values.put(FileColumns.DATA, data);
            values.put(FileColumns.RELATIVE_PATH, "DCIM/");
            values.put(FileColumns.GENERATION_MODIFIED, genModified);
            values.put(FileColumns.DATE_TAKEN, System.currentTimeMillis());
            values.put(FileColumns.MIME_TYPE,
                    mediaType == FileColumns.MEDIA_TYPE_VIDEO ? "video/mp4" : "image/jpeg");
            values.put(FileColumns.VOLUME_NAME, "external_primary");
            values.put(FileColumns.IS_PENDING, 0);
            values.put(FileColumns.IS_TRASHED, 0);

            if (lat != null && lon != null) {
                values.put(MediaStore.Images.ImageColumns.LATITUDE, lat);
                values.put(MediaStore.Images.ImageColumns.LONGITUDE, lon);
            }

            return db.insert(MediaStore.Files.TABLE, null, values);
        });
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.CINNAMON_BUN)
    public void testProcessVideoFiles() throws Exception {
        // 1. Insert test video file
        long genModified = 100L;
        String fileName = "video_test_" + System.currentTimeMillis() + ".mp4";
        long fileId = insertFile(FileColumns.MEDIA_TYPE_VIDEO, fileName,
                "/storage/emulated/0/DCIM/" + fileName, genModified, null, null);
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY, fileId);

        // 2. Run metadata processing
        mProcessingHelper.runProcessMetadataLabels();

        // 3. Mock resolver response for video descriptions
        List<String> testDescriptions = List.of("A dog", "running");
        mMediaLabelResolver.mockGenerateImageDescriptionForMedia(uri, testDescriptions);

        // 4. Run image description processing
        mProcessingHelper.runProcessImageDescriptions();

        // 5. Mock resolver response for video embeddings
        float[] vectorValues = {0.1f, 0.2f, 0.3f};
        EmbeddingVector testEmbedding = new EmbeddingVector(vectorValues, MODEL_SIG);
        mMediaLabelResolver.mockGenerateEmbeddingsForMedia(uri, List.of(testEmbedding));

        mockSafetyAnchors();

        // 6. Run embeddings processing
        mProcessingHelper.runProcessMediaEmbeddings();

        // 7. Verify final DB statuses and AppSearch document
        mDatabaseHelper.runWithoutTransaction((db) -> {
            try (Cursor c = db.query(MEDIA_PROCESSING_STATUS_TABLE,
                    new String[]{METADATA_LABEL_STATUS, MEDIA_LABEL_STATUS, MEDIA_EMBEDDING_STATUS},
                    FILE_ID_COLUMN + "=?", new String[]{String.valueOf(fileId)},
                    /*groupBy*/ null, /*having*/ null, /*orderBy*/ null)) {
                assertThat(c.moveToFirst()).isTrue();
                assertThat(c.getInt(0)).isEqualTo(STATUS_COMPLETED); // metadata status
                assertThat(c.getInt(1)).isEqualTo(STATUS_COMPLETED); // media label status
                assertThat(c.getInt(2)).isEqualTo(STATUS_COMPLETED); // media embedding status
            }
            return null;
        });

        List<GenericDocument> results = mAppSearchDbManager.getDocumentsByFileIds(List.of(fileId));
        assertThat(results).hasSize(1);
        GenericDocument doc = results.get(0);

        // Verify Metadata label
        String extractedMetadata = doc.getPropertyString(MediaItem.PROPERTY_METADATA_EXTRACTED);
        assertThat(extractedMetadata).contains("video_test");

        // Verify Description
        String actualDescription = doc.getPropertyString(MediaItem.PROPERTY_MEDIA_DESCRIPTION);
        assertThat(actualDescription).isEqualTo(String.join(" ", testDescriptions));

        // Verify Embeddings
        androidx.appsearch.app.EmbeddingVector[] embeddings = doc.getPropertyEmbeddingArray(
                MediaItem.PROPERTY_EMBEDDINGS);
        assertThat(embeddings).isNotNull();
        assertThat(embeddings).hasLength(1);
        assertThat(embeddings[0].getValues()).isEqualTo(vectorValues);
    }

    private void deleteAllAppSearchDocuments() throws Exception {
        SearchSpec searchSpec = new SearchSpec.Builder()
                .addFilterNamespaces(AppSearchDbManager.NAMESPACE).build();

        mAppSearchDbManager.deleteDocuments(/* query */ "", searchSpec);
    }

    private void mockSafetyAnchors() {
        // Mock the resolver to return an embedding for each anchor text
        for (Map.Entry<Long, String> entry : SAFETY_ANCHORS.entrySet()) {
            float[] vector = {0.1f};
            mMediaLabelResolver.mockGenerateEmbeddingForText(entry.getValue(),
                    List.of(new androidx.appsearch.app.EmbeddingVector(vector, MODEL_SIG)));
        }
    }
}
