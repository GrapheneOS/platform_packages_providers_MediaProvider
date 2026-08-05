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

import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_CLOUD_ID;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_LOCAL_ID;

import android.content.Context;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants;
import com.android.providers.media.photopicker.v2.sqlite.SelectSQLiteQueryBuilder;

import java.util.Locale;

public class AlbumMediaLocalSubQuery extends AlbumMediaSubQuery {
    public AlbumMediaLocalSubQuery(
            @NonNull Bundle queryArgs,
            @NonNull String albumId) {
        super(queryArgs, albumId);
    }

    @Override
    public String getTableWithRequiredJoins(
            String table,
            @NonNull Context appContext,
            int callingPackageUid,
            String intentAction) {
        final String mediaAndAlbumMediaJoinClause = String.format(
                Locale.ROOT,
                "INNER JOIN %s ON %s.%s = %s.%s ",
                PickerSQLConstants.Table.ALBUM_MEDIA.name(),
                PickerSQLConstants.Table.ALBUM_MEDIA.name(),
                KEY_LOCAL_ID,
                table,
                KEY_LOCAL_ID);

        return super.getTableWithRequiredJoins(table, appContext, callingPackageUid, intentAction)
                + " " + mediaAndAlbumMediaJoinClause;
    }

    @Override
    public void addWhereClause(
            @NonNull SelectSQLiteQueryBuilder queryBuilder,
            @NonNull PickerSQLConstants.Table table,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            boolean reverseOrder
    ) {
        super.addWhereClause(queryBuilder, table, localAuthority, cloudAuthority, reverseOrder);

        queryBuilder.appendWhereStandalone(
                String.format(
                        Locale.ROOT,
                        "%s.%s IS NULL",
                        PickerSQLConstants.Table.MEDIA.name(),
                        KEY_CLOUD_ID));
    }
}
