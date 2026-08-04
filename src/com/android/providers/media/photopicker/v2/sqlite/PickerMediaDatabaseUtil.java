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

import static com.android.providers.media.MediaProvider.isOwnedPhotosEnabled;
import static com.android.providers.media.photopicker.PickerSyncController.getPackageNameFromUid;
import static com.android.providers.media.photopicker.v2.PickerDataLayerV2.getDefaultEmptyAlbum;
import static com.android.providers.media.photopicker.v2.sqlite.MediaProjection.prependTableName;

import static java.lang.Math.max;

import android.content.Context;
import android.content.res.Resources;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.provider.CloudMediaProviderContract;
import android.util.Log;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.modules.utils.build.SdkLevel;
import com.android.providers.media.R;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.v2.model.AlbumMediaQuery;
import com.android.providers.media.photopicker.v2.model.AlbumsCursorWrapper;
import com.android.providers.media.photopicker.v2.model.FavoritesMediaQuery;
import com.android.providers.media.photopicker.v2.model.MediaPageKeyListQuery;
import com.android.providers.media.photopicker.v2.model.MediaPageKeyQuery;
import com.android.providers.media.photopicker.v2.model.MediaQuery;
import com.android.providers.media.photopicker.v2.model.VideoMediaQuery;

import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * Utility class for querying the Picker DB to fetch media metadata.
 */
public class PickerMediaDatabaseUtil {
    private static final String TAG = "PickerMediaDBUtil";

    /**
     * Query media from the database and prepare a cursor in response.
     *
     * We need to make multiple queries to prepare a response for the media query.
     * {@link android.database.sqlite.SQLiteQueryBuilder} currently does not support the creation of
     * a transaction in {@code DEFERRED} mode. This is why we'll perform the read queries in
     * {@code IMMEDIATE} mode instead.
     *
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The MediaQuery object instance that tells us about the media query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor with the album media query results.
     */
    @NonNull
    public static Cursor queryMedia(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull MediaQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();
        return queryMediaInternal(
                appContext,
                database,
                query,
                localAuthority,
                cloudAuthority,
                "media metadata"
        );
    }


    /**
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The AlbumMediaQuery object instance that tells us about the media query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor with the album media query results.
     */
    @NonNull
    public static Cursor queryAlbumMedia(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull AlbumMediaQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();
        return queryMediaInternal(
                appContext,
                database,
                query,
                localAuthority,
                cloudAuthority,
                "album media items for album " + query.getAlbumId()
        );
    }

