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

import static androidx.annotation.VisibleForTesting.PACKAGE_PRIVATE;

import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_DATE_TAKEN_MS;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_DURATION_MS;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_ID;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_MIME_TYPE;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_SIZE_BYTES;
import static com.android.providers.media.photopicker.data.PickerDbFacade.KEY_STANDARD_MIME_TYPE_EXTENSION;
import static com.android.providers.media.photopicker.v2.model.MediaGroup.ALBUM;
import static com.android.providers.media.photopicker.v2.model.MediaGroup.CATEGORY;

import static java.util.Objects.requireNonNull;

import android.provider.CloudMediaProviderContract;
import android.provider.CloudMediaProviderContract.AlbumColumns;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;

import com.android.providers.media.photopicker.v2.model.MediaGroup;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.Set;

/**
 * Helper class that keeps track of Picker related Constants.
 */
public class PickerSQLConstants {
    public static final int DEFAULT_SEARCH_SUGGESTIONS_LIMIT = 50;
    public static final int DEFAULT_SEARCH_HISTORY_SUGGESTIONS_LIMIT = 3;
    public static String EXTRA_SEARCH_REQUEST_ID = "search_request_id";
    public static String EXTRA_SEARCH_PROVIDER_AUTHORITIES = "search_provider_authorities";
    static final String COUNT_COLUMN = "Count";
    public static final String ROW_NUM_ALIAS = "row_num";
    public static final String PREDEFINED_SORT_ORDER_COLUMN = "predefined_sort_order";

    // Pinned albums and categories have a predefined order that they should be displayed in.
    public static final List<Pair<MediaGroup, String>> PINNED_CATEGORIES_AND_ALBUMS_ORDER = List.of(
            new Pair<>(ALBUM, AlbumColumns.ALBUM_ID_FAVORITES),
            new Pair<>(ALBUM, AlbumColumns.ALBUM_ID_CAMERA),
            new Pair<>(CATEGORY, CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS),
            new Pair<>(CATEGORY, CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS),
            new Pair<>(CATEGORY, CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_USER_ALBUMS),
            new Pair<>(CATEGORY, CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_APP_FOLDERS),
            new Pair<>(ALBUM, AlbumColumns.ALBUM_ID_DOWNLOADS),
            new Pair<>(ALBUM, AlbumColumns.ALBUM_ID_SCREENSHOTS),
            new Pair<>(ALBUM, AlbumColumns.ALBUM_ID_VIDEOS),
            new Pair<>(CATEGORY, CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_SD_CARD)
    );

    // Set of people and pets cloud categories.
    public static final Set<String> CLOUD_PEOPLE_CATEGORY = Set.of(
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS
    );

    // Set of known cloud categories.
    public static final Set<String> CLOUD_CATEGORIES = Set.of(
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_PEOPLE_AND_PETS,
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_USER_ALBUMS
    );

    // Set of known local categories.
    public static final Set<String> LOCAL_CATEGORIES = Set.of(
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS,
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_APP_FOLDERS
    );

    // Set of known local categories if SD card flag is enabled.
    public static final Set<String> LOCAL_CATEGORIES_WITH_SD_CARD = Set.of(
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_DEVICE_FOLDERS,
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_APP_FOLDERS,
            CloudMediaProviderContract.MEDIA_CATEGORY_TYPE_SD_CARD
    );

    /**
     * Resolves the predefined sort order for the given media group type and ID.
     */
    public static int getPredefinedSortOrder(@NonNull MediaGroup mediaGroup, @NonNull String id) {
        Objects.requireNonNull(mediaGroup);
        Objects.requireNonNull(id);
        int index = PINNED_CATEGORIES_AND_ALBUMS_ORDER.indexOf(new Pair<>(mediaGroup, id));
        if (index != -1) {
            return index;
        }
        return Integer.MAX_VALUE;
    }

