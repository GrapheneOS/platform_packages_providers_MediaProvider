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

package com.android.providers.media.photopicker.sync;

import static android.provider.CloudMediaProviderContract.EXTRA_PROVIDER_CAPABILITIES;
import static android.provider.CloudMediaProviderContract.METHOD_GET_CAPABILITIES;

import static com.android.providers.media.PickerUriResolver.getAlbumUri;

import static java.util.Objects.requireNonNull;

import android.content.ContentProviderClient;
import android.content.Context;
import android.content.Intent;
import android.database.Cursor;
import android.net.Uri;
import android.os.Bundle;
import android.os.CancellationSignal;
import android.os.DeadObjectException;
import android.os.OperationCanceledException;
import android.os.RemoteException;
import android.provider.CloudMediaProviderContract;
import android.provider.CloudMediaProviderContract.SortOrder;
import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.util.List;

/**
 * A client class responsible for fetching results from cloud media provider implementations
 * (which could be cloud provider or local provider).
 */
public class CloudMediaProviderClient {
    private static final String TAG = "CloudMediaProviderClient";

    @NonNull
    private final Context mContext;

    @NonNull
    private final String mCloudProviderAuthority;

    private CloudMediaProviderClient(@NonNull Context context,
            @NonNull String cloudProviderAuthority) {
        mContext = requireNonNull(context);
        mCloudProviderAuthority = requireNonNull(cloudProviderAuthority);
    }

    /**
     * Create instance of this class.
     */
    public static CloudMediaProviderClient create(@NonNull Context context,
            @NonNull String cloudProviderAuthority) {
        return new CloudMediaProviderClient(context, cloudProviderAuthority);
    }

    /**
     * Method for querying CloudMediaProvider for media search result.
     * Note: This functions does not expect pagination args.
     */
    @Nullable
    public Cursor fetchSearchResultsFromCmp(
            @Nullable String suggestedMediaSetId,
            @Nullable String searchText,
            @SortOrder int sortOrder,
            @Nullable List<String> mimeTypes,
            int pageSize,
            @Nullable String resumePageToken,
            @Nullable CancellationSignal cancellationSignal) {
        if (suggestedMediaSetId == null && searchText == null) {
            throw new IllegalArgumentException(
                    "both suggestedMediaSet and searchText can not be null at once");
        }
        final Bundle queryArgs = new Bundle();
        queryArgs.putString(CloudMediaProviderContract.KEY_SEARCH_TEXT, searchText);
        queryArgs.putString(CloudMediaProviderContract.KEY_MEDIA_SET_ID, suggestedMediaSetId);
        queryArgs.putInt(CloudMediaProviderContract.EXTRA_PAGE_SIZE, pageSize);
        queryArgs.putString(CloudMediaProviderContract.EXTRA_PAGE_TOKEN, resumePageToken);
        queryArgs.putInt(CloudMediaProviderContract.EXTRA_SORT_ORDER, sortOrder);
        if (mimeTypes != null) {
            queryArgs.putStringArray(
                    Intent.EXTRA_MIME_TYPES,
                    mimeTypes.toArray(new String[mimeTypes.size()]));
        }

        Log.d(TAG, "Search results query sent to CMP: " + queryArgs);

        final Cursor cursor = mContext.getContentResolver().query(
                getCloudUriFromPath(CloudMediaProviderContract.URI_PATH_SEARCH_MEDIA),
                null, queryArgs, null);

        if (cursor == null) {
            Log.d(TAG, "Search results response from the CMP is null.");

        } else {
            Log.d(TAG, "Search results received from the CMP: " + cursor.getCount()
                    + " extras: " + cursor.getExtras());
        }
        return cursor;
    }

    /**
     * Method for querying CloudMediaProvider for search suggestions
     */
    @Nullable
    public Cursor fetchSearchSuggestionsFromCmp(@NonNull String prefixText,
            int limit,
            @Nullable CancellationSignal cancellationSignal) {
        final Bundle queryArgs = new Bundle();
        queryArgs.putString(CloudMediaProviderContract.KEY_PREFIX_TEXT, requireNonNull(prefixText));
        queryArgs.putInt(CloudMediaProviderContract.EXTRA_PAGE_SIZE, limit);

        Log.d(TAG, "Search suggestions query sent to CMP: " + queryArgs);

        final Cursor cursor = mContext.getContentResolver().query(
                getCloudUriFromPath(CloudMediaProviderContract.URI_PATH_SEARCH_SUGGESTION),
                null, queryArgs, null);

        if (cursor == null) {
            Log.d(TAG, "Search suggestions response from the CMP is null.");

        } else {
            Log.d(TAG, "Search suggestions received from the CMP: " + cursor.getCount()
                    + " extras: " + cursor.getExtras());
        }
        return cursor;
    }

    /**
     * Method for querying CloudMediaProvider for MediaCategories
     */
    @Nullable
    public Cursor fetchMediaCategoriesFromCmp(
            @Nullable String parentCategoryId,
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        if (queryArgs == null) {
            queryArgs = new Bundle();
        }
        queryArgs.putString(CloudMediaProviderContract.KEY_PARENT_CATEGORY_ID, parentCategoryId);

        Log.d(TAG, "Categories query sent to CMP: " + queryArgs);

        final Cursor cursor = mContext.getContentResolver().query(
                getCloudUriFromPath(CloudMediaProviderContract.URI_PATH_MEDIA_CATEGORY),
                null, queryArgs, cancellationSignal);

        if (cursor == null) {
            Log.d(TAG, "Categories response from the CMP is null.");

        } else {
            Log.d(TAG, "Categories received from the CMP: " + cursor.getCount()
                    + " extras: " + cursor.getExtras());
        }
        return cursor;
    }