    /**
     * Query media from the database filtered by pre-selection uris and prepare a cursor in
     * response.
     *
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The MediaQuery object instance that tells us about the media query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor with the album media query results.
     */
    @NonNull
    public static Cursor queryPreSelectedMedia(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull MediaQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {

        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();

        final ParameterizedQuery pageQuery = getMediaPageQuery(
                appContext,
                query,
                database,
                PickerSQLConstants.Table.MEDIA,
                localAuthority,
                cloudAuthority
        );
        Cursor pageData = querySimpleInternal(database, pageQuery, "Could not fetch media");
        Log.i(TAG, "Returning " + pageData.getCount() + " media metadata");
        return pageData;
    }


    /**
     * @param albumId The album id of the request album media.
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param queryArgs The Bundle with query args received with the request.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor with the album media query results.
     */
    @NonNull
    public static Cursor queryMergedAlbumMedia(
            @NonNull String albumId,
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull Bundle queryArgs,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        final MediaQuery query = switch (albumId) {
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES ->
                    new FavoritesMediaQuery(queryArgs);
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS -> {
                final VideoMediaQuery videoQuery = new VideoMediaQuery(queryArgs);
                yield videoQuery.shouldDisplayVideosAlbum() ? videoQuery : null;
            }
            default ->
                    throw new IllegalArgumentException("Cannot recognize album " + albumId);
        };

        if (query == null) {
            // Return cursor with zero item count if after applying the input MIME type
            // filters videos cannot be displayed
            return new MatrixCursor(
                    CloudMediaProviderContract.AlbumColumns.ALL_PROJECTION);
        }

        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();
        return queryMediaInternal(
                appContext,
                database,
                query,
                localAuthority,
                cloudAuthority,
                "album media items for album " + albumId
        );
    }

    private static Cursor queryMediaInternal(
            @NonNull Context appContext,
            @NonNull SQLiteDatabase database,
            @NonNull MediaQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            @NonNull String logSuffix
    ) {
        try {
            try {
                if (Flags.photopickerLatencyImprovementsPhaseOne() && SdkLevel.isAtLeastV()) {
                    database.beginTransactionReadOnly();
                } else {
                    database.beginTransactionNonExclusive();
                }

                final ParameterizedQuery pageQuery = getMediaPageQuery(
                        appContext,
                        query,
                        database,
                        PickerSQLConstants.Table.MEDIA,
                        localAuthority,
                        cloudAuthority
                );
                Cursor pageData = database.rawQuery(
                        pageQuery.getSql(),
                        pageQuery.getSelectionArgs()
                );
                Bundle extraArgs = new Bundle();
                final ParameterizedQuery nextPageKeyQuery = getMediaNextPageKeyQuery(
                        appContext,
                        query,
                        database,
                        PickerSQLConstants.Table.MEDIA,
                        localAuthority,
                        cloudAuthority
                );
                if (nextPageKeyQuery != null && nextPageKeyQuery.getSql() != null) {
                    try (Cursor nextPageKeyCursor = database.rawQuery(
                            nextPageKeyQuery.getSql(),
                            nextPageKeyQuery.getSelectionArgs()
                    )) {
                        addNextPageKey(extraArgs, nextPageKeyCursor);
                    }
                }

                final ParameterizedQuery prevPageQuery = getMediaPreviousPageQuery(
                        appContext,
                        query,
                        database,
                        PickerSQLConstants.Table.MEDIA,
                        localAuthority,
                        cloudAuthority
                );
                if (prevPageQuery != null && prevPageQuery.getSql() != null) {
                    try (Cursor prevPageKeyCursor = database.rawQuery(
                            prevPageQuery.getSql(),
                            prevPageQuery.getSelectionArgs()
                    )) {
                        addPrevPageKey(extraArgs, prevPageKeyCursor);
                    }
                }

                if (query.shouldPopulateItemsBeforeCount()) {
                    final ParameterizedQuery itemsBeforeCountQuery =
                            getMediaItemsBeforeCountQuery(
                            appContext,
                            query,
                            database,
                            PickerSQLConstants.Table.MEDIA,
                            localAuthority,
                            cloudAuthority
                    );
                    if (itemsBeforeCountQuery != null && itemsBeforeCountQuery.getSql() != null) {
                        try (Cursor itemsBeforeCountCursor = database.rawQuery(
                                itemsBeforeCountQuery.getSql(),
                                itemsBeforeCountQuery.getSelectionArgs()
                        )) {
                            addItemsBeforeCountKey(extraArgs, itemsBeforeCountCursor);
                        }
                    }
                }

                if (query.shouldPopulateItemsAfterCount()) {
                    final ParameterizedQuery itemsAfterCountQuery =
                            getMediaItemsAfterCountIncludingCurrentPageQuery(
                                    appContext,
                                    query,
                                    database,
                                    PickerSQLConstants.Table.MEDIA,
                                    localAuthority,
                                    cloudAuthority
                            );
                    if (itemsAfterCountQuery != null && itemsAfterCountQuery.getSql() != null) {
                        try (Cursor itemsAfterCountCursor = database.rawQuery(
                                itemsAfterCountQuery.getSql(),
                                itemsAfterCountQuery.getSelectionArgs()
                        )) {
                            addItemsAfterCountKey(extraArgs, itemsAfterCountCursor, query);
                        }
                    }
                }

                if (database.inTransaction()) {
                    database.setTransactionSuccessful();
                }
                pageData.setExtras(extraArgs);
                Log.i(TAG, "Returning " + pageData.getCount() + " " + logSuffix);
                return pageData;
            } finally {
                if (database.inTransaction()) {
                    database.endTransaction();
                }
            }
        } catch (Exception e) {
            throw new RuntimeException("Could not fetch " + logSuffix, e);
        }
    }

    private static Cursor querySimpleInternal(
            @NonNull SQLiteDatabase database,
            @NonNull ParameterizedQuery query,
            @NonNull String errorMessage
    ) {
        try {
            try {
                if (Flags.photopickerLatencyImprovementsPhaseOne() && SdkLevel.isAtLeastV()) {
                    database.beginTransactionReadOnly();
                } else {
                    database.beginTransactionNonExclusive();
                }
                Cursor data = database.rawQuery(
                        Objects.requireNonNull(query.getSql()),
                        query.getSelectionArgs()
                );
                database.setTransactionSuccessful();
                return data;
            } finally {
                database.endTransaction();
            }
        } catch (RuntimeException e) {
            throw new RuntimeException(errorMessage, e);
        }
    }


    /**
     * Return merged albums cursor for the given merged album id.
     *
     * @param albumId        Merged album id.
     * @param queryArgs      Query arguments bundle that will be used to filter albums.
     * @param database       Instance of Picker SQLiteDatabase.
     * @param localAuthority The local authority if local albums should be returned, otherwise this
     *                       argument should be null.
     * @param cloudAuthority The cloud authority if cloud albums should be returned, otherwise this
     *                       argument should be null.
     */
    @Nullable
    public static AlbumsCursorWrapper getMergedAlbumsCursor(
            @NonNull String albumId,
            @NonNull Context appContext,
            @NonNull Bundle queryArgs,
            @NonNull SQLiteDatabase database,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        if (localAuthority == null && cloudAuthority == null) {
            Log.e(TAG, "Cannot get merged albums when no providers are available");
            return null;
        }

        final MediaQuery query;
        if (albumId.equals(CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS)) {
            VideoMediaQuery videoQuery = new VideoMediaQuery(queryArgs, 1);
            if (!videoQuery.shouldDisplayVideosAlbum()) {
                return null;
            }
            query = videoQuery;
        } else if (albumId.equals(CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES)) {
            query = new FavoritesMediaQuery(queryArgs, 1);
        } else {
            Log.e(TAG, "Cannot recognize merged album " + albumId);
            return null;
        }

        try {
            if (Flags.photopickerLatencyImprovementsPhaseOne() && SdkLevel.isAtLeastV()) {
                database.beginTransactionReadOnly();
            } else {
                database.beginTransactionNonExclusive();
            }
            final ParameterizedQuery pageQuery = getMediaPageQuery(
                    appContext,
                    query,
                    database,
                    PickerSQLConstants.Table.MEDIA,
                    localAuthority,
                    cloudAuthority
            );
            try (Cursor pickerDBResponse = database.rawQuery(
                    pageQuery.getSql(),
                    pageQuery.getSelectionArgs()
            )) {
                if (pickerDBResponse.moveToFirst()) {
                    // Conform to the album response projection. Temporary code, this will
                    // change once we start caching album metadata.
                    final MatrixCursor result =
                            new MatrixCursor(
                                    CloudMediaProviderContract.AlbumColumns.ALL_PROJECTION);
                    final String authority = pickerDBResponse.getString(
                            pickerDBResponse.getColumnIndex(
                                    PickerSQLConstants.MediaResponse.AUTHORITY
                                            .getProjectedName()));
                    final String[] projectionValue = new String[]{
                            /* albumId */ albumId,
                            pickerDBResponse.getString(
                                    pickerDBResponse.getColumnIndex(
                                            PickerSQLConstants.MediaResponse.DATE_TAKEN_MS
                                                    .getProjectedName())),
                            /* displayName */ getLocalizedDisplayName(albumId, appContext, albumId),
                            pickerDBResponse.getString(pickerDBResponse.getColumnIndex(
                                    PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName())),
                            /* count */ "0", // This value is not used anymore
                            authority,
                    };
                    result.addRow(projectionValue);
                    return new AlbumsCursorWrapper(result, authority, localAuthority);
                }
            }

            // Always show Videos album if cloud feature is turned on and the MIME types filter
            // would allow for video format(s).
            if (albumId.equals(CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS)
                    && cloudAuthority != null) {
                return new AlbumsCursorWrapper(
                        getDefaultEmptyAlbum(appContext, albumId),
                        /* albumAuthority */ localAuthority,
                        /* localAuthority */ localAuthority);
            }

            // Always show Favorites album.
            if (albumId.equals(CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES)) {
                return new AlbumsCursorWrapper(
                        getDefaultEmptyAlbum(appContext, albumId),
                        /* albumAuthority */ localAuthority,
                        /* localAuthority */ localAuthority);
            }

            return null;
        } finally {
            if (database.inTransaction()) {
                database.setTransactionSuccessful();
                database.endTransaction();
            }
        }
    }

    /**
     * Resolves and returns the localized display name for a given album ID.
     * If the album ID is null, the application context is null, or the album ID is not a
     * recognized system-pinned album, the default display name is returned.
     *
     * @param albumId The unique ID of the album.
     * @param appContext The application context used to retrieve string resources.
     * @param defaultDisplayName The fallback display name to use if localization is not possible.
     * @return The localized display name, or the default display name as a fallback.
     */
    @NonNull
    public static String getLocalizedDisplayName(
            @Nullable String albumId,
            @Nullable Context appContext,
            @NonNull String defaultDisplayName) {
        if (albumId == null || appContext == null) {
            Log.e(TAG, "Received null albumId or null appContext, returning default display name.");
            return defaultDisplayName;
        }
        Resources resources = appContext.getResources();
        return switch (albumId) {
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES -> resources.getString(
                     R.string.favorites_album_display_name);
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS -> resources.getString(
                     R.string.videos_album_display_name);
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_CAMERA -> resources.getString(
                     R.string.camera_album_display_name);
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_SCREENSHOTS ->
                    resources.getString(R.string.screenshots_album_display_name);
            case CloudMediaProviderContract.AlbumColumns.ALBUM_ID_DOWNLOADS -> resources.getString(
                     R.string.downloads_album_display_name);
            default -> {
                Log.e(TAG, "Unrecognized album id: " + albumId
                        + ", Could not localize the display name.");
                yield defaultDisplayName;
            }
        };
    }


    /**
     * Query items count available in each month from the database and a cursor in response
     *
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The MediaQuery object instance that tells us about the media query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor with number of media items available in each  month.
     */
    @NonNull
    public static Cursor queryItemsPerMonth(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull MediaQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();
        final ParameterizedQuery itemsPerMonthQuery = getItemsPerMonthQuery(
                appContext,
                query,
                database,
                PickerSQLConstants.Table.MEDIA,
                localAuthority,
                cloudAuthority
        );
        Log.d(TAG, "Items per month query: " + itemsPerMonthQuery.getSql());
        Cursor data = querySimpleInternal(
                database,
                itemsPerMonthQuery,
                "Photo grid error querying items per month."
        );
        Log.i(TAG, "Items per month query: Returning " + data.getCount() + " dates");
        return data;
    }

    /**
     * Builds and returns the SQL query to get media item count available in each month from media
     * table in Picker DB.
     */
    @NonNull
    private static ParameterizedQuery getItemsPerMonthQuery(
            @Nullable Context appContext,
            @NonNull MediaQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        final MediaProjection projectionUtil = new MediaProjection(
                localAuthority,
                cloudAuthority,
                query.getIntentAction(),
                table
        );

        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of(
                        projectionUtil.getYearForItemsPerMonthData(),
                        projectionUtil.getMonthForItemsPerMonthData(),
                        projectionUtil.getItemsPerMonthCount()
                ))
                .setGroupBy(PickerSQLConstants.ItemsPerMonthResponse.YEAR_TAKEN.getProjectedName()
                        + ", "
                        + PickerSQLConstants.ItemsPerMonthResponse.MONTH_TAKEN.getProjectedName())
                .setSortOrder(PickerSQLConstants.ItemsPerMonthResponse.YEAR_TAKEN.getProjectedName()
                        + " DESC, "
                        + PickerSQLConstants.ItemsPerMonthResponse.MONTH_TAKEN.getProjectedName()
                        + " DESC");

        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ false
        );

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Builds and returns the SQL query to get the page contents from the Media table in Picker DB.
     */
    @NonNull
    private static ParameterizedQuery getMediaPageQuery(
            @Nullable Context appContext,
            @NonNull MediaQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        int callingPackageUid = query.getCallingPackageUid();
        String[] packageNames = null;

        if (callingPackageUid != -1 && isOwnedPhotosEnabled(callingPackageUid) && appContext != null
                && appContext.getPackageManager() != null) {
            packageNames = getPackageNameFromUid(appContext, callingPackageUid);
        }

        final MediaProjection projectionUtil = new MediaProjection(
                localAuthority,
                cloudAuthority,
                query.getIntentAction(),
                table,
                callingPackageUid,
                packageNames
        );

        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(query.getTableWithRequiredJoins(table.toString(), appContext,
                        query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(projectionUtil.getAll())
                .setSortOrder(getSortOrder(table, /* reverseOrder */ false))
                .setLimit(query.getCurrentPageSize());

        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ false
        );

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }


    /**
     * Query Media page key for the item on a specified position in picker DB and a cursor
     * in response.
     *
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The MediaPageKeyQuery object instance that tells us about the media page key
     *              query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor having picker id and date taken for the item on a specified position
     * in picker DB. This cursor will be used to form a valid instance of MediaPageKey.
     */
    @NonNull
    public static Cursor queryMediaPageKey(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull MediaPageKeyQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();
        final ParameterizedQuery pageKeyQuery = getMediaPageKeyQuery(
                appContext,
                query,
                database,
                PickerSQLConstants.Table.MEDIA,
                localAuthority,
                cloudAuthority
        );
        return querySimpleInternal(database, pageKeyQuery, "Error querying media page key.");
    }

    /**
     * Builds and returns the SQL query to get picker id and date taken for the item at specified
     * position in Media table in Picker DB.
     */
    @NonNull
    private static ParameterizedQuery getMediaPageKeyQuery(
            @Nullable Context appContext,
            @NonNull MediaPageKeyQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        final MediaProjection projectionUtil = new MediaProjection(
                localAuthority,
                cloudAuthority,
                query.getIntentAction(),
                table
        );

        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of(
                        projectionUtil.get(PickerSQLConstants.MediaResponse.PICKER_ID),
                        projectionUtil.get(PickerSQLConstants.MediaResponse.DATE_TAKEN_MS)
                ))
                .setSortOrder(getSortOrder(table, /* reverseOrder */ false))
                .setLimit(1)
                .setOffset(query.getItemPosition());

        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ false
        );
        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Query Media page key list for all the items at given interval in picker DB and a cursor
     * in response.
     *
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The [MediaQuery] object instance that tells us about the media page key list
     *              query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the local items should not be queries but the local
     *                       authority has some value, the effective local authority would
     *                       be null.
     * @return The cursor having picker id and date taken for all the items at given interval
     * This cursor will be used to form a list of valid instances of MediaPageKey.
     */
    @NonNull
    public static Cursor queryMediaPageKeyList(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull MediaPageKeyListQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        final SQLiteDatabase database = syncController.getDbFacade().getDatabase();
        final ParameterizedQuery pageKeyQueryList = getMediaPageKeyQueryList(
                appContext,
                query,
                database,
                PickerSQLConstants.Table.MEDIA,
                localAuthority,
                cloudAuthority
        );
        return querySimpleInternal(
                database,
                pageKeyQueryList,
                "Error querying media page key list."
        );
    }