    /**
     * An enum that holds the table names in Picker DB
     */
    public enum Table {
        MEDIA,
        ALBUM_MEDIA,
        SEARCH_REQUEST,
        SEARCH_RESULT_MEDIA,
        SEARCH_HISTORY,
        SEARCH_SUGGESTION,
        MEDIA_SETS,
        MEDIA_IN_MEDIA_SETS,
        CATEGORIES,
        ALBUMS
    }

    /**
     * An enum that holds the columns names for the Available Providers query response.
     */
    public enum AvailableProviderResponse {
        AUTHORITY("authority"),
        MEDIA_SOURCE("media_source"),
        UID("uid"),
        DISPLAY_NAME("display_name");

        private final String mColumnName;

        AvailableProviderResponse(String columnName) {
            this.mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    public enum CollectionInfoResponse {
        AUTHORITY("authority"),
        COLLECTION_ID("collection_id"),
        ACCOUNT_NAME("account_name");

        private final String mColumnName;

        CollectionInfoResponse(String columnName) {
            this.mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    /**
     * An enum that holds the DB columns names and projections for the Album SQL query response.
     */
    public enum AlbumResponse {
        ALBUM_ID(CloudMediaProviderContract.AlbumColumns.ID),
        PICKER_ID("picker_id"),
        AUTHORITY("authority"),
        DATE_TAKEN(CloudMediaProviderContract.AlbumColumns.DATE_TAKEN_MILLIS),
        ALBUM_NAME(CloudMediaProviderContract.AlbumColumns.DISPLAY_NAME),
        UNWRAPPED_COVER_URI("unwrapped_cover_uri"),
        COVER_MEDIA_SOURCE("media_source");

        private final String mColumnName;

        AlbumResponse(@NonNull String columnName) {
            requireNonNull(columnName);
            this.mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    /**
     * @param columnName Input album column name.
     * @return Corresponding enum AlbumResponse to the given column name.
     * @throws IllegalArgumentException if the column name does not correspond to a AlbumResponse
     * enum.
     */
    public static AlbumResponse mapColumnNameToAlbumResponseColumn(String columnName)
            throws IllegalArgumentException {
        for (AlbumResponse albumResponseColumn : AlbumResponse.values()) {
            if (albumResponseColumn.getColumnName().equalsIgnoreCase(columnName)) {
                return albumResponseColumn;
            }
        }
        throw new IllegalArgumentException(columnName + " does not exist. Available data: "
                + Arrays.toString(PickerSQLConstants.AlbumResponse.values()));
    }


    /**
     * An enum that holds the projected names for the Items per Month SQL query response.
     * YEAR_TAKEN: Represents the year, formatted as yyyy, considering local time.
     * MONTH_TAKEN: Represents the month, formatted as MM, considering local time.
     * ITEM_COUNT: Represents the count of items.
     */
    public enum ItemsPerMonthResponse {
        YEAR_TAKEN("year_taken"),
        MONTH_TAKEN("month_taken"),
        ITEM_COUNT("item_count");
        @NonNull
        private final String mProjectedName;

        ItemsPerMonthResponse(@NonNull String projectedName) {
            this.mProjectedName = projectedName;
        }

        @NonNull
        public String getProjectedName() {
            return mProjectedName;
        }
    }

    /**
     * An enum that holds the DB columns names and projected names for the Media SQL query response.
     */
    public enum MediaResponse {
        MEDIA_ID(CloudMediaProviderContract.MediaColumns.ID),
        AUTHORITY(CloudMediaProviderContract.MediaColumns.AUTHORITY),
        MEDIA_SOURCE("media_source"),
        WRAPPED_URI("wrapped_uri"),
        UNWRAPPED_URI("unwrapped_uri"),
        PICKER_ID(KEY_ID, "picker_id"),
        DATE_TAKEN_MS(KEY_DATE_TAKEN_MS, CloudMediaProviderContract.MediaColumns.DATE_TAKEN_MILLIS),
        SIZE_IN_BYTES(KEY_SIZE_BYTES, CloudMediaProviderContract.MediaColumns.SIZE_BYTES),
        MIME_TYPE(KEY_MIME_TYPE, CloudMediaProviderContract.MediaColumns.MIME_TYPE),
        STANDARD_MIME_TYPE(KEY_STANDARD_MIME_TYPE_EXTENSION,
                CloudMediaProviderContract.MediaColumns.STANDARD_MIME_TYPE_EXTENSION),
        DURATION_MS(KEY_DURATION_MS, CloudMediaProviderContract.MediaColumns.DURATION_MILLIS),
        WIDTH(com.android.providers.media.photopicker.data.PickerDbFacade.KEY_WIDTH,
                CloudMediaProviderContract.MediaColumns.WIDTH),
        HEIGHT(com.android.providers.media.photopicker.data.PickerDbFacade.KEY_HEIGHT,
                CloudMediaProviderContract.MediaColumns.HEIGHT),
        IS_PRE_GRANTED("is_pre_granted");

        @Nullable
        private final String mColumnName;
        @NonNull
        private final String mProjectedName;

        MediaResponse(@NonNull String dbColumnName, @NonNull String projectedName) {
            this.mColumnName = dbColumnName;
            this.mProjectedName = projectedName;
        }

        MediaResponse(@NonNull String projectedName) {
            this.mColumnName = null;
            this.mProjectedName = projectedName;
        }

        @Nullable
        public String getColumnName() {
            return mColumnName;
        }

        @NonNull
        public String getProjectedName() {
            return mProjectedName;
        }
    }

    public enum MediaResponseExtras {
        PREV_PAGE_ID("prev_page_picker_id"),
        PREV_PAGE_DATE_TAKEN("prev_page_date_taken"),
        NEXT_PAGE_ID("next_page_picker_id"),
        NEXT_PAGE_DATE_TAKEN("next_page_date_taken"),
        ITEMS_BEFORE_COUNT("items_before_count"),
        ITEMS_AFTER_COUNT("items_after_count");

        private final String mKey;

        MediaResponseExtras(String key) {
            mKey = key;
        }

        public String getKey() {
            return mKey;
        }
    }

    public enum SearchRequestTableColumns {
        SEARCH_REQUEST_ID("_id"),
        LOCAL_SYNC_RESUME_KEY("local_sync_resume_key"),
        LOCAL_AUTHORITY("local_authority"),
        CLOUD_SYNC_RESUME_KEY("cloud_sync_resume_key"),
        CLOUD_AUTHORITY("cloud_authority"),
        SEARCH_TEXT("search_text"),
        MEDIA_SET_ID("media_set_id"),
        SUGGESTION_TYPE("suggestion_type"),
        SUGGESTION_AUTHORITY("suggestion_authority"),
        MIME_TYPES("mime_types");

        private final String mColumnName;

        SearchRequestTableColumns(@NonNull String columnName) {
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    @VisibleForTesting(otherwise = PACKAGE_PRIVATE)
    public enum SearchResultMediaTableColumns {
        PICKER_ID("_id"),
        SEARCH_REQUEST_ID("search_request_id"),
        LOCAL_ID("local_id"),
        CLOUD_ID("cloud_id");

        private final String mColumnName;

        SearchResultMediaTableColumns(@NonNull String columnName) {
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }


    @VisibleForTesting(otherwise = PACKAGE_PRIVATE)
    public enum SearchHistoryTableColumns {
        PICKER_ID("_id"),
        AUTHORITY("authority"),
        SEARCH_TEXT("search_text"),
        MEDIA_SET_ID("media_set_id"),
        COVER_MEDIA_ID("cover_media_id"),
        CREATION_TIME_MS("creation_time_ms");

        private final String mColumnName;

        SearchHistoryTableColumns(@NonNull String columnName) {
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    @VisibleForTesting(otherwise = PACKAGE_PRIVATE)
    public enum SearchSuggestionsTableColumns {
        PICKER_ID("_id"),
        AUTHORITY("authority"),
        SEARCH_TEXT("search_text"),
        MEDIA_SET_ID("media_set_id"),
        COVER_MEDIA_ID("cover_media_id"),
        SUGGESTION_TYPE("suggestion_type"),
        CREATION_TIME_MS("creation_time_ms");

        private final String mColumnName;

        SearchSuggestionsTableColumns(@NonNull String columnName) {
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    public enum MediaSetsTableColumns {
        PICKER_ID("_id"),
        CATEGORY_ID("category_id"),
        MEDIA_SET_ID("media_set_id"),
        DISPLAY_NAME("display_name"),
        COVER_ID("cover_id"),
        MEDIA_SET_AUTHORITY("media_set_authority"),
        MIME_TYPE_FILTER("mime_type_filter"),
        MEDIA_IN_MEDIA_SET_SYNC_RESUME_KEY("media_in_media_set_sync_resume_key");

        private final String mColumnName;

        MediaSetsTableColumns(@NonNull String columnName) {
            Objects.requireNonNull(columnName);
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }


    public enum SearchSuggestionsResponseColumns {
        AUTHORITY("authority"),
        MEDIA_SET_ID("media_set_id"),
        SEARCH_TEXT("display_text"),
        COVER_MEDIA_URI("cover_media_uri"),
        SUGGESTION_TYPE("suggestion_type");

        private final String mProjection;

        SearchSuggestionsResponseColumns(@NonNull String projection) {
            mProjection = projection;
        }

        public String getProjection() {
            return mProjection;
        }
    }

    public enum MediaInMediaSetsTableColumns {
        PICKER_ID("_id"),
        LOCAL_ID("local_id"),
        CLOUD_ID("cloud_id"),
        MEDIA_SETS_PICKER_ID("media_set_picker_id");

        private final String mColumnName;

        MediaInMediaSetsTableColumns(@NonNull String columnName) {
            Objects.requireNonNull(columnName);
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    public enum MediaGroupResponseColumns {
        /** Type of media group - Album, Category or MediaSet. This cannot be null. */
        MEDIA_GROUP("media_group"),
        /** Identifier received from CMP. This cannot be null. */
        GROUP_ID("group_id"),
        /** Identifier used in Picker Backend, if any. */
        PICKER_ID("picker_id"),
        /** Display name for the group, if any. */
        DISPLAY_NAME("display_name"),
        /** Source provider's authority. */
        AUTHORITY("authority"),
        /** Cover image Uri for the group. */
        UNWRAPPED_COVER_URI("unwrapped_cover_uri"),
        /** Additional cover image Uri for the category. */
        ADDITIONAL_UNWRAPPED_COVER_URI_1("additional_cover_uri_1"),
        /** Additional cover image Uri for the category. */
        ADDITIONAL_UNWRAPPED_COVER_URI_2("additional_cover_uri_2"),
        /** Additional cover image Uri for the category. */
        ADDITIONAL_UNWRAPPED_COVER_URI_3("additional_cover_uri_3"),
        /** If the media group is category, this will be populated with the category type. */
        CATEGORY_TYPE("category_type"),
        /** True, if the media category is leaf category which contains media sets,
         * otherwise false. */
        IS_LEAF_CATEGORY("is_leaf_category"),
        /** If the media group has a badge, this will be populated with the badge icon uri. */
        BADGE_ICON_URI("badge_icon_uri");

        private final String mColumnName;

        MediaGroupResponseColumns(@NonNull String columnName) {
            Objects.requireNonNull(columnName);
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    /**
     * An enum that holds the column names for the categories cache table.
     */
    public enum CategoriesTableColumns {
        PICKER_ID("_id"),
        CATEGORY_ID("category_id"),
        DISPLAY_NAME("display_name"),
        CATEGORY_TYPE("category_type"),
        COVER_ID1("cover_id1"),
        COVER_ID2("cover_id2"),
        COVER_ID3("cover_id3"),
        COVER_ID4("cover_id4"),
        AUTHORITY("authority"),
        MIME_TYPE_FILTER("mime_type_filter"),
        PREDEFINED_SORT_ORDER(PREDEFINED_SORT_ORDER_COLUMN);

        private final String mColumnName;

        CategoriesTableColumns(@NonNull String columnName) {
            Objects.requireNonNull(columnName);
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    public static final List<CategoriesTableColumns> CATEGORIES_COVER_ID_COLUMNS = List.of(
            CategoriesTableColumns.COVER_ID1,
            CategoriesTableColumns.COVER_ID2,
            CategoriesTableColumns.COVER_ID3,
            CategoriesTableColumns.COVER_ID4
    );

    /**
     * An enum that holds the column names for the albums cache table.
     */
    public enum AlbumsTableColumns {
        PICKER_ID("_id"),
        ALBUM_ID("album_id"),
        DISPLAY_NAME("display_name"),
        DATE_TAKEN_MS(KEY_DATE_TAKEN_MS),
        COVER_ID("cover_id"),
        MEDIA_COUNT("media_count"),
        AUTHORITY("authority"),
        MIME_TYPE_FILTER("mime_type_filter"),
        PREDEFINED_SORT_ORDER(PREDEFINED_SORT_ORDER_COLUMN);

        private final String mColumnName;

        AlbumsTableColumns(@NonNull String columnName) {
            Objects.requireNonNull(columnName);
            mColumnName = columnName;
        }

        public String getColumnName() {
            return mColumnName;
        }
    }

    // The group type bit is packed into the 32nd bit of the picker_id (0 for CATEGORY, 1 for ALBUM)
    // to prevent picker_id collisions between categories and albums in the merged UNION cursor.
    // This bit-packing approach assumes the underlying _id column won't exceed 31 bits, which is
    // a safe assumption for a local cache table.
    public static final long CATEGORY_PICKER_ID_PREFIX = 0L;
    public static final long ALBUM_PICKER_ID_PREFIX = 1L << 31;

    public static final String[] CATEGORIES_AND_ALBUMS_PROJECTION = new String[] {
            MediaGroupResponseColumns.MEDIA_GROUP.getColumnName(),
            MediaGroupResponseColumns.GROUP_ID.getColumnName(),
            MediaGroupResponseColumns.PICKER_ID.getColumnName(),
            MediaGroupResponseColumns.DISPLAY_NAME.getColumnName(),
            MediaGroupResponseColumns.AUTHORITY.getColumnName(),
            MediaGroupResponseColumns.UNWRAPPED_COVER_URI.getColumnName(),
            MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_1.getColumnName(),
            MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_2.getColumnName(),
            MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_3.getColumnName(),
            MediaGroupResponseColumns.CATEGORY_TYPE.getColumnName(),
            MediaGroupResponseColumns.IS_LEAF_CATEGORY.getColumnName()
    };

    /**
     * Helper to return the projection array for querying categories from cache database.
     */
    @NonNull
    public static String[] getCategoriesCacheProjection() {
        final String authorityColumn = CategoriesTableColumns.AUTHORITY.getColumnName();
        return new String[]{
                "'" + MediaGroup.CATEGORY.name() + "' AS "
                        + MediaGroupResponseColumns.MEDIA_GROUP.getColumnName(),
                CategoriesTableColumns.CATEGORY_ID.getColumnName() + " AS "
                        + MediaGroupResponseColumns.GROUP_ID.getColumnName(),
                "((" + CATEGORY_PICKER_ID_PREFIX + ") | "
                        + CategoriesTableColumns.PICKER_ID.getColumnName() + ") AS "
                        + MediaGroupResponseColumns.PICKER_ID.getColumnName(),
                CategoriesTableColumns.DISPLAY_NAME.getColumnName() + " AS "
                        + MediaGroupResponseColumns.DISPLAY_NAME.getColumnName(),
                authorityColumn + " AS " + MediaGroupResponseColumns.AUTHORITY.getColumnName(),
                getCoverUri(authorityColumn, CategoriesTableColumns.COVER_ID1.getColumnName(),
                        MediaGroupResponseColumns.UNWRAPPED_COVER_URI.getColumnName()),
                getCoverUri(authorityColumn, CategoriesTableColumns.COVER_ID2.getColumnName(),
                        MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_1
                                .getColumnName()),
                getCoverUri(authorityColumn, CategoriesTableColumns.COVER_ID3.getColumnName(),
                        MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_2
                                .getColumnName()),
                getCoverUri(authorityColumn, CategoriesTableColumns.COVER_ID4.getColumnName(),
                        MediaGroupResponseColumns.ADDITIONAL_UNWRAPPED_COVER_URI_3
                                .getColumnName()),
                CategoriesTableColumns.CATEGORY_TYPE.getColumnName() + " AS "
                        + MediaGroupResponseColumns.CATEGORY_TYPE.getColumnName(),
                // Default is 1, we don't have recursive categories yet.
                "1 AS " + MediaGroupResponseColumns.IS_LEAF_CATEGORY.getColumnName(),
                CategoriesTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                "NULL AS " + AlbumsTableColumns.DATE_TAKEN_MS.getColumnName()
        };
    }

    /**
     * Helper to return the projection array for querying albums from cache database.
     */
    @NonNull
    public static String[] getAlbumsCacheProjection() {
        final String authorityColumn = AlbumsTableColumns.AUTHORITY.getColumnName();
        return new String[]{
                "'" + MediaGroup.ALBUM.name() + "' AS "
                        + MediaGroupResponseColumns.MEDIA_GROUP.getColumnName(),
                AlbumsTableColumns.ALBUM_ID.getColumnName() + " AS "
                        + MediaGroupResponseColumns.GROUP_ID.getColumnName(),
                "((" + ALBUM_PICKER_ID_PREFIX + ") | "
                        + AlbumsTableColumns.PICKER_ID.getColumnName() + ") AS "
                        + MediaGroupResponseColumns.PICKER_ID.getColumnName(),
                AlbumsTableColumns.DISPLAY_NAME.getColumnName() + " AS "
                        + MediaGroupResponseColumns.DISPLAY_NAME.getColumnName(),
                authorityColumn + " AS " + MediaGroupResponseColumns.AUTHORITY.getColumnName(),
                getCoverUri(authorityColumn, AlbumsTableColumns.COVER_ID.getColumnName(),
                        MediaGroupResponseColumns.UNWRAPPED_COVER_URI.getColumnName()),
                "NULL AS " + MediaGroupResponseColumns
                        .ADDITIONAL_UNWRAPPED_COVER_URI_1.getColumnName(),
                "NULL AS " + MediaGroupResponseColumns
                        .ADDITIONAL_UNWRAPPED_COVER_URI_2.getColumnName(),
                "NULL AS " + MediaGroupResponseColumns
                        .ADDITIONAL_UNWRAPPED_COVER_URI_3.getColumnName(),
                "NULL AS " + MediaGroupResponseColumns.CATEGORY_TYPE.getColumnName(),
                "NULL AS " + MediaGroupResponseColumns.IS_LEAF_CATEGORY.getColumnName(),
                AlbumsTableColumns.PREDEFINED_SORT_ORDER.getColumnName(),
                AlbumsTableColumns.DATE_TAKEN_MS.getColumnName()
        };
    }

    private static String getCoverUri(
            @NonNull String authorityColumn,
            @NonNull String coverIdColumn,
            @NonNull String projectedName) {
        return MediaProjection.getUnwrappedUriSqlExpression(authorityColumn, coverIdColumn)
                + " AS " + projectedName;
    }
}

