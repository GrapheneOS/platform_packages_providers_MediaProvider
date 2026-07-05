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

package com.android.providers.media.photopicker;

import static com.android.providers.media.photopicker.util.PickerDbTestUtils.LOCAL_ID_1;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getAlbumCursor;
import static com.android.providers.media.photopicker.util.PickerDbTestUtils.getMediaCategoriesCursor;

import android.content.res.AssetFileDescriptor;
import android.database.Cursor;
import android.database.MergeCursor;
import android.graphics.Point;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.provider.CloudMediaProvider;
import android.provider.CloudMediaProviderContract;

import java.io.FileNotFoundException;

public class LocalCategoryProvider extends CloudMediaProvider {
    public static final String AUTHORITY =
            "com.android.providers.media.photopicker.tests.localcategory";

    public static final MergeCursor DEFAULT_ALBUM_RESULTS = new MergeCursor(new Cursor[]{
            getAlbumCursor("local_album", 0L, /* coverId */ LOCAL_ID_1, AUTHORITY)
    });

    public static final MergeCursor DEFAULT_CATEGORY_RESULTS = new MergeCursor(new Cursor[]{
            getMediaCategoriesCursor(
                    CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS)
    });

    private static Cursor sMediaCategories = DEFAULT_CATEGORY_RESULTS;
    private static Cursor sAlbums = DEFAULT_ALBUM_RESULTS;

    public static void setMediaCategories(Cursor cursor) {
        sMediaCategories = cursor;
    }

    public static void setAlbums(Cursor cursor) {
        sAlbums = cursor;
    }

    @Override
    public boolean onCreate() {
        return true;
    }

    @Override
    public Cursor onQueryMedia(Bundle extras) {
        throw new UnsupportedOperationException("onQueryMedia not supported");
    }

    @Override
    public Cursor onQueryDeletedMedia(Bundle extras) {
        throw new UnsupportedOperationException("onQueryDeletedMedia not supported");
    }

    @Override
    public Cursor onQueryAlbums(Bundle extras) {
        return sAlbums;
    }

    @Override
    public Cursor onQueryMediaCategories(String parentCategoryId, Bundle extras,
            CancellationSignal cancellationSignal) {
        return sMediaCategories;
    }

    @Override
    public AssetFileDescriptor onOpenPreview(String mediaId, Point size, Bundle extras,
            CancellationSignal signal) throws FileNotFoundException {
        throw new UnsupportedOperationException("onOpenPreview not supported");
    }

    @Override
    public ParcelFileDescriptor onOpenMedia(String mediaId, Bundle extras,
            CancellationSignal signal) throws FileNotFoundException {
        throw new UnsupportedOperationException("onOpenMedia not supported");
    }

    @Override
    public Bundle onGetMediaCollectionInfo(Bundle extras) {
        throw new UnsupportedOperationException("onGetMediaCollectionInfo not supported");
    }
}
