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

import static com.android.providers.media.photopicker.v2.sqlite.PickerMediaDatabaseUtil.addNextPageKey;
import static com.android.providers.media.photopicker.v2.sqlite.PickerMediaDatabaseUtil.addPrevPageKey;

import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.modules.utils.build.SdkLevel;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.v2.model.OptimizedAlbumMediaQuery;


/**
 * Utility class for Album Media database queries.
 */
public class AlbumMediaDatabaseUtil {
    private static final String TAG = "AlbumMediaDatabaseUtil";

    /**
     * Query album media from the database.
     *
     * @param appContext The application context.
     * @param syncController Instance of the PickerSyncController singleton.
     * @param query The AlbumMediaQuery object instance that tells us about the media query args.
     * @param localAuthority The effective local authority that we need to consider for this
     *                       transaction. If the local items should not be queried but the local
     *                       authority has some value, the effective local authority would be null.
     * @param cloudAuthority The effective cloud authority that we need to consider for this
     *                       transaction. If the cloud items should not be queried but the cloud
     *                       authority has some value, the effective cloud authority would
     *                       be null.
     * @return The cursor with the album media query results.
     */
    @NonNull
    public static Cursor queryAlbumMedia(
            @NonNull Context appContext,
            @NonNull PickerSyncController syncController,
            @NonNull OptimizedAlbumMediaQuery query,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority
    ) {
        try {
            final SQLiteDatabase database = syncController.getDbFacade().getDatabase();

            try {
                if (Flags.photopickerLatencyImprovementsPhaseOne() && SdkLevel.isAtLeastV()) {
                    database.beginTransactionReadOnly();
                } else {
                    database.beginTransactionNonExclusive();
                }
                ParameterizedQuery pageTableQuery = query.getTableQueryWithRequiredJoins(
                        database, localAuthority, cloudAuthority, false, appContext);
                ParameterizedQuery pageQuery = PickerMediaDatabaseUtil.getMediaPageQuery(
                        query.getCurrentPageSize(),
                        database,
                        pageTableQuery
                );
                Cursor pageData = database.rawQuery(
                        pageQuery.getSql(),
                        pageQuery.getSelectionArgs()
                );

                Bundle extraArgs = new Bundle();
                final ParameterizedQuery nextPageKeyQuery =
                        PickerMediaDatabaseUtil.getMediaNextPageKeyQuery(
                        query.getCurrentPageSize(),
                        database,
                        pageTableQuery
                );
                if (nextPageKeyQuery != null) {
                    try (Cursor nextPageKeyCursor = database.rawQuery(
                            nextPageKeyQuery.getSql(),
                            nextPageKeyQuery.getSelectionArgs()
                    )) {
                        addNextPageKey(extraArgs, nextPageKeyCursor);
                    }
                }

                ParameterizedQuery prevTableQuery = query.getTableQueryWithRequiredJoins(
                        database, localAuthority, cloudAuthority, true, appContext);
                final ParameterizedQuery prevPageQuery =
                        PickerMediaDatabaseUtil.getMediaPreviousPageQuery(
                        query.getNextPageSize(),
                        database,
                        prevTableQuery
                );
                if (prevPageQuery != null) {
                    try (Cursor prevPageKeyCursor = database.rawQuery(
                            prevPageQuery.getSql(),
                            prevPageQuery.getSelectionArgs()
                    )) {
                        addPrevPageKey(extraArgs, prevPageKeyCursor);
                    }
                }

                if (database.inTransaction()) {
                    database.setTransactionSuccessful();
                }

                pageData.setExtras(extraArgs);
                Log.i(TAG, "Returning " + pageData.getCount() + " album media items for album "
                        + query.getAlbumId());
                return pageData;
            } finally {
                if (database.inTransaction()) {
                    database.endTransaction();
                }
            }


        } catch (Exception e) {
            throw new RuntimeException("Could not fetch album media", e);
        }
    }

}
