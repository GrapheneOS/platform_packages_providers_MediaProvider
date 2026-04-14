/*
 * Copyright (C) 2022 The Android Open Source Project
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

package com.android.providers.media;

import static android.provider.MediaStore.VOLUME_EXTERNAL_PRIMARY;
import static android.provider.MediaStore.VOLUME_INTERNAL;

import static com.android.providers.media.DatabaseHelper.DATA_MEDIA_XATTR_DIRECTORY_PATH;
import static com.android.providers.media.DatabaseHelper.EXTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX;
import static com.android.providers.media.DatabaseHelper.EXTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX;
import static com.android.providers.media.DatabaseHelper.INTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX;
import static com.android.providers.media.DatabaseHelper.INTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX;
import static com.android.providers.media.DatabaseHelper.getGeneration;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__BACKUP_MISSING;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__FUSE_DAEMON_TIMEOUT;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__GET_BACKUP_DATA_FAILURE;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__OTHER_ERROR;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__SUCCESS;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__VOLUME_NOT_ATTACHED;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__EXTERNAL_PRIMARY;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__INTERNAL;
import static com.android.providers.media.MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__PUBLIC;
import static com.android.providers.media.flags.Flags.enableStableUrisForExternalPrimaryVolume;
import static com.android.providers.media.flags.Flags.enableStableUrisForPublicVolume;

import android.content.ContentValues;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Environment;
import android.os.ParcelFileDescriptor;
import android.os.SystemClock;
import android.os.SystemProperties;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.MediaStore.MediaColumns;
import android.system.ErrnoException;
import android.system.Os;
import android.system.OsConstants;
import android.util.Log;
import android.util.Pair;

import androidx.annotation.NonNull;

import com.android.providers.media.dao.FileRow;
import com.android.providers.media.flags.Flags;
import com.android.providers.media.fuse.FuseDaemon;
import com.android.providers.media.stableuris.dao.BackupDeletedFileRow;
import com.android.providers.media.stableuris.dao.BackupIdRow;
import com.android.providers.media.util.FileUtils;
import com.android.providers.media.util.Logging;
import com.android.providers.media.util.StringUtils;

import com.google.common.base.Strings;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.ReentrantLock;
import java.util.stream.Collectors;

/**
 * To ensure that the ids of MediaStore database uris are stable and reliable.
 */
public class DatabaseBackupAndRecovery {

    private static final String TAG = DatabaseBackupAndRecovery.class.getSimpleName();

    private static final String LOWER_FS_RECOVERY_DIRECTORY_PATH =
            "/data/media/" + UserHandle.myUserId() + "/.transforms/recovery";

    /**
     * Path for storing owner id to owner package identifier relation and vice versa.
     * Lower file system path is used as upper file system does not support xattrs.
     */
    private static final String OWNER_RELATION_LOWER_FS_BACKUP_PATH =
            "/data/media/" + UserHandle.myUserId() + "/.transforms/recovery/leveldb-ownership";

    private static final String INTERNAL_VOLUME_LOWER_FS_BACKUP_PATH =
            LOWER_FS_RECOVERY_DIRECTORY_PATH + "/leveldb-internal";

    private static final String EXTERNAL_PRIMARY_VOLUME_LOWER_FS_BACKUP_PATH =
            LOWER_FS_RECOVERY_DIRECTORY_PATH + "/leveldb-external_primary";

    /**
     * Every LevelDB table name starts with this prefix.
     */
    private static final String LEVEL_DB_PREFIX = "leveldb-";

    private static final String LEVELDB_OWNERSHIP_DIRECTORY_NAME = LEVEL_DB_PREFIX + "ownership";

    private static final String LEVELDB_EXTERNAL_PRIMARY_DIRECTORY_NAME =
            LEVEL_DB_PREFIX + VOLUME_EXTERNAL_PRIMARY;

    private static final String LEVELDB_INTERNAL_DIRECTORY_NAME = LEVEL_DB_PREFIX + VOLUME_INTERNAL;

    private static final String LEVELDB_DELETED_FILES_PREFIX = "deleted-files-";

    /**
     * Frequency at which next value of owner id is backed up in the external storage.
     */
    private static final int NEXT_OWNER_ID_BACKUP_FREQUENCY = 50;

    /**
     * Start value used for next owner id.
     */
    private static final int NEXT_OWNER_ID_DEFAULT_VALUE = 0;

    /**
     * Key name of xattr used to set next owner id on ownership DB.
     */
    private static final String NEXT_OWNER_ID_XATTR_KEY = "user.nextownerid";

    /**
     * Key name of xattr used to store last modified generation number.
     */
    private static final String LAST_BACKEDUP_GENERATION_XATTR_KEY = "user.lastbackedgeneration";

    /**
     * Key name of xattr used to store last backed up generation number for deleted files.
     */
    private static final String LAST_BACKEDUP_DELETED_GENERATION_XATTR_KEY =
            "user.lastbackeddeletedgeneration";

    /**
     * Key name of xattr used to store a public volume recovery flag.
     */
    private static final String PUBLIC_VOLUME_RECOVERY_FLAG_XATTR_KEY
            = "user.publicvolumerecoveryflag";

    /**
     * External primary storage root path for given user.
     */
    private static final String EXTERNAL_PRIMARY_ROOT_PATH =
            "/storage/emulated/" + UserHandle.myUserId();

    /**
     * Array of columns backed up in external storage.
     */
    private static final String[] QUERY_COLUMNS = new String[]{
            MediaStore.Files.FileColumns._ID,
            MediaStore.Files.FileColumns.DATA,
            MediaStore.Files.FileColumns.IS_FAVORITE,
            MediaStore.Files.FileColumns.IS_PENDING,
            MediaStore.Files.FileColumns.IS_TRASHED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
            MediaStore.Files.FileColumns._USER_ID,
            MediaStore.Files.FileColumns.DATE_EXPIRES,
            MediaStore.Files.FileColumns.OWNER_PACKAGE_NAME,
            MediaStore.Files.FileColumns.GENERATION_MODIFIED,
            MediaStore.Files.FileColumns.VOLUME_NAME
    };

    /**
     * Wait time of 20 seconds in millis.
     */
    private static final long WAIT_TIME_20_SECONDS_IN_MILLIS = 20000;

    /**
     * Number of records to read from leveldb in a JNI call.
     */
    protected static final int LEVEL_DB_READ_LIMIT = 100;

    /**
     * Number of records to read from sql in a call.
     */
    private static final int SQL_DB_READ_LIMIT = 1000;

    /**
     * Latest level db version.
     */
    static final long LATEST_LEVEL_DB_VERSION = 2;

    /**
     * Default level db version.
     */
    static final long DEFAULT_LEVEL_DB_VERSION = 1;

    static final Long INVALID_GENERATION_NUMBER = -1L;

    /** Stores cached value of next generation number in database. */
    private AtomicLong mNextGenerationNumberBackup = new AtomicLong(INVALID_GENERATION_NUMBER);

    /** Large value used for incrementing next generation number when not present in leveldb. */
    private static final long NEXT_GEN_NUM_INCREMENT = 10_000L;

    /** Backup frequency for next generation number */
    private static final long NEXT_GEN_BACKUP_FREQUENCY = 1000L;


    /**
     * Re-entrant lock to ensure sequential update to leveldb by background threads.
     */
    private final ReentrantLock mLevelDbUpdateLock = new ReentrantLock();

    /**
     * Stores cached value of next owner id. This helps in improving performance by backing up next
     * row id less frequently in the external storage.
     */
    private AtomicInteger mNextOwnerId;

    /**
     * Stores value of next backup of owner id.
     */
    private AtomicInteger mNextOwnerIdBackup;
    private final ConfigStore mConfigStore;
    private final VolumeCache mVolumeCache;
    private Set<String> mSetupCompleteVolumes = ConcurrentHashMap.newKeySet();

    // Flag only used to enable/disable feature for testing
    private boolean mIsStableUriEnabledForInternal = false;

    // Flag only used to enable/disable feature for testing
    private boolean mIsStableUriEnabledForExternal = false;

    // Flag only used to enable/disable feature for testing
    private boolean mIsStableUrisEnabledForPublic = false;

    private static Map<String, String> sOwnerIdRelationMap;

    public static final String STABLE_URI_INTERNAL_PROPERTY =
            "persist.sys.fuse.backup.internal_db_backup";

    private static boolean STABLE_URI_INTERNAL_PROPERTY_VALUE = true;

    public static final String STABLE_URI_EXTERNAL_PROPERTY =
            "persist.sys.fuse.backup.external_volume_backup";

    private static boolean STABLE_URI_EXTERNAL_PROPERTY_VALUE = true;

    public static final String STABLE_URI_PUBLIC_PROPERTY =
            "persist.sys.fuse.backup.public_db_backup";

    private static boolean STABLE_URI_PUBLIC_PROPERTY_VALUE = true;

    DatabaseBackupAndRecovery(ConfigStore configStore, VolumeCache volumeCache) {
        mConfigStore = configStore;
        mVolumeCache = volumeCache;
    }

