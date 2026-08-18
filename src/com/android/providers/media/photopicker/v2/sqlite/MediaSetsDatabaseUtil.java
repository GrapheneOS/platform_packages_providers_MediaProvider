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

import static android.database.sqlite.SQLiteDatabase.CONFLICT_IGNORE;

import static java.util.Objects.requireNonNull;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.SQLException;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.provider.CloudMediaProviderContract;
import android.util.Log;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.modules.utils.build.SdkLevel;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.photopicker.util.MimeFilterUtils;
import com.android.providers.media.photopicker.v2.model.MediaSetsQuery;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Utility class which holds functionality for inserting and querying media set data
 */
public class MediaSetsDatabaseUtil {

    private static final String TAG = "MediaSetsDatabaseUtil";

    /**
     * Inserts metadata about a media set into the media sets table. Insertions that violate the
     * schema constraints are ignored and not inserted.
     * @param database The database to insert into
     * @param mediaSetMetadataCursor Cursor received from CMP which holds the metadata of the media
     *                               sets
     * @param categoryId Id of the category to which the media set belongs
     * @param authority Authority of the media set
     * @param mimeTypes Mime type filters for the provided query
     * @return the number rows inserted
     */
    public static int cacheMediaSets(
            @NonNull SQLiteDatabase database, @NonNull Cursor mediaSetMetadataCursor,
            @NonNull String categoryId, @NonNull String authority,
            @Nullable List<String> mimeTypes) {

        requireNonNull(database);
        requireNonNull(mediaSetMetadataCursor);
        requireNonNull(categoryId);
        requireNonNull(authority);

        String mimeTypesAsString = MimeFilterUtils.getMimeTypeFilterString(mimeTypes);
        List<ContentValues> insertValues = getMediaSetContentValues(
                mediaSetMetadataCursor, categoryId, authority, mimeTypesAsString);

        if (insertValues.isEmpty()) {
            Log.e(TAG, "Cursor received from CMP is empty, nothing to cache.");
            return 0;
        }

        try {

            database.beginTransaction();
            int numberOfMediaSetsInserted = 0;

            for (ContentValues contentValue: insertValues) {
                try {
                    final long insertResult = database.insertWithOnConflict(
                            /* tableName */ PickerSQLConstants.Table.MEDIA_SETS.name(),
                            /* nullColumnHack */ null,
                            contentValue,
                            CONFLICT_IGNORE
                    );

                    if (insertResult == -1) {
                        Log.d(TAG, "Could not save MediaSet data due to a conflict constraint");
                    } else {
                        numberOfMediaSetsInserted++;
                    }

                } catch (SQLException e) {
                    Log.e(TAG, "Could not insert media set row into the media sets table "
                            + contentValue, e);
                }
            }
            // Mark transaction as successful so that it gets committed after it ends.
            if (database.inTransaction()) {
                database.setTransactionSuccessful();
            }

            return numberOfMediaSetsInserted;
        } catch (RuntimeException e) {
            throw new RuntimeException("Couldn't insert values into the database ",  e);
        } finally {
            // Mark transaction as ended. The inserted items will either be committed if the
            // transaction has been set as successful, or roll-backed otherwise.
            if (database.inTransaction()) {
                database.endTransaction();
            }
        }
    }

