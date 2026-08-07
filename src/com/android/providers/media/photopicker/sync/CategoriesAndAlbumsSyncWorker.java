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

import static com.android.providers.media.photopicker.sync.PickerSyncManager.EXTRA_MIME_TYPES;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_CLOUD_ONLY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_LOCAL_ONLY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_ALLOWED_PROVIDERS;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_AUTHORITY;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_CALLING_UID;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_INTENT_ACTION;
import static com.android.providers.media.photopicker.sync.PickerSyncManager.SYNC_WORKER_INPUT_SYNC_SOURCE;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markAlbumsSyncAsComplete;
import static com.android.providers.media.photopicker.sync.SyncTrackerRegistry.markCategoriesSyncAsComplete;
import static com.android.providers.media.photopicker.v2.sqlite.MediaGroupCursorUtils.MEDIA_COVER_ID_COLUMNS;
import static com.android.providers.media.photopicker.v2.sqlite.PickerMediaDatabaseUtil.getMediaPageQuery;
import static com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.CATEGORIES_COVER_ID_COLUMNS;
import static com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.CLOUD_CATEGORIES;
import static com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.CLOUD_PEOPLE_CATEGORY;
import static com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.LOCAL_CATEGORIES;
import static com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.LOCAL_CATEGORIES_WITH_SD_CARD;
import static com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.getPredefinedSortOrder;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.provider.CloudMediaProviderContract;
import android.provider.CloudMediaProviderContract.AlbumColumns;
import android.provider.CloudMediaProviderContract.MediaCategoryColumns;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.work.ListenableWorker;
import androidx.work.Worker;
import androidx.work.WorkerParameters;

import com.android.providers.media.MediaApplication;
import com.android.providers.media.photopicker.PickerSyncController;
import com.android.providers.media.photopicker.util.MimeFilterUtils;
import com.android.providers.media.photopicker.util.exceptions.RequestObsoleteException;
import com.android.providers.media.photopicker.v2.PickerNotificationSender;
import com.android.providers.media.photopicker.v2.model.AlbumsCursorWrapper;
import com.android.providers.media.photopicker.v2.model.FavoritesMediaQuery;
import com.android.providers.media.photopicker.v2.model.MediaGroup;
import com.android.providers.media.photopicker.v2.model.MediaQuery;
import com.android.providers.media.photopicker.v2.model.VideoMediaQuery;
import com.android.providers.media.photopicker.v2.sqlite.CategoriesAndAlbumsCacheUtils;
import com.android.providers.media.photopicker.v2.sqlite.ParameterizedQuery;
import com.android.providers.media.photopicker.v2.sqlite.PickerMediaDatabaseUtil;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.AlbumsTableColumns;
import com.android.providers.media.photopicker.v2.sqlite.PickerSQLConstants.CategoriesTableColumns;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * A {@link Worker} class responsible for fetching and caching categories and albums from
 * local and cloud providers in the background.
 */
public class CategoriesAndAlbumsSyncWorker extends Worker {
    private static final String TAG = "CategorySyncWorker";
    private static final int INVALID_SYNC_SOURCE = -1;

    private final Context mContext;
    private final CancellationSignal mCancellationSignal = new CancellationSignal();

    public CategoriesAndAlbumsSyncWorker(
            @NonNull Context context, @NonNull WorkerParameters parameters) {
        super(context, parameters);
        mContext = context;
    }

