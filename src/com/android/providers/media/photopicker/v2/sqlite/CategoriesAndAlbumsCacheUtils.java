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

import static com.android.providers.media.photopicker.v2.sqlite.MediaGroupCursorUtils.enrichWithThumbnails;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.database.sqlite.SQLiteException;
import android.util.Log;

import androidx.annotation.NonNull;

import com.android.providers.media.photopicker.util.MimeFilterUtils;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.MediaGroupResponseColumns;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * Utility class to manage read, write, and clear database operations for the photopicker's
 * categories and albums tables cache.
 */
public class CategoriesAndAlbumsCacheUtils {
    private static final String TAG = "CategoriesAndAlbumsCacheUtils";

    // Utility class, do not instantiate
    private CategoriesAndAlbumsCacheUtils() {}


    /**
     * Queries the cache for categories and albums from the given lists of authorities
     * matching the specified mime types.
     *
     * @param database The writable or readable database.
     * @param categoriesAuthorities The list of provider authorities to query categories from.
     * @param albumsAuthorities The list of provider authorities to query albums from.
     * @param mimeTypes The list of MIME type filters applied to the query.
     * @return A cursor containing the merged categories and albums results in the order they should
     *         be displayed on the UI.
     * @throws IllegalArgumentException If both categoriesAuthorities and albumsAuthorities lists
     *                                  are empty.
     * @throws SQLiteException If a database error occurs during the query.
     */
    public static Cursor queryCategoriesAndAlbums(
            @NonNull SQLiteDatabase database,
            @NonNull List<String> categoriesAuthorities,
            @NonNull List<String> albumsAuthorities,
            @NonNull List<String> mimeTypes) {
        if (categoriesAuthorities.isEmpty() && albumsAuthorities.isEmpty()) {
            throw new IllegalArgumentException("Authorities lists cannot both be empty");
        }

        String mimeTypeFilterStr = MimeFilterUtils.getMimeTypeFilterString(mimeTypes);

        List<String> bindArgs = new ArrayList<>();
        StringBuilder unionQueryBuilder = new StringBuilder();

        if (!categoriesAuthorities.isEmpty()) {
            unionQueryBuilder.append(
                    getCategoriesQuery(database, categoriesAuthorities, mimeTypeFilterStr,
                            bindArgs));
        }

        if (!albumsAuthorities.isEmpty()) {
            if (unionQueryBuilder.length() > 0) {
                unionQueryBuilder.append(" UNION ALL ");
            }
            unionQueryBuilder.append(
                    getAlbumsQuery(database, albumsAuthorities, mimeTypeFilterStr, bindArgs));
        }

        SelectSQLiteQueryBuilder builder = new SelectSQLiteQueryBuilder(database)
                .setTables("(" + unionQueryBuilder.toString() + ")")
                .setProjection(PickerSQLConstants.CATEGORIES_AND_ALBUMS_INTERNAL_PROJECTION)
                .setSortOrder(PickerSQLConstants.PREDEFINED_SORT_ORDER_COLUMN
                        + " ASC, "
                        + PickerSQLConstants.AlbumsTableColumns.DATE_TAKEN_MS.getColumnName()
                        + " DESC, "
                        + MediaGroupResponseColumns.PICKER_ID.getColumnName()
                        + " ASC");

        final Cursor databaseResponse =
                database.rawQuery(builder.buildQuery(), bindArgs.toArray(new String[0]));

        return enrichWithThumbnails(databaseResponse);
    }

