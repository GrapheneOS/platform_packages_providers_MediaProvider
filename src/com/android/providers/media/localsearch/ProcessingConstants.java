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
