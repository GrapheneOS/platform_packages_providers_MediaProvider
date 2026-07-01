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

package com.android.providers.media.photopicker.v2.model;

import android.os.Bundle;

import androidx.annotation.Nullable;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;

/**
 * Represents a user initiated search request. Each search request needs to be served with search
 * results data. This class and it's sub-classes contains properties of a search request.
 */
public abstract class SearchRequest {
    // A list of mime type filters all in lowercase, sorted by natural order.
    @Nullable
    protected final List<String> mMimeTypes;
    @Nullable
    protected String mLocalSyncResumeKey;
    @Nullable
    protected String mLocalAuthority;
    @Nullable
    protected String mCloudSyncResumeKey;
    @Nullable
    protected String mCloudAuthority;

    /**
     * Creates an instance of {@link SearchRequest} with resume keys set as null.
     * Only use this method to create a new search request item that has not been synced with the
     * CMPs yet.
     *
     * @param extras Bundle with input parameters.
     * @return A new instance of {@link SearchRequest}.
     */
    public static SearchRequest create(Bundle extras) {
        final List<String> mimeTypes = extras.getStringArrayList("mime_types") != null
                ? new ArrayList<>(extras.getStringArrayList("mime_types")) : null;
        final String rawSearchText = extras.getString("search_text");
        final String searchText = rawSearchText == null ? null : rawSearchText.trim();
        final String mediaSetId = extras.getString("media_set_id");
        final String suggestionAuthority = extras.getString("authority");
        final String searchSuggestionType = extras.getString("search_suggestion_type");

        if (searchSuggestionType != null) {
            return new SearchSuggestionRequest(
                mimeTypes,
                searchText,
                mediaSetId,
                suggestionAuthority,
                searchSuggestionType
            );
        } else {
            return new SearchTextRequest(
                    mimeTypes,
                    searchText
            );
        }
    }

    protected SearchRequest(
            @Nullable List<String> rawMimeTypes,
            @Nullable String localSyncResumeKey,
            @Nullable String localAuthority,
            @Nullable String cloudSyncResumeKey,
            @Nullable String cloudAuthority
    ) {
        if (rawMimeTypes != null) {
            mMimeTypes = new ArrayList<>();
            for (String mimeType : rawMimeTypes) {
                mMimeTypes.add(mimeType.toLowerCase(Locale.ROOT));
            }
            mMimeTypes.sort(Comparator.naturalOrder());
        } else {
            mMimeTypes = null;
        }

        mLocalSyncResumeKey = localSyncResumeKey;
        mLocalAuthority = localAuthority;
        mCloudSyncResumeKey = cloudSyncResumeKey;
        mCloudAuthority = cloudAuthority;
    }

    @Nullable
    public List<String> getMimeTypes() {
        return mMimeTypes;
    }

    @Nullable
    public String getLocalSyncResumeKey() {
        return mLocalSyncResumeKey;
    }

    /**
     * Set the local sync resume key for a given search request.
     */
    public void setLocalSyncResumeKey(
            @Nullable String localSyncResumeKey) {
        this.mLocalSyncResumeKey = localSyncResumeKey;
    }

    public String getLocalAuthority() {
        return mLocalAuthority;
    }

    @Nullable
    public String getCloudSyncResumeKey() {
        return mCloudSyncResumeKey;
    }

    /**
     * Set the cloud sync resume key for a given search request.
     */
    public void setCloudResumeKey(@Nullable String cloudSyncResumeKey) {
        this.mCloudSyncResumeKey = cloudSyncResumeKey;
    }

    public String getCloudAuthority() {
        return mCloudAuthority;
    }
}