    @NonNull
    @Override
    public ListenableWorker.Result doWork() {
        if (getRunAttemptCount() > 0) {
            Log.w(TAG, "Worker retry was detected, ending this run in failure.");
            return ListenableWorker.Result.failure();
        }

        final int syncSource = getInputData().getInt(SYNC_WORKER_INPUT_SYNC_SOURCE,
                /* defaultValue */ INVALID_SYNC_SOURCE);
        final String authority = getInputData().getString(SYNC_WORKER_INPUT_AUTHORITY);
        final String[] mimeTypes = getInputData().getStringArray(EXTRA_MIME_TYPES);
        final String[] allowedProviders =
                getInputData().getStringArray(SYNC_WORKER_INPUT_ALLOWED_PROVIDERS);
        final String intentAction = getInputData().getString(SYNC_WORKER_INPUT_INTENT_ACTION);
        final int callingUid = getInputData().getInt(SYNC_WORKER_INPUT_CALLING_UID, -1);

        try {
            validateInputs(syncSource, authority, allowedProviders);

            Log.i(TAG, "Starting categories and albums sync from source "
                    + syncSource + " for " + authority);

            if (isStopped()) {
                throw new RequestObsoleteException("Work is stopped " + getId());
            }

            syncCategoriesAndAlbums(authority, mimeTypes, allowedProviders, intentAction,
                    callingUid);
            PickerNotificationSender.notifyCategoriesChange(mContext);

            Log.i(TAG, "Completed categories and albums sync from source "
                    + syncSource + " for " + authority);

            return ListenableWorker.Result.success();
        } catch (Exception e) {
            Log.e(TAG, "Could not complete categories and albums sync from source "
                    + syncSource + " for " + authority, e);
            return ListenableWorker.Result.failure();
        } finally {
            markAlbumsSyncAsComplete(syncSource, getId());
            markCategoriesSyncAsComplete(syncSource, getId());
        }
    }

    private void validateInputs(int syncSource, String authority, String[] allowedProviders) {
        Objects.requireNonNull(authority);
        if (syncSource != SYNC_LOCAL_ONLY && syncSource != SYNC_CLOUD_ONLY) {
            throw new IllegalArgumentException(
                    "Invalid categories and albums sync source " + syncSource);
        }
        if (allowedProviders == null || !Arrays.asList(allowedProviders).contains(authority)) {
            throw new IllegalArgumentException(
                    "Authority " + authority + " is not an enabled provider");
        }
    }

    /**
     * Syncs categories and albums for the target provider authority.
     *
     * @param authority The target provider authority to sync.
     * @param mimeTypes The mime types filter.
     * @param enabledProviders The list of allowed/enabled providers in the system.
     *                         For local syncs, this list is used to determine which provider's
     *                         media should be included when calculating counts/covers for merged
     *                         albums.
     */
    private void syncCategoriesAndAlbums(
            @NonNull String authority,
            @Nullable String[] mimeTypes,
            @Nullable String[] enabledProviders,
            @Nullable String intentAction,
            int callingUid)
            throws RequestObsoleteException {
        final List<String> mimeTypesList = mimeTypes == null || mimeTypes.length == 0 ? List.of()
                : Arrays.asList(mimeTypes);
        final List<String> enabledProvidersList = enabledProviders != null
                ? Arrays.asList(enabledProviders) : List.of();
        final CloudMediaProviderClient cloudMediaProviderClient =
                CloudMediaProviderClient.create(mContext, authority);

        if (isStopped()) {
            throw new RequestObsoleteException("Work is stopped " + getId());
        }

        final SQLiteDatabase database = PickerSyncController.getInstanceOrThrow()
                .getDbFacade().getDatabase();
        CategoriesAndAlbumsCacheUtils.clearCategoriesCache(database, authority, mimeTypesList);
        CategoriesAndAlbumsCacheUtils.clearAlbumsCache(database, authority, mimeTypesList);

        final MediaQuery mediaQuery = new MediaQuery(enabledProvidersList, mimeTypesList,
                intentAction, callingUid);
        final Bundle cmpQueryArgs = mediaQuery.prepareCMPQueryArgs();

        final boolean areCategoriesEnabled = PickerSyncController.getInstanceOrThrow()
                .getCategoriesState().areCategoriesEnabled(mContext, authority);
        final boolean isCloudAlbumsAsCategoryEnabled = areCategoriesEnabled
                && PickerSyncController.getInstanceOrThrow().getCategoriesState()
                        .isCloudAlbumsAsCategoryEnabled(mContext, authority);

        syncAlbums(authority, enabledProvidersList, cmpQueryArgs, mimeTypesList,
                cloudMediaProviderClient, isCloudAlbumsAsCategoryEnabled,
                intentAction, callingUid);

        final int syncSource = getInputData().getInt(SYNC_WORKER_INPUT_SYNC_SOURCE,
                /* defaultValue */ INVALID_SYNC_SOURCE);
        markAlbumsSyncAsComplete(syncSource, getId());
        syncCategories(authority, cmpQueryArgs, mimeTypesList, cloudMediaProviderClient,
                areCategoriesEnabled, isCloudAlbumsAsCategoryEnabled);
    }

