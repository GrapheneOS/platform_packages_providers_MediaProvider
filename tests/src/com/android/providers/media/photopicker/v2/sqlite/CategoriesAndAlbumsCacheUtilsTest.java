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

package com.android.providers.media.photopicker.v2.sqlite;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assert.assertThrows;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;

import androidx.test.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.media.IsolatedContext;
import com.android.providers.media.photopicker.data.PickerDatabaseHelper;
import com.android.providers.media.photopicker.util.MimeFilterUtils;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.Collections;
import java.util.List;

@RunWith(AndroidJUnit4.class)
public class CategoriesAndAlbumsCacheUtilsTest {
    private static final String TAG = "CategoriesAndAlbumsCacheUtilsTest";
    private static final String TEST_PICKER_DB = "test_categories_albums_cache";

    private static final String AUTHORITY_1 = "authority_1";
    private static final String AUTHORITY_2 = "authority_2";

    private static final List<String> MIME_TYPE_FILTER_ALL =
            Arrays.asList("image/*", "video/*");
    private static final List<String> MIME_TYPE_FILTER_IMAGES =
            Collections.singletonList("image/*");

    private Context mIsolatedContext;
    private PickerDatabaseHelper mHelper;
    private SQLiteDatabase mDatabase;
    private int mUserId;

    @Before
    public void setUp() {
        final Context context = InstrumentationRegistry.getTargetContext();
        mIsolatedContext = new IsolatedContext(context, TAG, /*asFuseThread*/ false);
        mHelper = new PickerDatabaseHelper(mIsolatedContext, TEST_PICKER_DB,
                PickerDatabaseHelper.VERSION_LATEST);
        mDatabase = mHelper.getWritableDatabase();
        mUserId = mIsolatedContext.getUserId();
        // Ensure cache is clean before every test
        CategoriesAndAlbumsCacheUtils.clearCache(mDatabase);
    }

    @After
    public void tearDown() {
        mHelper.close();
    }

