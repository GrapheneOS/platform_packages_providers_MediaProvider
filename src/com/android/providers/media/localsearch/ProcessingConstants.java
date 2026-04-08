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

public class ProcessingConstants {
    // Lock object to ensure only one of MediaProcessingWorkScheduler and
    // MediaProcessingRecoveryScheduler performs work at the same time
    public static final Object WORKER_LOCK = new Object();

    public static final int PROCESS_MEDIA_LABELS_TIMEOUT_SECONDS = 300;
}