    /**
     * Returns true if migration and recovery code flow for stable uris is enabled for given volume.
     */
    boolean isStableUrisEnabled(String volumeName) {
        // Check if flags are enabled for test for internal volume
        if (MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)
                && mIsStableUriEnabledForInternal) {
            return true;
        }
        // Check if flags are enabled for test for external primary volume
        if (VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)
                && mIsStableUriEnabledForExternal) {
            return true;
        }

        // Check if flags are enabled for test for public volume
        if (!MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)
                && !VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)
                && mIsStableUrisEnabledForPublic) {
            return true;
        }

        // Feature is disabled for below S due to vold mount issues.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            return false;
        }

        switch (volumeName) {
            case MediaStore.VOLUME_INTERNAL:
                return mIsStableUriEnabledForInternal
                        || mConfigStore.isStableUrisForInternalVolumeEnabled()
                        || SystemProperties.getBoolean(STABLE_URI_INTERNAL_PROPERTY,
                        /* defaultValue */ STABLE_URI_INTERNAL_PROPERTY_VALUE);
            case VOLUME_EXTERNAL_PRIMARY:
                return mIsStableUriEnabledForExternal
                        || mConfigStore.isStableUrisForExternalVolumeEnabled()
                        || enableStableUrisForExternalPrimaryVolume()
                        || SystemProperties.getBoolean(STABLE_URI_EXTERNAL_PROPERTY,
                        /* defaultValue */ STABLE_URI_EXTERNAL_PROPERTY_VALUE);
            default:
                // public volume
                return mIsStableUrisEnabledForPublic
                        || mConfigStore.isStableUrisForPublicVolumeEnabled()
                        || enableStableUrisForPublicVolume()
                        || SystemProperties.getBoolean(STABLE_URI_PUBLIC_PROPERTY,
                        /* defaultValue */ STABLE_URI_PUBLIC_PROPERTY_VALUE);
        }
    }

    /**
     * On device boot, leveldb setup is done as part of attachVolume call for primary external.
     * Also, on device config flag change, we check if flag is enabled, if yes, we proceed to
     * setup(no-op if connection already exists). So, we setup backup and recovery for internal
     * volume on Media mount signal of EXTERNAL_PRIMARY.
     */
    synchronized void setupVolumeDbBackupAndRecovery(String volumeName) {
        // Since internal volume does not have any fuse daemon thread, leveldb instance
        // for internal volume is created by fuse daemon thread of EXTERNAL_PRIMARY.
        if (MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)) {
            // Set backup only for external primary for now.
            return;
        }
        // Do not create leveldb instance if stable uris is not enabled for internal volume.
        if (!isStableUrisEnabled(MediaStore.VOLUME_INTERNAL)) {
            // Return if we are not supporting backup for internal volume
            return;
        }

        if (mSetupCompleteVolumes.contains(volumeName)) {
            // Return if setup is already done
            return;
        }

        final long startTime = SystemClock.elapsedRealtime();
        int vol = VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)
                ? MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__EXTERNAL_PRIMARY
                : MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__PUBLIC;
        try {
            if (!new File(LOWER_FS_RECOVERY_DIRECTORY_PATH).exists()) {
                new File(LOWER_FS_RECOVERY_DIRECTORY_PATH).mkdirs();
                Log.v(TAG, "Created recovery directory:" + LOWER_FS_RECOVERY_DIRECTORY_PATH);
            }
            FuseDaemon fuseDaemonExternalPrimary = getFuseDaemonForFileWithWait(new File(
                    DatabaseBackupAndRecovery.EXTERNAL_PRIMARY_ROOT_PATH));
            Log.d(TAG, "Received db backup Fuse Daemon for: " + volumeName);
            if (VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName) && (
                    isStableUrisEnabled(MediaStore.VOLUME_INTERNAL) || isStableUrisEnabled(
                            VOLUME_EXTERNAL_PRIMARY))) {
                // Setup internal and external volumes
                MediaProviderStatsLog.write(
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED,
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED__STATUS__ATTEMPTED, vol);
                fuseDaemonExternalPrimary.setupVolumeDbBackup();
                mSetupCompleteVolumes.add(volumeName);
                MediaProviderStatsLog.write(
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED,
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED__STATUS__SUCCESS, vol);
            } else if (isStableUrisEnabled(volumeName)) {
                // Setup public volume
                FuseDaemon fuseDaemonPublicVolume = getFuseDaemonForPath(
                        getFuseFilePathFromVolumeName(volumeName));
                MediaProviderStatsLog.write(
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED,
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED__STATUS__ATTEMPTED, vol);
                fuseDaemonPublicVolume.setupPublicVolumeDbBackup(volumeName);
                mSetupCompleteVolumes.add(volumeName);
                MediaProviderStatsLog.write(
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED,
                        MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED__STATUS__SUCCESS, vol);
            } else {
                return;
            }
        } catch (Exception e) {
            MediaProviderStatsLog.write(
                    MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED,
                    MediaProviderStatsLog.BACKUP_SETUP_STATUS_REPORTED__STATUS__FAILURE, vol);
            Log.e(TAG, "Failure in setting up backup and recovery for volume: " + volumeName, e);
            return;
        } finally {
            Log.i(TAG, "Backup and recovery setup time taken in milliseconds:" + (
                    SystemClock.elapsedRealtime() - startTime));
        }
        Log.i(TAG, "Successfully set up backup and recovery for volume: " + volumeName);
    }

    /**
     * Backs up databases to external storage to ensure stable URIs.
     */
    void backupDatabases(DatabaseHelper internalDatabaseHelper,
            DatabaseHelper externalDatabaseHelper, CancellationSignal signal) {
        mLevelDbUpdateLock.lock();
        try {
            setupVolumeDbBackupAndRecovery(VOLUME_EXTERNAL_PRIMARY);
            Log.i(TAG, "Triggering database backup");
            backupInternalDatabase(internalDatabaseHelper, signal);
            ensureLevelDbAtLatestVersion(VOLUME_INTERNAL, internalDatabaseHelper, signal);

            backupExternalDatabase(externalDatabaseHelper,
                    VOLUME_EXTERNAL_PRIMARY, signal);
            ensureLevelDbAtLatestVersion(VOLUME_EXTERNAL_PRIMARY, externalDatabaseHelper, signal);

            backupDeletedFiles(externalDatabaseHelper, VOLUME_EXTERNAL_PRIMARY, signal);

            for (MediaVolume mediaVolume : mVolumeCache.getExternalVolumes()) {
                if (mediaVolume.isPublicVolume()) {
                    setupVolumeDbBackupAndRecovery(mediaVolume.getName());
                    backupExternalDatabase(externalDatabaseHelper, mediaVolume.getName(), signal);
                    ensureLevelDbAtLatestVersion(mediaVolume.getName(), externalDatabaseHelper,
                            signal);
                    backupDeletedFiles(externalDatabaseHelper, mediaVolume.getName(), signal);
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Failure in backing up databases", e);
        } finally {
            mLevelDbUpdateLock.unlock();
        }
    }

    Optional<BackupIdRow> readDataFromBackup(String volumeName, String filePath) {
        if (!isStableUrisEnabled(volumeName)) {
            return Optional.empty();
        }

        try {
            final String data = getFuseDaemonForPath(getFuseFilePathFromVolumeName(volumeName))
                    .readBackedUpData(filePath);
            if (data == null || data.isEmpty()) {
                Log.w(TAG, "No backup found for path: " + filePath);
                return Optional.empty();
            }

            return Optional.of(BackupIdRow.deserialize(data));
        } catch (Exception e) {
            Log.e(TAG, "Failure in getting backed up data for filePath: " + filePath, e);
            return Optional.empty();
        }
    }

    private void backupInternalDatabase(DatabaseHelper internalDbHelper,
            CancellationSignal signal) {
        if (!isStableUrisEnabled(MediaStore.VOLUME_INTERNAL)
                || internalDbHelper.isDatabaseRecovering()) {
            return;
        }

        if (!mSetupCompleteVolumes.contains(VOLUME_EXTERNAL_PRIMARY)) {
            Log.w(TAG,
                "Setup is not present for backup of internal and external primary volume.");
            return;
        }

        FuseDaemon fuseDaemon;
        try {
            fuseDaemon = getFuseDaemonForPath(EXTERNAL_PRIMARY_ROOT_PATH);
        } catch (FileNotFoundException e) {
            Log.e(TAG,
                    "Fuse Daemon not found for primary external storage, skipping backing up of "
                            + "internal database.",
                    e);
            return;
        }

        internalDbHelper.runWithTransaction((db) -> {
            try (Cursor c = db.query(true, "files", QUERY_COLUMNS, null, null, null, null, null,
                    null, signal)) {
                while (c.moveToNext()) {
                    backupDataValues(fuseDaemon, c);
                }
                Log.d(TAG, String.format(Locale.ROOT,
                        "Backed up %d rows of internal database to external storage on idle "
                                + "maintenance.",
                        c.getCount()));
            } catch (Exception e) {
                Log.e(TAG, "Failure in backing up internal database to external storage.", e);
            }
            return null;
        });
    }

    private void backupExternalDatabase(DatabaseHelper externalDbHelper,
            String volumeName, CancellationSignal signal) {
        if (!isStableUrisEnabled(volumeName)
                || externalDbHelper.isDatabaseRecovering()) {
            return;
        }

        if (!mSetupCompleteVolumes.contains(volumeName)) {
            return;
        }

        FuseDaemon fuseDaemonExternalPrimary;
        try {
            fuseDaemonExternalPrimary = getFuseDaemonForFileWithWait(
                    new File(EXTERNAL_PRIMARY_ROOT_PATH));
        } catch (Exception e) {
            Log.e(TAG,
                    "Error occurred while retrieving the Fuse Daemon for the external primary, "
                            + "skipping backing up of "
                            + volumeName, e);
            return;
        }
        FuseDaemon fuseDaemonPublicVolume;
        if (!isInternalOrExternalPrimary(volumeName)) {
            try {
                fuseDaemonPublicVolume = getFuseDaemonForFileWithWait(new File(
                        getFuseFilePathFromVolumeName(volumeName)));
            } catch (Exception e) {
                Log.e(TAG,
                        "Error occurred while retrieving the Fuse Daemon for "
                                + getFuseFilePathFromVolumeName(volumeName)
                                + ", skipping backing up of " + volumeName,
                        e);
                return;
            }
        } else {
            fuseDaemonPublicVolume = null;
        }

        final String backupPath =
                LOWER_FS_RECOVERY_DIRECTORY_PATH + "/" + LEVEL_DB_PREFIX + volumeName;
        long lastBackedGenerationNumber = getLastBackedGenerationNumber(backupPath);

        final String generationClause = MediaStore.Files.FileColumns.GENERATION_MODIFIED + " >= "
                + lastBackedGenerationNumber;
        final String volumeClause = MediaStore.Files.FileColumns.VOLUME_NAME + " = '"
                + volumeName + "'";
        final String selectionClause = generationClause + " AND " + volumeClause;

        externalDbHelper.runWithTransaction((db) -> {
            long maxGeneration = lastBackedGenerationNumber;
            Log.d(TAG, "Started to back up " + volumeName
                    + ", maxGeneration:" + maxGeneration);
            try (Cursor c = db.query(true, "files", QUERY_COLUMNS, selectionClause, null, null,
                    null, MediaColumns.GENERATION_MODIFIED + " ASC", null, signal)) {
                while (c.moveToNext()) {
                    if (signal != null && signal.isCanceled()) {
                        Log.i(TAG, "Received a cancellation signal during the DB "
                                + "backup process");
                        break;
                    }
                    if (isInternalOrExternalPrimary(volumeName)) {
                        backupDataValues(fuseDaemonExternalPrimary, c);
                    } else {
                        // public volume
                        backupDataValues(fuseDaemonExternalPrimary, fuseDaemonPublicVolume, c);
                    }
                    maxGeneration = Math.max(maxGeneration, c.getLong(9));
                }
                setXattr(backupPath, LAST_BACKEDUP_GENERATION_XATTR_KEY,
                        String.valueOf(maxGeneration - 1));
                Log.d(TAG, String.format(Locale.ROOT,
                        "Backed up %d rows of " + volumeName + " to external storage on idle "
                                + "maintenance.",
                        c.getCount()));
            } catch (Exception e) {
                Log.e(TAG, "Failure in backing up " + volumeName + " to external storage.", e);
                return null;
            }
            return null;
        });
    }

    /**
     * Backs up records of deleted files from the SQLite database to LevelDB.
     * This is called during idle maintenance.
     *
     * @param externalDbHelper Helper for external database.
     * @param volumeName       The name of the volume to back up.
     * @param signal           Cancellation signal.
     */
    private void backupDeletedFiles(DatabaseHelper externalDbHelper, String volumeName,
            CancellationSignal signal) {
        if (!Flags.enableDeletedFilesApi()) {
            return;
        }
        if (MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)) {
            return;
        }
        if (!isStableUrisEnabled(volumeName)) {
            return;
        }
        if (externalDbHelper.isDatabaseRecovering()) {
            return;
        }
        if (!mSetupCompleteVolumes.contains(volumeName)) {
            return;
        }

        FuseDaemon fuseDaemon;
        try {
            fuseDaemon = getFuseDaemonForPath(getFuseFilePathFromVolumeName(volumeName));
        } catch (Exception e) {
            Log.e(TAG, "Error retrieving Fuse Daemon for deleted files backup", e);
            return;
        }

        String instanceName = getDeletedFilesInstanceName(volumeName);
        final String backupPath =
                LOWER_FS_RECOVERY_DIRECTORY_PATH + "/" + LEVEL_DB_PREFIX + instanceName;

        Optional<Long> lastBackedDeletedGenNum = getXattrOfLongValue(
                backupPath, LAST_BACKEDUP_DELETED_GENERATION_XATTR_KEY);
        long lastBackedDeletedGeneration = lastBackedDeletedGenNum.isPresent()
                ? lastBackedDeletedGenNum.get() : 0;

        final String selectionClause =
                MediaStore.DeletedFiles.DeletedFilesColumns.DELETED_GENERATION
                        + " >= " + lastBackedDeletedGeneration
                        + " AND " + MediaStore.DeletedFiles.DeletedFilesColumns.VOLUME_NAME
                        + " = ?";
        final String[] selectionArgs = new String[]{volumeName};

        externalDbHelper.runWithTransaction((db) -> {
            long maxGeneration = lastBackedDeletedGeneration;
            Log.i(TAG, "Started to back up deleted_files for volume: " + volumeName
                    + ", maxGeneration:" + maxGeneration);
            try (Cursor c = db.query(true, MediaStore.DeletedFiles.TABLE,
                    new String[]{
                            MediaStore.DeletedFiles.DeletedFilesColumns._ID,
                            MediaStore.DeletedFiles.DeletedFilesColumns.MEDIA_TYPE,
                            MediaStore.DeletedFiles.DeletedFilesColumns.DELETED_GENERATION,
                            MediaStore.DeletedFiles.DeletedFilesColumns.VOLUME_NAME
                    },
                    selectionClause, selectionArgs, null, null,
                    MediaStore.DeletedFiles.DeletedFilesColumns.DELETED_GENERATION + " ASC",
                    null, signal)) {
                while (c.moveToNext()) {
                    if (signal != null && signal.isCanceled()) {
                        break;
                    }
                    long generation = storeDeletedFileBackup(fuseDaemon, instanceName, c);
                    maxGeneration = Math.max(maxGeneration, generation);
                }
                if (c.getCount() > 0) {
                    setXattr(backupPath, LAST_BACKEDUP_DELETED_GENERATION_XATTR_KEY,
                            String.valueOf(maxGeneration - 1));
                }
                Log.i(TAG,
                        "Backed up " + c.getCount() + " deleted files for volume: " + volumeName);
            } catch (Exception e) {
                Log.e(TAG, "Failure in backing up deleted_files for volume: " + volumeName, e);
            }
            return null;
        });
    }

    /**
     * Backs up a single deleted file record to LevelDB.
     *
     * @param fuseDaemon   FuseDaemon for the volume.
     * @param instanceName The name of the LevelDB instance.
     * @param c            Cursor pointing to the deleted file record.
     * @return The generation number of the backed up deleted file.
     * @throws IOException if backup fails.
     */
    private long storeDeletedFileBackup(FuseDaemon fuseDaemon, String instanceName, Cursor c)
            throws IOException {
        long id = c.getLong(0);
        int mediaType = c.getInt(1);
        long generation = c.getLong(2);
        String key = String.valueOf(id);
        BackupDeletedFileRow row = new BackupDeletedFileRow(mediaType, generation);
        fuseDaemon.backupVolumeDbData(instanceName, key, BackupDeletedFileRow.serialize(row));
        return generation;
    }

    /**
     * Recovers deleted files from LevelDB to SQLite database for a specific volume.
     *
     * @param db         The SQLite database to recover into.
     * @param volumeName The name of the volume to recover.
     * @return A set of IDs of files that were deleted during recovery.
     */
    private Set<Long> recoverDeletedFiles(SQLiteDatabase db, String volumeName) {
        Set<Long> deletedIds = new HashSet<>();
        if (!Flags.enableDeletedFilesApi() || !isStableUrisEnabled(volumeName)
                || MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)) {
            return deletedIds;
        }

        try {
            String fuseFilePath = getFuseFilePathFromVolumeName(volumeName);
            FuseDaemon fuseDaemon = getFuseDaemonForPath(fuseFilePath);
            String instanceName = getDeletedFilesInstanceName(volumeName);

            String lastReadValue = "";
            while (true) {
                String[] keys = fuseDaemon.readBackedUpFilePaths(
                        instanceName, lastReadValue, LEVEL_DB_READ_LIMIT);
                if (keys == null || keys.length == 0) {
                    break;
                }

                for (String key : keys) {
                    restoreDeletedFileFromBackup(db, fuseDaemon, instanceName, key, volumeName,
                            deletedIds);
                    lastReadValue = key;
                }
                if (keys.length < LEVEL_DB_READ_LIMIT) {
                    break;
                }
            }
            Log.i(TAG, "Recovered deleted_files");
        } catch (Exception e) {
            Log.e(TAG, "Failure in recovering deleted_files", e);
        }
        return deletedIds;
    }

    /**
     * Recovers a single deleted file record from LevelDB to SQLite database.
     *
     * @param db           The SQLite database to recover into.
     * @param fuseDaemon   FuseDaemon to read from LevelDB.
     * @param instanceName The name of the LevelDB instance.
     * @param key          The key of the record to recover.
     * @param volumeName   The name of the volume to recover.
     * @param deletedIds   The set to populate with deleted file IDs.
     */
    private void restoreDeletedFileFromBackup(SQLiteDatabase db, FuseDaemon fuseDaemon,
            String instanceName, String key, String volumeName, Set<Long> deletedIds) {
        try {
            String value = fuseDaemon.readFromLevelDb(instanceName, key);
            BackupDeletedFileRow row = BackupDeletedFileRow.deserialize(value);
            if (row != null) {
                long id = Long.parseLong(key);

                ContentValues values = new ContentValues();
                values.put(MediaStore.DeletedFiles.DeletedFilesColumns._ID, id);
                values.put(MediaStore.DeletedFiles.DeletedFilesColumns.MEDIA_TYPE,
                        row.getMediaType());
                values.put(MediaStore.DeletedFiles.DeletedFilesColumns.VOLUME_NAME,
                        volumeName);
                values.put(
                        MediaStore.DeletedFiles.DeletedFilesColumns.DELETED_GENERATION,
                        row.getDeletedGeneration());

                db.insertWithOnConflict(MediaStore.DeletedFiles.TABLE,
                        null, values,
                        SQLiteDatabase.CONFLICT_REPLACE);

                // Remove files that were deleted but reappeared due to rollback.
                db.delete(MediaStore.Files.TABLE, MediaStore.Files.FileColumns._ID + "=?",
                        new String[]{String.valueOf(id)});
                deletedIds.add(id);
            }
        } catch (Exception e) {
            Log.e(TAG, "Failure in recovering deleted_file for key: " + key, e);
        }
    }

    private void backupDataValues(FuseDaemon fuseDaemon, Cursor c) throws IOException {
        backupDataValues(fuseDaemon, null, c);
    }

    private void backupDataValues(FuseDaemon externalPrimaryFuseDaemon,
            FuseDaemon publicVolumeFuseDaemon, Cursor c) throws IOException {
        final long id = c.getLong(0);
        final String data = c.getString(1);
        final boolean isFavorite = c.getInt(2) != 0;
        final boolean isPending = c.getInt(3) != 0;
        final boolean isTrashed = c.getInt(4) != 0;
        final int mediaType = c.getInt(5);
        final int userId = c.getInt(6);
        final String dateExpires = c.getString(7);
        final String ownerPackageName = c.getString(8);
        final long generation_modified = c.getLong(9);
        final String volumeName = c.getString(10);
        BackupIdRow backupIdRow = createBackupIdRow(externalPrimaryFuseDaemon, id, mediaType,
                isFavorite, isPending, isTrashed, userId, dateExpires, ownerPackageName,
                generation_modified);
        if (isInternalOrExternalPrimary(volumeName)) {
            externalPrimaryFuseDaemon.backupVolumeDbData(volumeName, data,
                    BackupIdRow.serialize(backupIdRow));
        } else {
            // public volume
            publicVolumeFuseDaemon.backupVolumeDbData(volumeName, data,
                    BackupIdRow.serialize(backupIdRow));
        }
    }

    void deleteBackupForVolume(String volumeName) {
        File levelDbPath = new File(
                String.format(Locale.ROOT, "%s/%s", LOWER_FS_RECOVERY_DIRECTORY_PATH,
                        LEVEL_DB_PREFIX + volumeName));
        if (levelDbPath.exists() && levelDbPath.isDirectory()) {
            FileUtils.deleteContents(levelDbPath);
            levelDbPath.delete();
        }

        deleteDeletedFilesBackupForVolume(volumeName);
    }

    private void deleteDeletedFilesBackupForVolume(String volumeName) {
        File deletedFilesLevelDbPath = new File(
                String.format(Locale.ROOT, "%s/%s", LOWER_FS_RECOVERY_DIRECTORY_PATH,
                        LEVEL_DB_PREFIX + LEVELDB_DELETED_FILES_PREFIX + volumeName));
        if (deletedFilesLevelDbPath.exists() && deletedFilesLevelDbPath.isDirectory()) {
            FileUtils.deleteContents(deletedFilesLevelDbPath);
            deletedFilesLevelDbPath.delete();
        }
    }

    String[] readBackedUpFilePaths(String volumeName, String lastReadValue, int limit)
            throws IOException, UnsupportedOperationException {
        if (!isStableUrisEnabled(volumeName)) {
            throw new UnsupportedOperationException("Stable Uris are not enabled");
        }

        return getFuseDaemonForPath(getFuseFilePathFromVolumeName(volumeName))
                .readBackedUpFilePaths(volumeName, lastReadValue, limit);
    }

    void updateNextRowIdXattr(DatabaseHelper helper, long id) {
        if (helper.isInternal()) {
            updateNextRowIdForInternal(helper, id);
            return;
        }

        if (!helper.isNextRowIdBackupEnabled()) {
            return;
        }

        Optional<Long> nextRowIdBackupOptional = helper.getNextRowId();
        if (!nextRowIdBackupOptional.isPresent()) {
            throw new RuntimeException(
                    String.format(Locale.ROOT, "Cannot find next row id xattr for %s.",
                            helper.getDatabaseName()));
        }

        if (id >= nextRowIdBackupOptional.get()) {
            helper.backupNextRowId(id);
        }
    }

    void updateNextGenerationNumber(SQLiteDatabase db) {
        if (!isNextGenerationFlagEnabled()) {
            Log.v(TAG, "Flag enable_next_generation_number not enabled.");
            return;
        }

        long currentGenerationNumber = getGeneration(db);
        Optional<Long> nextGenerationNumberFromBackup =
                getNextGenerationNumberFromBackup();
        if (nextGenerationNumberFromBackup.isPresent()
                && nextGenerationNumberFromBackup.get() >= currentGenerationNumber) {
            return;
        }

        long nextGenerationNumberForBackup = currentGenerationNumber + NEXT_GEN_BACKUP_FREQUENCY;
        boolean shouldUpdateCache =
                backupNextGenerationNumberInLevelDb(nextGenerationNumberForBackup);
        if (shouldUpdateCache) {
            mNextGenerationNumberBackup.set(nextGenerationNumberForBackup);
        }
    }

    private boolean backupNextGenerationNumberInLevelDb(long nextGenerationNumber) {
        boolean shouldUpdateCache = true;
        try {
            FuseDaemon daemon = getFuseDaemonForPath(getFuseFilePathFromVolumeName(
                    MediaStore.VOLUME_EXTERNAL_PRIMARY));
            daemon.backupNextGenerationNumber(MediaStore.VOLUME_EXTERNAL_PRIMARY,
                    String.valueOf(nextGenerationNumber));
            Log.v(TAG, "Backed up next generation number " + nextGenerationNumber
                    + " for volume " + MediaStore.VOLUME_EXTERNAL_PRIMARY);
        } catch (Exception ex) {
            Log.e(TAG, "Failed to update next generation number.", ex);
            shouldUpdateCache = false;
        }
        return shouldUpdateCache;
    }

    void updateNextGenerationNumberInExternalDb(SQLiteDatabase db) {
        if (!isNextGenerationFlagEnabled()) {
            Log.v(TAG, "Not updating generation number in SQLite as "
                    + "enable_next_generation_number is not enabled.");
            return;
        }

        Optional<Long> nextGenerationNumberFromBackup =
                getNextGenerationNumberFromBackup();

        long nextGenerationNumber;
        if (nextGenerationNumberFromBackup.isPresent()) {
            nextGenerationNumber = nextGenerationNumberFromBackup.get() + NEXT_GEN_BACKUP_FREQUENCY;
        } else {
            Log.v(TAG, "First time scenario, when we do not have next generation saved. "
                    + "Incrementing current generation by a large number.");
            nextGenerationNumber = getGeneration(db) + NEXT_GEN_NUM_INCREMENT;
        }

        setGenerationNumberInExternalDb(db, nextGenerationNumber);
    }

    private static void setGenerationNumberInExternalDb(SQLiteDatabase db,
            long nextGenerationNumber) {
        db.execSQL(String.format(Locale.ROOT, "UPDATE local_metadata SET generation=%d",
                nextGenerationNumber));
        Log.i(TAG, "Generation number set to " + nextGenerationNumber + " in external.db");
    }

    private Optional<Long> getNextGenerationNumberFromBackup() {
        if (!isNextGenerationFlagEnabled()) {
            Log.v(TAG, "Flag enable_next_generation_number not enabled.");
            return Optional.empty();
        }

        if (mNextGenerationNumberBackup.get() != INVALID_GENERATION_NUMBER) {
            return Optional.of(mNextGenerationNumberBackup.get());
        }

        Optional<Long> nextGenerationNumberSavedInLevelDb =
                readNextGenerationNumberFromLevelDb();

        if (nextGenerationNumberSavedInLevelDb.isPresent()) {
            mNextGenerationNumberBackup.set(nextGenerationNumberSavedInLevelDb.get());
        }

        return nextGenerationNumberSavedInLevelDb;
    }

    private Optional<Long> readNextGenerationNumberFromLevelDb() {
        try {
            FuseDaemon daemon = getFuseDaemonForPath(getFuseFilePathFromVolumeName(
                    MediaStore.VOLUME_EXTERNAL_PRIMARY));
            String value = daemon.readNextGenerationNumber(MediaStore.VOLUME_EXTERNAL_PRIMARY);
            Log.v(TAG, "Got backed up next generation number " + value + " for volume "
                    + MediaStore.VOLUME_EXTERNAL_PRIMARY);
            return (value != null) ? Optional.of(Long.parseLong(value)) : Optional.empty();
        } catch (Exception ex) {
            Log.e(TAG, "Failed to get next generation number.", ex);
            return Optional.empty();
        }
    }

    public static boolean isNextGenerationFlagEnabled() {
        return Flags.enableNextGenerationNumber();
    }

    public static boolean isGenerationNumberRecoveryFlagEnabled() {
        return Flags.enableGenerationNumberRecovery();
    }

    private long getLastBackedGenerationNumber(String backupPath) {
        // Read last backed up generation number
        Optional<Long> lastBackedUpGenNum = getXattrOfLongValue(
                backupPath, LAST_BACKEDUP_GENERATION_XATTR_KEY);
        long lastBackedGenerationNumber = lastBackedUpGenNum.isPresent()
                ? lastBackedUpGenNum.get() : 0;
        if (lastBackedGenerationNumber > 0) {
            Log.i(TAG, "Last backed up generation number for " + backupPath + " is "
                    + lastBackedGenerationNumber);
        }
        return lastBackedGenerationNumber;
    }

    long getVersionFromLevelDb(String volumeName) {
        try {
            FuseDaemon daemon = getFuseDaemonForFileWithWait(
                    new File(getFuseFilePathFromVolumeName(volumeName)));
            String value = daemon.readLevelDbVersion(volumeName);
            return (value != null) ? Long.parseLong(value) : DEFAULT_LEVEL_DB_VERSION;
        } catch (Exception ex) {
            Log.e(TAG, "Failed to get leveldb version", ex);
            throw new IllegalStateException("Failed to get leveldb version");
        }
    }

    void saveVersionInLevelDb(String volumeName, long version) {
        try {
            long existingVersion = getVersionFromLevelDb(volumeName);
            if (existingVersion >= version) {
                return;
            }
            FuseDaemon daemon = getFuseDaemonForFileWithWait(
                    new File(getFuseFilePathFromVolumeName(volumeName)));
            daemon.saveLevelDbVersion(volumeName, String.valueOf(version));
        } catch (Exception ex) {
            Log.i(TAG, "Failed to update leveldb version.", ex);
        }
    }

    /**
     * Ensures that level db is at latest version. If not at latest version, applies necessary
     * changes and updates version of level db to latest version.
     * <p>
     * For level db version < 2, it adds generation number to all backed up values in level db.
     */
    public void ensureLevelDbAtLatestVersion(String volumeName, DatabaseHelper databaseHelper,
            CancellationSignal signal) {
        if (!isGenerationNumberRecoveryFlagEnabled()) {
            return;
        }

        if (VOLUME_INTERNAL.equals(volumeName) &&
                !mSetupCompleteVolumes.contains(VOLUME_EXTERNAL_PRIMARY)) {
            Log.v(TAG, "Unable to ensure level db at latest version for internal volume as "
                    + "external_primary is not set up");
            return;
        } else if (!mSetupCompleteVolumes.contains(volumeName)) {
            Log.v(TAG, "Unable to ensure level db at latest version as volume: "
                    + volumeName + " not set up");
            return;
        }

        long versionSavedInLevelDb;
        try {
            versionSavedInLevelDb = getVersionFromLevelDb(volumeName);
        } catch (IllegalStateException ex) {
            Log.e(TAG, "Could not update level db to latest version.", ex);
            return;
        }

        if (versionSavedInLevelDb == LATEST_LEVEL_DB_VERSION) {
            Log.v(TAG, "Level Db is at latest version. No action needed.");
            return;
        }

        try {
            updateLevelDbToLatestVersion(databaseHelper, volumeName, versionSavedInLevelDb, signal);
            saveVersionInLevelDb(volumeName, LATEST_LEVEL_DB_VERSION);
        } catch (Exception ex) {
            Log.e(TAG, "Failed to update level db to latest version", ex);
        }
    }

    private void updateLevelDbToLatestVersion(DatabaseHelper databaseHelper, String volumeName,
            long currentVersionInLevelDb, CancellationSignal cancellationSignal) throws Exception {
        if (cancellationSignal != null && cancellationSignal.isCanceled()) {
            return;
        }

        final String fuseFilePath = getFuseFilePathFromVolumeName(volumeName);
        getFuseDaemonForFileWithWait(new File(fuseFilePath));

        if (!isBackupPresent(volumeName)) {
            throw new FileNotFoundException("Backup file not found for " + volumeName);
        }

        try {
            if (VOLUME_INTERNAL.equals(volumeName)) {
                waitForVolumeToBeAttached(VOLUME_EXTERNAL_PRIMARY);
            } else {
                waitForVolumeToBeAttached(volumeName);
            }
        } catch (Exception e) {
            throw new IllegalStateException("Volume not attached in given time. "
                    + "Cannot update level db to latest version.", e);
        }

        Map<Long, Long> idVsGenerationModified = new HashMap<>();
        if (currentVersionInLevelDb < 2) {
            // This map is to be used for backfilling generation number
            idVsGenerationModified = databaseHelper
                    .runWithoutTransaction(DatabaseBackupAndRecovery::getIdToGenerationMap);
        }

        String[] backedUpFilePaths;
        String lastReadValue = "";
        while (true) {
            if (cancellationSignal != null && cancellationSignal.isCanceled()) {
                return;
            }

            backedUpFilePaths = readBackedUpFilePaths(volumeName, lastReadValue,
                    LEVEL_DB_READ_LIMIT);
            if (backedUpFilePaths == null || backedUpFilePaths.length == 0) {
                break;
            }

            for (String filePath : backedUpFilePaths) {
                Optional<BackupIdRow> fileRow = readDataFromBackup(volumeName, filePath);
                if (fileRow.isPresent() && !fileRow.get().getIsDirty()) {
                    BackupIdRow backupIdRow = fileRow.get();
                    long id = backupIdRow.getId();
                    if (currentVersionInLevelDb < 2) {
                        if (idVsGenerationModified.containsKey(id)) {
                            Long genModified = idVsGenerationModified.get(id);
                            backupIdRow.setGenerationModified(genModified);
                        }
                    }

                    // add other changes for level db version here
                    backupRowInLevelDb(volumeName, filePath, backupIdRow);
                }
            }

            // Read less rows than expected
            if (backedUpFilePaths.length < LEVEL_DB_READ_LIMIT) {
                break;
            }
            lastReadValue = backedUpFilePaths[backedUpFilePaths.length - 1];
        }
    }

    void backupRowInLevelDb(String volumeName, String filePath, BackupIdRow newRow)
            throws TimeoutException, IOException {
        FuseDaemon fuseDaemon = getFuseDaemonForFileWithWait(new File(
                getFuseFilePathFromVolumeName(volumeName)));
        fuseDaemon.backupVolumeDbData(volumeName, filePath,
                BackupIdRow.serialize(newRow));
    }

    @NonNull
    private FuseDaemon getFuseDaemonForPath(@NonNull String path)
            throws FileNotFoundException {
        return MediaProvider.getFuseDaemonForFile(new File(path), mVolumeCache);
    }

    void updateNextRowIdAndSetDirty(@NonNull DatabaseHelper helper,
            @NonNull FileRow oldRow, @NonNull FileRow newRow) {
        updateNextRowIdXattr(helper, newRow.getId());
        markBackupAsDirty(helper, oldRow);
    }

    /**
     * Backs up DB data in external storage to recover in case of DB rollback.
     */
    void backupVolumeDbData(DatabaseHelper databaseHelper, FileRow insertedRow) {
        if (!isBackupUpdateAllowed(databaseHelper, insertedRow.getVolumeName())) {
            return;
        }

        mLevelDbUpdateLock.lock();
        try {
            FuseDaemon fuseDaemonExternalPrimary = getFuseDaemonForPath(EXTERNAL_PRIMARY_ROOT_PATH);
            final BackupIdRow value = createBackupIdRow(fuseDaemonExternalPrimary, insertedRow);
            if (isInternalOrExternalPrimary(insertedRow.getVolumeName())) {
                fuseDaemonExternalPrimary.backupVolumeDbData(insertedRow.getVolumeName(),
                        insertedRow.getPath(), BackupIdRow.serialize(value));
            } else {
                // public volume
                final FuseDaemon fuseDaemonPublicVolume = getFuseDaemonForPath(
                        getFuseFilePathFromVolumeName(insertedRow.getVolumeName()));
                fuseDaemonPublicVolume.backupVolumeDbData(insertedRow.getVolumeName(),
                        insertedRow.getPath(), BackupIdRow.serialize(value));
            }
        } catch (Exception e) {
            Log.e(TAG, "Failure in backing up data to external storage", e);
        } finally {
            mLevelDbUpdateLock.unlock();
        }
    }

    /**
     * Backs up a single deleted file record to LevelDB in real-time.
     *
     * @param databaseHelper DatabaseHelper for the volume.
     * @param deletedRow     The FileRow object representing the deleted file.
     * @param generation     The generation number at the time of deletion.
     */
    void backupDeletedFileData(DatabaseHelper databaseHelper, FileRow deletedRow, long generation) {
        if (!Flags.enableDeletedFilesApi()
                || !databaseHelper.isExternal()
                || !isBackupUpdateAllowed(databaseHelper, deletedRow.getVolumeName())) {
            return;
        }

        mLevelDbUpdateLock.lock();
        try {
            String volumeName = deletedRow.getVolumeName();
            String key = String.valueOf(deletedRow.getId());
            BackupDeletedFileRow row = new BackupDeletedFileRow(deletedRow.getMediaType(),
                    generation);

            String instanceName = getDeletedFilesInstanceName(volumeName);
            getFuseDaemonForPath(getFuseFilePathFromVolumeName(volumeName))
                    .backupVolumeDbData(instanceName, key, BackupDeletedFileRow.serialize(row));
        } catch (Exception e) {
            Log.e(TAG, "Error backing up deleted file data", e);
        } finally {
            mLevelDbUpdateLock.unlock();
        }
    }

    /**
     * Removes a deleted file record from LevelDB in real-time.
     */
    void removeDeletedFileFromBackup(DatabaseHelper databaseHelper, FileRow insertedRow) {
        if (!Flags.enableDeletedFilesApi()
                || !databaseHelper.isExternal()
                || !isBackupUpdateAllowed(databaseHelper, insertedRow.getVolumeName())) {
            return;
        }

        mLevelDbUpdateLock.lock();
        try {
            String volumeName = insertedRow.getVolumeName();
            String key = String.valueOf(insertedRow.getId());
            String instanceName = getDeletedFilesInstanceName(volumeName);

            getFuseDaemonForPath(getFuseFilePathFromVolumeName(volumeName))
                    .deleteVolumeDbData(instanceName, key);
        } catch (Exception e) {
            Log.e(TAG, "Error removing deleted file data from backup", e);
        } finally {
            mLevelDbUpdateLock.unlock();
        }
    }

    private BackupIdRow createBackupIdRow(FuseDaemon fuseDaemon, FileRow insertedRow)
            throws IOException {
        return createBackupIdRow(fuseDaemon, insertedRow.getId(), insertedRow.getMediaType(),
                insertedRow.isFavorite(), insertedRow.isPending(), insertedRow.isTrashed(),
                insertedRow.getUserId(), insertedRow.getDateExpires(),
                insertedRow.getOwnerPackageName(), insertedRow.getGenerationModified());
    }

    private BackupIdRow createBackupIdRow(FuseDaemon fuseDaemon, long id, int mediaType,
            boolean isFavorite,
            boolean isPending, boolean isTrashed, int userId, String dateExpires,
            String ownerPackageName, long generationModified) throws IOException {
        BackupIdRow.Builder builder = BackupIdRow.newBuilder(id);
        builder.setMediaType(mediaType);
        builder.setIsFavorite(isFavorite ? 1 : 0);
        builder.setIsPending(isPending ? 1 : 0);
        builder.setIsTrashed(isTrashed ? 1 : 0);
        builder.setUserId(userId);
        builder.setDateExpires(dateExpires);
        builder.setGenerationModified(generationModified);
        // We set owner package id instead of owner package name in the backup. When an
        // application is uninstalled, all media rows corresponding to it will be orphaned and
        // would have owner package name as null. This should not change if application is
        // installed again. Therefore, we are storing owner id instead of owner package name. On
        // package uninstallation, we delete the owner id relation from the backup. All rows
        // recovered for orphaned owner ids will have package name as null. Since we also need to
        // support cloned apps, we are storing a combination of owner package name and user id to
        // uniquely identify a package.
        builder.setOwnerPackagedId(getOwnerPackageId(fuseDaemon, ownerPackageName, userId));
        return builder.setIsDirty(false).build();
    }


    private synchronized int getOwnerPackageId(FuseDaemon fuseDaemon,
            String ownerPackageName, int userId) throws IOException {
        // In synchronized block to avoid use of same owner id for multiple owner package relations
        if (Strings.isNullOrEmpty(ownerPackageName) || ownerPackageName.equalsIgnoreCase("null")) {
            // We store -1 in the backup if owner package name is null.
            return -1;
        }

        // Create identifier of format "owner_pkg_name::user_id". Tightly coupling owner package
        // name and user id helps in handling app cloning scenarios.
        String ownerPackageIdentifier = createOwnerPackageIdentifier(ownerPackageName, userId);
        // Read any existing entry for given owner package name and user id
        String ownerId = fuseDaemon.readFromOwnershipBackup(ownerPackageIdentifier);
        if (!ownerId.trim().isEmpty()) {
            // Use existing owner id if found and is positive
            int val = Integer.parseInt(ownerId);
            if (val >= 0) {
                return val;
            }
        }

        int nextOwnerId = getAndIncrementNextOwnerId();
        fuseDaemon.createOwnerIdRelation(String.valueOf(nextOwnerId), ownerPackageIdentifier);
        Log.v(TAG, "Created relation b/w " + nextOwnerId + " and " + ownerPackageIdentifier);
        return nextOwnerId;
    }

    private String createOwnerPackageIdentifier(String ownerPackageName, int userId) {
        return ownerPackageName.trim().concat("::").concat(String.valueOf(userId));
    }

    private Pair<String, Integer> getPackageNameAndUserId(String ownerPackageIdentifier) {
        if (ownerPackageIdentifier.trim().isEmpty()) {
            return Pair.create(null, null);
        }

        String[] arr = ownerPackageIdentifier.trim().split("::");
        return Pair.create(arr[0], Integer.valueOf(arr[1]));
    }

    private int getAndIncrementNextOwnerId() {
        if (mNextOwnerId == null) {
            Optional<Integer> nextOwnerIdOptional = getXattrOfIntegerValue(
                    OWNER_RELATION_LOWER_FS_BACKUP_PATH,
                    NEXT_OWNER_ID_XATTR_KEY);
            mNextOwnerId = nextOwnerIdOptional.map(AtomicInteger::new).orElseGet(
                    () -> new AtomicInteger(NEXT_OWNER_ID_DEFAULT_VALUE));
            mNextOwnerIdBackup = new AtomicInteger(mNextOwnerId.get());
        }
        if (mNextOwnerId.get() >= mNextOwnerIdBackup.get()) {
            int nextBackup = mNextOwnerId.get() + NEXT_OWNER_ID_BACKUP_FREQUENCY;
            updateNextOwnerId(nextBackup);
            mNextOwnerIdBackup = new AtomicInteger(nextBackup);
        }
        int returnValue = mNextOwnerId.get();
        mNextOwnerId.set(returnValue + 1);
        return returnValue;
    }

    private void updateNextOwnerId(int val) {
        setXattr(OWNER_RELATION_LOWER_FS_BACKUP_PATH, NEXT_OWNER_ID_XATTR_KEY, String.valueOf(val));
        Log.d(TAG, "Updated next owner id to: " + val);
    }

    void removeOwnerIdToPackageRelation(String packageName, int userId) {
        if (Strings.isNullOrEmpty(packageName) || packageName.equalsIgnoreCase("null")
                || !isStableUrisEnabled(VOLUME_EXTERNAL_PRIMARY)
                || !new File(OWNER_RELATION_LOWER_FS_BACKUP_PATH).exists()
                || !mSetupCompleteVolumes.contains(VOLUME_EXTERNAL_PRIMARY)) {
            return;
        }

        try {
            FuseDaemon fuseDaemon = getFuseDaemonForPath(EXTERNAL_PRIMARY_ROOT_PATH);
            String ownerPackageIdentifier = createOwnerPackageIdentifier(packageName, userId);
            String ownerId = fuseDaemon.readFromOwnershipBackup(ownerPackageIdentifier);

            fuseDaemon.removeOwnerIdRelation(ownerId, ownerPackageIdentifier);
        } catch (Exception e) {
            Log.e(TAG, "Failure in removing owner id to package relation", e);
        }
    }

    /**
     * Deletes backed up data(needed for recovery) from external storage.
     */
    void deleteFromDbBackup(DatabaseHelper databaseHelper, FileRow deletedRow) {
        if (!isBackupUpdateAllowed(databaseHelper, deletedRow.getVolumeName())) {
            return;
        }

        String deletedFilePath = deletedRow.getPath();
        if (deletedFilePath == null) {
            return;
        }

        mLevelDbUpdateLock.lock();
        try {
            getFuseDaemonForPath(getFuseFilePathFromVolumeName(deletedRow.getVolumeName()))
                    .deleteDbBackup(deletedFilePath);
        } catch (IOException e) {
            Log.w(TAG, "Failure in deleting backup data for key: " + deletedFilePath, e);
        } finally {
            mLevelDbUpdateLock.unlock();
        }
    }

    private boolean isBackupUpdateAllowed(DatabaseHelper databaseHelper, String volumeName) {
        // Backup only if stable uris is enabled, db is not recovering and backup setup is complete.
        return isStableUrisEnabled(volumeName) && !databaseHelper.isDatabaseRecovering()
                && mSetupCompleteVolumes.contains(volumeName);
    }

    private boolean isInternalOrExternalPrimary(String volumeName) {
        if (Strings.isNullOrEmpty(volumeName)) {
            // This should never happen
            Log.e(TAG, "Volume name is " + volumeName + ", treating it as non public volume");
            return true;
        }
        return MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)
                || VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName);
    }

    private String getDeletedFilesInstanceName(String volumeName) {
        return LEVELDB_DELETED_FILES_PREFIX + volumeName;
    }

    private void updateNextRowIdForInternal(DatabaseHelper helper, long id) {
        if (!isStableUrisEnabled(MediaStore.VOLUME_INTERNAL)) {
            return;
        }

        Optional<Long> nextRowIdBackupOptional = helper.getNextRowId();

        if (!nextRowIdBackupOptional.isPresent()) {
            return;
        }

        if (id >= nextRowIdBackupOptional.get()) {
            helper.backupNextRowId(id);
        }
    }

    /**
     * Mark leveldb backup row as dirty on any update to the filepath row.
     */
    public void markBackupAsDirty(DatabaseHelper databaseHelper, FileRow updatedRow) {
        if (!isBackupUpdateAllowed(databaseHelper, updatedRow.getVolumeName())) {
            return;
        }

        final String updatedFilePath = updatedRow.getPath();
        try {
            getFuseDaemonForPath(getFuseFilePathFromVolumeName(updatedRow.getVolumeName()))
                    .backupVolumeDbData(
                            updatedRow.getVolumeName(),
                            updatedFilePath,
                            BackupIdRow.serialize(BackupIdRow.newBuilder(updatedRow.getId())
                                    .setIsDirty(true).build()));
        } catch (IOException e) {
            Log.e(TAG, "Failure in marking data as dirty to external storage for path:"
                    + updatedFilePath, e);
        }
    }

    /**
     * Reads value corresponding to given key from xattr on given path.
     */
    static Optional<String> getXattr(String path, String key) {
        try {
            return Optional.of(Arrays.toString(Os.getxattr(path, key)));
        } catch (Exception e) {
            Log.w(TAG, String.format(Locale.ROOT,
                    "Exception encountered while reading xattr:%s from path:%s.", key, path));
            return Optional.empty();
        }
    }

    /**
     * Reads long value corresponding to given key from xattr on given path.
     */
    private static Optional<Long> getXattrOfLongValue(String path, String key) {
        try {
            return Optional.of(Long.parseLong(new String(Os.getxattr(path, key))));
        } catch (Exception e) {
            Log.w(TAG, String.format(Locale.ROOT,
                    "Exception encountered while reading xattr:%s from path:%s.", key, path));
            return Optional.empty();
        }
    }

    /**
     * Reads integer value corresponding to given key from xattr on given path.
     */
    static Optional<Integer> getXattrOfIntegerValue(String path, String key) {
        try {
            return Optional.of(Integer.parseInt(new String(Os.getxattr(path, key))));
        } catch (Exception e) {
            Log.w(TAG, String.format(Locale.ROOT,
                    "Exception encountered while reading xattr:%s from path:%s.", key, path));
            return Optional.empty();
        }
    }

    /**
     * Sets key and value as xattr on given path.
     */
    static boolean setXattr(String path, String key, String value) {
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(new File(path),
                ParcelFileDescriptor.MODE_READ_ONLY)) {
            // Map id value to xattr key
            Os.setxattr(path, key, value.getBytes(), 0);
            Os.fsync(pfd.getFileDescriptor());
            Log.d(TAG, String.format("xattr set to %s for key:%s on path: %s.", value, key, path));
            return true;
        } catch (Exception e) {
            Log.e(TAG, String.format(Locale.ROOT, "Failed to set xattr:%s to %s for path: %s.", key,
                    value, path), e);
            return false;
        }
    }

    /**
     * Deletes xattr with given key on given path. Becomes a no-op when xattr is not present.
     */
    static boolean removeXattr(String path, String key) {
        try (ParcelFileDescriptor pfd = ParcelFileDescriptor.open(new File(path),
                ParcelFileDescriptor.MODE_READ_ONLY)) {
            Os.removexattr(path, key);
            Os.fsync(pfd.getFileDescriptor());
            Log.d(TAG, String.format("xattr key:%s removed on path: %s.", key, path));
            return true;
        } catch (Exception e) {
            if (e instanceof ErrnoException) {
                ErrnoException exception = (ErrnoException) e;
                if (exception.errno == OsConstants.ENODATA) {
                    Log.w(TAG, String.format(Locale.ROOT,
                            "xattr:%s is not removed as it is not found on path: %s.", key, path));
                    return true;
                }
            }

            Log.e(TAG, String.format(Locale.ROOT, "Failed to remove xattr:%s for path: %s.", key,
                    path), e);
            return false;
        }
    }

    /**
     * Lists xattrs of given path.
     */
    static List<String> listXattr(String path) {
        try {
            return Arrays.asList(Os.listxattr(path));
        } catch (Exception e) {
            Log.e(TAG, "Exception in reading xattrs on path: " + path, e);
            return new ArrayList<>();
        }
    }

    private boolean insertDataInDatabase(SQLiteDatabase db, BackupIdRow row, String filePath,
            String volumeName) {
        final ContentValues values = createValuesFromFileRow(row, filePath, volumeName);
        return db.insertWithOnConflict("files", null, values,
                SQLiteDatabase.CONFLICT_REPLACE) != -1;
    }

    private ContentValues createValuesFromFileRow(BackupIdRow row, String filePath,
            String volumeName) {
        ContentValues values = new ContentValues();
        values.put(MediaStore.Files.FileColumns._ID, row.getId());
        values.put(MediaStore.Files.FileColumns.IS_FAVORITE, row.getIsFavorite());
        values.put(MediaStore.Files.FileColumns.IS_PENDING, row.getIsPending());
        values.put(MediaStore.Files.FileColumns.IS_TRASHED, row.getIsTrashed());
        values.put(MediaStore.Files.FileColumns.DATA, filePath);
        values.put(MediaStore.Files.FileColumns.VOLUME_NAME, volumeName);
        values.put(MediaStore.Files.FileColumns._USER_ID, row.getUserId());
        values.put(MediaStore.Files.FileColumns.MEDIA_TYPE, row.getMediaType());
        if (!StringUtils.isNullOrEmpty(row.getDateExpires())) {
            values.put(MediaStore.Files.FileColumns.DATE_EXPIRES,
                    Long.valueOf(row.getDateExpires()));
        }
        if (row.getOwnerPackageId() >= 0) {
            Pair<String, Integer> ownerPackageNameAndUidPair = getOwnerPackageNameAndUidPair(
                    row.getOwnerPackageId());
            if (ownerPackageNameAndUidPair.first != null) {
                values.put(MediaStore.Files.FileColumns.OWNER_PACKAGE_NAME,
                        ownerPackageNameAndUidPair.first);
            }
            if (ownerPackageNameAndUidPair.second != null) {
                values.put(MediaStore.Files.FileColumns._USER_ID,
                        ownerPackageNameAndUidPair.second);
            }
        }

        return values;
    }

    private Pair<String, Integer> getOwnerPackageNameAndUidPair(int ownerPackageId) {
        if (sOwnerIdRelationMap == null) {
            try {
                sOwnerIdRelationMap = readOwnerIdRelationsFromLevelDb();
                Log.v(TAG, "Cached owner id map");
            } catch (IOException e) {
                Log.e(TAG, "Failure in reading owner details for owner id:" + ownerPackageId, e);
                return Pair.create(null, null);
            }
        }

        if (sOwnerIdRelationMap.containsKey(String.valueOf(ownerPackageId))) {
            return getPackageNameAndUserId(sOwnerIdRelationMap.get(String.valueOf(ownerPackageId)));
        }

        return Pair.create(null, null);
    }

    private Map<String, String> readOwnerIdRelationsFromLevelDb() throws IOException {
        return getFuseDaemonForPath(EXTERNAL_PRIMARY_ROOT_PATH).readOwnerIdRelations();
    }

    String readOwnerPackageName(String ownerId) throws IOException {
        Map<String, String> ownerIdRelationMap = readOwnerIdRelationsFromLevelDb();
        if (ownerIdRelationMap.containsKey(String.valueOf(ownerId))) {
            return getPackageNameAndUserId(ownerIdRelationMap.get(ownerId)).first;
        }

        return null;
    }

    void markPublicVolumesRecovery() {
        try {
            File recoveryDir = new File(LOWER_FS_RECOVERY_DIRECTORY_PATH);
            for (File levelDbFile : recoveryDir.listFiles()) {
                if (!LEVELDB_EXTERNAL_PRIMARY_DIRECTORY_NAME.equalsIgnoreCase(levelDbFile.getName())
                        && !LEVELDB_INTERNAL_DIRECTORY_NAME.equalsIgnoreCase(levelDbFile.getName())
                        && !LEVELDB_OWNERSHIP_DIRECTORY_NAME.equalsIgnoreCase(levelDbFile.getName())
                        && !levelDbFile.getName().startsWith(
                        LEVEL_DB_PREFIX + LEVELDB_DELETED_FILES_PREFIX)) {
                    setXattr(levelDbFile.getAbsolutePath(), PUBLIC_VOLUME_RECOVERY_FLAG_XATTR_KEY,
                            String.valueOf(true));
                }
            }
        } catch (Exception e) {
            Log.e(TAG, "Exception while marking public volumes for recovery", e);
        }
    }

    boolean isPublicVolumeMarkedForRecovery(String volumeName) {
        String filePath = LOWER_FS_RECOVERY_DIRECTORY_PATH + "/" + LEVEL_DB_PREFIX
                + volumeName.toLowerCase(Locale.ROOT);
        Optional<String> flag = getXattr(filePath, PUBLIC_VOLUME_RECOVERY_FLAG_XATTR_KEY);
        Log.d(TAG, "Public volume is " + (flag.isPresent() ? "" : "not ")
                + "marked for recovery, volume: " + volumeName);
        return flag.isPresent();
    }

    void removePublicVolumeRecoveryFlag(String volumeName) {
        String filePath = LOWER_FS_RECOVERY_DIRECTORY_PATH + "/" + LEVEL_DB_PREFIX
                + volumeName.toLowerCase(Locale.ROOT);
        removeXattr(filePath, PUBLIC_VOLUME_RECOVERY_FLAG_XATTR_KEY);
    }

    void recoverData(SQLiteDatabase db, String volumeName, boolean isExternalDb) throws Exception {
        long rowsRecovered = 0, dirtyRowsCount = 0, insertionFailuresCount = 0,
                totalLevelDbRows = 0;
        final long startTime = SystemClock.elapsedRealtime();
        boolean generationNumberUpdatedInExternalDb = false;
        try {
            final String fuseFilePath = getFuseFilePathFromVolumeName(volumeName);
            // Wait for external primary to be attached as we use same thread for internal volume.
            // Maximum wait for 20s
            getFuseDaemonForFileWithWait(new File(fuseFilePath));
            if (!isBackupPresent(volumeName)) {
                throw new FileNotFoundException("Backup file not found for " + volumeName);
            }

            Log.d(TAG, "Backup is present for " + volumeName);
            try {
                waitForVolumeToBeAttached(VOLUME_EXTERNAL_PRIMARY);
            } catch (Exception e) {
                throw new IllegalStateException(
                        "Volume not attached in given time. Cannot recover data.", e);
            }

            if (isExternalDb && VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)) {
                updateNextGenerationNumberInExternalDb(db);
                generationNumberUpdatedInExternalDb = true;
            }

            Set<Long> deletedFileIds = recoverDeletedFiles(db, volumeName);

            Map<Long, Long> idVsGenerationModified = getIdToGenerationMap(db);
            String[] backedUpFilePaths;
            String lastReadValue = "";
            while (true) {
                backedUpFilePaths = readBackedUpFilePaths(volumeName, lastReadValue,
                        LEVEL_DB_READ_LIMIT);
                if (backedUpFilePaths == null || backedUpFilePaths.length == 0) {
                    break;
                }
                totalLevelDbRows += backedUpFilePaths.length;

                // Reset cached owner id relation map
                sOwnerIdRelationMap = null;
                for (String filePath : backedUpFilePaths) {
                    Optional<BackupIdRow> fileRow = readDataFromBackup(volumeName, filePath);
                    if (fileRow.isPresent()) {
                        if (fileRow.get().getIsDirty()) {
                            dirtyRowsCount++;
                            continue;
                        }

                        if (skipInsertion(fileRow.get(), idVsGenerationModified, deletedFileIds)
                                || insertDataInDatabase(db, fileRow.get(), filePath, volumeName)) {
                            rowsRecovered++;
                        } else {
                            insertionFailuresCount++;
                        }
                    }
                }

                // Read less rows than expected
                if (backedUpFilePaths.length < LEVEL_DB_READ_LIMIT) {
                    break;
                }
                lastReadValue = backedUpFilePaths[backedUpFilePaths.length - 1];
            }
            long recoveryTime = SystemClock.elapsedRealtime() - startTime;
            publishRecoveryMetric(volumeName, recoveryTime, rowsRecovered, dirtyRowsCount,
                    totalLevelDbRows, insertionFailuresCount,
                    MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__SUCCESS);
            Log.i(TAG, String.format(Locale.ROOT, "%d rows recovered for volume: %s."
                            + " Total rows in levelDB: %d.", rowsRecovered, volumeName,
                    totalLevelDbRows));
            Log.i(TAG, String.format(Locale.ROOT, "Recovery time: %d ms", recoveryTime));
        } catch (TimeoutException e) {
            long recoveryTime = SystemClock.elapsedRealtime() - startTime;
            publishRecoveryMetric(volumeName, recoveryTime, rowsRecovered, dirtyRowsCount,
                    totalLevelDbRows, insertionFailuresCount,
                    MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__FUSE_DAEMON_TIMEOUT);
            throw e;
        } catch (FileNotFoundException e) {
            long recoveryTime = SystemClock.elapsedRealtime() - startTime;
            publishRecoveryMetric(volumeName, recoveryTime, rowsRecovered, dirtyRowsCount,
                    totalLevelDbRows, insertionFailuresCount,
                    MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__BACKUP_MISSING);
            throw e;
        } catch (IOException e) {
            long recoveryTime = SystemClock.elapsedRealtime() - startTime;
            publishRecoveryMetric(volumeName, recoveryTime, rowsRecovered, dirtyRowsCount,
                    totalLevelDbRows, insertionFailuresCount,
                    MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__GET_BACKUP_DATA_FAILURE);
            throw e;
        } catch (IllegalStateException e) {
            long recoveryTime = SystemClock.elapsedRealtime() - startTime;
            publishRecoveryMetric(volumeName, recoveryTime, rowsRecovered, dirtyRowsCount,
                    totalLevelDbRows, insertionFailuresCount,
                    MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__VOLUME_NOT_ATTACHED);
            throw e;
        } catch (Exception e) {
            long recoveryTime = SystemClock.elapsedRealtime() - startTime;
            publishRecoveryMetric(volumeName, recoveryTime, rowsRecovered, dirtyRowsCount,
                    totalLevelDbRows, insertionFailuresCount,
                    MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__STATUS__OTHER_ERROR);
            throw e;
        } finally {
            if (!generationNumberUpdatedInExternalDb && isNextGenerationFlagEnabled()
                    && isExternalDb && VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)) {
                long nextGenerationNumber = getGeneration(db) + NEXT_GEN_NUM_INCREMENT;
                setGenerationNumberInExternalDb(db, nextGenerationNumber);
            }
        }
    }

    private static boolean skipInsertion(BackupIdRow row, Map<Long, Long> idVsGenerationModified,
            Set<Long> deletedFileIds) {
        if (deletedFileIds.contains(row.getId())) {
            return true;
        }

        if (!isGenerationNumberRecoveryFlagEnabled()) {
            return false;
        }

        return idVsGenerationModified.containsKey(row.getId())
                && row.getGenerationModified() == idVsGenerationModified.get(row.getId());
    }

    private static Map<Long, Long> getIdToGenerationMap(SQLiteDatabase db) {
        if (!isGenerationNumberRecoveryFlagEnabled()) {
            return new HashMap<>();
        }

        Map<Long, Long> resultMap = new HashMap<>();

        long lastId = -1;
        String selection = MediaColumns._ID +  " > ?";
        String[] projection = new String[]{MediaColumns._ID,
                MediaColumns.GENERATION_MODIFIED};
        String sortOrder = MediaColumns._ID + " ASC";

        boolean hasMoreResults = true;
        while (hasMoreResults) {
            try (Cursor c = db.query(
                    /* table    */ MediaStore.Files.TABLE,
                    /* columns  */ projection,
                    /* selection*/ selection,
                    /* args     */ new String[]{String.valueOf(lastId)},
                    /* groupBy  */ null,
                    /* having   */ null,
                    /* orderBy  */ sortOrder,
                    /* limit    */ String.valueOf(SQL_DB_READ_LIMIT))) {
                while (c.moveToNext()) {
                    long id = c.getLong(0), generationModified = c.getLong(1);
                    resultMap.put(id, generationModified);
                    lastId = id;
                }
                if (c.getCount() < SQL_DB_READ_LIMIT) {
                    hasMoreResults = false;
                }
            }
        }

        return resultMap;
    }

    void resetLastBackedUpGenerationNumber(String volumeName) {
        // Resetting generation number
        setXattr(LOWER_FS_RECOVERY_DIRECTORY_PATH + "/" + LEVEL_DB_PREFIX + volumeName,
                LAST_BACKEDUP_GENERATION_XATTR_KEY, String.valueOf(0));
        Log.v(TAG, "Leveldb Last backed generation number reset done to 0 for " + volumeName);
    }

    boolean isBackupPresent(String volumeName) {
        if (MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)) {
            return new File(INTERNAL_VOLUME_LOWER_FS_BACKUP_PATH).exists();
        } else if (VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)) {
            return new File(EXTERNAL_PRIMARY_VOLUME_LOWER_FS_BACKUP_PATH).exists();
        } else if (!Strings.isNullOrEmpty(volumeName)) {
            return new File(LOWER_FS_RECOVERY_DIRECTORY_PATH + "/" + LEVEL_DB_PREFIX + volumeName)
                    .exists();
        }

        return false;
    }

    void waitForVolumeToBeAttached(String volumeName) throws TimeoutException {
        long time = 0;
        // Wait of 10 seconds
        long waitTimeInMilliseconds = 10000;
        // Poll every 100 milliseconds
        long pollTime = 100;
        while (time <= waitTimeInMilliseconds) {
            if (mSetupCompleteVolumes.contains(volumeName)) {
                Log.i(TAG, "Found " + volumeName + " volume attached.");
                return;
            }

            SystemClock.sleep(pollTime);
            time += pollTime;
        }
        throw new TimeoutException("Timed out waiting for " + volumeName + " setup");
    }

    FuseDaemon getFuseDaemonForFileWithWait(File fuseFilePath)
            throws FileNotFoundException, TimeoutException {
        pollForExternalStorageMountedState();
        return MediaProvider.getFuseDaemonForFileWithWait(fuseFilePath, mVolumeCache,
                WAIT_TIME_20_SECONDS_IN_MILLIS);
    }

    void setStableUrisGlobalFlag(String volumeName, boolean isEnabled) {
        if (MediaStore.VOLUME_INTERNAL.equalsIgnoreCase(volumeName)) {
            mIsStableUriEnabledForInternal = isEnabled;
        } else if (VOLUME_EXTERNAL_PRIMARY.equalsIgnoreCase(volumeName)) {
            mIsStableUriEnabledForExternal = isEnabled;
        } else {
            mIsStableUrisEnabledForPublic = isEnabled;
        }
    }

    private int getVolumeNameForStatsLog(String volumeName) {
        if (volumeName.equalsIgnoreCase(MediaStore.VOLUME_INTERNAL)) {
            return MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__INTERNAL;
        } else if (volumeName.equalsIgnoreCase(VOLUME_EXTERNAL_PRIMARY)) {
            return MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__EXTERNAL_PRIMARY;
        }

        return MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED__VOLUME__PUBLIC;
    }

    static String getFuseFilePathFromVolumeName(String volumeName) {
        if (Strings.isNullOrEmpty(volumeName)) {
            // Returning EXTERNAL_PRIMARY_ROOT_PATH to avoid any regressions
            Log.e(TAG, "Trying to get a Fuse Daemon for volume name = " + volumeName);
            return EXTERNAL_PRIMARY_ROOT_PATH;
        }
        switch (volumeName) {
            case MediaStore.VOLUME_INTERNAL:
            case VOLUME_EXTERNAL_PRIMARY:
                return EXTERNAL_PRIMARY_ROOT_PATH;
            default:
                return "/storage/" + volumeName.toUpperCase(Locale.ROOT);
        }
    }

    /**
     * Returns list of backed up files from external storage.
     */
    List<File> getBackupFiles() {
        return Arrays.asList(new File(LOWER_FS_RECOVERY_DIRECTORY_PATH).listFiles());
    }

    /**
     * Updates backup in external storage to the latest values. Deletes backup of old file path if
     * file path has changed.
     */
    void updateBackup(DatabaseHelper helper, FileRow oldRow, FileRow newRow) {
        if (!isBackupUpdateAllowed(helper, newRow.getVolumeName())) {
            return;
        }

        final FuseDaemon fuseDaemonExternalPrimary;
        try {
            fuseDaemonExternalPrimary = getFuseDaemonForFileWithWait(
                    new File(EXTERNAL_PRIMARY_ROOT_PATH));
        } catch (Exception e) {
            Log.e(TAG,
                    "Fuse Daemon not found for primary external storage, skipping update of "
                            + newRow.getPath(), e);
            return;
        }

        final FuseDaemon fuseDaemonPublicVolume;
        if (!isInternalOrExternalPrimary(newRow.getVolumeName())) {
            try {
                fuseDaemonPublicVolume = getFuseDaemonForFileWithWait(new File(
                        getFuseFilePathFromVolumeName(newRow.getVolumeName())));
            } catch (Exception e) {
                Log.e(TAG,
                        "Error occurred while retrieving the Fuse Daemon for "
                                + getFuseFilePathFromVolumeName(newRow.getVolumeName())
                                + ", skipping update of " + newRow.getPath(),
                        e);
                return;
            }
        } else {
            fuseDaemonPublicVolume = null;
        }

        mLevelDbUpdateLock.lock();
        try {
            helper.runWithTransaction((db) -> {
                try (Cursor c = db.query(true, "files", QUERY_COLUMNS, "_id=?",
                        new String[]{String.valueOf(newRow.getId())}, null, null, null,
                        null, null)) {
                    if (c.moveToFirst()) {
                        backupDataValues(fuseDaemonExternalPrimary, fuseDaemonPublicVolume, c);
                        String newPath = c.getString(1);
                        if (oldRow.getPath() != null && !oldRow.getPath().equalsIgnoreCase(
                                newPath)) {
                            // If file path has changed, update leveldb backup to delete old path.
                            deleteFromDbBackup(helper, oldRow);
                            Logging.logIfLoggable(TAG, "Deleted backup of old file path: "
                                    + oldRow.getPath(), Log.DEBUG, /* logOnlyIfDebuggable */ true);
                        }
                    }
                } catch (Exception e) {
                    Log.e(TAG, "Failure in updating row in external storage backup.", e);
                }
                return null;
            });
        } catch (Exception e) {
            Log.e(TAG, "Failure in updating row in external storage backup.", e);
        } finally {
            mLevelDbUpdateLock.unlock();
        }
    }

    /**
     * Removes database recovery data for given user id. This is done when a user is removed.
     */
    void removeRecoveryDataForUserId(int removedUserId) {
        String removeduserIdString = String.valueOf(removedUserId);
        removeXattr(DATA_MEDIA_XATTR_DIRECTORY_PATH,
                INTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX.concat(
                        removeduserIdString));
        removeXattr(DATA_MEDIA_XATTR_DIRECTORY_PATH,
                EXTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX.concat(
                        removeduserIdString));
        removeXattr(DATA_MEDIA_XATTR_DIRECTORY_PATH,
                INTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX.concat(removeduserIdString));
        removeXattr(DATA_MEDIA_XATTR_DIRECTORY_PATH,
                EXTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX.concat(removeduserIdString));
        Log.v(TAG, "Removed recovery data for user id: " + removedUserId);
    }

    /**
     * Removes database recovery data for obsolete user id. It accepts list of valid/active users
     * and removes the recovery data for ones not present in this list.
     * This is done during an idle maintenance.
     */
    void removeRecoveryDataExceptValidUsers(List<String> validUsers) {
        List<String> xattrList = listXattr(DATA_MEDIA_XATTR_DIRECTORY_PATH);
        Log.v(TAG, "Xattr list is " + xattrList);
        if (xattrList.isEmpty()) {
            return;
        }

        Log.v(TAG, "Valid users list is " + validUsers);
        List<String> invalidUsers = getInvalidUsersList(xattrList, validUsers);
        Log.v(TAG, "Invalid users list is " + invalidUsers);
        for (String userIdToBeRemoved : invalidUsers) {
            if (userIdToBeRemoved != null && !userIdToBeRemoved.trim().isEmpty()) {
                removeRecoveryDataForUserId(Integer.parseInt(userIdToBeRemoved));
            }
        }
    }

    private void publishRecoveryMetric(String volumeName, long recoveryTime, long rowsRecovered,
            long dirtyRowsCount, long totalLevelDbRows, long insertionFailureCount, int status) {
        MediaProviderStatsLog.write(
                MediaProviderStatsLog.MEDIA_PROVIDER_VOLUME_RECOVERY_REPORTED,
                getVolumeNameForStatsLog(volumeName), recoveryTime, rowsRecovered,
                dirtyRowsCount, totalLevelDbRows, insertionFailureCount, status);
    }

    static List<String> getInvalidUsersList(List<String> recoveryData,
            List<String> validUsers) {
        Set<String> presentUserIdsAsXattr = new HashSet<>();
        for (String xattr : recoveryData) {
            if (xattr.startsWith(INTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX)) {
                presentUserIdsAsXattr.add(
                        xattr.substring(INTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX.length()));
            } else if (xattr.startsWith(EXTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX)) {
                presentUserIdsAsXattr.add(
                        xattr.substring(EXTERNAL_DB_NEXT_ROW_ID_XATTR_KEY_PREFIX.length()));
            } else if (xattr.startsWith(INTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX)) {
                presentUserIdsAsXattr.add(
                        xattr.substring(INTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX.length()));
            } else if (xattr.startsWith(EXTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX)) {
                presentUserIdsAsXattr.add(
                        xattr.substring(EXTERNAL_DB_SESSION_ID_XATTR_KEY_PREFIX.length()));
            }
        }
        // Remove valid users
        validUsers.forEach(presentUserIdsAsXattr::remove);
        return presentUserIdsAsXattr.stream().collect(Collectors.toList());
    }

    private static void pollForExternalStorageMountedState() throws TimeoutException {
        final File target = Environment.getExternalStorageDirectory();
        for (int i = 0; i < WAIT_TIME_20_SECONDS_IN_MILLIS / 100; i++) {
            if (Environment.MEDIA_MOUNTED.equals(Environment.getExternalStorageState(target))) {
                return;
            }
            Log.v(TAG, "Waiting for external storage...");
            SystemClock.sleep(100);
        }
        throw new TimeoutException("Timed out while waiting for ExternalStorageState "
                + "to be MEDIA_MOUNTED");
    }

    /**
     * Performs actions to be taken on volume unmount.
     * @param volumeName name of volume which is detached
     */
    public void onDetachVolume(String volumeName) {
        if (mSetupCompleteVolumes.contains(volumeName)) {
            mSetupCompleteVolumes.remove(volumeName);
            Log.v(TAG,
                    "Removed leveldb connections from in memory setup cache for volume:"
                            + volumeName);
        }
    }

    public void deleteLevelDbBackupForStaleVolumes(DatabaseHelper databaseHelper,
            CancellationSignal signal) {
        Set<String> publicLevelDbVolumes = new HashSet<>();
        File recoveryDir = new File(LOWER_FS_RECOVERY_DIRECTORY_PATH);
        File[] files = recoveryDir.listFiles();
        if (files == null) {
            return ;
        }

        for (File file : files) {
            String fileName = file.getName();
            // Check if the directory follows the leveldb-<volumename> pattern
            // and exclude the internal, external primary and ownership db.
            if (fileName.startsWith(LEVEL_DB_PREFIX)
                    && !fileName.equalsIgnoreCase(LEVELDB_INTERNAL_DIRECTORY_NAME)
                    && !fileName.equalsIgnoreCase(LEVELDB_EXTERNAL_PRIMARY_DIRECTORY_NAME)
                    && !fileName.equalsIgnoreCase(LEVELDB_OWNERSHIP_DIRECTORY_NAME)) {

                String volumeName = fileName.substring(LEVEL_DB_PREFIX.length());
                // If it is a deleted files backup directory, extract the base volume name.
                if (volumeName.startsWith(LEVELDB_DELETED_FILES_PREFIX)) {
                    volumeName = volumeName.substring(LEVELDB_DELETED_FILES_PREFIX.length());
                }

                if (!volumeName.equalsIgnoreCase(VOLUME_EXTERNAL_PRIMARY)) {
                    publicLevelDbVolumes.add(volumeName);
                }
            }
        }

        databaseHelper.runWithTransaction((db) -> {
            try (Cursor c = db.query(/* distinct */true, /* table */"files",
                    new String[]{MediaColumns.VOLUME_NAME},
                    null, null, null, null, null, null, signal)) {
                while (c.moveToNext()) {
                    publicLevelDbVolumes.remove(c.getString(0));
                }
            }
            return null;
        });

        if (!publicLevelDbVolumes.isEmpty()) {
            for (String volume : publicLevelDbVolumes) {
                deleteBackupForVolume(volume);
            }
        }
    }
}
