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

import static com.android.providers.media.cloudproviders.SearchProvider.DEFAULT_ALBUM_RESULTS;
import static com.android.providers.media.cloudproviders.SearchProvider.DEFAULT_CATEGORY_RESULTS;
import static com.android.providers.media.photopicker.PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.EXTRA_MIME_TYPES;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_CLOUD_ONLY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_LOCAL_ONLY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_ALLOWED_PROVIDERS;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_AUTHORITY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_SYNC_SOURCE;
import static com.android.providers.media.photopicker.sync.SyncWorkerTestUtils.initializeTestWorkManager;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.CLOUD_PROVIDER;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.assertAddMediaOperation;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getCloudMediaCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getLocalMediaCursor;

import static com.google.common.truth.Truth.assertWithMessage;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.net.Uri;
import android.platform.test.annotations.EnableFlags;
import android.provider.CloudMediaProviderContract;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.work.Data;
import androidx.work.OneTimeWorkRequest;
import androidx.work.WorkInfo;
import androidx.work.WorkManager;

import com.android.providers.media.cloudproviders.SearchProvider;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.photopicker.CategoriesState;
import com.android.providers.media.photopicker.LocalCategoryProvider;
import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.data.PickerDatabaseHelper;
import com.android.providers.media.photopicker.data.PickerDbFacade;
import com.android.providers.media.photopicker.util.MimeFilterUtils;
import com.android.providers.media.photopicker.v2.sqlite.CategoriesAndAlbumsCacheUtils;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.mockito.Mock;
import org.mockito.MockitoAnnotations;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ExecutionException;

@EnableFlags(Flags.FLAG_CLOUD_MEDIA_PROVIDER_SEARCH)
public class CategoriesAndAlbumsSyncWorkerTest {
    private static final String LOCAL_VIDEO_ID = "2222";
    private static final String CLOUD_VIDEO_ID = "4444";
    private static final String CLOUD_ALBUM_ID = "cloud:album1";
    private static final String CLOUD_CATEGORY_ID = "cloud_category";
    private static final String LOCAL_CATEGORY_ID = "local_category";
    private static final String CLOUD_ALBUM = "cloud_album";
    private static final String LOCAL_ALBUM = "local_album";
    private static final String LOCAL_VIDEO_ID_2 = "1111";
    private static final String CLOUD_VIDEO_ID_2 = "3333";
    private static final String[] VIDEO_MIME_TYPES = new String[]{"video/*"};

    private SQLiteDatabase mDatabase;
    private PickerDbFacade mFacade;
    private Context mContext;
    @Mock
    private PickerSyncController mMockSyncController;
    @Mock
    private SyncTracker mLocalAlbumsTracker;
    @Mock
    private SyncTracker mLocalCategoriesTracker;
    @Mock
    private SyncTracker mCloudAlbumsTracker;
    @Mock
    private SyncTracker mCloudCategoriesTracker;
    @Mock
    private CategoriesState mMockCategoriesState;

    private static final String[] IMAGE_MIME_TYPES = new String[] { "image/*" };

    private AutoCloseable mAutoCloseableMocks;

