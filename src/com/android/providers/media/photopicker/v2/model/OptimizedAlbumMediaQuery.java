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

package com.android.providers.media.photopicker.v2.model;

import static com.android.providers.media.photopicker.PickerSyncController.getPackageNameFromUid;

import static java.util.Objects.requireNonNull;

import android.content.Context;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.providers.media.photopicker.v2.sqlite.MediaProjection;
import com.android.providers.media.photopicker.v2.sqlite.ParameterizedQuery;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants;
import com.android.providers.media.photopicker.v2.sqlite.SelectSQLiteQueryBuilder;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * This is a convenience class for Album content related SQL queries performed on the Picker
 * Database.
 */
public class OptimizedAlbumMediaQuery extends MediaQuery {
    @NonNull
    final String mAlbumId;
    @NonNull
    final String mAlbumAuthority;
    @NonNull
    final AlbumMediaLocalSubQuery mLocalMediaSubQuery;
    @NonNull
    final AlbumMediaCloudSubQuery mCloudMediaSubQuery;

    public OptimizedAlbumMediaQuery(
            @NonNull Bundle queryArgs,
            @NonNull String albumId) {
        super(queryArgs);

        mAlbumAuthority = requireNonNull(queryArgs.getString("album_authority"));
        mAlbumId = requireNonNull(albumId);

        mLocalMediaSubQuery = new AlbumMediaLocalSubQuery(queryArgs, albumId);
        mCloudMediaSubQuery = new AlbumMediaCloudSubQuery(queryArgs, albumId);
    }

    @NonNull
    public String getAlbumId() {
        return mAlbumId;
    }

    @NonNull
    public String getAlbumAuthority() {
        return mAlbumAuthority;
    }

    @Override
    public String getTableWithRequiredJoins(String table,
            @NonNull Context appContext, int callingPackageUid, String intentAction) {
        throw new UnsupportedOperationException(
                "Please use getTableQueryWithRequiredJoins() for OptimizedAlbumMediaQuery "
                + "to retrieve the parameterized UNION ALL subquery structure.");
    }

    /**
     * @return the combined raw query string for both local and cloud album items utilizing
     *         UNION ALL
     */
    public ParameterizedQuery getTableQueryWithRequiredJoins(@NonNull SQLiteDatabase database,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            boolean reverseOrder,
            @NonNull Context appContext) {

        String[] callingPackageNames = null;
        if (getCallingPackageUid() != -1) {
            callingPackageNames = getPackageNameFromUid(appContext, getCallingPackageUid());
        }

        final MediaProjection mediaProjection = new MediaProjection(
                localAuthority,
                cloudAuthority,
                getIntentAction(),
                PickerSQLConstants.Table.MEDIA,
                getCallingPackageUid(),
                callingPackageNames
        );

        final ParameterizedQuery localMediaRawQuery = getSubQuery(
                database,
                mLocalMediaSubQuery,
                localAuthority,
                cloudAuthority,
                mediaProjection,
                reverseOrder,
                appContext
        );

        final ParameterizedQuery cloudMediaRawQuery = getSubQuery(
                database,
                mCloudMediaSubQuery,
                localAuthority,
                cloudAuthority,
                mediaProjection,
                reverseOrder,
                appContext
        );

        String sql = String.format(
                Locale.ROOT,
                "( %s UNION ALL %s )",
                localMediaRawQuery.getSql(),
                cloudMediaRawQuery.getSql()
        );
        List<Object> combinedBindArgs = new ArrayList<>(localMediaRawQuery.getBindArgs());
        combinedBindArgs.addAll(cloudMediaRawQuery.getBindArgs());

        return new ParameterizedQuery(sql, combinedBindArgs);
    }

    private ParameterizedQuery getSubQuery(
            @NonNull SQLiteDatabase database,
            @NonNull MediaQuery mediaQuery,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            @NonNull MediaProjection mediaProjection,
            boolean reverseOrder,
            @NonNull Context appContext) {
        final SelectSQLiteQueryBuilder subQueryBuilder = new SelectSQLiteQueryBuilder(database);
        subQueryBuilder
                .setTables(mediaQuery.getTableWithRequiredJoins(
                        PickerSQLConstants.Table.MEDIA.name(),
                        appContext,
                        getCallingPackageUid(),
                        getIntentAction()
                ))
                .setProjection(mediaProjection.getAll());
        mediaQuery.addWhereClause(
                subQueryBuilder,
                PickerSQLConstants.Table.MEDIA,
                localAuthority,
                cloudAuthority,
                reverseOrder
        );
        return new ParameterizedQuery(
                subQueryBuilder.buildQuery(), subQueryBuilder.getBindArguments());
    }
}