    /**
     * Method for querying CloudMediaProvider for Albums
     */
    @Nullable
    public Cursor fetchAlbumsFromCmp(
            @Nullable Bundle queryArgs,
            @Nullable CancellationSignal cancellationSignal) {
        if (queryArgs == null) {
            queryArgs = new Bundle();
        }

        Log.d(TAG, "Albums query sent to CMP: " + queryArgs);

        final Cursor cursor = mContext.getContentResolver().query(
                getAlbumUri(mCloudProviderAuthority),
                null, queryArgs, cancellationSignal);

        if (cursor == null) {
            Log.d(TAG, "Albums response from the CMP is null.");
        } else {
            Log.d(TAG, "Albums received from the CMP: " + cursor.getCount()
                    + " extras: " + cursor.getExtras());
        }
        return cursor;
    }

    /**
     * Method for querying CloudMediaProvider for MediaSets
     */
    @Nullable
    public Cursor fetchMediaSetsFromCmp(
            @NonNull String mediaCategoryId, @Nullable String nextPageToken, int pageSize,
            @Nullable String[] mimeTypes, @Nullable CancellationSignal cancellationSignal)
            throws OperationCanceledException {
        final Bundle queryArgs = new Bundle();
        queryArgs.putString(CloudMediaProviderContract.KEY_MEDIA_CATEGORY_ID,
                requireNonNull(mediaCategoryId));
        queryArgs.putString(CloudMediaProviderContract.EXTRA_PAGE_TOKEN, nextPageToken);
        queryArgs.putInt(CloudMediaProviderContract.EXTRA_PAGE_SIZE, pageSize);
        queryArgs.putStringArray(Intent.EXTRA_MIME_TYPES, mimeTypes);

        Log.d(TAG, "Media sets query sent to CMP: " + queryArgs);

        final Cursor cursor = mContext.getContentResolver().query(
                getCloudUriFromPath(CloudMediaProviderContract.URI_PATH_MEDIA_SET),
                null, queryArgs, cancellationSignal);

        if (cursor == null) {
            Log.d(TAG, "Media sets response from the CMP is null.");

        } else {
            Log.d(TAG, "Media sets received from the CMP: " + cursor.getCount()
                    + " extras: " + cursor.getExtras());
        }
        return cursor;
    }

    /**
     * Method for querying Medias inside a  MediaSet
     */
    @Nullable
    public Cursor fetchMediasInMediaSetFromCmp(
            @NonNull String mediaSetId,
            @Nullable String pageToken,
            int pageSize,
            int sortOrder,
            @Nullable String[] mimeTypes,
            @Nullable CancellationSignal cancellationSignal) throws OperationCanceledException {
        final Bundle queryArgs = new Bundle();
        queryArgs.putString(CloudMediaProviderContract.KEY_MEDIA_SET_ID,
                requireNonNull(mediaSetId));
        queryArgs.putInt(CloudMediaProviderContract.EXTRA_PAGE_SIZE, pageSize);
        queryArgs.putString(CloudMediaProviderContract.EXTRA_PAGE_TOKEN, pageToken);
        queryArgs.putInt(CloudMediaProviderContract.EXTRA_SORT_ORDER, sortOrder);
        queryArgs.putStringArray(Intent.EXTRA_MIME_TYPES, mimeTypes);

        Log.d(TAG, "Media set content query sent to CMP: " + queryArgs);

        final Cursor cursor = mContext.getContentResolver().query(
                getCloudUriFromPath(CloudMediaProviderContract.URI_PATH_MEDIA_IN_MEDIA_SET),
                null, queryArgs, cancellationSignal);

        if (cursor == null) {
            Log.d(TAG, "Media set contents response from the CMP is null.");

        } else {
            Log.d(TAG, "Media set contents received from the CMP: " + cursor.getCount()
                    + " extras: " + cursor.getExtras());
        }
        return cursor;
    }

    private Uri getCloudUriFromPath(String uriPath) {
        return Uri.parse("content://" + mCloudProviderAuthority + "/" + uriPath);
    }

    /**
     * Fetches the {@link android.provider.CloudMediaProviderContract.Capabilities} from the
     * cloud media provider and returns them. In case there is an issue in fetching the
     * capabilities, this method returns the default capabilities.
     */
    @NonNull
    public CloudMediaProviderContract.Capabilities fetchCapabilities() {
        try (ContentProviderClient client = mContext
                .getContentResolver()
                .acquireUnstableContentProviderClient(mCloudProviderAuthority)) {
            if (client == null) {
                throw new NullPointerException("Null ContentProviderClient reference received");
            }
            final Bundle response = client.call(
                    METHOD_GET_CAPABILITIES,
                    /* arg */ null,
                    /* extras */ null);
            requireNonNull(response);

            final CloudMediaProviderContract.Capabilities capabilities =
                    response.getParcelable(EXTRA_PROVIDER_CAPABILITIES);
            requireNonNull(capabilities);
            Log.d(TAG, "Capabilities received from CMP: " + capabilities);

            return capabilities;
        } catch (DeadObjectException e) {
            Log.e(TAG, "Inactive CloudProvider process " + mCloudProviderAuthority, e);
            // Return default capabilities.
            return new CloudMediaProviderContract.Capabilities.Builder().build();
        } catch (RemoteException e) {
            Log.e(TAG, "Unable to fetch the capabilities response from "
                    + mCloudProviderAuthority, e);
            // Return default capabilities.
            return new CloudMediaProviderContract.Capabilities.Builder().build();
        } catch (RuntimeException e) {
            Log.e(TAG, "Could not fetch capabilities from " + mCloudProviderAuthority
                            + "due to " + e.getMessage(), e);
            // Return default capabilities.
            return new CloudMediaProviderContract.Capabilities.Builder().build();
        }
    }
}