    private void syncCategories(
            @NonNull String authority,
            @NonNull Bundle queryArgs,
            @NonNull List<String> mimeTypes,
            @NonNull CloudMediaProviderClient cloudMediaProviderClient,
            boolean areCategoriesEnabled,
            boolean isCloudAlbumsAsCategoryEnabled) {
        final List<ContentValues> categories = new ArrayList<>();
        if (areCategoriesEnabled) {
            try (Cursor cursor = cloudMediaProviderClient.fetchMediaCategoriesFromCmp(
                    /* parentCategoryId */ null, queryArgs, mCancellationSignal)) {
                if (cursor != null && cursor.moveToFirst()) {
                    final boolean isLocal = authority.equals(
                            PickerSyncController.getInstanceOrThrow().getLocalProvider());

                    final Set<String> validCategories = getValidCategories(isLocal,
                            isCloudAlbumsAsCategoryEnabled);

                    final int categoryTypeIndex = cursor.getColumnIndexOrThrow(
                            MediaCategoryColumns.MEDIA_CATEGORY_TYPE);
                    final int categoryIdIndex = cursor.getColumnIndexOrThrow(
                            MediaCategoryColumns.ID);
                    final int displayNameIndex = cursor.getColumnIndexOrThrow(
                            MediaCategoryColumns.DISPLAY_NAME);
                    final List<Integer> coverIdIndexes = new ArrayList<>();
                    for (String coverIdColumnName : MEDIA_COVER_ID_COLUMNS) {
                        final int columnIndex = cursor.getColumnIndex(coverIdColumnName);
                        if (columnIndex != -1) {
                            coverIdIndexes.add(columnIndex);
                        }
                    }

                    do {
                        if (isStopped()) {
                            throw new RequestObsoleteException("Work is stopped " + getId());
                        }

                        final String categoryType = cursor.getString(categoryTypeIndex);
                        if (categoryType == null) {
                            Log.w(TAG, "NULL category type received from the cursor, skipping.");
                            continue;
                        }
                        if (!validCategories.contains(categoryType)) {
                            Log.w(TAG, "Invalid category type " + categoryType
                                    + " received from the cursor, skipping.");
                            continue;
                        }

                        final String categoryId = cursor.getString(categoryIdIndex);
                        final String displayName = cursor.getString(displayNameIndex);

                        if (categoryId == null || displayName == null || categoryId.isEmpty()
                                || displayName.isEmpty()) {
                            Log.w(TAG, "Missing category ID or display name, skipping.");
                            continue;
                        }

                        ContentValues values = new ContentValues();
                        values.put(CategoriesTableColumns.CATEGORY_ID.getColumnName(),
                                categoryId);
                        values.put(CategoriesTableColumns.DISPLAY_NAME.getColumnName(),
                                displayName);
                        values.put(CategoriesTableColumns.CATEGORY_TYPE.getColumnName(),
                                categoryType);

                        for (int iteration = 0;
                                iteration < coverIdIndexes.size() && iteration
                                        < CATEGORIES_COVER_ID_COLUMNS.size();
                                iteration++) {
                            values.put(CATEGORIES_COVER_ID_COLUMNS.get(iteration).getColumnName(),
                                    cursor.getString(coverIdIndexes.get(iteration)));
                        }

                        values.put(CategoriesTableColumns.AUTHORITY.getColumnName(), authority);
                        values.put(CategoriesTableColumns.MIME_TYPE_FILTER.getColumnName(),
                                MimeFilterUtils.getMimeTypeFilterString(mimeTypes));
                        values.put(CategoriesTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                                getPredefinedSortOrder(MediaGroup.CATEGORY, categoryId));

                        categories.add(values);
                    } while (cursor.moveToNext());
                }
            } catch (Exception e) {
                Log.e(TAG, "Error syncing categories for " + authority, e);
            }
        }
        CategoriesAndAlbumsCacheUtils.insertCategories(
                PickerSyncController.getInstanceOrThrow()
                        .getDbFacade().getDatabase(),
                categories);
    }

