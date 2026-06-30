/*
 * Copyright (C) 2024 The Android Open Source Project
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

package com.android.providers.media.photopicker.v2.sqlite;

import static android.provider.MediaStore.PER_USER_RANGE;

import static com.android.providers.media.photopicker.util.PickerDbTestUtils.CLOUD_ID_1;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.CLOUD_ID_2;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.CLOUD_ID_3;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.CLOUD_PROVIDER;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.DATE_TAKEN_MS;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.GENERATION_MODIFIED;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.GIF_IMAGE_MIME_TYPE;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.JPEG_IMAGE_MIME_TYPE;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_ID_1;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_ID_2;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_ID_3;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_ID_4;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_PROVIDER;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.MP4_VIDEO_MIME_TYPE;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.PNG_IMAGE_MIME_TYPE;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.STANDARD_MIME_TYPE_EXTENSION;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.TEST_PACKAGE_NAME;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.assertAddMediaOperation;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.assertInsertGrantsOperation;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getCloudMediaCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getLocalMediaCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getMediaCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getMediaGrantsCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.toMediaStoreUri;

import static com.google.common.truth.Truth.assertWithMessage;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotNull;
import static org.mockito.Mockito.doReturn;
import static org.mockito.MockitoAnnotations.initMocks;

import android.Manifest;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.MediaStore;

import androidx.test.platform.app.InstrumentationRegistry;

import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.data.PickerDatabaseHelper;
import com.android.providers.media.photopicker.data.PickerDbFacade;
import com.android.providers.media.photopicker.sync.PickerSyncLockManager;
import com.android.providers.media.photopicker.util.exceptions.RequestObsoleteException;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;

import java.io.File;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MediaInMediaSetsDatabaseUtilTest {

    @Mock
    private PickerSyncController mMockSyncController;
    @Mock
    private Context mMockContext;
    @Mock
    private PackageManager mMockPackageManager;
    private SQLiteDatabase mDatabase;
    private Context mContext;
    private PickerDbFacade mFacade;

    @Before
    public void setUp() {
        initMocks(this);
        PickerSyncController.setInstance(mMockSyncController);
        mContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        File dbPath = mContext.getDatabasePath(PickerDatabaseHelper.PICKER_DATABASE_NAME);
        dbPath.delete();
        PickerDatabaseHelper helper = new PickerDatabaseHelper(mContext);
        mDatabase = helper.getWritableDatabase();
        mFacade = new PickerDbFacade(mContext, new PickerSyncLockManager(), LOCAL_PROVIDER);
        mFacade.setCloudProvider(CLOUD_PROVIDER);
        doReturn(mFacade).when(mMockSyncController).getDbFacade();
        doReturn(LOCAL_PROVIDER).when(mMockSyncController).getLocalProvider();
    }

    @After
    public void teardown() {
        mDatabase.close();
        File dbPath = mContext.getDatabasePath(PickerDatabaseHelper.PICKER_DATABASE_NAME);
        dbPath.delete();
    }

    @Test
    public void testQueryLocalMediaInMediaSet() throws RequestObsoleteException {
        final Cursor cursor1 = getLocalMediaCursor(LOCAL_ID_1, 0);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getLocalMediaCursor(LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;

        int cloudRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId)
                ), CLOUD_PROVIDER
        );
        assertEquals(
                "Number of rows inserted should be equal to the number of items in the cursor,",
                /*expected*/cloudRowsInserted,
                /*actual*/1);

        int localRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_1, null, mediaSetPickerId)
                ), LOCAL_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                localRowsInserted,
                1);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 2);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(LOCAL_ID_2);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(LOCAL_ID_1);
        mediaCursor.moveToNext();
    }

    @Test
    public void testQueryCloudMediaInMediaSet() throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 3);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_3);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_2);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_1);
    }

    @Test
    public void testQueryMediaInMediaSetForSpecificMediaSetPickerId()
            throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId1 = 1L;
        Long mediaSetPickerId2 = 2L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId1),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId2),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId2)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId2);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 2);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_2);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_1);
    }

    @Test
    public void testQueryMediaInMediaSetsSortOrder() throws RequestObsoleteException {
        final long dateTaken = 0L;

        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, dateTaken + 1);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, dateTaken);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, dateTaken - 1);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);
        final Cursor cursor4 = getLocalMediaCursor(LOCAL_ID_4, dateTaken);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor4, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        int localRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_4, null, mediaSetPickerId)
                ), LOCAL_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                localRowsInserted,
                1);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 4);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_1);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(LOCAL_ID_4);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_2);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_3);
    }

    @Test
    public void testQueryMediaInMediaSetsPagination() throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 2);
        extras.putInt("next_page_size", 2);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 2);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_3);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_2);
        mediaCursor.moveToNext();
    }

    @Test
    public void testQueryMediaInMediaSetsPaginationUnlimitedPageSize()
            throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", Integer.MAX_VALUE);
        extras.putInt("next_page_size", Integer.MAX_VALUE);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);

        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(3, mediaCursor.getCount());

        Bundle cursorExtras = mediaCursor.getExtras();
        long nextPageKey = cursorExtras.getLong(
                PickerSQLConstants.MediaResponseExtras.NEXT_PAGE_ID.getKey(), -1);
        long prevPageKey = cursorExtras.getLong(
                PickerSQLConstants.MediaResponseExtras.PREV_PAGE_ID.getKey(), -1);
        assertEquals("No next page key for unlimited page size", -1L, nextPageKey);
        assertEquals("No prev page key for first page query", -1L, prevPageKey);
    }

    @Test
    public void testQueryMediaInMediaSetsMimeTypeFilter() throws RequestObsoleteException {
        final Cursor cursor1 = getMediaCursor(CLOUD_ID_1, DATE_TAKEN_MS, GENERATION_MODIFIED,
                /* mediaStoreUri */ null, /* sizeBytes */ 1, MP4_VIDEO_MIME_TYPE,
                STANDARD_MIME_TYPE_EXTENSION, /* isFavorite */ false);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getMediaCursor(CLOUD_ID_2, DATE_TAKEN_MS, GENERATION_MODIFIED,
                /* mediaStoreUri */ toMediaStoreUri(LOCAL_ID_2), /* sizeBytes */ 1,
                PNG_IMAGE_MIME_TYPE, STANDARD_MIME_TYPE_EXTENSION, /* isFavorite */ false);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getMediaCursor(CLOUD_ID_3, DATE_TAKEN_MS, GENERATION_MODIFIED,
                /* mediaStoreUri */ toMediaStoreUri(LOCAL_ID_3), /* sizeBytes */ 1,
                GIF_IMAGE_MIME_TYPE, STANDARD_MIME_TYPE_EXTENSION, /* isFavorite */ false);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);
        final Cursor cursor4 = getMediaCursor(LOCAL_ID_4, DATE_TAKEN_MS, GENERATION_MODIFIED,
                /* mediaStoreUri */ toMediaStoreUri(LOCAL_ID_4), /* sizeBytes */ 1,
                JPEG_IMAGE_MIME_TYPE, STANDARD_MIME_TYPE_EXTENSION, /* isFavorite */ false);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor4, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);
        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        int localRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_4, null, mediaSetPickerId)
                ), LOCAL_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                localRowsInserted,
                1);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        extras.putStringArrayList("mime_types", new ArrayList<>(List.of("video/mp4", "image/gif")));
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 2);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_3);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_1);
        mediaCursor.moveToNext();
    }

    @Test
    public void testQueryMediaInMediaSetsLocalProviderFilter() throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);
        final Cursor cursor4 = getLocalMediaCursor(LOCAL_ID_4, 0);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor4, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);
        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        int localRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_4, null, mediaSetPickerId)
                ), LOCAL_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                localRowsInserted,
                1);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);

        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, null);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 1);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(LOCAL_ID_4);
    }

    @Test
    public void testQueryMediaInMediaSetsCloudProviderFilter() throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);
        final Cursor cursor4 = getLocalMediaCursor(LOCAL_ID_4, 0);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor4, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);
        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        int localRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_4, null, mediaSetPickerId)
                ), LOCAL_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                localRowsInserted,
                1);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);

        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, null, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(mediaCursor.getCount(), 3);

        mediaCursor.moveToFirst();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_3);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_2);
        mediaCursor.moveToNext();

        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_1);
        mediaCursor.moveToNext();
    }

    @Test
    public void testCacheMediaInMediaSet() throws RequestObsoleteException {
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getLocalMediaCursor(LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, LOCAL_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;

        int cloudRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_1, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId)
                ), CLOUD_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                cloudRowsInserted,
                2);

        // Try to insert the item with same LOCAL_ID as before
        int localRowsInserted = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(LOCAL_ID_2, null, mediaSetPickerId)
                ), LOCAL_PROVIDER
        );
        assertEquals(
                "Number of rows inserted is incorrect",
                localRowsInserted,
                1);
    }

    @Test
    public void testClearMediaInMediaSetCache() throws RequestObsoleteException {
        // Insert data
        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;
        Long secondMediaSetPickerId = 2L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        final long secondCloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, secondMediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, secondMediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, secondMediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(secondCloudRowsInsertedCount)
                .isEqualTo(3);

        // Clear the data
        MediaInMediaSetsDatabaseUtil.clearMediaInMediaSetsCache(
                mDatabase, List.of(mediaSetPickerId.toString()));

        // Retrieved cursor for mediaSetPickerId should be empty
        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(/*expected*/0, /*actual*/ mediaCursor.getCount());

        // Retrieved cursor for second mediaSetPickerId should be non-empty
        Bundle secondExtras = new Bundle();
        secondExtras.putInt("current_page_size", 100);
        secondExtras.putInt("next_page_size", 100);
        secondExtras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        secondExtras.putString("intent_action", MediaStore.ACTION_PICK_IMAGES);
        MediaInMediaSetsQuery secondMediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, secondExtras, secondMediaSetPickerId);
        Cursor secondMediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, secondMediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(secondMediaCursor);
        assertEquals(/*expected*/3, /*actual*/ secondMediaCursor.getCount());

    }

    @Test
    public void testQueryCloudMediaInMediaSetWithMediaGrants() throws RequestObsoleteException {
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation()
                .getUiAutomation()
                .adoptShellPermissionIdentity(
                        Manifest.permission.LOG_COMPAT_CHANGE,
                        Manifest.permission.READ_COMPAT_CHANGE_CONFIG,
                        Manifest.permission.READ_DEVICE_CONFIG);

        final Cursor cursor1 = getCloudMediaCursor(CLOUD_ID_1, null, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor1, 1);
        final Cursor cursor2 = getCloudMediaCursor(CLOUD_ID_2, LOCAL_ID_2, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor2, 1);
        final Cursor cursor3 = getCloudMediaCursor(CLOUD_ID_3, LOCAL_ID_3, 0);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cursor3, 1);

        Long mediaSetPickerId = 1L;

        final long cloudRowsInsertedCount = MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(
                mDatabase, List.of(
                        getContentValues(null, CLOUD_ID_3, mediaSetPickerId),
                        getContentValues(LOCAL_ID_2, CLOUD_ID_2, mediaSetPickerId),
                        getContentValues(LOCAL_ID_1, CLOUD_ID_1, mediaSetPickerId)
                ), CLOUD_PROVIDER);

        assertWithMessage("Unexpected number of rows inserted in the search results table")
                .that(cloudRowsInsertedCount)
                .isEqualTo(3);

        // testUid should be selected such that the userId computed from this uid later in the code
        // flow matches the current userId. UserId is computed using
        // PickerSyncController#uidToUser() where the userId = uid / PER_USER_RANGE.
        // So testUid is =
        // (a random number smaller than PER_USER_RANGE) + (PER_USER_RANGE * UserHandle.myUserId())
        int testUid = 11 + (PER_USER_RANGE * UserHandle.myUserId());
        doReturn(mMockPackageManager)
                .when(mMockContext).getPackageManager();
        String[] packageNames = new String[]{TEST_PACKAGE_NAME};
        doReturn(packageNames).when(mMockPackageManager).getPackagesForUid(testUid);
        // insert a grant for the second item inserted in media.
        assertInsertGrantsOperation(mFacade, getMediaGrantsCursor(LOCAL_ID_2), /* writeCount */1);

        Bundle extras = new Bundle();
        extras.putInt("current_page_size", 100);
        extras.putInt("next_page_size", 100);
        extras.putStringArrayList("providers",
                new ArrayList<>(Arrays.asList(LOCAL_PROVIDER, CLOUD_PROVIDER)));
        extras.putString("intent_action", MediaStore.ACTION_USER_SELECT_IMAGES_FOR_APP);
        extras.putInt(Intent.EXTRA_UID, testUid);
        MediaInMediaSetsQuery mediaInMediaSetQuery = new MediaInMediaSetsQuery(
                mMockContext, extras, mediaSetPickerId);
        Cursor mediaCursor = MediaInMediaSetsDatabaseUtil.queryMediaInMediaSet(
                mMockSyncController, mediaInMediaSetQuery, LOCAL_PROVIDER, CLOUD_PROVIDER);
        assertNotNull(mediaCursor);
        assertEquals(3, mediaCursor.getCount());

        mediaCursor.moveToFirst();

        // assert media item does not have grant
        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_3);
        assertWithMessage("Unexpected value of grants in the media cursor.")
                .that(mediaCursor.getInt(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.IS_PRE_GRANTED.getProjectedName())))
                .isEqualTo(0);
        mediaCursor.moveToNext();

        // assert media item has grant
        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_2);
        assertWithMessage("Unexpected value of grants in the media cursor.")
                .that(mediaCursor.getInt(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.IS_PRE_GRANTED.getProjectedName())))
                .isEqualTo(1);
        mediaCursor.moveToNext();

        // assert media item does not have grant
        assertWithMessage("Media ID is not as expected in the search results")
                .that(mediaCursor.getString(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())))
                .isEqualTo(CLOUD_ID_1);
        assertWithMessage("Unexpected value of grants in the media cursor.")
                .that(mediaCursor.getInt(mediaCursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.IS_PRE_GRANTED.getProjectedName())))
                .isEqualTo(0);
    }

    private ContentValues getContentValues(
            String localId, String cloudId, Long mediaSetPickerId) {
        ContentValues contentValues = new ContentValues();
        contentValues.put(
                PickerSQLConstants.MediaInMediaSetsTableColumns.CLOUD_ID.getColumnName(), cloudId);
        contentValues.put(
                PickerSQLConstants.MediaInMediaSetsTableColumns.LOCAL_ID.getColumnName(), localId);
        contentValues.put(
                PickerSQLConstants.MediaInMediaSetsTableColumns.MEDIA_SETS_PICKER_ID
                        .getColumnName(),
                mediaSetPickerId);
        return contentValues;
    }
}
