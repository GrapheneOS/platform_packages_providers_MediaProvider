/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.providers.media.localsearch;

import android.content.Context;
import android.os.SystemClock;
import android.util.Log;

import androidx.annotation.NonNull;

import com.android.providers.media.flags.Flags;

import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;

/**
 * Resolves media locations (latitude and longitude) into human-readable location labels
 * using reverse geocoding.
 * <p>The generated labels are localized based on the device's default {@link Locale}.
 */
public class MediaLocationResolver {

    private static final String TAG = "MediaLocationResolver";

    private final Context mContext;

    /**
     * Constructs a MediaLocationResolver.
     *
     * @param context The application context.
     */
    private MediaLocationResolver(@NonNull Context context) {
        mContext = context;
    }

    /**
     * Creates an instance of {@link MediaLocationResolver}.
     *
     * @param context            The application context.
     * @return An {@link Optional} containing the {@link MediaLocationResolver} if available,
     * otherwise {@link Optional#empty()}.
     */
    public static Optional<MediaLocationResolver> getMediaLocationResolver(
            @NonNull Context context) {
        if (Flags.enableLocationProcessingForSearch()) {
            return Optional.of(new MediaLocationResolver(context));
        }

        return Optional.empty();
    }

    /**
     * Generates location labels for a list of media items with coordinates.
     *
     * @param mediaLocationInfos A list of {@link MediaLocationInfo} objects containing the ID and
     *                           coordinates for each media item.
     */
    public Map<Long, LocationLabelInfo> generateLocationLabels(
            @NonNull final List<MediaLocationInfo> mediaLocationInfos) {
        if (mediaLocationInfos.isEmpty()) {
            return new HashMap<>();
        }

        return processLocationLabels(mediaLocationInfos);
    }

    // Asynchronous processing for API 33+
    private Map<Long, LocationLabelInfo> processLocationLabels(
            @NonNull List<MediaLocationInfo> mediaLocationInfos) {
        long processLocationLabelsStartTime = SystemClock.elapsedRealtime();
        Map<Long, LocationLabelInfo> resultsMap = new HashMap<>();

        for (final MediaLocationInfo info : mediaLocationInfos) {
            if (!isValidLatLong(info.latitude, info.longitude)) {
                Log.w(TAG, "Invalid lat/long coordinates for rowId " + info.id);
                continue;
            }

            // TODO: Add logic for generating location labels
            resultsMap.put(info.id, new LocationLabelInfo(info.genModified, ""));
        }

        long processLocationLabelsExecutionTime =
                SystemClock.elapsedRealtime() - processLocationLabelsStartTime;
        Log.i(TAG, "Time taken to process geolocation labels for " + mediaLocationInfos.size()
                + " items: " + processLocationLabelsExecutionTime + " ms. Results generated : "
                + resultsMap.size());

        return resultsMap;
    }

    private boolean isValidLatLong(double latitude, double longitude) {
        return latitude >= -90.0 && latitude <= 90.0 && longitude >= -180.0 && longitude <= 180.0;
    }

    /**
     * Data class to hold the ID and location coordinates (latitude and longitude) of a media item.
     */
    public static class MediaLocationInfo {
        public final long id;
        public final long genModified;
        public final double latitude;
        public final double longitude;

        /**
         * Constructs a MediaLocationInfo.
         *
         * @param id The unique identifier for the media item (e.g., row ID from MediaStore).
         * @param latitude The latitude of the media item.
         * @param longitude The longitude of the media item.
         */
        public MediaLocationInfo(long id, long genModified, double latitude, double longitude) {
            this.id = id;
            this.genModified = genModified;
            this.latitude = latitude;
            this.longitude = longitude;
        }
    }

    public static class LocationLabelInfo {
        public final long genModified;
        public final Optional<String> label;

        public LocationLabelInfo(long genMod, String label) {
            this.genModified = genMod;
            this.label = Optional.ofNullable(label);
        }
    }
}