    @Test
    public void testQueryWithEmptyAuthoritiesThrowsException() {
        assertThrows(IllegalArgumentException.class, () ->
                CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                        mDatabase, Collections.emptyList(), Collections.emptyList(),
                        MIME_TYPE_FILTER_ALL));
    }

    @Test
    public void testQueryWithEmptyCategoriesAuthoritiesReturnsAlbumsOnly() {
        ContentValues album = createAlbumCV("album_1", "Album 1", 1000L,
                "cover_1", 5, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 2);
        CategoriesAndAlbumsCacheUtils.insertAlbums(mDatabase, Arrays.asList(album));

        // categoriesAuthorities is empty, albumsAuthorities is non-empty
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.emptyList(), Collections.singletonList(AUTHORITY_1),
                MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(1);
            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP.getColumnName())))
                    .isEqualTo("ALBUM");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))
                    .isEqualTo("album_1");
        }
    }

    @Test
    public void testQueryWithEmptyAlbumsAuthoritiesReturnsCategoriesOnly() {
        ContentValues category = createCategoryCV("cat_1", "Category 1", "IMAGE",
                "cover_1", "cover_2", null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);
        CategoriesAndAlbumsCacheUtils.insertCategories(mDatabase, Arrays.asList(category));

        // categoriesAuthorities is non-empty, albumsAuthorities is empty
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1), Collections.emptyList(),
                MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(1);
            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP.getColumnName())))
                    .isEqualTo("CATEGORY");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID.getColumnName())))
                    .isEqualTo("cat_1");
        }
    }

    @Test
    public void testCacheAndQueryCategories() {
        ContentValues category1 = createCategoryCV("cat_1", "Category 1", "IMAGE",
                "cover_1", "cover_2", null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);
        ContentValues category2 = createCategoryCV("cat_2", "Category 2", "VIDEO",
                "cover_3", null, null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 2);

        // Cache categories
        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Arrays.asList(category1, category2));

        // Query cache
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(2);

            // Verify content and sorting (by predefined_sort_order ASC)
            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP
                            .getColumnName())))
                    .isEqualTo("CATEGORY");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("cat_1");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Category 1");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.UNWRAPPED_COVER_URI
                            .getColumnName())))
                    .isEqualTo("content://" + mUserId + "@authority_1/media/cover_1");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_1
                            .getColumnName())))
                    .isEqualTo("content://" + mUserId + "@authority_1/media/cover_2");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.AUTHORITY
                            .getColumnName())))
                    .isEqualTo(AUTHORITY_1);
            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("cat_2");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Category 2");
        }
    }

    @Test
    public void testCacheAndQueryAlbums() {
        // Both have predefined_sort_order = 3. album1 has newer date_taken_ms (2000L)
        // than album2 (1000L).
        ContentValues album1 = createAlbumCV("album_1", "Album 1 (Newer)", 2000L,
                "cover_a", 10, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 3);
        ContentValues album2 = createAlbumCV("album_2", "Album 2 (Older)", 1000L,
                "cover_b", 5, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 3);

        // Cache albums
        CategoriesAndAlbumsCacheUtils.insertAlbums(
                mDatabase, Arrays.asList(album1, album2));

        // Query cache - sort order is: predefined_sort_order ASC, date_taken_ms DESC, group_id ASC
        // Expected order: album1 (newer) then album2 (older)
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(2);

            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP
                            .getColumnName())))
                    .isEqualTo("ALBUM");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("album_1");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Album 1 (Newer)");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.UNWRAPPED_COVER_URI
                            .getColumnName())))
                    .isEqualTo("content://" + mUserId + "@authority_1/media/cover_a");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.AUTHORITY
                            .getColumnName())))
                    .isEqualTo(AUTHORITY_1);
            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("album_2");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Album 2 (Older)");

        }
    }

    @Test
    public void testQueryMergedCategoriesAndAlbums() {
        ContentValues category = createCategoryCV("cat_1", "Category 1", "IMAGE",
                "cover_c", null, null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 2);
        ContentValues album = createAlbumCV("album_1", "Album 1", 1000L,
                "cover_a", 10, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);

        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category));
        CategoriesAndAlbumsCacheUtils.insertAlbums(
                mDatabase, Collections.singletonList(album));

        // Query cache - expected order: album (predefined_sort_order 1)
        // then category (predefined_sort_order 2)
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(2);

            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP
                            .getColumnName())))
                    .isEqualTo("ALBUM");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("album_1");

            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP
                            .getColumnName())))
                    .isEqualTo("CATEGORY");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("cat_1");
        }
    }

    @Test
    public void testCachePartitionByMimeTypesAndAuthorities() {
        ContentValues category1 = createCategoryCV("cat_1", "Category 1 Images",
                "IMAGE", "cover_a", null, null, null, AUTHORITY_1,
                MIME_TYPE_FILTER_IMAGES, /* predefinedSortOrder= */ 1);
        ContentValues category2 = createCategoryCV("cat_1", "Category 1 All",
                "IMAGE", "cover_b", null, null, null, AUTHORITY_1,
                MIME_TYPE_FILTER_ALL, /* predefinedSortOrder= */ 1);
        ContentValues category3 = createCategoryCV("cat_1", "Category 1 Auth 2",
                "IMAGE", "cover_c", null, null, null, AUTHORITY_2,
                MIME_TYPE_FILTER_ALL, /* predefinedSortOrder= */ 1);

        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category1));
        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category2));
        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category3));

        // Query AUTHORITY_1 + MIME_TYPE_FILTER_ALL -> should only return category2
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(1);
            assertThat(cursor.moveToFirst()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Category 1 All");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.AUTHORITY
                            .getColumnName())))
                    .isEqualTo(AUTHORITY_1);
        }

        // Query AUTHORITY_1 + MIME_TYPE_FILTER_IMAGES -> should only return category1
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_IMAGES)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(1);
            assertThat(cursor.moveToFirst()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Category 1 Images");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.AUTHORITY
                            .getColumnName())))
                    .isEqualTo(AUTHORITY_1);
        }

        // Query AUTHORITY_2 + MIME_TYPE_FILTER_ALL -> should only return category3
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_2),
                Collections.singletonList(AUTHORITY_2), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(1);
            assertThat(cursor.moveToFirst()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Category 1 Auth 2");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.AUTHORITY
                            .getColumnName())))
                    .isEqualTo(AUTHORITY_2);
        }

        // Query BOTH authorities + MIME_TYPE_FILTER_ALL -> should return category2 and category3
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Arrays.asList(AUTHORITY_1, AUTHORITY_2),
                Arrays.asList(AUTHORITY_1, AUTHORITY_2), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            assertThat(cursor.getCount()).isEqualTo(2);
        }
    }

    @Test
    public void testClearCache() {
        ContentValues category = createCategoryCV("cat_1", "Category 1", "IMAGE",
                "cover_1", null, null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);
        ContentValues album = createAlbumCV("album_1", "Album 1", 1000L,
                "cover_a", 10, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);

        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category));
        CategoriesAndAlbumsCacheUtils.insertAlbums(
                mDatabase, Collections.singletonList(album));

        // Ensure cached
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor.getCount()).isEqualTo(2);
        }

        // Clear cache
        CategoriesAndAlbumsCacheUtils.clearCache(mDatabase);

        // Ensure empty
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor.getCount()).isEqualTo(0);
        }
    }

    @Test
    public void testOverwriteOnCacheInsert() {
        ContentValues categoryV1 = createCategoryCV("cat_1", "Category 1 First", "IMAGE",
                "cover_1", null, null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);
        ContentValues categoryV2 = createCategoryCV("cat_1",
                "Category 1 Overwritten", "IMAGE", "cover_2", null, null, null,
                AUTHORITY_1, MIME_TYPE_FILTER_ALL, /* predefinedSortOrder= */ 1);

        // Insert first version
        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(categoryV1));

        // Insert second version (overwrites categoryV1 because of delete-before-insert and
        // primary/unique key)
        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(categoryV2));

        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase, Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_1), MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor.getCount()).isEqualTo(1);
            assertThat(cursor.moveToFirst()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.DISPLAY_NAME
                            .getColumnName())))
                    .isEqualTo("Category 1 Overwritten");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.UNWRAPPED_COVER_URI
                            .getColumnName())))
                    .isEqualTo("content://" + mUserId + "@authority_1/media/cover_2");
        }
    }

    @Test
    public void testQueryDistinctCategoriesAndAlbumsAuthorities() {
        ContentValues category1 = createCategoryCV("cat_1", "Category 1", "IMAGE",
                "cover_1", null, null, null, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 1);
        ContentValues category2 = createCategoryCV("cat_2", "Category 2", "IMAGE",
                "cover_2", null, null, null, AUTHORITY_2, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 2);
        ContentValues album1 = createAlbumCV("album_1", "Album 1", 1000L,
                "cover_a", 10, AUTHORITY_1, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 3);
        ContentValues album2 = createAlbumCV("album_2", "Album 2", 1000L,
                "cover_b", 5, AUTHORITY_2, MIME_TYPE_FILTER_ALL,
                /* predefinedSortOrder= */ 4);

        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category1));
        CategoriesAndAlbumsCacheUtils.insertCategories(
                mDatabase, Collections.singletonList(category2));
        CategoriesAndAlbumsCacheUtils.insertAlbums(
                mDatabase, Collections.singletonList(album1));
        CategoriesAndAlbumsCacheUtils.insertAlbums(
                mDatabase, Collections.singletonList(album2));

        // Query only category from AUTHORITY_1 and albums from AUTHORITY_2
        try (Cursor cursor = CategoriesAndAlbumsCacheUtils.queryCategoriesAndAlbums(
                mDatabase,
                Collections.singletonList(AUTHORITY_1),
                Collections.singletonList(AUTHORITY_2),
                MIME_TYPE_FILTER_ALL)) {
            assertThat(cursor).isNotNull();
            // Should contain: cat_1 (AUTHORITY_1) and album_2 (AUTHORITY_2)
            assertThat(cursor.getCount()).isEqualTo(2);

            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP
                            .getColumnName())))
                    .isEqualTo("CATEGORY");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("cat_1");

            assertThat(cursor.moveToNext()).isTrue();
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.MEDIA_GROUP
                            .getColumnName())))
                    .isEqualTo("ALBUM");
            assertThat(cursor.getString(cursor.getColumnIndex(
                    PickerSQLConstants.MediaGroupResponseColumns.GROUP_ID
                            .getColumnName())))
                    .isEqualTo("album_2");
        }
    }

    private static ContentValues createCategoryCV(
            String categoryId,
            String displayName,
            String categoryType,
            String coverId1,
            String coverId2,
            String coverId3,
            String coverId4,
            String authority,
            List<String> mimeTypes,
            int predefinedSortOrder) {
        ContentValues values = new ContentValues();
        values.put(PickerSQLConstants.CategoriesTableColumns.CATEGORY_ID.getColumnName(),
                categoryId);
        values.put(PickerSQLConstants.CategoriesTableColumns.DISPLAY_NAME.getColumnName(),
                displayName);
        values.put(PickerSQLConstants.CategoriesTableColumns.CATEGORY_TYPE.getColumnName(),
                categoryType);
        values.put(PickerSQLConstants.CategoriesTableColumns.COVER_ID1.getColumnName(),
                coverId1);
        values.put(PickerSQLConstants.CategoriesTableColumns.COVER_ID2.getColumnName(),
                coverId2);
        values.put(PickerSQLConstants.CategoriesTableColumns.COVER_ID3.getColumnName(),
                coverId3);
        values.put(PickerSQLConstants.CategoriesTableColumns.COVER_ID4.getColumnName(),
                coverId4);
        values.put(PickerSQLConstants.CategoriesTableColumns.AUTHORITY.getColumnName(),
                authority);
        values.put(PickerSQLConstants.CategoriesTableColumns.MIME_TYPE_FILTER
                        .getColumnName(),
                MimeFilterUtils.getMimeTypeFilterString(mimeTypes));
        values.put(PickerSQLConstants.CategoriesTableColumns.PREDEFINED_SORT_ORDER
                        .getColumnName(),
                predefinedSortOrder);
        return values;
    }

    private static ContentValues createAlbumCV(
            String albumId,
            String displayName,
            long dateTakenMs,
            String coverId,
            int mediaCount,
            String authority,
            List<String> mimeTypes,
            int predefinedSortOrder) {
        ContentValues values = new ContentValues();
        values.put(PickerSQLConstants.AlbumsTableColumns.ALBUM_ID.getColumnName(), albumId);
        values.put(PickerSQLConstants.AlbumsTableColumns.DISPLAY_NAME.getColumnName(),
                displayName);
        values.put(PickerSQLConstants.AlbumsTableColumns.DATE_TAKEN_MS.getColumnName(),
                dateTakenMs);
        values.put(PickerSQLConstants.AlbumsTableColumns.COVER_ID.getColumnName(), coverId);
        values.put(PickerSQLConstants.AlbumsTableColumns.MEDIA_COUNT.getColumnName(), mediaCount);
        values.put(PickerSQLConstants.AlbumsTableColumns.AUTHORITY.getColumnName(), authority);
        values.put(PickerSQLConstants.AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName(),
                MimeFilterUtils.getMimeTypeFilterString(mimeTypes));
        values.put(PickerSQLConstants.AlbumsTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                predefinedSortOrder);
        return values;
    }
}