    private Set<String> getValidCategories(boolean isLocal,
            boolean isCloudAlbumsAsCategoryEnabled) {
        if (isLocal) {
            final boolean isSdCardCategoryEnabled = MediaApplication.getConfigStore()
                    .isSdCardCategoryInPhotoPickerEnabled();
            return isSdCardCategoryEnabled ? LOCAL_CATEGORIES_WITH_SD_CARD : LOCAL_CATEGORIES;
        } else {
            return isCloudAlbumsAsCategoryEnabled ? CLOUD_CATEGORIES : CLOUD_PEOPLE_CATEGORY;
        }
    }

    private void syncAlbums(
            @NonNull String authority,
            @NonNull List<String> enabledProviders,
            @NonNull Bundle cmpQueryArgs,
            @NonNull List<String> mimeTypes,
            @NonNull CloudMediaProviderClient cloudMediaProviderClient,
            boolean isCloudAlbumsAsCategoryEnabled,
            @Nullable String intentAction,
            int callingUid) {
        final boolean isLocal = authority.equals(
                PickerSyncController.getInstanceOrThrow().getLocalProvider());
        final List<ContentValues> albums = new ArrayList<>();

        // Always query both albums and categories from local provider. Check if cloud provider
        // sends their albums as categories or not before querying cloud provider.
        boolean shouldQueryAlbumsFromCMP = isLocal || !isCloudAlbumsAsCategoryEnabled;
        if (shouldQueryAlbumsFromCMP) {
            albums.addAll(getAlbumsFromCMP(authority, mimeTypes, cloudMediaProviderClient,
                    cmpQueryArgs));
        }

        // Add default Camera album, if needed.
        if (isLocal && !hasCameraAlbum(albums)) {
            albums.add(getDefaultEmptyAlbum(authority, mimeTypes, AlbumColumns.ALBUM_ID_CAMERA));
        }

        // Add merged albums from local cache.
        if (isLocal) {
            // Merged albums are albums created in photopicker from cached data from both local and
            // cloud providers.
            final String localAuthority =
                    PickerSyncController.getInstanceOrThrow().getLocalProvider();
            final String cloudAuthority = PickerSyncController.getInstanceOrThrow()
                    .getCloudProviderOrDefault(/* defaultValue */ null);

            final String effectiveLocalAuthority = (enabledProviders.contains(localAuthority))
                    ? localAuthority : null;
            final String effectiveCloudAuthority =
                    (cloudAuthority != null && (enabledProviders.contains(cloudAuthority)))
                        ? cloudAuthority : null;

            albums.addAll(getMergedAlbums(
                    PickerSyncController.getInstanceOrThrow().getDbFacade().getDatabase(),
                    effectiveLocalAuthority,
                    effectiveCloudAuthority,
                    mimeTypes,
                    intentAction,
                    callingUid));
        }

        CategoriesAndAlbumsCacheUtils.insertAlbums(
                PickerSyncController.getInstanceOrThrow()
                        .getDbFacade().getDatabase(),
                albums);
    }

    private boolean hasCameraAlbum(List<ContentValues> albums) {
        for (ContentValues album : albums) {
            if (AlbumColumns.ALBUM_ID_CAMERA.equals(album.getAsString(
                    AlbumsTableColumns.ALBUM_ID.getColumnName()))) {
                return true;
            }
        }
        return false;
    }

