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

package com.android.providers.media.leveldb;

import android.util.Log;

import com.google.common.base.Ascii;

import java.io.File;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

/**
 * Creates and manages connections to LevelDB.
 */
public final class LevelDBManager {
    private static final String TAG = "LevelDBManager";

    private static final Map<String, LevelDBInstance> INSTANCES = new HashMap<>();

    private static final Object sLockObject = new Object();

    private LevelDBManager() {}

    /**
     * Creates leveldb instance. If already exists, returns a reference to it.
     *
     * @param path on which instance needs to be created
     */
    public static Optional<LevelDBInstance> getInstance(String path) {
        synchronized (sLockObject) {
            path = Ascii.toLowerCase(path.trim());
            if (INSTANCES.containsKey(path)) {
                return Optional.of(INSTANCES.get(path));
            }

            try {
                boolean levelDbDirectoryExists = ensureLevelDbDirectoryExists(path);
                if (!levelDbDirectoryExists) {
                    return Optional.empty();
                }
                LevelDBInstance instance = LevelDBInstance.createLevelDBInstance(path);
                INSTANCES.put(path, instance);
                return Optional.of(instance);
            } catch (Exception e) {
                Log.e(TAG, "Failed to create/open LevelDB instance", e);
                return Optional.empty();
            }
        }
    }

    /**
     * Checks if a LevelDB instance is present for a given path.
     *
     * @param path The path to check for the presence of a LevelDB instance.
     * @return {@code true} if a LevelDB instance is present for the specified path,
     * {@code false} otherwise.
     */
    public static boolean isLevelDbPresentForPath(String path) {
        synchronized (sLockObject) {
            path = Ascii.toLowerCase(path.trim());
            return INSTANCES.containsKey(path);
        }
    }

    /**
     * Deletes existing leveldb instance on given path and creates a new one.
     *
     * @param path on which instance needs to be re-created
     */
    public static Optional<LevelDBInstance> recreate(String path) {
        delete(path);
        synchronized (sLockObject) {
            path = Ascii.toLowerCase(path.trim());
            try {
                boolean levelDbDirectoryExists = ensureLevelDbDirectoryExists(path);
                if (!levelDbDirectoryExists) {
                    return Optional.empty();
                }
                LevelDBInstance instance = LevelDBInstance.createLevelDBInstance(path);
                INSTANCES.put(path, instance);
                return Optional.of(instance);
            } catch (Exception e) {
                Log.e(TAG, "Failed to recreate LevelDB instance", e);
                delete(path);
                return Optional.empty();
            }
        }
    }

    private static boolean ensureLevelDbDirectoryExists(String path) {
        File levelDbDir = new File(path);

        // if this path is a file, level db cannot be created here
        if (levelDbDir.exists() && levelDbDir.isFile()) {
            Log.e(TAG, "A file already exists at path: " + path
                    + ". Leveldb cannot be created on this path");
            return false;
        }

        boolean dirExists = levelDbDir.exists();
        if (!dirExists) {
            dirExists = levelDbDir.mkdirs();
        }

        return dirExists;
    }

    /**
     * Deletes existing leveldb instance on given path.
     *
     * @param path on which instance needs to be deleted
     */
    public static void delete(String path) {
        synchronized (sLockObject) {
            path = Ascii.toLowerCase(path.trim());
            if (INSTANCES.containsKey(path)) {
                try {
                    INSTANCES.get(path).deleteInstance();
                } catch (Exception e) {
                    Log.w(TAG, "Failed to delete instance", e);
                }
                INSTANCES.remove(path);
            }

            File leveldbDir = new File(path);
            if (leveldbDir.exists() && leveldbDir.isDirectory()) {
                File[] files = leveldbDir.listFiles();
                if (files != null) {
                    for (File file : files) {
                        file.delete();
                    }
                }
                leveldbDir.delete();
            }
        }
    }
}
