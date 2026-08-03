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

package com.android.providers.media.photopicker.v2.sqlite;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import java.util.List;

/**
 * Encapsulates a SQL query and its bind arguments.
 */
public final class ParameterizedQuery {
    private final String mSql;
    private final List<Object> mBindArgs;

    public ParameterizedQuery(@NonNull String sql, @NonNull List<Object> bindArgs) {
        mSql = sql;
        mBindArgs = bindArgs;
    }

    @NonNull
    public String getSql() {
        return mSql;
    }

    @NonNull
    public List<Object> getBindArgs() {
        return mBindArgs;
    }

    @Nullable
    public String[] getSelectionArgs() {
        if (mBindArgs.isEmpty()) {
            return null;
        }
        String[] args = new String[mBindArgs.size()];
        for (int i = 0; i < mBindArgs.size(); i++) {
            Object arg = mBindArgs.get(i);
            if (arg == null) {
                args[i] = null;
            } else if (arg instanceof Boolean) {
                args[i] = ((Boolean) arg) ? "1" : "0";
            } else {
                args[i] = String.valueOf(arg);
            }
        }
        return args;
    }
}