    private List<ContentValues> getAlbumsFromCMP(
            @NonNull String authority,
            @NonNull List<String> mimeTypes,
            @NonNull CloudMediaProviderClient cloudMediaProviderClient,
            @NonNull Bundle queryArgs) {
        final List<ContentValues> albums = new ArrayList<>();

        try (Cursor cursor =
                     cloudMediaProviderClient.fetchAlbumsFromCmp(queryArgs, mCancellationSignal)) {
            if (cursor != null && cursor.moveToFirst()) {
                final int albumIdIndex = cursor.getColumnIndexOrThrow(AlbumColumns.ID);
                final int displayNameIndex =
                        cursor.getColumnIndexOrThrow(AlbumColumns.DISPLAY_NAME);
                final int dateTakenIndex = cursor.getColumnIndexOrThrow(
                        AlbumColumns.DATE_TAKEN_MILLIS);
                final int mediaCoverIndex = cursor.getColumnIndexOrThrow(
                        AlbumColumns.MEDIA_COVER_ID);
                final int mediaCountIndex = cursor.getColumnIndexOrThrow(AlbumColumns.MEDIA_COUNT);

                do {
                    final String albumId = cursor.getString(albumIdIndex);
                    final String displayName = cursor.getString(displayNameIndex);
                    final long dateTakenMs = cursor.getLong(dateTakenIndex);
                    final String coverId = cursor.getString(mediaCoverIndex);
                    final int mediaCount = cursor.getInt(mediaCountIndex);

                    if (albumId == null || displayName == null || coverId == null
                            || albumId.isEmpty() || displayName.isEmpty()) {
                        Log.w(TAG, "Missing required album field received, skipping row.");
                        continue;
                    }

                    ContentValues values = new ContentValues();
                    values.put(AlbumsTableColumns.ALBUM_ID.getColumnName(), albumId);
                    values.put(AlbumsTableColumns.DISPLAY_NAME.getColumnName(), displayName);
                    values.put(AlbumsTableColumns.DATE_TAKEN_MS.getColumnName(), dateTakenMs);
                    values.put(AlbumsTableColumns.COVER_ID.getColumnName(), coverId);
                    values.put(AlbumsTableColumns.MEDIA_COUNT.getColumnName(), mediaCount);
                    values.put(AlbumsTableColumns.AUTHORITY.getColumnName(), authority);
                    values.put(AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName(),
                            MimeFilterUtils.getMimeTypeFilterString(mimeTypes));
                    values.put(
                            AlbumsTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                            getPredefinedSortOrder(MediaGroup.ALBUM, albumId));

                    albums.add(values);
                } while (cursor.moveToNext());
            }
        } catch (Exception e) {
            Log.e(TAG, "Error syncing albums for " + authority, e);
        }

        return albums;
    }

    private ContentValues getDefaultEmptyAlbum(@Nullable String authority,
            @NonNull List<String> mimeTypes, @NonNull String albumId) {
        ContentValues values = new ContentValues();
        values.put(AlbumsTableColumns.ALBUM_ID.getColumnName(), albumId);
        values.put(AlbumsTableColumns.DISPLAY_NAME.getColumnName(),
                PickerMediaDatabaseUtil.getLocalizedDisplayName(
                        albumId, mContext, albumId));
        values.put(AlbumsTableColumns.DATE_TAKEN_MS.getColumnName(), Long.MAX_VALUE);
        values.put(AlbumsTableColumns.COVER_ID.getColumnName(), AlbumsCursorWrapper.EMPTY_MEDIA_ID);
        values.put(AlbumsTableColumns.MEDIA_COUNT.getColumnName(), 0);
        values.put(AlbumsTableColumns.AUTHORITY.getColumnName(), authority);
        values.put(AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName(),
                MimeFilterUtils.getMimeTypeFilterString(mimeTypes));
        values.put(
                AlbumsTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                getPredefinedSortOrder(MediaGroup.ALBUM, albumId));
        return values;
    }

    private List<ContentValues> getMergedAlbums(
            @NonNull SQLiteDatabase database,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            @NonNull List<String> mimeTypes,
            @Nullable String intentAction,
            int callingUid) {
        final List<ContentValues> albums = new ArrayList<>();
        if (localAuthority == null && cloudAuthority == null) {
            Log.e(TAG, "Cannot sync merged albums when no providers are available");
            return albums;
        }

        List<String> providers = new ArrayList<>();
        if (localAuthority != null) providers.add(localAuthority);
        if (cloudAuthority != null) providers.add(cloudAuthority);

        ContentValues videosAlbum = getVideosAlbum(database, localAuthority, cloudAuthority,
                providers, mimeTypes, intentAction, callingUid);
        if (videosAlbum != null) {
            albums.add(videosAlbum);
        }

        ContentValues favoritesAlbum = getFavoritesAlbum(database, localAuthority, cloudAuthority,
                providers, mimeTypes, intentAction, callingUid);
        Objects.requireNonNull(favoritesAlbum);
        albums.add(favoritesAlbum);

        return albums;
    }