    private static String getCategoriesQuery(
            @NonNull SQLiteDatabase database,
            @NonNull List<String> authorities,
            @NonNull String mimeTypeFilterStr,
            @NonNull List<String> bindArgs) {
        final String authorityTableColumn = PickerSQLConstants.CategoriesTableColumns
                .AUTHORITY.getColumnName();

        SelectSQLiteQueryBuilder builder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.CATEGORIES.name())
                .setProjection(
                        PickerSQLConstants.getCategoriesCacheInternalProjection());
        builder.appendWhereStandalone(authorityTableColumn + " IN ("
                + getPlaceholders(authorities.size()) + ")");
        bindArgs.addAll(authorities);
        builder.appendWhereStandalone(
                PickerSQLConstants.CategoriesTableColumns.MIME_TYPE_FILTER.getColumnName()
                + " = ?");
        bindArgs.add(mimeTypeFilterStr);
        return builder.buildQuery();
    }

    private static String getAlbumsQuery(
            @NonNull SQLiteDatabase database,
            @NonNull List<String> authorities,
            @NonNull String mimeTypeFilterStr,
            @NonNull List<String> bindArgs) {
        final String authorityTableColumn = PickerSQLConstants.AlbumsTableColumns
                .AUTHORITY.getColumnName();

        SelectSQLiteQueryBuilder builder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.ALBUMS.name())
                .setProjection(
                        PickerSQLConstants.getAlbumsCacheInternalProjection());
        builder.appendWhereStandalone(authorityTableColumn + " IN ("
                + getPlaceholders(authorities.size()) + ")");
        bindArgs.addAll(authorities);
        builder.appendWhereStandalone(
                PickerSQLConstants.AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName() + " = ?");
        bindArgs.add(mimeTypeFilterStr);
        return builder.buildQuery();
    }

    /**
     * Caches the list of categories for the given provider authority and mime types.
     * Deletes any existing cached categories for the provider and mime types before writing.
     *
     * @param database The database.
     * @param authority The provider authority.
     * @param mimeTypes The list of MIME types.
     * @param categories The list of categories to cache.
     * @throws SQLiteException If a database error occurs.
     */
    /**
     * Inserts the list of categories into the cache.
     *
     * @param database The database.
     * @param categories The list of categories to insert.
     * @throws SQLiteException If a database error occurs.
     */
    public static void insertCategories(
            @NonNull SQLiteDatabase database,
            @NonNull List<ContentValues> categories) {
        if (categories.isEmpty()) {
            Log.d(TAG, "No categories to cache in database.");
            return;
        }

        database.beginTransaction();
        try {
            int insertedCount = 0;
            for (ContentValues values : categories) {
                long rowId = database.insertWithOnConflict(
                        PickerSQLConstants.Table.CATEGORIES.name(),
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE);
                if (rowId != -1) {
                    insertedCount++;
                } else {
                    Log.w(TAG, "Failed to insert category: " + values);
                }
            }
            database.setTransactionSuccessful();
            Log.d(TAG, "Committed " + insertedCount + " categories to cache.");
        } finally {
            database.endTransaction();
        }
    }

    /**
     * Inserts the list of albums into the cache.
     *
     * @param database The database.
     * @param albums The list of albums to insert.
     * @throws SQLiteException If a database error occurs.
     */
    public static void insertAlbums(
            @NonNull SQLiteDatabase database,
            @NonNull List<ContentValues> albums) {
        if (albums.isEmpty()) {
            Log.d(TAG, "No albums to cache in database.");
            return;
        }

        database.beginTransaction();
        try {
            int insertedCount = 0;
            for (ContentValues values : albums) {
                long rowId = database.insertWithOnConflict(
                        PickerSQLConstants.Table.ALBUMS.name(),
                        null,
                        values,
                        SQLiteDatabase.CONFLICT_REPLACE);
                if (rowId != -1) {
                    insertedCount++;
                } else {
                    Log.w(TAG, "Failed to insert album: " + values);
                }
            }
            database.setTransactionSuccessful();
            Log.d(TAG, "Committed " + insertedCount + " albums to cache.");
        } finally {
            database.endTransaction();
        }
    }

    /**
     * Wipes the categories cache for a specific authority and mime types.
     */
    public static void clearCategoriesCache(
            @NonNull SQLiteDatabase database,
            @NonNull String authority,
            @NonNull List<String> mimeTypes) {
        String mimeTypeFilterStr = MimeFilterUtils.getMimeTypeFilterString(mimeTypes);
        database.delete(
                PickerSQLConstants.Table.CATEGORIES.name(),
                PickerSQLConstants.CategoriesTableColumns.AUTHORITY.getColumnName() + " = ? AND "
                        + PickerSQLConstants.CategoriesTableColumns.MIME_TYPE_FILTER.getColumnName()
                        + " = ?",
                new String[]{authority, mimeTypeFilterStr});
    }

    /**
     * Wipes the albums cache for a specific authority and mime types.
     */
    public static void clearAlbumsCache(
            @NonNull SQLiteDatabase database,
            @NonNull String authority,
            @NonNull List<String> mimeTypes) {
        String mimeTypeFilterStr = MimeFilterUtils.getMimeTypeFilterString(mimeTypes);
        database.delete(
                PickerSQLConstants.Table.ALBUMS.name(),
                PickerSQLConstants.AlbumsTableColumns.AUTHORITY.getColumnName() + " = ? AND "
                        + PickerSQLConstants.AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName()
                        + " = ?",
                new String[]{authority, mimeTypeFilterStr});
    }

    /**
     * Wipes the entire categories and albums cache.
     *
     * @param database The database.
     * @throws SQLiteException If a database error occurs.
     */
    public static void clearCache(@NonNull SQLiteDatabase database) {
        database.beginTransaction();
        try {
            int deletedCategories = database.delete(
                    PickerSQLConstants.Table.CATEGORIES.name(), null, null);
            int deletedAlbums = database.delete(
                    PickerSQLConstants.Table.ALBUMS.name(), null, null);
            database.setTransactionSuccessful();
            Log.d(TAG, "Cleared cache: deleted " + deletedCategories + " categories and "
                    + deletedAlbums + " albums.");
        } finally {
            database.endTransaction();
        }
    }

    @NonNull
    private static String getPlaceholders(int count) {
        return String.join(",", Collections.nCopies(count, "?"));
    }

}
