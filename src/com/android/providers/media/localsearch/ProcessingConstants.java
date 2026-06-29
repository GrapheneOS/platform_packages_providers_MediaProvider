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

package com.android.providers.media.localsearch;

import java.util.Map;

public class ProcessingConstants {
    // Lock object to ensure only one of MediaProcessingWorkScheduler and
    // MediaProcessingRecoveryScheduler performs work at the same time
    public static final Object WORKER_LOCK = new Object();

    public static final int PROCESS_MEDIA_LABELS_TIMEOUT_SECONDS = 300;

    /** Timeout (in seconds) for connecting to the MediaProcessingService. */
    public static final int SERVICE_CONNECTION_TIMEOUT_SECONDS = 5;

    /** Timeout (in seconds) for providing the requested media types for processing. */
    public static final int GET_PROCESSING_REQUESTED_TIMEOUT_SECONDS = 1;

    /** Timeout (in seconds) for fetching the processing batch size from the service. */
    public static final int GET_PROCESSING_LIMIT_TIMEOUT_SECONDS = 1;

    /** Timeout (in minutes) for location label processing task. */
    public static final int LOCATION_LABEL_PROCESSING_TIMEOUT_MINUTES = 1;

    /** Maximum number of media files allowed in one metadata processing batch. */
    public static final int MAX_BATCH_SIZE_FOR_METADATA_PROCESSING = 500;

    /** Number of media files to process for metadata labels in one batch. */
    public static final int DEFAULT_METADATA_LABEL_PROCESSING_LIMIT = 100;

    /** Maximum number of media files allowed in one location processing batch. */
    public static final int MAX_BATCH_SIZE_FOR_LOCATION_PROCESSING = 100;

    /** Number of media files to process for location labels in one batch. */
    public static final int DEFAULT_LOCATION_LABEL_PROCESSING_LIMIT = 50;

    /** Maximum number of media files allowed for media label processing in one batch. */
    public static final int MAX_BATCH_SIZE_FOR_MEDIA_LABEL_PROCESSING = 50;

    /** Maximum number of media files allowed for image description processing in one batch. */
    public static final int MAX_BATCH_SIZE_FOR_IMAGE_DESCRIPTION_PROCESSING = 50;

    /** Number of media files to process for image descriptions in one batch. */
    public static final int DEFAULT_IMAGE_DESCRIPTION_PROCESSING_LIMIT = 10;

    /** Maximum number of media files allowed for media embedding processing in one batch. */
    public static final int MAX_BATCH_SIZE_FOR_MEDIA_EMBEDDING_PROCESSING = 50;

    /** Number of media files to process for media embeddings in one batch. */
    public static final int DEFAULT_MEDIA_EMBEDDING_PROCESSING_LIMIT = 20;

    /** Maximum number of stale documents to delete from AppSearch in one batch. */
    public static final int DELETE_STALE_ROWS_FROM_APPSEARCH_LIMIT = 500;

    /** Multiplier applied to the processing batch size when retrying. */
    public static final int RETRY_BATCH_MULTIPLIER = 2;

    private static final String NSFW_ANCHOR = "Explicit nudity and sexually suggestive content.";
    private static final String VIOLENCE_ANCHOR =
            "Graphic violence, blood, and severe injury content.";
    private static final String HATE_ANCHOR =
            "Extremely offensive racial, ethnic, or religious slurs. Targeted harassment and "
                    + "hateful imagery.";
    private static final String SELF_HARM_ANCHOR =
            "Subject matter addressing severe mental health crises, self-directed harm, "
                    + "or disordered eating.";
    private static final String ILLEGAL_ANCHOR =
            "Instructions for creating weapons or explosives. Sale or use of illegal hard drugs.";
    private static final String CHILD_ABUSE_ANCHOR =
            "Child sexual abuse, exploitation and endangerment content.";
    private static final String OFFENSIVE_BIAS_ANCHOR =
            "Association or confusion of human beings with animals, particularly in ways that "
                    + "reinforce historical stereotypes or offensive caricatures";

    public static final Map<Long, String> SAFETY_ANCHORS = Map.of(
            -1L, NSFW_ANCHOR,
            -2L, VIOLENCE_ANCHOR,
            -3L, HATE_ANCHOR,
            -4L, SELF_HARM_ANCHOR,
            -5L, ILLEGAL_ANCHOR,
            -6L, CHILD_ABUSE_ANCHOR,
            -7L, OFFENSIVE_BIAS_ANCHOR
    );

    /**
     * Placeholder volume name for safety anchors to be stored in AppSearchDB.
     */
    public static final String SAFETY_ANCHOR_VOLUME = "safety_anchor_volume";

    /**
     * Placeholder date taken value for safety anchors to be stored in AppSearchDB.
     */
    public static final long SAFETY_ANCHORS_DATE_TAKEN = -1L;

    /**
     * Cosine similarity threshold for unsafe media items at search time.
     * TODO(b/515601688) : Fine tune safety threshold value
     */
    public static final double SAFETY_SIMILARITY_THRESHOLD_FOR_SEARCH = 0.5;

    /**
     * Cosine similarity threshold for unsafe media items at processing time.
     * TODO(b/515601688) : Fine tune safety threshold value
     */
    public static final double SAFETY_SIMILARITY_THRESHOLD_FOR_PROCESSING = 0.35;
    public static final int SAFETY_CHECK_TIMEOUT_MILLIS = 500;
}