    @Nullable
    private ContentValues getVideosAlbum(
            @NonNull SQLiteDatabase database,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            @NonNull List<String> providers,
            @NonNull List<String> mimeTypes,
            @Nullable String intentAction,
            int callingUid) {
        final VideoMediaQuery videoMediaQuery =
                new VideoMediaQuery(providers,
                        mimeTypes,
                        intentAction,
                        callingUid,
                        /* pageSize= */ 1);

        if (!videoMediaQuery.shouldDisplayVideosAlbum()) {
            return null;
        }

        ContentValues album = getMergedAlbumFromDatabase(database, localAuthority, cloudAuthority,
                mimeTypes,
                CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS, videoMediaQuery);

        // Always display Videos album when cloud authority is not null.
        if (album == null && cloudAuthority != null) {
            return getDefaultEmptyAlbum(localAuthority, mimeTypes,
                    CloudMediaProviderContract.AlbumColumns.ALBUM_ID_VIDEOS);
        }

        return album;
    }

    @NonNull
    private ContentValues getFavoritesAlbum(
            @NonNull SQLiteDatabase database,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            @NonNull List<String> providers,
            @NonNull List<String> mimeTypes,
            @Nullable String intentAction,
            int callingUid) {
        FavoritesMediaQuery query =
                new FavoritesMediaQuery(providers,
                        mimeTypes,
                        intentAction,
                        callingUid,
                        /* pageSize= */ 1);

        ContentValues album = getMergedAlbumFromDatabase(database, localAuthority, cloudAuthority,
                mimeTypes, CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES, query);

        if (album == null) {
            return getDefaultEmptyAlbum(localAuthority, mimeTypes,
                    CloudMediaProviderContract.AlbumColumns.ALBUM_ID_FAVORITES);
        }

        return album;
    }

    @Nullable
    private ContentValues getMergedAlbumFromDatabase(
            @NonNull SQLiteDatabase database,
            @Nullable String localAuthority,
            @Nullable String cloudAuthority,
            @NonNull List<String> mimeTypes,
            @NonNull String mergedAlbumId,
            @NonNull MediaQuery query) {
        ContentValues values = null;

        final ParameterizedQuery pageQuery = getMediaPageQuery(
                mContext,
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
                final String queryAuthority = pickerDBResponse.getString(
                        pickerDBResponse.getColumnIndexOrThrow(
                                PickerSQLConstants.MediaResponse.AUTHORITY.getProjectedName()));
                long dateTakenMs = pickerDBResponse.getLong(pickerDBResponse.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.DATE_TAKEN_MS.getProjectedName()));
                String coverId = pickerDBResponse.getString(pickerDBResponse.getColumnIndexOrThrow(
                        PickerSQLConstants.MediaResponse.MEDIA_ID.getProjectedName()));

                values = new ContentValues();
                values.put(AlbumsTableColumns.ALBUM_ID.getColumnName(), mergedAlbumId);
                values.put(AlbumsTableColumns.DISPLAY_NAME.getColumnName(),
                        PickerMediaDatabaseUtil.getLocalizedDisplayName(
                                mergedAlbumId, mContext, mergedAlbumId));
                values.put(AlbumsTableColumns.DATE_TAKEN_MS.getColumnName(), dateTakenMs);
                values.put(AlbumsTableColumns.COVER_ID.getColumnName(), coverId);
                // keep default as 0 to skip calculating it since it is not used anywhere today
                values.put(AlbumsTableColumns.MEDIA_COUNT.getColumnName(), 0);
                values.put(AlbumsTableColumns.AUTHORITY.getColumnName(), queryAuthority);
                values.put(AlbumsTableColumns.MIME_TYPE_FILTER.getColumnName(),
                        MimeFilterUtils.getMimeTypeFilterString(mimeTypes));
                values.put(AlbumsTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                        getPredefinedSortOrder(MediaGroup.ALBUM, mergedAlbumId));
            }
        }
        return values;
    }

    @Override
    public void onStopped() {
        Log.w(TAG, "Worker stopped. Clearing pending futures.");
        mCancellationSignal.cancel();
        final int syncSource = getInputData().getInt(SYNC_WORKER_INPUT_SYNC_SOURCE,
                /* defaultValue */ INVALID_SYNC_SOURCE);
        if (syncSource != INVALID_SYNC_SOURCE) {
            markAlbumsSyncAsComplete(syncSource, getId());
            markCategoriesSyncAsComplete(syncSource, getId());
        }
    }
}