    @Before
    public void setup() {
        mAutoCloseableMocks = MockitoAnnotations.openMocks(this);
        mContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        initializeTestWorkManager(mContext);
        PickerSyncController.setInstance(mMockSyncController);
        SyncTrackerRegistry.setLocalAlbumsSyncTracker(mLocalAlbumsTracker);
        SyncTrackerRegistry.setLocalCategoriesSyncTracker(mLocalCategoriesTracker);
        SyncTrackerRegistry.setCloudAlbumsSyncTracker(mCloudAlbumsTracker);
        SyncTrackerRegistry.setCloudCategoriesSyncTracker(mCloudCategoriesTracker);

        mContext.deleteDatabase(PickerDatabaseHelper.PICKER_DATABASE_NAME);
        final PickerDatabaseHelper helper = new PickerDatabaseHelper(mContext);
        mDatabase = helper.getWritableDatabase();
        mFacade = new PickerDbFacade(
                mContext, new PickerSyncLockManager(), LocalCategoryProvider.AUTHORITY);
        mFacade.setCloudProvider(SearchProvider.AUTHORITY);
        doReturn(mFacade).when(mMockSyncController).getDbFacade();
        doReturn(LocalCategoryProvider.AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(mMockCategoriesState).when(mMockSyncController).getCategoriesState();
    }

    @After
    public void teardown() throws Exception {
        mDatabase.close();
        mContext.deleteDatabase(PickerDatabaseHelper.PICKER_DATABASE_NAME);
        PickerSyncController.setInstance(null);
        SyncTrackerRegistry.setLocalAlbumsSyncTracker(new SyncTracker());
        SyncTrackerRegistry.setLocalCategoriesSyncTracker(new SyncTracker());
        SyncTrackerRegistry.setCloudAlbumsSyncTracker(new SyncTracker());
        SyncTrackerRegistry.setCloudCategoriesSyncTracker(new SyncTracker());
        SearchProvider.setMediaCategories(DEFAULT_CATEGORY_RESULTS);
        SearchProvider.setAlbums(DEFAULT_ALBUM_RESULTS);
        LocalCategoryProvider.setMediaCategories(LocalCategoryProvider.DEFAULT_CATEGORY_RESULTS);
        LocalCategoryProvider.setAlbums(LocalCategoryProvider.DEFAULT_ALBUM_RESULTS);
        if (mAutoCloseableMocks != null) {
            mAutoCloseableMocks.close();
        }
    }


    @Test
    public void testSyncWithMissingSyncSource() throws ExecutionException, InterruptedException {
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(
                                new Data(Map.of(
                                        SYNC_WORKER_INPUT_AUTHORITY, SearchProvider.AUTHORITY,
                                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                        .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertWithMessage("Sync worker should fail when sync source is missing")
                .that(workInfo.getState()).isEqualTo(WorkInfo.State.FAILED);
    }

    @Test
    public void testSyncWithMissingAuthority() throws ExecutionException, InterruptedException {
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(
                                new Data(Map.of(
                                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                        .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertWithMessage("Sync worker should fail when authority is missing")
                .that(workInfo.getState()).isEqualTo(WorkInfo.State.FAILED);
    }

    @Test
    public void testLocalSyncSucceedsAndCachesData()
            throws ExecutionException, InterruptedException {
        doReturn(true).when(mMockCategoriesState)
                .areCategoriesEnabled(any(), any());

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(
                                new Data.Builder()
                                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY)
                                        .putString(SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY)
                                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                                new String[]{SearchProvider.AUTHORITY})
                                        .putStringArray(EXTRA_MIME_TYPES, IMAGE_MIME_TYPES)
                                        .build())
                        .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertWithMessage("Local sync worker should succeed").that(workInfo.getState())
                .isEqualTo(WorkInfo.State.SUCCEEDED);

        // Verify tracking completes
        verify(mLocalAlbumsTracker, times(2)).markSyncCompleted(request.getId());
        verify(mLocalCategoriesTracker, times(1)).markSyncCompleted(request.getId());

        // Verify data exists in cache
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY),
                List.of(SearchProvider.AUTHORITY),
                List.of(IMAGE_MIME_TYPES))) {
            assertWithMessage("Query cursor for cached categories and albums should not be null")
                    .that(cursor).isNotNull();
            assertWithMessage("Query cursor should contain cached category and album data")
                    .that(cursor.getCount()).isGreaterThan(0);
        }
    }

    @Test
    public void testSyncClearsCacheBeforeFetch() throws ExecutionException, InterruptedException {
        final String testAuthority = "test_authority_clear_cache";

        // 1. Pre-populate cache
        final ContentValues category = new ContentValues();
        category.put(PickerSQLConstants.CategoriesTableColumns.CATEGORY_ID
                .getColumnName(), "cat_id");
        category.put(PickerSQLConstants.CategoriesTableColumns.DISPLAY_NAME
                .getColumnName(), "Category Name");
        category.put(PickerSQLConstants.CategoriesTableColumns.CATEGORY_TYPE
                .getColumnName(), "IMAGE");
        category.put(PickerSQLConstants.CategoriesTableColumns.COVER_ID1
                .getColumnName(), "cover_id");
        category.put(PickerSQLConstants.CategoriesTableColumns.AUTHORITY
                .getColumnName(), testAuthority);
        category.put(PickerSQLConstants.CategoriesTableColumns.MIME_TYPE_FILTER
                        .getColumnName(),
                MimeFilterUtils.getMimeTypeFilterString(List.of("image/*")));
        category.put(PickerSQLConstants.CategoriesTableColumns.PREDEFINED_SORT_ORDER
                        .getColumnName(), 1);

        CategoriesAndAlbumsCacheUtils.insertCategories(mDatabase, List.of(category));

        // Verify it is cached
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, List.of(testAuthority), List.of(testAuthority), List.of("image/*"))) {
            assertWithMessage("Cache should contain exactly 1 prepopulated category before sync")
                    .that(cursor.getCount()).isEqualTo(1);
        }

        // 2. Run sync worker for testAuthority
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(
                                new Data.Builder()
                                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY)
                                        .putString(SYNC_WORKER_INPUT_AUTHORITY, testAuthority)
                                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                                new String[]{testAuthority})
                                        .putStringArray(EXTRA_MIME_TYPES, IMAGE_MIME_TYPES)
                                        .build())
                        .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        assertWithMessage("Sync worker should succeed and clear the cache")
                .that(workInfo.getState()).isEqualTo(WorkInfo.State.SUCCEEDED);

        // 3. Verify cache is cleared for testAuthority
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, List.of(testAuthority), List.of(testAuthority), List.of("image/*"))) {
            assertWithMessage("Cache should be empty after sync worker clears it")
                    .that(cursor.getCount()).isEqualTo(0);
        }
    }


    @Test
    public void testMergedAlbumCover_LocalAndCloudEnabled()
            throws ExecutionException, InterruptedException {
        // Set up the local and cloud authorities
        doReturn(LocalCategoryProvider.AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController).getCloudProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        // 1. Insert local video (older)
        final Cursor localVideo = getLocalMediaCursor(LOCAL_VIDEO_ID, 1000L);
        assertAddMediaOperation(mFacade, LocalCategoryProvider.AUTHORITY, localVideo, 1);

        // 2. Insert cloud video (newer)
        final Cursor cloudVideo = getCloudMediaCursor(CLOUD_VIDEO_ID, null, 2000L);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cloudVideo, 1);

        // 3. Run sync worker for local provider, allowing both local and cloud
        final Map<String, Object> inputMap = new HashMap<>();
        inputMap.put(SYNC_WORKER_INPUT_AUTHORITY, LocalCategoryProvider.AUTHORITY);
        inputMap.put(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                new String[] { LocalCategoryProvider.AUTHORITY, CLOUD_PROVIDER });
        inputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY);
        inputMap.put(EXTRA_MIME_TYPES, VIDEO_MIME_TYPES);
        final Data inputData = new Data(inputMap);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(inputData)
                        .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        // 4. Query the albums cache
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(LocalCategoryProvider.AUTHORITY),
                List.of(LocalCategoryProvider.AUTHORITY, CLOUD_PROVIDER),
                List.of("video/*"))) {
            // Find the "Videos" merged album row
            boolean foundVideosAlbum = false;
            while (cursor.moveToNext()) {
                final String albumId = cursor.getString(cursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName()));
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS.equals(albumId)) {
                    foundVideosAlbum = true;

                    final String coverId = cursor.getString(cursor.getColumnIndexOrThrow(
                            PickerSQLConstants.MediaGroupResponseColumns.UNWRAPPED_COVER_URI
                            .getColumnName()));

                    assertWithMessage("Merged album cover should be the newer cloud video")
                            .that(Uri.parse(coverId).getLastPathSegment())
                            .isEqualTo(CLOUD_VIDEO_ID);
                    break;
                }
            }
            assertWithMessage("Videos merged album should be found in cache")
                    .that(foundVideosAlbum).isTrue();
        }
    }

    @Test
    public void testMergedAlbumCover_LocalOnlyEnabled()
            throws ExecutionException, InterruptedException {
        // Set up the local and cloud authorities
        doReturn(LocalCategoryProvider.AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController).getCloudProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        // 1. Insert local video (older)
        final Cursor localVideo = getLocalMediaCursor(LOCAL_VIDEO_ID, 1000L);
        assertAddMediaOperation(mFacade, LocalCategoryProvider.AUTHORITY, localVideo, 1);

        // 2. Insert cloud video (newer)
        final Cursor cloudVideo = getCloudMediaCursor(CLOUD_VIDEO_ID, null, 2000L);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cloudVideo, 1);

        // 3. Run sync worker for local provider, allowing local only
        final Map<String, Object> inputMap = new HashMap<>();
        inputMap.put(SYNC_WORKER_INPUT_AUTHORITY, LocalCategoryProvider.AUTHORITY);
        inputMap.put(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                new String[] { LocalCategoryProvider.AUTHORITY });
        inputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY);
        inputMap.put(EXTRA_MIME_TYPES, VIDEO_MIME_TYPES);
        final Data inputData = new Data(inputMap);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                        .setInputData(inputData)
                        .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        // 4. Query the albums cache
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(LocalCategoryProvider.AUTHORITY),
                List.of(LocalCategoryProvider.AUTHORITY, CLOUD_PROVIDER),
                List.of("video/*"))) {
            // Find the "Videos" merged album row
            boolean foundVideosAlbum = false;
            while (cursor.moveToNext()) {
                final String albumId = cursor.getString(cursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName()));
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS.equals(albumId)) {
                    foundVideosAlbum = true;

                    final String coverId = cursor.getString(cursor.getColumnIndexOrThrow(
                            PickerSQLConstants.MediaGroupResponseColumns.UNWRAPPED_COVER_URI
                                    .getColumnName()));

                    // Should only count the local video and use it as the cover
                    assertWithMessage("Merged album cover should be the local video "
                            + "since cloud is not allowed")
                            .that(Uri.parse(coverId).getLastPathSegment())
                            .isEqualTo(LOCAL_VIDEO_ID);
                    break;
                }
            }
            assertWithMessage("Videos merged album should be found in cache")
                    .that(foundVideosAlbum).isTrue();
        }
    }

    @Test
    public void testSyncCategories() throws Exception {
        doReturn(LocalCategoryProvider.AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.MediaCategoryColumns.ID,
                CloudMediaProviderContract.MediaCategoryColumns.DISPLAY_NAME,
                CloudMediaProviderContract.MediaCategoryColumns.MEDIA_CATEGORY_TYPE
        };
        final MatrixCursor cloudCursor = new MatrixCursor(columns);
        cloudCursor.addRow(new Object[]{CLOUD_CATEGORY_ID, "Cloud Category",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        SearchProvider.setMediaCategories(cloudCursor);

        final MatrixCursor localCursor = new MatrixCursor(columns);
        localCursor.addRow(new Object[]{LOCAL_CATEGORY_ID, "Local Category",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS});
        LocalCategoryProvider.setMediaCategories(localCursor);

        final OneTimeWorkRequest requestLocal =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data.Builder()
                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY)
                        .putString(SYNC_WORKER_INPUT_AUTHORITY, LocalCategoryProvider.AUTHORITY)
                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                new String[]{LocalCategoryProvider.AUTHORITY,
                                        SearchProvider.AUTHORITY})
                        .build())
                .build();

        final OneTimeWorkRequest requestCloud =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data.Builder()
                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY)
                        .putString(SYNC_WORKER_INPUT_AUTHORITY, SearchProvider.AUTHORITY)
                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                new String[]{LocalCategoryProvider.AUTHORITY,
                                        SearchProvider.AUTHORITY})
                        .build())
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(requestLocal).getResult().get();
        workManager.enqueue(requestCloud).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(LocalCategoryProvider.AUTHORITY, SearchProvider.AUTHORITY),
                List.of(LocalCategoryProvider.AUTHORITY, SearchProvider.AUTHORITY),
                List.of())) {

            boolean foundLocal = false;
            boolean foundCloud = false;
            while (c.moveToNext()) {
                if (CLOUD_CATEGORY_ID.equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    foundCloud = true;
                } else if (LOCAL_CATEGORY_ID.equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    foundLocal = true;
                }
            }
            assertWithMessage("Local category should be found in cache").that(foundLocal).isTrue();
            assertWithMessage("Cloud category should be found in cache").that(foundCloud).isTrue();
        }
    }

    @Test
    public void testSyncAlbums() throws Exception {
        doReturn(LocalCategoryProvider.AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cloudCursor = new MatrixCursor(columns);
        cloudCursor.addRow(new Object[]{CLOUD_ALBUM, "Cloud Album", "cover_cloud", 1000L, 5});
        SearchProvider.setAlbums(cloudCursor);

        final MatrixCursor localCursor = new MatrixCursor(columns);
        localCursor.addRow(new Object[]{LOCAL_ALBUM, "Local Album", "cover_local", 1000L, 1});
        LocalCategoryProvider.setAlbums(localCursor);

        final OneTimeWorkRequest requestLocal =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data.Builder()
                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY)
                        .putString(SYNC_WORKER_INPUT_AUTHORITY, LocalCategoryProvider.AUTHORITY)
                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                new String[]{LocalCategoryProvider.AUTHORITY,
                                        SearchProvider.AUTHORITY})
                        .build())
                .build();

        final OneTimeWorkRequest requestCloud =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data.Builder()
                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY)
                        .putString(SYNC_WORKER_INPUT_AUTHORITY, SearchProvider.AUTHORITY)
                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                new String[]{LocalCategoryProvider.AUTHORITY,
                                        SearchProvider.AUTHORITY})
                        .build())
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(requestLocal).getResult().get();
        workManager.enqueue(requestCloud).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(LocalCategoryProvider.AUTHORITY, SearchProvider.AUTHORITY),
                List.of(LocalCategoryProvider.AUTHORITY, SearchProvider.AUTHORITY),
                List.of())) {
            boolean foundLocal = false;
            boolean foundCloud = false;
            while (c.moveToNext()) {
                if (CLOUD_ALBUM.equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    foundCloud = true;
                } else if (LOCAL_ALBUM.equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    foundLocal = true;
                }
            }
            assertWithMessage("Local album should be found in cache").that(foundLocal).isTrue();
            assertWithMessage("Cloud album should be found in cache").that(foundCloud).isTrue();
        }
    }

    @Test
    public void testMergedAlbums() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController).getCloudProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController)
                .getCloudProviderOrDefault(any());

        // Setup some media
        final Cursor localVideo = getLocalMediaCursor(LOCAL_VIDEO_ID_2, 1000L);
        assertAddMediaOperation(mFacade, LOCAL_PICKER_PROVIDER_AUTHORITY, localVideo, 1);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{
                                                LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER},
                        EXTRA_MIME_TYPES, VIDEO_MIME_TYPES)))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER),
                        List.of("video/*"))) {
            boolean foundVideos = false;
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS.equals(
                        c.getString(c.getColumnIndexOrThrow(PickerSQLConstants
                                .MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    foundVideos = true;
                }
            }
            assertWithMessage("Merged videos album should be found in cache")
                    .that(foundVideos).isTrue();
        }
    }

    @Test
    public void testSyncCategories_skipsNullOrEmptyFields() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.MediaCategoryColumns.ID,
                CloudMediaProviderContract.MediaCategoryColumns.DISPLAY_NAME,
                CloudMediaProviderContract.MediaCategoryColumns.MEDIA_CATEGORY_TYPE
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        // Valid row
        cursor.addRow(new Object[]{"valid", "Valid Category",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        // Invalid rows
        cursor.addRow(new Object[]{"", "Null ID",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        cursor.addRow(new Object[]{"empty_name", "",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        cursor.addRow(new Object[]{"", "Empty ID",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        SearchProvider.setMediaCategories(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            int count = 0;
            while (c.moveToNext()) {
                if (!c.isNull(c.getColumnIndexOrThrow(PickerSQLConstants.CategoriesTableColumns
                        .CATEGORY_TYPE.getColumnName()))) {
                    assertWithMessage("Only the valid category should be cached")
                            .that(c.getString(c.getColumnIndexOrThrow(PickerSQLConstants
                            .MediaGroupResponseColumns.GROUP_ID.getColumnName())))
                            .isEqualTo("valid");
                    count++;
                }
            }
            assertWithMessage("Cache should contain exactly one valid category")
                    .that(count).isEqualTo(1);
        }
    }

    @Test
    public void testSyncAlbums_skipsNullOrEmptyFields() throws Exception {
        SearchProvider.setMediaCategories(new android.database.MatrixCursor(new String[]{}));
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{"valid", "Valid Album", "cover1", 1000L, 5});
        cursor.addRow(new Object[]{"", "Empty ID", "cover1", 1000L, 5});
        cursor.addRow(new Object[]{"no_name", "", "cover1", 1000L, 5});
        cursor.addRow(new Object[]{"", "Null ID", "cover1", 1000L, 5});
        SearchProvider.setAlbums(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            int albumCount = 0;
            while (c.moveToNext()) {
                String id = c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName()));
                if ("valid".equals(id)) {
                    albumCount++;
                } else if (!CloudMediaProviderContract.AlbumColumns.ALBUM_ID_CAMERA.equals(id)
                        && !CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES.equals(id)) {
                    throw new AssertionError("Found unexpected album: " + id);
                }
            }
            assertWithMessage("Cache should contain exactly one valid album")
                    .that(albumCount).isEqualTo(1);
        }
    }

    @Test
    public void testSyncCategories_skipsInvalidCategoryTypes() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.MediaCategoryColumns.ID,
                CloudMediaProviderContract.MediaCategoryColumns.DISPLAY_NAME,
                CloudMediaProviderContract.MediaCategoryColumns.MEDIA_CATEGORY_TYPE
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        // Valid for cloud
        cursor.addRow(new Object[]{"people", "People",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        // Invalid for cloud (local only)
        cursor.addRow(new Object[]{"device", "Folders",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS});
        // Unknown
        cursor.addRow(new Object[]{"unknown", "Unknown", "UNKNOWN_TYPE"});
        SearchProvider.setMediaCategories(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            int count = 0;
            while (c.moveToNext()) {
                if (!c.isNull(c.getColumnIndexOrThrow(PickerSQLConstants
                        .CategoriesTableColumns.CATEGORY_TYPE.getColumnName()))) {
                    assertWithMessage("Only the valid cloud category should be cached")
                            .that(c.getString(c.getColumnIndexOrThrow(PickerSQLConstants
                            .MediaGroupResponseColumns.GROUP_ID.getColumnName())))
                            .isEqualTo("people");
                    count++;
                }
            }
            assertWithMessage("Cache should contain exactly one valid category type")
                    .that(count).isEqualTo(1);
        }
    }

    @Test
    public void testSyncCategories_skipsNullCategoryType() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.MediaCategoryColumns.ID,
                CloudMediaProviderContract.MediaCategoryColumns.DISPLAY_NAME,
                CloudMediaProviderContract.MediaCategoryColumns.MEDIA_CATEGORY_TYPE
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{"cat1", "Cat 1", null});
        SearchProvider.setMediaCategories(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            while (c.moveToNext()) {
                if (!c.isNull(c.getColumnIndexOrThrow(PickerSQLConstants
                        .CategoriesTableColumns.CATEGORY_TYPE.getColumnName()))) {
                    throw new AssertionError("Found unexpected category");
                }
            }
        }
    }


    @Test
    public void testSyncCategories_providerThrowsException_doesNotCrash() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        // We simulate a provider throwing by passing an authority that fails to acquire
        // a ContentProviderClient.
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        "fake_authority",
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{"fake_authority"})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        // It should gracefully fail and catch the exception (returning Result.success())
        assertWithMessage("Sync worker should succeed even if cloud provider throws exception")
                .that(workInfo.getState()).isEqualTo(WorkInfo.State.SUCCEEDED);
    }



    @Test
    public void testWorker_marksSyncCompleteOnSuccessAndFailure() throws Exception {
        // On Failure
        final OneTimeWorkRequest requestFail =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        "fake_authority",
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{"fake_authority"})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(requestFail).getResult().get();

        // markAlbumsSyncAsComplete invokes markSyncCompleted on local tracker
        verify(mLocalAlbumsTracker, times(2)).markSyncCompleted(requestFail.getId());
        verify(mLocalCategoriesTracker, times(1)).markSyncCompleted(requestFail.getId());

        // On Success
        final OneTimeWorkRequest requestSuccess =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();
        workManager.enqueue(requestSuccess).getResult().get();

        verify(mCloudAlbumsTracker, times(2)).markSyncCompleted(requestSuccess.getId());
        verify(mCloudCategoriesTracker, times(1)).markSyncCompleted(requestSuccess.getId());
    }

    @Test
    public void testCloudAlbumsAsCategory_enabled_skipsCloudAlbumsQuery() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());
        doReturn(true).when(mMockCategoriesState).isCloudAlbumsAsCategoryEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{CLOUD_ALBUM_ID, "Album 1", "cover1", 1000L, 5});
        SearchProvider.setAlbums(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            while (c.moveToNext()) {
                if (CLOUD_ALBUM_ID.equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    throw new AssertionError("Found unexpected album: cloud:album1");
                }
            }
        }
    }

    @Test
    public void testCloudAlbumsAsCategory_disabled_fetchesCloudAlbums() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(false).when(mMockCategoriesState).areCategoriesEnabled(any(), any());
        doReturn(false).when(mMockCategoriesState).isCloudAlbumsAsCategoryEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{CLOUD_ALBUM_ID, "Album 1", "cover1", 1000L, 5});
        SearchProvider.setAlbums(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            boolean found = false;
            while (c.moveToNext()) {
                if (CLOUD_ALBUM_ID.equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    found = true;
                }
            }
            assertWithMessage("Album should be found when fetching local data"
                    + " with cloud sync pending").that(found).isTrue();
        }
    }

    @Test
    public void testCategories_disabled_skipsCategoriesQuery() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController).getCloudProvider();
        doReturn(SearchProvider.AUTHORITY).when(mMockSyncController)
                .getCloudProviderOrDefault(any());
        doReturn(false).when(mMockCategoriesState).areCategoriesEnabled(any(), any());
        final String[] columns = new String[]{
                CloudMediaProviderContract.MediaCategoryColumns.ID,
                CloudMediaProviderContract.MediaCategoryColumns.DISPLAY_NAME,
                CloudMediaProviderContract.MediaCategoryColumns.MEDIA_CATEGORY_TYPE
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{"people", "People",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS});
        SearchProvider.setMediaCategories(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_CLOUD_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            while (c.moveToNext()) {
                if (!c.isNull(c.getColumnIndexOrThrow(PickerSQLConstants
                        .CategoriesTableColumns.CATEGORY_TYPE.getColumnName()))) {
                    throw new AssertionError("Found unexpected category");
                }
            }
        }
    }


    @Test
    public void testSyncAlbums_localProvider_injectsCameraAlbumIfMissing() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        // empty albums cursor
        final MatrixCursor cursor = new MatrixCursor(new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        });
        SearchProvider.setAlbums(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{LOCAL_PICKER_PROVIDER_AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER),
                        List.of())) {
            boolean foundCamera = false;
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_CAMERA.equals(
                        c.getString(c.getColumnIndexOrThrow(PickerSQLConstants
                                .MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    foundCamera = true;
                }
            }
            assertWithMessage("Empty camera album should be added even when no media items exist "
                    + "in camera")
                    .that(foundCamera).isTrue();
        }
    }

    @Test
    public void testSyncAlbums_localProvider_doesNotInjectDuplicateCameraAlbum() throws Exception {
        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{"Camera", "Camera", "cover1", 1000L, 5});
        SearchProvider.setAlbums(cursor);

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{LOCAL_PICKER_PROVIDER_AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER),
                        List.of())) {
            int cameraCount = 0;
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_CAMERA
                        .equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    cameraCount++;
                }
            }
            assertWithMessage("Empty camera album should not be added when actual one exists")
                    .that(cameraCount).isEqualTo(1);
        }
    }

    @Test
    public void testMergedAlbums_localOnlyEnabled_withCloudMediaInDb() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController).getCloudProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController)
                .getCloudProviderOrDefault(any());

        final Cursor localVideo = getLocalMediaCursor(LOCAL_VIDEO_ID_2, 1000L);
        assertAddMediaOperation(mFacade, LOCAL_PICKER_PROVIDER_AUTHORITY, localVideo, 1);
        final Cursor cloudVideo = getCloudMediaCursor(CLOUD_VIDEO_ID_2, null, 2000L);
        assertAddMediaOperation(mFacade, CLOUD_PROVIDER, cloudVideo, 1);

        // Allowed providers: ONLY LOCAL
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{LOCAL_PICKER_PROVIDER_AUTHORITY},
                        EXTRA_MIME_TYPES, VIDEO_MIME_TYPES)))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER),
                        List.of("video/*"))) {
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS.equals(
                        c.getString(c.getColumnIndexOrThrow(
                                PickerSQLConstants.MediaGroupResponseColumns
                                        .GROUP_ID.getColumnName())))) {
                    // Verify it has the local cover since it's the only one
                    assertWithMessage("Camera album cover should be the local video")
                            .that(Uri.parse(c.getString(c.getColumnIndexOrThrow(
                            PickerSQLConstants.MediaGroupResponseColumns.UNWRAPPED_COVER_URI
                            .getColumnName()))).getLastPathSegment()).isEqualTo(LOCAL_VIDEO_ID_2);

                }
            }
        }
    }



    @Test
    public void testVideosAlbum_notDisplayedWhenShouldNotDisplay() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController).getCloudProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController)
                .getCloudProviderOrDefault(any());

        // Mime types block video, so shouldDisplayVideosAlbum() = false
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{
                                                LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER},
                        EXTRA_MIME_TYPES, IMAGE_MIME_TYPES)))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(CLOUD_PROVIDER),
                        List.of("image/*"))) {
            boolean foundVideos = false;
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS.equals(
                        c.getString(c.getColumnIndexOrThrow(
                                PickerSQLConstants.MediaGroupResponseColumns
                                        .GROUP_ID.getColumnName())))) {
                    foundVideos = true;
                }
            }
            assertWithMessage("Merged videos album should not be created when image only filters "
                    + "are applied")
                    .that(foundVideos).isFalse();
        }
    }

    @Test
    public void testVideosAlbum_fallbackToEmptyWhenCloudEnabled() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController).getCloudProvider();
        doReturn(CLOUD_PROVIDER).when(mMockSyncController)
                .getCloudProviderOrDefault(any());

        // No videos inserted. cloud enabled.
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{
                                                LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER},
                        EXTRA_MIME_TYPES, VIDEO_MIME_TYPES))) // Allows videos
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER),
                        List.of("video/*"))) {
            boolean foundVideos = false;
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS.equals(
                        c.getString(c.getColumnIndexOrThrow(
                                PickerSQLConstants.MediaGroupResponseColumns
                                        .GROUP_ID.getColumnName())))) {
                    foundVideos = true;
                }
            }
            assertWithMessage("Videos album should always be displayed when cloud is enabled.")
                    .that(foundVideos).isTrue();
        }
    }

    @Test
    public void testFavoritesAlbum_fallbackToDefaultEmptyAlbum() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        doReturn(LOCAL_PICKER_PROVIDER_AUTHORITY).when(mMockSyncController).getLocalProvider();

        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{LOCAL_PICKER_PROVIDER_AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY),
                        List.of(LOCAL_PICKER_PROVIDER_AUTHORITY, CLOUD_PROVIDER),
                        List.of())) {
            boolean foundFavorites = false;
            boolean foundCamera = false;
            while (c.moveToNext()) {
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES.equals(
                        c.getString(c.getColumnIndexOrThrow(
                                PickerSQLConstants.MediaGroupResponseColumns
                                        .GROUP_ID.getColumnName())))) {
                    foundFavorites = true;
                }
                if (CloudMediaProviderContract.AlbumColumns.ALBUM_ID_CAMERA.equals(
                        c.getString(c.getColumnIndexOrThrow(
                                PickerSQLConstants.MediaGroupResponseColumns
                                        .GROUP_ID.getColumnName())))) {
                    foundCamera = true;
                }
            }
            assertWithMessage("Favorites album should always be displayed")
                    .that(foundFavorites).isTrue();
            assertWithMessage("Camera album should always be displayed").that(foundCamera).isTrue();
        }
    }

    @Test
    public void testSyncWithUnallowedProvider() throws Exception {
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY, "unallowed",
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{LOCAL_PICKER_PROVIDER_AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        // Validation fails in validateInputs
        assertWithMessage("Worker should fail to sync with unallowed provider")
                .that(workInfo.getState()).isEqualTo(WorkInfo.State.FAILED);
    }

    @Test
    public void testSyncWithInvalidSyncSource_gracefulFailure() throws Exception {
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, -1,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{LOCAL_PICKER_PROVIDER_AUTHORITY})))
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(request).getResult().get();

        final WorkInfo workInfo = workManager.getWorkInfoById(request.getId()).get();
        // Validation fails in validateInputs
        assertWithMessage("Worker should fail if input source is invalid")
                .that(workInfo.getState()).isEqualTo(WorkInfo.State.FAILED);
    }

    @Test
    public void testSync_mimeTypeFiltering_cachesSeparately() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cursorImg = new MatrixCursor(columns);
        cursorImg.addRow(new Object[]{"album_img", "Album Img", "cover1", 1000L, 5});
        SearchProvider.setAlbums(cursorImg);

        // Sync for images
        final OneTimeWorkRequest requestImg =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS, new String[]{SearchProvider.AUTHORITY},
                        EXTRA_MIME_TYPES, IMAGE_MIME_TYPES)))
                .build();
        WorkManager.getInstance(mContext).enqueue(requestImg).getResult().get();

        // Change provider data and sync for videos
        final MatrixCursor cursorVid = new MatrixCursor(columns);
        cursorVid.addRow(new Object[]{"album_vid", "Album Vid", "cover2", 1000L, 5});
        SearchProvider.setAlbums(cursorVid);

        final OneTimeWorkRequest requestVid =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS, new String[]{SearchProvider.AUTHORITY},
                        EXTRA_MIME_TYPES, VIDEO_MIME_TYPES)))
                .build();
        WorkManager.getInstance(mContext).enqueue(requestVid).getResult().get();

        // Both should exist independently in cache
        try (Cursor cImg = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                        mDatabase,
                        List.of(SearchProvider.AUTHORITY),
                        List.of(SearchProvider.AUTHORITY),
                        List.of("image/*"));
                Cursor cVid = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                        mDatabase,
                        List.of(SearchProvider.AUTHORITY),
                        List.of(SearchProvider.AUTHORITY),
                        List.of("video/*"))) {

            boolean foundImg = false;
            while (cImg.moveToNext()) {
                if ("album_img".equals(cImg.getString(cImg.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns
                                .GROUP_ID.getColumnName())))) {
                    foundImg = true;
                }
            }
            assertWithMessage("Image album should be cached separately").that(foundImg).isTrue();

            boolean foundVid = false;
            while (cVid.moveToNext()) {
                if ("album_vid".equals(cVid.getString(
                        cVid.getColumnIndexOrThrow(PickerSQLConstants.MediaGroupResponseColumns
                                .GROUP_ID.getColumnName())))) {
                    foundVid = true;
                }
            }
            assertWithMessage("Video album should be cached separately").that(foundVid).isTrue();
        }
    }

    @Test
    public void testSync_nullOrEmptyMimeTypes() throws Exception {
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.AlbumColumns.ID,
                CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COVER_ID,
                CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS,
                CloudMediaProviderContract.AlbumColumns.MEDIA_COUNT
        };
        final MatrixCursor cursor = new MatrixCursor(columns);
        cursor.addRow(new Object[]{"album_null", "Album Null", "cover1", 1000L, 5});
        SearchProvider.setAlbums(cursor);

        // Sync without Extra_MIME_TYPES
        final OneTimeWorkRequest request =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(Map.of(
                        SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY,
                        SYNC_WORKER_INPUT_AUTHORITY,
                                        SearchProvider.AUTHORITY,
                        SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                        new String[]{SearchProvider.AUTHORITY})))
                .build();
        WorkManager.getInstance(mContext).enqueue(request).getResult().get();

        try (Cursor c = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(SearchProvider.AUTHORITY), List.of(
                        PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY,
                        SearchProvider.AUTHORITY), List.of())) {
            boolean found = false;
            while (c.moveToNext()) {
                if ("album_null".equals(c.getString(c.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))) {
                    found = true;
                }
            }
            assertWithMessage("Album should be found when synced without a mime type filter")
                    .that(found).isTrue();
        }
    }

    @Test
    public void testSyncWorker_sortsMimeTypes() throws Exception {
        doReturn(LocalCategoryProvider.AUTHORITY).when(mMockSyncController).getLocalProvider();
        doReturn(true).when(mMockCategoriesState).areCategoriesEnabled(any(), any());

        final String[] columns = new String[]{
                CloudMediaProviderContract.MediaCategoryColumns.ID,
                CloudMediaProviderContract.MediaCategoryColumns.DISPLAY_NAME,
                CloudMediaProviderContract.MediaCategoryColumns.MEDIA_CATEGORY_TYPE
        };
        final MatrixCursor localCursor = new MatrixCursor(columns);
        localCursor.addRow(new Object[]{LOCAL_CATEGORY_ID, "Local Category",
                CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS});
        LocalCategoryProvider.setMediaCategories(localCursor);

        final OneTimeWorkRequest requestLocal =
                new OneTimeWorkRequest.Builder(CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data.Builder()
                        .putInt(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY)
                        .putString(SYNC_WORKER_INPUT_AUTHORITY, LocalCategoryProvider.AUTHORITY)
                        .putStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                                new String[]{LocalCategoryProvider.AUTHORITY})
                        .putStringArray(EXTRA_MIME_TYPES, new String[]{"video/*", "image/*"})
                        .build())
                .build();

        final WorkManager workManager = WorkManager.getInstance(mContext);
        workManager.enqueue(requestLocal).getResult().get();

        // Verify data exists in cache
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                List.of(LocalCategoryProvider.AUTHORITY),
                List.of(LocalCategoryProvider.AUTHORITY),
                List.of("video/*", "image/*"))) {
            assertWithMessage("Query cursor for cached categories and albums should not be null")
                    .that(cursor).isNotNull();
            assertWithMessage("Query cursor should contain cached category and album data")
                    .that(cursor.getCount()).isGreaterThan(0);
        }
    }

    @Test
    public void testOnStopped_cancelsAndMarksComplete() {
        final Map<String, Object> inputMap = new HashMap<>();
        inputMap.put(SYNC_WORKER_INPUT_SYNC_SOURCE, SYNC_LOCAL_ONLY);
        inputMap.put(SYNC_WORKER_INPUT_AUTHORITY, LocalCategoryProvider.AUTHORITY);
        inputMap.put(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS,
                new String[] { LocalCategoryProvider.AUTHORITY });
        inputMap.put(EXTRA_MIME_TYPES, IMAGE_MIME_TYPES);

        final CategoriesAndAlbumsSyncWorker worker =
                androidx.work.testing.TestListenableWorkerBuilder.from(
                        mContext, CategoriesAndAlbumsSyncWorker.class)
                .setInputData(new Data(inputMap))
                .build();

        worker.onStopped();

        // Verify that the local trackers are marked as complete
        verify(mLocalAlbumsTracker, times(1)).markSyncCompleted(worker.getId());
        verify(mLocalCategoriesTracker, times(1)).markSyncCompleted(worker.getId());
    }
}
