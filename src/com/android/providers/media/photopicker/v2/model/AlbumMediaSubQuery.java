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

import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_ALBUM_ID;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_CLOUD_ID;
import static com.android.providers.media.photopicker.v2.sqlite.MediaProjection.prependTableName;

import static java.util.Objects.requireNonNull;

import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants;
import com.android.providers.media.photopicker.v2.sqlite.SelectSQLiteQueryBuilder;

import java.util.Locale;

public abstract class AlbumMediaSubQuery extends MediaQuery {
    @NonNull
    protected final String mAlbumId;
    @NonNull
    protected final String mAlbumAuthority;

    public AlbumMediaSubQuery(
            @NonNull Bundle queryArgs,
            @NonNull String albumId) {
        super(queryArgs);
        mAlbumAuthority = requireNonNull(queryArgs.getString("album_authority"));
        mAlbumId = requireNonNull(albumId);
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
                        "%s.%s = ?",
                        PickerSQLConstants.Table.ALBUM_MEDIA.name(),
                        KEY_ALBUM_ID
                ),
                mAlbumId
        );

        // Don't include cloud items if the album authority is not equal to the cloud authority.
        if (!mAlbumAuthority.equals(cloudAuthority)) {
            queryBuilder.appendWhereStandalone(
                    prependTableName(PickerSQLConstants.Table.ALBUM_MEDIA, KEY_CLOUD_ID)
                            + " IS NULL");
        }
    }
}