    /**
     * Builds and returns the SQL query to get picker id and date taken for all the items at given
     * interval in Media table in Picker DB.
     */
    @NonNull
    private static ParameterizedQuery getMediaPageKeyQueryList(
            @Nullable Context appContext,
            @NonNull MediaPageKeyListQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        final MediaProjection projectionUtil = new MediaProjection(
                localAuthority,
                cloudAuthority,
                query.getIntentAction(),
                table
        );

        // Create a subquery to number all the rows that match the query criteria.
        SelectSQLiteQueryBuilder subQueryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of(
                        projectionUtil.get(PickerSQLConstants.MediaResponse.PICKER_ID),
                        projectionUtil.get(PickerSQLConstants.MediaResponse.DATE_TAKEN_MS),
                        projectionUtil.getRowNumberProjection(getSortOrder(table, false))
                ))
                .setSortOrder(getSortOrder(table, /* reverseOrder */ false));

        query.addWhereClause(
                subQueryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ false
        );

        String subQuery = subQueryBuilder.buildQuery();

        // Wrap the subquery to select rows at the specified interval.
        String sql = String.format(
                Locale.ROOT,
                "SELECT %s, %s FROM (%s) WHERE (%s - 1) %% ? = 0 ORDER BY %s ASC",
                PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName(),
                PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName(),
                subQuery,
                PickerSQLConstants.ROW_NUM_ALIAS,
                PickerSQLConstants.ROW_NUM_ALIAS
        );
        subQueryBuilder.addBindArguments(List.of(query.getItemIndexInterval()));
        return new ParameterizedQuery(sql, subQueryBuilder.getBindArguments());
    }

    /**
     * Builds and returns the SQL query to get the next page key from the Media table in Picker DB.
     */
    @Nullable
    private static ParameterizedQuery getMediaNextPageKeyQuery(
            @Nullable Context appContext,
            @NonNull MediaQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        if (query.getCurrentPageSize() == Integer.MAX_VALUE) {
            return null;
        }

        final MediaProjection projectionUtil = new MediaProjection(
                localAuthority,
                cloudAuthority,
                query.getIntentAction(),
                table
        );

        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of(
                        projectionUtil.get(PickerSQLConstants.MediaResponse.PICKER_ID),
                        projectionUtil.get(PickerSQLConstants.MediaResponse.DATE_TAKEN_MS)
                ))
                .setSortOrder(getSortOrder(table, /* reverseOrder */ false))
                .setLimit(1)
                .setOffset(query.getCurrentPageSize());

        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ false
        );

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Builds and returns the SQL query to get the previous page contents from the Media table in
     * Picker DB.
     *
     * We fetch the whole page and not just one key because it is possible that the previous page
     * is smaller than the page size. So, we get the whole page and only use the last row item to
     * get the previous page key.
     */
    @Nullable
    private static ParameterizedQuery getMediaPreviousPageQuery(
            @Nullable Context appContext,
            @NonNull MediaQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        if (query.getNextPageSize() == Integer.MAX_VALUE) {
            return null;
        }
        final MediaProjection projectionUtil = new MediaProjection(
                localAuthority,
                cloudAuthority,
                query.getIntentAction(),
                table
        );

        final SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of(
                        projectionUtil.get(PickerSQLConstants.MediaResponse.PICKER_ID),
                        projectionUtil.get(PickerSQLConstants.MediaResponse.DATE_TAKEN_MS)
                )).setSortOrder(getSortOrder(table, /* reverseOrder */ true)
                ).setLimit(query.getNextPageSize());


        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ true
        );

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Builds and returns the SQL query to get the count of items before the given page from the
     * Media table in Picker DB.
     *
     * The result only contains one row with one column that will hold the count of the items.
     */
    @NonNull
    private static ParameterizedQuery getMediaItemsBeforeCountQuery(
            @Nullable Context appContext,
            @NonNull MediaQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of("Count(*) AS " + PickerSQLConstants.COUNT_COLUMN))
                .setSortOrder(getSortOrder(table, /* reverseOrder */ true));

        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ true
        );

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Counts the number of items starting from the first item of the given page
     * to the end of the Media table in the Picker database.
     *
     * The result only contains one row with one column that will hold the count of items (No of
     * items in given page + No of items after the given page) .
     */
    @NonNull
    private static ParameterizedQuery getMediaItemsAfterCountIncludingCurrentPageQuery(
            @Nullable Context appContext,
            @NonNull MediaQuery query,
            @NonNull SQLiteDatabase database,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority) {
        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(
                        query.getTableWithRequiredJoins(table.toString(), appContext,
                                query.getCallingPackageUid(), query.getIntentAction()))
                .setProjection(List.of("Count(*) AS " + PickerSQLConstants.COUNT_COLUMN));

        query.addWhereClause(
                queryBuilder,
                table,
                localAuthority,
                cloudAuthority,
                /* reverseOrder */ false
        );

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }


    /**
     * Adds the previous page key to the cursor extras from the given cursor.
     *
     * This is not a part of the page data. Photo Picker UI uses the Paging library requires us to
     * provide the previous page key and the next page key as part of a page load response.
     * The page key in this case refers to the date taken and the picker id of the first item in
     * the page.
     */
    public static void addPrevPageKey(
            @NonNull Bundle extraArgs, @NonNull Cursor prevPageKeyCursor) {
        if (prevPageKeyCursor.moveToLast()) {
            final int pickerIdColumnIndex = prevPageKeyCursor.getColumnIndex(
                    PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName()
            );

            if (pickerIdColumnIndex >= 0) {
                extraArgs.putLong(PickerSQLConstants.MediaResponseExtras.PREV_PAGE_ID.getKey(),
                        prevPageKeyCursor.getLong(pickerIdColumnIndex)
                );
            }

            final int dateTakenColumnIndex = prevPageKeyCursor.getColumnIndex(
                    PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName()
            );

            if (dateTakenColumnIndex >= 0) {
                extraArgs.putLong(PickerSQLConstants.MediaResponseExtras
                                .PREV_PAGE_DATE_TAKEN.getKey(),
                        prevPageKeyCursor.getLong(dateTakenColumnIndex)
                );
            }
        }
    }

    /**
     * Adds items before count key to the cursor extras from the provided cursor.
     */
    private static void addItemsBeforeCountKey(
            @NonNull Bundle extraArgs, @NonNull Cursor itemsBeforeCountCursor) {
        if (itemsBeforeCountCursor.moveToFirst()) {
            final int itemsBeforeCountIndex =
                     itemsBeforeCountCursor.getColumnIndex(PickerSQLConstants.COUNT_COLUMN);
            extraArgs.putInt(
                    PickerSQLConstants.MediaResponseExtras.ITEMS_BEFORE_COUNT.getKey(),
                    itemsBeforeCountCursor.getInt(itemsBeforeCountIndex)
            );
        }
    }

    /**
     * Adds items after count key to the cursor extras from the provided cursor.
     */
    private static void addItemsAfterCountKey(
            @NonNull Bundle extraArgs, @NonNull Cursor itemsAfterCountCursor,
            @NonNull MediaQuery query) {
        if (itemsAfterCountCursor.moveToFirst()) {
            final int itemsAfterCountIndex =
                    itemsAfterCountCursor.getColumnIndex(PickerSQLConstants.COUNT_COLUMN);
            // itemsAfterCountCursor contains the total number of items from the start of
            // the given page to the end of the dataset.(i.e. items on current page + items after)
            extraArgs.putInt(
                    PickerSQLConstants.MediaResponseExtras.ITEMS_AFTER_COUNT.getKey(),
                    max(0, itemsAfterCountCursor.getInt(itemsAfterCountIndex)
                            - query.getCurrentPageSize())
            );
        }
    }

    /**
     * Adds the next page key to the cursor extras from the given cursor.
     *
     * This is not a part of the page data. Photo Picker UI uses the Paging library requires us to
     * provide the previous page key and the next page key as part of a page load response.
     * The page key in this case refers to the date taken and the picker id of the first item in
     * the page.
     */
    public static void addNextPageKey(
            @NonNull Bundle extraArgs, @NonNull Cursor nextPageKeyCursor) {
        if (nextPageKeyCursor.moveToFirst()) {
            final int pickerIdColumnIndex = nextPageKeyCursor.getColumnIndex(
                    PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName()
            );

            if (pickerIdColumnIndex >= 0) {
                extraArgs.putLong(PickerSQLConstants.MediaResponseExtras.NEXT_PAGE_ID.getKey(),
                        nextPageKeyCursor.getLong(pickerIdColumnIndex)
                );
            }

            final int dateTakenColumnIndex = nextPageKeyCursor.getColumnIndex(
                    PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName()
            );

            if (dateTakenColumnIndex >= 0) {
                extraArgs.putLong(PickerSQLConstants.MediaResponseExtras
                                .NEXT_PAGE_DATE_TAKEN.getKey(),
                        nextPageKeyCursor.getLong(dateTakenColumnIndex)
                );
            }
        }
    }

    @NonNull
    private static String getSortOrder(
            @NonNull PickerSQLConstants.Table table,
            boolean reverseOrder) {
        if (reverseOrder) {
            return String.format(
                    Locale.ROOT,
                    "%s ASC, %s ASC",
                    prependTableName(
                            table,
                            PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getColumnName()),
                    prependTableName(
                            table,
                            PickerSQLConstants.MediaResponse.PICKER_ID.getColumnName())
            );
        } else  {
            return String.format(
                    Locale.ROOT,
                    "%s DESC, %s DESC",
                    prependTableName(
                            table,
                            PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getColumnName()),
                    prependTableName(
                            table,
                            PickerSQLConstants.MediaResponse.PICKER_ID.getColumnName())
            );
        }
    }

    /**
     * Builds and returns the SQL query to get the page contents for the media items from Picker DB.
     */
    public static ParameterizedQuery getMediaPageQuery(
            int currentPageSize,
            @NonNull SQLiteDatabase database,
            @NonNull ParameterizedQuery tableAndArgs) {
        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(tableAndArgs.getSql())
                .addBindArguments(tableAndArgs.getBindArgs())
                .setProjection(List.of(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName(),
                        PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName(),
                        PickerSQLConstants.MediaResponse.AUTHORITY.getProjectedName(),
                        PickerSQLConstants.MediaResponse.MEDIA_SOURCE.getProjectedName(),
                        PickerSQLConstants.MediaResponse.WRAPPED_URI.getProjectedName(),
                        PickerSQLConstants.MediaResponse.UNWRAPPED_URI.getProjectedName(),
                        PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName(),
                        PickerSQLConstants.MediaResponse.SIZE_IN_BYTES.getProjectedName(),
                        PickerSQLConstants.MediaResponse.MIME_TYPE.getProjectedName(),
                        PickerSQLConstants.MediaResponse.STANDARD_MIME_TYPE.getProjectedName(),
                        PickerSQLConstants.MediaResponse.DURATION_MS.getProjectedName(),
                        PickerSQLConstants.MediaResponse.WIDTH.getProjectedName(),
                        PickerSQLConstants.MediaResponse.HEIGHT.getProjectedName(),
                        PickerSQLConstants.MediaResponse.IS_PRE_GRANTED.getProjectedName()
                ))
                .setSortOrder(
                        String.format(
                                Locale.ROOT,
                                "%s DESC, %s DESC",
                                PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName(),
                                PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName()
                        )
                )
                .setLimit(currentPageSize);

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Builds and returns the SQL query to get the next page's first row.
     */
    @Nullable
    public static ParameterizedQuery getMediaNextPageKeyQuery(
            int currentPageSize,
            @NonNull SQLiteDatabase database,
            @NonNull ParameterizedQuery tableAndArgs) {
        if (currentPageSize == Integer.MAX_VALUE) {
            return null;
        }

        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(tableAndArgs.getSql())
                .addBindArguments(tableAndArgs.getBindArgs())
                .setProjection(List.of(
                        PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName(),
                        PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName()
                ))
                .setSortOrder(
                        String.format(
                                Locale.ROOT,
                                "%s DESC, %s DESC",
                                PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName(),
                                PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName()
                        )
                )
                .setLimit(1)
                .setOffset(currentPageSize);

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }

    /**
     * Builds and returns the SQL query to get the previous page contents.
     */
    @Nullable
    public static ParameterizedQuery getMediaPreviousPageQuery(
            int nextPageSize,
            @NonNull SQLiteDatabase database,
            @NonNull ParameterizedQuery tableAndArgs) {
        if (nextPageSize == Integer.MAX_VALUE) {
            return null;
        }
        SelectSQLiteQueryBuilder queryBuilder = new SelectSQLiteQueryBuilder(database)
                .setTables(tableAndArgs.getSql())
                .addBindArguments(tableAndArgs.getBindArgs())
                .setProjection(List.of(
                        PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName(),
                        PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName()
                )).setSortOrder(
                        String.format(
                                Locale.ROOT,
                                "%s ASC, %s ASC",
                                PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName(),
                                PickerSQLConstants.MediaResponse.PICKER_ID.getProjectedName()
                        )
                ).setLimit(nextPageSize);

        return new ParameterizedQuery(queryBuilder.buildQuery(), queryBuilder.getBindArguments());
    }
}
