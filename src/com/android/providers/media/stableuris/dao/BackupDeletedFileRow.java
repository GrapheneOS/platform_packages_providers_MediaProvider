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

package com.android.providers.media.stableuris.dao;

import java.io.Serializable;
import java.util.Objects;

/**
 * DAO object representing database row of leveldb for deleted files backup and recovery.
 */
public final class BackupDeletedFileRow implements Serializable {
    private final int mMediaType;
    private final long mDeletedGeneration;

    public BackupDeletedFileRow(int mediaType, long deletedGeneration) {
        this.mMediaType = mediaType;
        this.mDeletedGeneration = deletedGeneration;
    }

    /**
     * Serializes the given {@link BackupDeletedFileRow} object to a string.
     * Format is "media_type::deleted_generation"
     */
    public static String serialize(BackupDeletedFileRow row) {
        return row.getMediaType() + "::" + row.getDeletedGeneration();
    }

    /**
     * Deserializes the given string to {@link BackupDeletedFileRow} object.
     */
    public static BackupDeletedFileRow deserialize(String s) {
        if (s == null || s.isEmpty()) {
            return null;
        }
        String[] fields = s.split("::");
        if (fields.length != 2) {
            return null;
        }
        return new BackupDeletedFileRow(Integer.parseInt(fields[0]), Long.parseLong(fields[1]));
    }

    public int getMediaType() {
        return mMediaType;
    }

    public long getDeletedGeneration() {
        return mDeletedGeneration;
    }

    @Override
    public String toString() {
        return "BackupDeletedFileRow{"
                + "mMediaType=" + mMediaType
                + ", mDeletedGeneration=" + mDeletedGeneration
                + '}';
    }

    @Override
    public boolean equals(Object o) {
        if (this == o) return true;
        if (!(o instanceof BackupDeletedFileRow)) return false;
        BackupDeletedFileRow that = (BackupDeletedFileRow) o;
        return mMediaType == that.mMediaType && mDeletedGeneration == that.mDeletedGeneration;
    }

    @Override
    public int hashCode() {
        return Objects.hash(mMediaType, mDeletedGeneration);
    }
}
