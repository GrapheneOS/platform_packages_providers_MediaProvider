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

package com.android.providers.media.backupandrestore;

import android.content.Context;

import com.android.providers.media.DatabaseHelper;

public class TestBackupExecutor extends BackupExecutor {
    public static final int BACKUP_ROWS_BATCH_LIMIT = 15;
    public TestBackupExecutor(Context context,
            DatabaseHelper databaseHelper) {
        super(context, databaseHelper);
    }

    @Override
    public int getBackupRowsBatchLimit() {
        return BACKUP_ROWS_BATCH_LIMIT;
    }
}
