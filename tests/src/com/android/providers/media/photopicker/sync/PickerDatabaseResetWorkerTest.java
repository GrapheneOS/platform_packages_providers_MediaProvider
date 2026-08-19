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

package com.android.providers.media.photopicker.sync;

import static com.android.providers.media.photopicker.sync.SyncWorkerTestUtils.buildTestWorker;
import static com.android.providers.media.photopicker.sync.SyncWorkerTestUtils.initializeTestWorkManager;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_PROVIDER;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.CLOUD_PROVIDER;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.assertAddMediaOperation;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.assertAddAlbumMediaOperation;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getLocalMediaCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getAlbumMediaCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getCloudMediaCursor;

import static com.google.common.truth.Truth.assertThat;

import static org.mockito.Mockito.doReturn;
import static org.mockito.MockitoAnnotations.openMocks;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.util.Log;

import androidx.test.filters.SdkSuppress;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.work.ListenableWorker;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.data.PickerDatabaseHelper;
import com.android.providers.media.photopicker.data.PickerDbFacade;
import com.android.providers.media.photopicker.v2.sqlite.CategoriesAndAlbumsCacheUtils;
import com.android.providers.media.photopicker.v2.sqlite.MediaInMediaSetsDatabaseUtil;
import com.android.providers.media.photopicker.v2.sqlite.MediaSetsDatabaseUtil;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

@SdkSuppress(minSdkVersion = Build.VERSION_CODES.S)
public class PickerDatabaseResetWorkerTest {

    private PickerSyncController mExistingPickerSyncController;
    @Mock private PickerSyncController mMockPickerSyncController;

    private PickerDbFacade mDbFacade;
    private Context mContext;
    private SQLiteDatabase mDatabase;

    @Before
    public void setup() {
        openMocks(this);

        try {
            mExistingPickerSyncController = PickerSyncController.getInstanceOrThrow();
        } catch (IllegalStateException e) {
            Log.e("PickerDatabaseResetWorkerTest", "Invalid state - PickerSyncController "
                    + "instance is not set likely from a previous test run.");
        }

        mContext = InstrumentationRegistry.getInstrumentation().getTargetContext();

        // Cleanup previous test run databases.
        mContext.deleteDatabase(PickerDatabaseHelper.PICKER_DATABASE_NAME);

        PickerDatabaseHelper dbHelper = new PickerDatabaseHelper(mContext);
        mDatabase = dbHelper.getWritableDatabase();

        mDbFacade = new PickerDbFacade(
                mContext, new PickerSyncLockManager(), LOCAL_PROVIDER, dbHelper);
        mDbFacade.setCloudProvider(CLOUD_PROVIDER);

        // Mock PickerSyncController to return our db facade and lock manager
        doReturn(new PickerSyncLockManager())
                .when(mMockPickerSyncController).getPickerSyncLockManager();
        doReturn(mDbFacade).when(mMockPickerSyncController).getDbFacade();
        doReturn(LOCAL_PROVIDER).when(mMockPickerSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockPickerSyncController).getCloudProviderOrDefault(null);

        PickerSyncController.setInstance(mMockPickerSyncController);

        initializeTestWorkManager(mContext);
    }

    @After
    public void teardown() {
        if (mExistingPickerSyncController != null) {
            PickerSyncController.setInstance(mExistingPickerSyncController);
        }

        if (mDatabase != null) {
            mDatabase.close();
        }

        SyncTrackerRegistry.clearAllSyncTrackers();
    }