    /**
     * Returns mediaSetId corresponding to the given mediaSetPickerId
     * @param database Database to read from
     * @param mediaSetPickerId Unique pickerDB id
     * @return mediaSetId and mimeTypes for the given mediaSetPickerId wrapped in a Pair object
     */
    @NonNull
    public static Pair<String, String[]> getMediaSetIdAndMimeType(
            @NonNull SQLiteDatabase database,
            @NonNull Long mediaSetPickerId) {
        requireNonNull(database);
        requireNonNull(mediaSetPickerId);

        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.MEDIA_SETS.name())
                .setProjection(List.of(
                        PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_ID.getColumnName(),
                        PickerSQLConstants.MediaSetsTableColumns.MIME_TYPE_FILTER.getColumnName()
                ));
        queryBuilder.appendWhereStandalone(String.format(
                Locale.ROOT,
                "%s = ?",
                PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
        ), mediaSetPickerId);
        try (Cursor cursor = database.rawQuery(
                queryBuilder.buildQuery(), queryBuilder.getSelectionArgs())) {
            String mediaSetId = "";
            String mimeTypes = "";
            if (cursor.moveToFirst()) {
                mediaSetId = cursor.getString(cursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_ID.getColumnName()));
                mimeTypes = cursor.getString(cursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaSetsTableColumns.MIME_TYPE_FILTER.getColumnName()));
                List<String> mimeTypesList = MimeFilterUtils.getMimeTypesAsList(mimeTypes);
                String[] mimeTypesArray = mimeTypesList != null
                        ? mimeTypesList.toArray(new String[0]) : null;
                return new Pair<>(mediaSetId, mimeTypesArray);
            } else {
                throw new IllegalArgumentException(
                        "No entry found in the database corresponding to "
                                + " the given mediaSetPickerId " + mediaSetPickerId
                                + ". Cannot fetch mediaSetId and mimeTypes.");
            }
        }
    }

    /**
     * Fetches the metadata of all the media sets under the given category
     * @param database The database to query on
     * @param mediaSetsQuery The MediaSetsQuery object containing all the query parameters
     * @return Cursor containing metadata of the media sets under the given category limited by the
     * page size sent in the query.
     */
    @NonNull
    public static Cursor getMediaSetsForCategory(
            @NonNull SQLiteDatabase database, @NonNull MediaSetsQuery mediaSetsQuery) {
        requireNonNull(database);
        requireNonNull(mediaSetsQuery);

        try {
            if (Flags.photopickerLatencyImprovementsPhaseOne() && SdkLevel.isAtLeastV()) {
                database.beginTransactionReadOnly();
            } else {
                database.beginTransactionNonExclusive();
            }

            // Get the media sets metadata for the current page
            final ParameterizedQuery pageQuery =
                    getMediaSetsPageQuery(mediaSetsQuery, database);
            Cursor pageData = database.rawQuery(pageQuery.getSql(), pageQuery.getSelectionArgs());

            Bundle extras = new Bundle();

            // Get the paging data for the next page
            final ParameterizedQuery nextPageKeyQuery =
                    getMediaSetsNextPageKeyQuery(mediaSetsQuery, database);
            if (nextPageKeyQuery != null && nextPageKeyQuery.getSql() != null) {
                try (Cursor nextPageKeyCursor = database.rawQuery(
                        nextPageKeyQuery.getSql(),
                        nextPageKeyQuery.getSelectionArgs()
                )) {
                    addNextPageKey(extras, nextPageKeyCursor);
                }
            }

            // Get the paging data for the prev page
            final ParameterizedQuery prevPageQuery =
                    getMediaSetsPrevPageKeyQuery(mediaSetsQuery, database);
            if (prevPageQuery != null && prevPageQuery.getSql() != null) {
                try (Cursor prevPageKeyCursor = database.rawQuery(
                        prevPageQuery.getSql(),
                        prevPageQuery.getSelectionArgs()
                )) {
                    addPrevPageKey(extras, prevPageKeyCursor);
                }
            }

            if (database.inTransaction()) {
                database.setTransactionSuccessful();
            }
            pageData.setExtras(extras);
            return pageData;
        } catch (Exception e) {
            throw new RuntimeException("Could not fetch media sets", e);
        } finally {
            if (database.inTransaction()) {
                database.endTransaction();
            }
        }
    }

    /**
     * Returns the query to fetch media sets metadata for the currently requested page
     */
    @NonNull
    private static ParameterizedQuery getMediaSetsPageQuery(
            @NonNull MediaSetsQuery query, @NonNull SQLiteDatabase database) {

        requireNonNull(database);
        requireNonNull(query);

        final String categoryId = query.getParentCategoryId();
        final String authority = query.getParentCategoryAuthority();
        final List<String> mimeTypes;
        if (query.getMimeTypes() != null) {
            mimeTypes = query.getMimeTypes();
        } else {
            mimeTypes = null;
        }
        requireNonNull(categoryId);
        requireNonNull(authority);

        final long pickerId = query.getPickerId();
        final int pageSize = query.getPageSize();

        final List<String> projection = List.of(
                PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName(),
                PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_AUTHORITY.getColumnName(),
                PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_ID.getColumnName(),
                PickerSQLConstants.MediaSetsTableColumns.DISPLAY_NAME.getColumnName(),
                PickerSQLConstants.MediaSetsTableColumns.COVER_ID.getColumnName()
        );

        final SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.MEDIA_SETS.name())
                .setProjection(projection)
                .setSortOrder(String.format(
                        Locale.ROOT,
                        "%s ASC",
                        PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
                ))
                .setLimit(pageSize);

        query.addCommonMediaSetsWhereClauses(queryBuilder, query);


        if (pickerId != Long.MIN_VALUE) {
            query.addPickerIdWhereClause(queryBuilder, query, /*isSortOrderAsc*/ false);
        }

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }


    /**
     * Returns the query to fetch paging params for the next page of media sets
     */
    @Nullable
    static ParameterizedQuery getMediaSetsNextPageKeyQuery(
            @NonNull MediaSetsQuery query, @NonNull SQLiteDatabase database) {
        if (query.getPageSize() == Integer.MAX_VALUE) {
            return null;
        }
        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.MEDIA_SETS.name())
                .setProjection(List.of(
                        PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
                ))
                .setSortOrder(
                        String.format(
                                Locale.ROOT,
                                "%s ASC",
                                PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
                        )
                )
                .setLimit(1)
                .setOffset(query.getPageSize());

        query.addCommonMediaSetsWhereClauses(queryBuilder, query);


        // Items after the next page key
        query.addPickerIdWhereClause(queryBuilder, query, /*isSortOrderAsc*/ false);

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    private static void addNextPageKey(
            @NonNull Bundle extraArgs, @NonNull Cursor nextPageKeyCursor) {
        if (nextPageKeyCursor.moveToFirst()) {
            final int pickerIdColumnIndex = nextPageKeyCursor.getColumnIndex(
                    PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
            );

            if (pickerIdColumnIndex >= 0) {
                extraArgs.putLong(PickerSQLConstants.MediaResponseExtras.NEXT_PAGE_ID.getKey(),
                        nextPageKeyCursor.getLong(pickerIdColumnIndex)
                );
            }
        }
    }

    /**
     * Returns the query to fetch paging params for the previous page of media sets
     */
    @Nullable
    private static ParameterizedQuery getMediaSetsPrevPageKeyQuery(
            @NonNull MediaSetsQuery query, @NonNull SQLiteDatabase database) {
        if (query.getPageSize() == Integer.MAX_VALUE) {
            return null;
        }
        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.MEDIA_SETS.name())
                .setProjection(List.of(
                        PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
                ))
                .setSortOrder(
                        String.format(
                                Locale.ROOT,
                                "%s DESC",
                                PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
                        )
                )
                .setLimit(query.getPageSize());

        query.addCommonMediaSetsWhereClauses(queryBuilder, query);


        // Items before the current page key
        query.addPickerIdWhereClause(queryBuilder, query, /*isSortOrderAsc*/ true);

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    private static void addPrevPageKey(
            @NonNull Bundle extraArgs, @NonNull Cursor prevPageKeyCursor) {
        if (prevPageKeyCursor.moveToLast()) {
            final int pickerIdColumnIndex = prevPageKeyCursor.getColumnIndex(
                    PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
            );

            if (pickerIdColumnIndex >= 0) {
                extraArgs.putLong(PickerSQLConstants.MediaResponseExtras.PREV_PAGE_ID.getKey(),
                        prevPageKeyCursor.getLong(pickerIdColumnIndex)
                );
            }
        }
    }

    /**
     * Fetches the media resume key for the media under the media set identified by the
     * mediaPickerId
     * @param database The database to query on
     * @param mediaPickerId The pickerId of the media set in the media set table for which the
     *                      key needs to be updated
     * @return The cursor which contains the media resume key for the media in that media set
     */
    @NonNull
    public static String getMediaResumeKey(
            @NonNull SQLiteDatabase database, @NonNull Long mediaPickerId) {
        requireNonNull(database);
        requireNonNull(mediaPickerId);

        final List<String> projection = List.of(
                PickerSQLConstants.MediaSetsTableColumns.MEDIA_IN_MEDIA_SET_SYNC_RESUME_KEY
                        .getColumnName());
        final SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.MEDIA_SETS.name())
                .setProjection(projection);
        queryBuilder.appendWhereStandalone(
                String.format(Locale.ROOT, " %s = ? ",
                        PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()),
                mediaPickerId
        );

        try (Cursor cursor = database.rawQuery(
                queryBuilder.buildQuery(), queryBuilder.getSelectionArgs())) {
            if (cursor.moveToFirst()) {
                return cursor.getString(cursor.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaSetsTableColumns.MEDIA_IN_MEDIA_SET_SYNC_RESUME_KEY
                                .getColumnName()));
            } else {
                // Cursor is empty
                // No match for the mediaSetPickerId found, throwing an error
                throw new RuntimeException("mediaSetPickerId " + mediaPickerId + " not found in "
                        + "the media_sets table");
            }
        }
    }

    /**
     * Updates the resume key used to help with syncing of media items under a given media set
     * @param database The database to query on
     * @param mediaSetPickerId The pickerId of the media set in the media set table for which the
     *                         key needs to be updated
     * @param resumeKey The new value of the resume key
     */
    public static void updateMediaInMediaSetSyncResumeKey(@NonNull SQLiteDatabase database,
            @NonNull Long mediaSetPickerId, @Nullable String resumeKey) {
        requireNonNull(database);
        requireNonNull(mediaSetPickerId);

        String table = PickerSQLConstants.Table.MEDIA_SETS.name();

        ContentValues updateValues = new ContentValues();
        updateValues.put(
                PickerSQLConstants.MediaSetsTableColumns.MEDIA_IN_MEDIA_SET_SYNC_RESUME_KEY
                .getColumnName(),
                resumeKey);

        database.update(
                table,
                updateValues,
                String.format(
                        Locale.ROOT,
                        "%s = ?",
                        PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName()
                ),
                new String[] { String.valueOf(mediaSetPickerId) }
        );
    }

    /**
     * Deletes all the rows from the MediaSets table
     */
    public static void clearMediaSetsCache(
            @NonNull SQLiteDatabase database,
            @NonNull String categoryId,
            @NonNull String authority) {

        requireNonNull(database);
        requireNonNull(categoryId);
        requireNonNull(authority);

        String whereClause = PickerSQLConstants.MediaSetsTableColumns.CATEGORY_ID.getColumnName()
                + " = ? AND "
                + PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_AUTHORITY.getColumnName()
                + " = ?";
        String[] whereArgs = new String[] { categoryId, authority };
        try {
            int deletedRows = database.delete(
                    PickerSQLConstants.Table.MEDIA_SETS.name(),
                    whereClause,
                    whereArgs);

            Log.d(TAG, "Deleted " + deletedRows + " rows from the media sets table.");
        } catch (Exception exception) {
            Log.e(TAG, "couldn't clear the media sets table due to " + exception);
        }
    }

    /**
     * Deletes all rows from the MediaSets table.
     */
    public static void clearMediaSetsCache(@NonNull SQLiteDatabase database) {
        requireNonNull(database);
        try {
            int deletedRows = database.delete(
                    PickerSQLConstants.Table.MEDIA_SETS.name(),
                    /* whereClause */ null,
                    /* whereArgs */ null);
            Log.d(TAG, "Deleted " + deletedRows + " rows from the media sets table.");
        } catch (Exception exception) {
            Log.e(TAG, "couldn't clear the media sets table due to " + exception);
        }
    }


    /**
     * Fetches the generated database ids, also called media_set_picker_id for the given
     * categoryId
     */
    @NonNull
    public static List<String> getMediaSetPickerIdsForGivenCategoryId(
            @NonNull SQLiteDatabase database,
            @NonNull String categoryId,
            @NonNull String authority) {

        requireNonNull(database);
        requireNonNull(categoryId);
        requireNonNull(authority);

        List<String> mediaSetPickerIds = new ArrayList<>();

        final List<String> projection = List.of(
                PickerSQLConstants.MediaSetsTableColumns.PICKER_ID
                        .getColumnName());
        final SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(PickerSQLConstants.Table.MEDIA_SETS.name())
                .setProjection(projection);
        queryBuilder.appendWhereStandalone(
                String.format(Locale.ROOT, " %s = ? ",
                        PickerSQLConstants.MediaSetsTableColumns.CATEGORY_ID.getColumnName()),
                categoryId
        );
        queryBuilder.appendWhereStandalone(
                String.format(Locale.ROOT, " %s = ? ",
                        PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_AUTHORITY
                                .getColumnName()),
                authority
        );

        try (Cursor cursor = database.rawQuery(
                queryBuilder.buildQuery(), queryBuilder.getSelectionArgs())) {
            if (cursor.moveToFirst()) {
                do {
                    int pickerIdIndex = cursor.getColumnIndex(
                            PickerSQLConstants.MediaSetsTableColumns.PICKER_ID.getColumnName());
                    String pickerId = cursor.getString(pickerIdIndex);
                    mediaSetPickerIds.add(pickerId);
                } while (cursor.moveToNext());
            }
        }
        return mediaSetPickerIds;
    }

    @NonNull
    private static List<ContentValues> getMediaSetContentValues(
            @NonNull Cursor mediaSetCursor, @NonNull String categoryId,
            @NonNull String authority, @Nullable String mimeTypes) {

        List<ContentValues> contentValuesList = new ArrayList<>();

        // Extract all properties of the media sets returned by the CMP from the cursor
        if (mediaSetCursor.moveToFirst()) {
            do {
                int mediaSetIdIndex = mediaSetCursor.getColumnIndex(
                        CloudMediaProviderContract.MediaSetColumns.ID);
                String mediaSetId = mediaSetCursor.getString(mediaSetIdIndex);
                if (mediaSetId == null || mediaSetId.isEmpty()) {
                    Log.e(TAG, "Retrieved mediaSetId was empty. Skipping this set.");
                    continue;
                }
                int mediaSetDisplayNameIndex = mediaSetCursor.getColumnIndex(
                        CloudMediaProviderContract.MediaSetColumns.DISPLAY_NAME);
                String mediaSetDisplayName = mediaSetCursor.getString(mediaSetDisplayNameIndex);
                int mediaSetCoverIdIndex = mediaSetCursor.getColumnIndex(CloudMediaProviderContract
                        .MediaSetColumns.MEDIA_COVER_ID);
                String mediaCoverId = mediaSetCursor.getString(mediaSetCoverIdIndex);

                ContentValues insertValues = new ContentValues();
                insertValues.put(
                        PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_ID.getColumnName(),
                        mediaSetId
                );
                insertValues.put(
                        PickerSQLConstants.MediaSetsTableColumns.DISPLAY_NAME.getColumnName(),
                        mediaSetDisplayName
                );
                insertValues.put(
                        PickerSQLConstants.MediaSetsTableColumns.COVER_ID.getColumnName(),
                        mediaCoverId
                );
                insertValues.put(
                        PickerSQLConstants.MediaSetsTableColumns.CATEGORY_ID.getColumnName(),
                        categoryId
                );
                insertValues.put(
                        PickerSQLConstants.MediaSetsTableColumns.MEDIA_SET_AUTHORITY
                                .getColumnName(), authority
                );
                insertValues.put(
                        PickerSQLConstants.MediaSetsTableColumns.MIME_TYPE_FILTER.getColumnName(),
                        mimeTypes
                );
                contentValuesList.add(insertValues);
            } while (mediaSetCursor.moveToNext());
        }
        return contentValuesList;
    }
}