    @Test
    public void testDatabaseReset() throws Exception {
        final String localId = "10";
        final String cloudId = "cloud-1";
        final String albumId1 = "album-1";
        final String albumId2 = "album-2";
        final String categoryId = "cat-1";
        final String categoryType = "type-1";
        final String mediaSetId = "set-1";
        final String mediaSetDisplayName = "Set 1";
        final String mediaSetCoverId = "cover-1";

        // 1. Populate data
        addMedia(localId, cloudId);
        addAlbumMedia(localId, cloudId, albumId1, albumId2);
        addCategories(categoryId, categoryType);
        addAlbums(albumId1);
        addMediaSets(categoryId, mediaSetId, mediaSetDisplayName, mediaSetCoverId);

        long mediaSetPickerId = getFirstMediaSetPickerId();
        addMediaInMediaSets(mediaSetPickerId, cloudId);

        // Verify data is inserted
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA.name())).isEqualTo(2);
        assertThat(getTableRowCount(PickerSQLConstants.Table.ALBUM_MEDIA.name())).isEqualTo(2);
        assertThat(getTableRowCount(PickerSQLConstants.Table.CATEGORIES.name())).isEqualTo(1);
        assertThat(getTableRowCount(PickerSQLConstants.Table.ALBUMS.name())).isEqualTo(1);
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA_SETS.name())).isEqualTo(1);
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA_IN_MEDIA_SETS.name()))
                .isEqualTo(1);

        // 2. Run Worker
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(PickerDatabaseResetWorker.class).build();
        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        // Verify worker succeeded
        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertThat(workInfo.getState()).isEqualTo(WorkInfo.State.SUCCEEDED);

        // 3. Verify tables are cleared (except media)
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA.name()))
                .isEqualTo(2); // Should NOT be cleared
        assertThat(getTableRowCount(PickerSQLConstants.Table.ALBUM_MEDIA.name())).isEqualTo(0);
        assertThat(getTableRowCount(PickerSQLConstants.Table.CATEGORIES.name())).isEqualTo(0);
        assertThat(getTableRowCount(PickerSQLConstants.Table.ALBUMS.name())).isEqualTo(0);
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA_SETS.name())).isEqualTo(0);
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA_IN_MEDIA_SETS.name()))
                .isEqualTo(0);
    }

    @Test
    public void testDatabaseReset_whenControllerThrows_returnsFailure() {
        // Clear controller instance so getInstanceOrThrow throws IllegalStateException
        PickerSyncController.setInstance(null);

        PickerDatabaseResetWorker worker =
                buildTestWorker(mContext, PickerDatabaseResetWorker.class);

        ListenableWorker.Result result = worker.doWork();

        assertThat(result).isEqualTo(ListenableWorker.Result.failure());
    }

    @Test
    public void testDatabaseReset_whenCategoriesSyncPending_skipsReset() throws Exception {
        addCategories("cat-1", "type-1");
        assertThat(getTableRowCount(PickerSQLConstants.Table.CATEGORIES.name())).isEqualTo(1);

        // Track a pending categories sync
        UUID syncId = UUID.randomUUID();
        SyncTrackerRegistry.getLocalCategoriesSyncTracker().createSyncFuture(syncId);

        // Run Worker
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(PickerDatabaseResetWorker.class).build();
        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertThat(workInfo.getState()).isEqualTo(WorkInfo.State.SUCCEEDED);

        // Categories should NOT be cleared
        assertThat(getTableRowCount(PickerSQLConstants.Table.CATEGORIES.name())).isEqualTo(1);
    }

    @Test
    public void testDatabaseReset_whenMediaSetsSyncPending_skipsReset() throws Exception {
        addMediaSets("cat-1", "set-1", "Set 1", "cover-1");
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA_SETS.name())).isEqualTo(1);

        // Track a pending media sets sync
        UUID syncId = UUID.randomUUID();
        SyncTrackerRegistry.getLocalMediaSetsSyncTracker().createSyncFuture(syncId);

        // Run Worker
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(PickerDatabaseResetWorker.class).build();
        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertThat(workInfo.getState()).isEqualTo(WorkInfo.State.SUCCEEDED);

        // Media sets should NOT be cleared
        assertThat(getTableRowCount(PickerSQLConstants.Table.MEDIA_SETS.name())).isEqualTo(1);
    }

    @Test
    public void testDatabaseReset_whenAlbumMediaSyncPending_skipsReset() throws Exception {
        addAlbumMedia("10", "cloud-1", "album-1", "album-2");
        assertThat(getTableRowCount(PickerSQLConstants.Table.ALBUM_MEDIA.name())).isEqualTo(2);

        // Track a pending album media full sync
        UUID syncId = UUID.randomUUID();
        SyncTrackerRegistry.getLocalAlbumFullSyncTracker().createSyncFuture(syncId);

        // Run Worker
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(PickerDatabaseResetWorker.class).build();
        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertThat(workInfo.getState()).isEqualTo(WorkInfo.State.SUCCEEDED);

        // Album media should NOT be cleared
        assertThat(getTableRowCount(PickerSQLConstants.Table.ALBUM_MEDIA.name())).isEqualTo(2);
    }

    private void addMedia(String localId, String cloudId) {
        assertAddMediaOperation(
                mDbFacade, LOCAL_PROVIDER, getLocalMediaCursor(localId, 1000L), 1);
        assertAddMediaOperation(
                mDbFacade, CLOUD_PROVIDER, getCloudMediaCursor(cloudId, null, 2000L), 1);
    }

    private void addAlbumMedia(String localId, String cloudId, String albumId1, String albumId2) {
        assertAddAlbumMediaOperation(
                mDbFacade,
                LOCAL_PROVIDER,
                getAlbumMediaCursor(localId, 1000L, 1L, null, 100L, "image/jpeg", 0),
                1,
                albumId1);
        assertAddAlbumMediaOperation(
                mDbFacade,
                CLOUD_PROVIDER,
                getAlbumMediaCursor(cloudId, 2000L, 1L, null, 100L, "image/jpeg", 0),
                1,
                albumId2);
    }

    private void addCategories(String categoryId, String categoryType) {
        List<ContentValues> categories = new ArrayList<>();
        ContentValues category = new ContentValues();
        category.put(
                PickerSQLConstants.CategoriesTableColumns.CATEGORY_ID.getColumnName(), categoryId);
        category.put(
                PickerSQLConstants.CategoriesTableColumns.CATEGORY_TYPE.getColumnName(),
                categoryType);
        category.put(
                PickerSQLConstants.CategoriesTableColumns.AUTHORITY.getColumnName(),
                CLOUD_PROVIDER);
        category.put(
                PickerSQLConstants.CategoriesTableColumns.MIME_TYPE_FILTER.getColumnName(), "");
        category.put(
                PickerSQLConstants.CategoriesTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                0);
        categories.add(category);
        CategoriesAndAlbumsCacheUtils.insertCategories(mDatabase, categories);
    }

    private void addAlbums(String albumId) {
        List<ContentValues> albums = new ArrayList<>();
        ContentValues album = new ContentValues();
        album.put(PickerSQLConstants.AlbumsTableColumns.ALBUM_ID.getColumnName(), albumId);
        album.put(PickerSQLConstants.AlbumsTableColumns.DATE_TAKEN_MS.getColumnName(), 1000L);
        album.put(PickerSQLConstants.AlbumsTableColumns.MEDIA_COUNT.getColumnName(), 1);
        album.put(PickerSQLConstants.AlbumsTableColumns.AUTHORITY.getColumnName(), CLOUD_PROVIDER);
        album.put(PickerSQLConstants.AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName(), "");
        album.put(PickerSQLConstants.AlbumsTableColumns.PREDEFINED_SORT_ORDER.getColumnName(), 0);
        albums.add(album);
        CategoriesAndAlbumsCacheUtils.insertAlbums(mDatabase, albums);
    }

    private void addMediaSets(
            String categoryId, String mediaSetId, String displayName, String coverId) {
        android.database.MatrixCursor mediaSetsCursor =
                new android.database.MatrixCursor(new String[]{
                        android.provider.CloudMediaProviderContract.MediaSetColumns.ID,
                        android.provider.CloudMediaProviderContract.MediaSetColumns.DISPLAY_NAME,
                        android.provider.CloudMediaProviderContract.MediaSetColumns.MEDIA_COVER_ID
                });
        mediaSetsCursor.addRow(new Object[]{mediaSetId, displayName, coverId});
        MediaSetsDatabaseUtil.cacheMediaSets(
                mDatabase, mediaSetsCursor, categoryId, CLOUD_PROVIDER, null);
    }

    private void addMediaInMediaSets(long mediaSetPickerId, String cloudId) {
        List<ContentValues> mediaInSets = new ArrayList<>();
        ContentValues mediaInSet = new ContentValues();
        mediaInSet.put(
                PickerSQLConstants.MediaInMediaSetsTableColumns.CLOUD_ID.getColumnName(),
                cloudId);
        mediaInSet.put(
                PickerSQLConstants.MediaInMediaSetsTableColumns.MEDIA_SETS_PICKER_ID
                        .getColumnName(),
                mediaSetPickerId);
        mediaInSets.add(mediaInSet);
        MediaInMediaSetsDatabaseUtil.cacheMediaOfMediaSet(mDatabase, mediaInSets, CLOUD_PROVIDER);
    }

    private long getFirstMediaSetPickerId() {
        try (Cursor cursor = mDatabase.query(
                PickerSQLConstants.Table.MEDIA_SETS.name(),
                new String[]{PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()},
                null, null, null, null, null)) {
            assertThat(cursor.moveToFirst()).isTrue();
            return cursor.getLong(0);
        }
    }

    private int getTableRowCount(String tableName) {
        try (Cursor cursor = mDatabase.query(tableName, null, null, null, null, null, null)) {
            return cursor.getCount();
        }
    }
}
