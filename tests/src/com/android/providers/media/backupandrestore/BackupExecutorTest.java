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

package com.android.providers.media.backupandrestore;

import static android.provider.MediaStore.Audio.AudioColumns.BITS_PER_SAMPLE;
import static android.provider.MediaStore.Audio.AudioColumns.BOOKMARK;
import static android.provider.MediaStore.Audio.AudioColumns.IS_ALARM;
import static android.provider.MediaStore.Audio.AudioColumns.IS_AUDIOBOOK;
import static android.provider.MediaStore.Audio.AudioColumns.IS_MUSIC;
import static android.provider.MediaStore.Audio.AudioColumns.IS_NOTIFICATION;
import static android.provider.MediaStore.Audio.AudioColumns.IS_PODCAST;
import static android.provider.MediaStore.Audio.AudioColumns.IS_RECORDING;
import static android.provider.MediaStore.Audio.AudioColumns.IS_RINGTONE;
import static android.provider.MediaStore.Audio.AudioColumns.SAMPLERATE;
import static android.provider.MediaStore.DownloadColumns.DOWNLOAD_URI;

import static com.android.providers.media.backupandrestore.BackupAndRestoreTestUtils.deSerialiseValueString;
import static com.android.providers.media.backupandrestore.BackupAndRestoreTestUtils.isLevelDbAtLatestVersion;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.BACKUP_COLUMNS;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.CURRENT_LEVEL_DB_VERSION_KEY;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.SHARED_PREFERENCE_NAME;
import static com.android.providers.media.backupandrestore.BackupAndRestoreUtils.isBackupAndRestoreSupported;
import static com.android.providers.media.backupandrestore.BackupExecutor.BACKUP_FAILURE_COUNT_KEY;
import static com.android.providers.media.backupandrestore.BackupExecutor.MAX_BACKUP_FAILURES;
import static com.android.providers.media.backupandrestore.TestBackupExecutor.BACKUP_ROWS_BATCH_LIMIT;
import static com.android.providers.media.scan.MediaScanner.REASON_UNKNOWN;
import static com.android.providers.media.scan.MediaScannerTest.stage;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import static org.junit.Assume.assumeFalse;
import static org.junit.Assume.assumeTrue;

import android.Manifest;
import android.content.ContentProviderClient;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.SystemClock;
import android.platform.test.annotations.EnableFlags;
import android.platform.test.flag.junit.SetFlagsRule;
import android.provider.MediaStore;

import androidx.test.InstrumentationRegistry;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.filters.SdkSuppress;

import com.android.providers.media.IsolatedContext;
import com.android.providers.media.MediaProvider;
import com.android.providers.media.R;
import com.android.providers.media.TestConfigStore;
import com.android.providers.media.leveldb.LevelDBEntry;
import com.android.providers.media.leveldb.LevelDBInstance;
import com.android.providers.media.leveldb.LevelDBManager;
import com.android.providers.media.leveldb.LevelDBResult;
import com.android.providers.media.scan.ModernMediaScanner;
import com.android.providers.media.util.FileUtils;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

@RunWith(AndroidJUnit4.class)
@EnableFlags({com.android.providers.media.flags.Flags.FLAG_ENABLE_BACKUP_AND_RESTORE})
public final class BackupExecutorTest {

    @Rule
    public final SetFlagsRule mSetFlagsRule = new SetFlagsRule();

    private static final String DUMMY_DOWNLOAD_URI = "www.dummy_download_uri.com";
    private static final int DUMMY_IS_MUSIC = 1;
    private static final int DUMMY_IS_RECORDING = 1;
    private static final int DUMMY_IS_AUDIOBOOK = 1;
    private static final int DUMMY_IS_NOTIFICATION = 1;
    private static final int DUMMY_IS_ALARM = 1;
    private static final int DUMMY_SAMPLERATE = 48000;
    private static final int DUMMY_BITS_PER_SAMPLE = 1000;
    private static final long DUMMY_BOOKMARK = 12345L;
    private static final int DUMMY_IS_PODCAST = 1;
    private static final int DUMMY_IS_RINGTONE = 0;

    private Set<File> mStagedFiles = new HashSet<>();

    private Context mIsolatedContext;

    private ContentResolver mIsolatedResolver;

    private ModernMediaScanner mModern;

    private File mDownloadsDir;

    private String mLevelDbPath;

    @Before
    public void setUp() {
        final Context context = InstrumentationRegistry.getTargetContext();
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .adoptShellPermissionIdentity(Manifest.permission.LOG_COMPAT_CHANGE,
                        Manifest.permission.READ_COMPAT_CHANGE_CONFIG,
                        Manifest.permission.DUMP,
                        Manifest.permission.READ_DEVICE_CONFIG,
                        Manifest.permission.CREATE_USERS,
                        Manifest.permission.INTERACT_ACROSS_USERS);

        mIsolatedContext = new IsolatedContext(context, "modern", /*asFuseThread*/ false);
        mIsolatedResolver = mIsolatedContext.getContentResolver();
        mModern = new ModernMediaScanner(mIsolatedContext, new TestConfigStore());
        mDownloadsDir = new File(Environment.getExternalStorageDirectory(),
                Environment.DIRECTORY_DOWNLOADS);
        mLevelDbPath =
                mIsolatedContext.getFilesDir().getAbsolutePath() + "/backup/external_primary";
        FileUtils.deleteContents(mDownloadsDir);
        LevelDBManager.delete(mLevelDbPath);

        mIsolatedContext.getSharedPreferences(SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE)
            .edit().putInt(BACKUP_FAILURE_COUNT_KEY, 0).commit();
    }

    @After
    public void tearDown() {
        // Delete leveldb directory after test
        LevelDBManager.delete(mLevelDbPath);
        // clear all entries from the files table
        mModern.scanDirectory(mDownloadsDir, REASON_UNKNOWN);
        InstrumentationRegistry.getInstrumentation()
                .getUiAutomation().dropShellPermissionIdentity();
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public void testBackup() throws Exception {
        assumeTrue(isBackupAndRestoreSupported(mIsolatedContext));

        try {
            // Add all files in Downloads directory
            File file = new File(mDownloadsDir, "a_" + SystemClock.elapsedRealtimeNanos() + ".jpg");
            stageNewFile(R.raw.test_image, file);
            file = new File(mDownloadsDir, "b_" + SystemClock.elapsedRealtimeNanos() + ".gif");
            stageNewFile(R.raw.test_gif, file);
            file = new File(mDownloadsDir, "c_" + SystemClock.elapsedRealtimeNanos() + ".mp3");
            stageNewFile(R.raw.test_audio, file);
            file = new File(mDownloadsDir, "d_" + SystemClock.elapsedRealtimeNanos() + ".jpg");
            stageNewFile(R.raw.test_motion_photo, file);
            file = new File(mDownloadsDir, "e_" + SystemClock.elapsedRealtimeNanos() + ".mp4");
            stageNewFile(R.raw.test_video, file);
            file = new File(mDownloadsDir, "f_" + SystemClock.elapsedRealtimeNanos() + ".mp4");
            stageNewFile(R.raw.test_video_gps, file);
            file = new File(mDownloadsDir, "g_" + SystemClock.elapsedRealtimeNanos() + ".mp4");
            stageNewFile(R.raw.test_video_xmp, file);
            file = new File(mDownloadsDir, "h_" + SystemClock.elapsedRealtimeNanos() + ".mp3");
            stageNewFile(R.raw.test_audio, file);
            file = new File(mDownloadsDir, "i_" + SystemClock.elapsedRealtimeNanos() + ".mp3");
            stageNewFile(R.raw.test_audio_empty_title, file);
            file = new File(mDownloadsDir, "j_" + SystemClock.elapsedRealtimeNanos() + ".xspf");
            stageNewFile(R.raw.test_xspf, file);
            file = new File(mDownloadsDir, "k_" + SystemClock.elapsedRealtimeNanos() + ".mp4");
            stageNewFile(R.raw.large_xmp, file);

            mModern.scanDirectory(mDownloadsDir, REASON_UNKNOWN);
            // Run idle maintenance to backup data
            MediaStore.runIdleMaintenance(mIsolatedResolver);

            // Stage another file to test incremental backup
            file = new File(mDownloadsDir, "l_" + SystemClock.elapsedRealtimeNanos() + ".mp4");
            stageNewFile(R.raw.large_xmp, file);
            // Run idle maintenance again for incremental backup
            MediaStore.runIdleMaintenance(mIsolatedResolver);

            Bundle bundle = new Bundle();
            bundle.putString(ContentResolver.QUERY_ARG_SQL_SELECTION,
                    "_data LIKE ? AND is_pending=0 AND _modifier=3 AND volume_name=? AND "
                            + "mime_type IS NOT NULL");
            bundle.putStringArray(ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS,
                    new String[]{mDownloadsDir.getAbsolutePath() + "/%",
                            MediaStore.VOLUME_EXTERNAL_PRIMARY});
            List<String> columns = new ArrayList<>(BACKUP_COLUMNS);
            columns.add(MediaStore.Files.FileColumns.DATA);
            String[] projection = columns.toArray(new String[0]);
            Set<File> scannedFiles = new HashSet<>();
            Map<String, Map<String, String>> pathToAttributesMap = new HashMap<>();
            try (Cursor c = mIsolatedResolver.query(
                    MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL), projection,
                    bundle, null)) {
                assertThat(c).isNotNull();
                while (c.moveToNext()) {
                    Map<String, String> attributesMap = new HashMap<>();
                    for (String col : BACKUP_COLUMNS) {
                        assertWithMessage("Column is missing: " + col).that(
                                c.getColumnIndex(col)).isNotEqualTo(-1);
                        Optional<String> value = BackupExecutor.extractValue(c, col);
                        value.ifPresent(s -> attributesMap.put(col, s));
                    }
                    String path = c.getString(
                            c.getColumnIndex(MediaStore.Files.FileColumns.DATA));
                    scannedFiles.add(new File(path));
                    pathToAttributesMap.put(path, attributesMap);
                }
            }

            assertThat(scannedFiles).containsAtLeastElementsIn(mStagedFiles);
            assertWithMessage("Database does not have entries for staged files").that(
                    pathToAttributesMap).isNotEmpty();
            LevelDBInstance levelDBInstance = LevelDBManager.getInstance(mLevelDbPath).get();
            assertThat(isLevelDbAtLatestVersion(levelDBInstance)).isTrue();
            for (String path : pathToAttributesMap.keySet()) {
                LevelDBResult levelDBResult = levelDBInstance.query(path);
                // Assert leveldb has entry for file path
                assertThat(levelDBResult.isSuccess()).isTrue();
                Map<String, String> actualResultMap = deSerialiseValueString(
                        levelDBResult.getValue());
                assertThat(actualResultMap.keySet()).isNotEmpty();
                assertThat(actualResultMap).isEqualTo(pathToAttributesMap.get(path));
            }
        } finally {
            FileUtils.deleteContents(mDownloadsDir);
            mStagedFiles.clear();
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public void testLevelDbRecreatedOnVersionChange() throws Exception {
        assumeTrue(isBackupAndRestoreSupported(mIsolatedContext));

        try {
            // Add all files in Downloads directory
            File file = new File(mDownloadsDir, "a_" + SystemClock.elapsedRealtimeNanos() + ".jpg");
            stageNewFile(R.raw.test_image, file);

            mModern.scanDirectory(mDownloadsDir, REASON_UNKNOWN);

            // Run idle maintenance to backup data
            MediaStore.runIdleMaintenance(mIsolatedResolver);

            LevelDBInstance levelDBInstance = LevelDBManager.getInstance(mLevelDbPath).get();
            assertThat(isLevelDbAtLatestVersion(levelDBInstance)).isTrue();

            // set level db version to some older version & set null value for given file path
            levelDBInstance.insert(new LevelDBEntry(CURRENT_LEVEL_DB_VERSION_KEY, "0"));
            levelDBInstance.insert(new LevelDBEntry(file.getPath(), ""));

            // update the value of download_uri and we should get the correct value of download_uri
            // when the level db is recreated
            updateDownloadUriValue(file.getAbsolutePath());
            updateAudioColumns(file.getAbsolutePath());

            // run idle maintenance again. It should recreate leveldb instance with latest version
            // and should have correct backed up value since level db is recreated.
            MediaStore.runIdleMaintenance(mIsolatedResolver);

            levelDBInstance = LevelDBManager.getInstance(mLevelDbPath).get();
            assertThat(isLevelDbAtLatestVersion(levelDBInstance)).isTrue();

            String value = levelDBInstance.query(file.getPath()).getValue();
            assertThat(value).isNotEmpty();

            Map<String, String> valuesMap = deSerialiseValueString(value);
            assertThat(valuesMap.get(DOWNLOAD_URI)).isEqualTo(DUMMY_DOWNLOAD_URI);
            assertThat(valuesMap.get(IS_MUSIC)).isEqualTo(String.valueOf(DUMMY_IS_MUSIC));
            assertThat(valuesMap.get(IS_RECORDING)).isEqualTo(String.valueOf(DUMMY_IS_RECORDING));
            assertThat(valuesMap.get(IS_AUDIOBOOK)).isEqualTo(String.valueOf(DUMMY_IS_AUDIOBOOK));
            assertThat(valuesMap.get(IS_NOTIFICATION)).isEqualTo(
                    String.valueOf(DUMMY_IS_NOTIFICATION));
            assertThat(valuesMap.get(IS_ALARM)).isEqualTo(String.valueOf(DUMMY_IS_ALARM));
            assertThat(valuesMap.get(SAMPLERATE)).isEqualTo(String.valueOf(DUMMY_SAMPLERATE));
            assertThat(valuesMap.get(BITS_PER_SAMPLE)).isEqualTo(
                    String.valueOf(DUMMY_BITS_PER_SAMPLE));
            assertThat(valuesMap.get(BOOKMARK)).isEqualTo(String.valueOf(DUMMY_BOOKMARK));
            assertThat(valuesMap.get(IS_PODCAST)).isEqualTo(String.valueOf(DUMMY_IS_PODCAST));
            assertThat(valuesMap.get(IS_RINGTONE)).isEqualTo(String.valueOf(DUMMY_IS_RINGTONE));
        } finally {
            FileUtils.deleteContents(mDownloadsDir);
            mStagedFiles.clear();
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.S,
            maxSdkVersion = Build.VERSION_CODES.VANILLA_ICE_CREAM)
    public void testBackupDeletedForSdkLevelsLessThanB() {
        assumeFalse(isBackupAndRestoreSupported(mIsolatedContext));

        File backupDir = new File(mLevelDbPath);
        if (!backupDir.exists()) {
            backupDir.mkdirs();
        }

        // create a new leveldb for backup
        LevelDBManager.getInstance(mLevelDbPath);
        assertThat(LevelDBManager.isLevelDbPresentForPath(mLevelDbPath)).isTrue();

        // idle maintenance would delete level db since Sdk version < B
        MediaStore.runIdleMaintenance(mIsolatedResolver);
        assertThat(LevelDBManager.isLevelDbPresentForPath(mLevelDbPath)).isFalse();
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public void testBackupDirDeletedWhenMaxFailuresReached() throws Exception {
        assumeTrue(isBackupAndRestoreSupported(mIsolatedContext));

        LevelDBManager.getInstance(mLevelDbPath);
        assertThat(LevelDBManager.isLevelDbPresentForPath(mLevelDbPath)).isTrue();

        // Assume max failure threshold has been met
        mIsolatedContext.getSharedPreferences(SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE)
                .edit().putInt(BACKUP_FAILURE_COUNT_KEY, MAX_BACKUP_FAILURES).commit();

        try {
            File file = new File(mDownloadsDir, "failure_test_"
                    + SystemClock.elapsedRealtimeNanos() + ".jpg");
            stageNewFile(R.raw.test_image, file);
            mModern.scanDirectory(mDownloadsDir, REASON_UNKNOWN);

            // Trigger backup via idle maintenance.
            MediaStore.runIdleMaintenance(mIsolatedResolver);

            // Assert that the database was completely removed
            assertThat(LevelDBManager.isLevelDbPresentForPath(mLevelDbPath)).isFalse();
        } finally {
            FileUtils.deleteContents(mDownloadsDir);
            mStagedFiles.clear();
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public void testBackupFailureCount_resetsOnSuccess() throws Exception {
        assumeTrue(isBackupAndRestoreSupported(mIsolatedContext));

        // Set the failure counter to a non-zero value to simulate previous failures
        mIsolatedContext.getSharedPreferences(SHARED_PREFERENCE_NAME, Context.MODE_PRIVATE)
                .edit().putInt(BACKUP_FAILURE_COUNT_KEY, 5).commit();

        try {
            File file = new File(mDownloadsDir, "success_test_"
                    + SystemClock.elapsedRealtimeNanos() + ".jpg");
            stageNewFile(R.raw.test_image, file);
            mModern.scanDirectory(mDownloadsDir, REASON_UNKNOWN);

            // Trigger backup via idle maintenance.
            MediaStore.runIdleMaintenance(mIsolatedResolver);

            // Retrieve LevelDB instance and verify the file was actually backed up
            // by reading its serialized value back from the database.
            LevelDBInstance levelDBInstance = LevelDBManager.getInstance(mLevelDbPath).get();
            LevelDBResult levelDBResult = levelDBInstance.query(file.getPath());

            assertWithMessage("Failed to read backed up file from LevelDB")
                    .that(levelDBResult.isSuccess()).isTrue();
            assertWithMessage("Backed up file metadata in LevelDB should not be empty")
                    .that(levelDBResult.getValue()).isNotEmpty();

            // Assert that the counter was completely reset upon a successful run
            assertThat(mIsolatedContext.getSharedPreferences(SHARED_PREFERENCE_NAME,
                            Context.MODE_PRIVATE).getInt(BACKUP_FAILURE_COUNT_KEY, 0)).isEqualTo(0);
        } finally {
            // Clean up staged files to prevent test pollution
            FileUtils.deleteContents(mDownloadsDir);
            mStagedFiles.clear();
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public void testIncrementalBackupPagination() throws Exception {
        assumeTrue(isBackupAndRestoreSupported(mIsolatedContext));

        try {
            // Stage 30 files
            int totalFiles = 30;
            for (int i = 0; i < totalFiles; i++) {
                File file = new File(mDownloadsDir, "incremental_file_" + i + "_"
                        + SystemClock.elapsedRealtimeNanos() + ".jpg");
                stageNewFile(R.raw.test_image, file);
                mModern.scanFile(file, REASON_UNKNOWN);
            }

            // Run idle maintenance - Batch 1 (15 entries expected)
            MediaStore.runIdleMaintenance(mIsolatedResolver);
            MediaStore.waitForIdle(mIsolatedResolver);
            verifyLevelDbEntryCount(BACKUP_ROWS_BATCH_LIMIT);

            // Run idle maintenance - Batch 2 (29 total entries expected)
            // We expect 29 not 30 entries since BackupExecutor queries for
            // generationNumber >= previous generation number. So 1 file will be reprocessed and
            // 14 new files will be processed.
            MediaStore.runIdleMaintenance(mIsolatedResolver);
            MediaStore.waitForIdle(mIsolatedResolver);
            verifyLevelDbEntryCount(2 * BACKUP_ROWS_BATCH_LIMIT - 1);
        } finally {
            FileUtils.deleteContents(mDownloadsDir);
            mStagedFiles.clear();
        }
    }

    @Test
    @SdkSuppress(minSdkVersion = Build.VERSION_CODES.BAKLAVA)
    public void testFullBackup() throws Exception {
        assumeTrue(isBackupAndRestoreSupported(mIsolatedContext));

        try (ContentProviderClient cpc = mIsolatedResolver
                .acquireContentProviderClient(MediaStore.AUTHORITY)) {
            final MediaProvider provider = ((MediaProvider) cpc.getLocalContentProvider());

            // Stage 100 files
            int totalFiles = 100;
            for (int i = 0; i < totalFiles; i++) {
                File file = new File(mDownloadsDir, "full_backup_file_" + i + "_"
                        + SystemClock.elapsedRealtimeNanos() + ".jpg");
                stageNewFile(R.raw.test_image, file);
            }

            mModern.scanDirectory(mDownloadsDir, REASON_UNKNOWN);

            // Trigger full backup - Should process all 100 entries in one trigger
            provider.triggerFullBackup();
            verifyLevelDbEntryCount(100);

        } finally {
            FileUtils.deleteContents(mDownloadsDir);
            mStagedFiles.clear();
        }
    }

    private void verifyLevelDbEntryCount(int expectedCount) {
        LevelDBInstance levelDBInstance = LevelDBManager.getInstance(mLevelDbPath).get();
        int actualCount = 0;
        for (File stagedFile : mStagedFiles) {
            LevelDBResult levelDBResult = levelDBInstance.query(stagedFile.getAbsolutePath());
            if (levelDBResult.isSuccess()) {
                actualCount++;
            }
        }
        assertWithMessage("Unexpected number of entries in LevelDB")
                .that(actualCount).isEqualTo(expectedCount);
    }

    private void stageNewFile(int resId, File file) throws IOException {
        file.createNewFile();
        mStagedFiles.add(file);
        stage(resId, file);
    }

    private void updateAudioColumns(String path) {
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
        String selection = MediaStore.Files.FileColumns.DATA + " LIKE ?";
        String[] selectionArgs = new String[]{path};

        ContentValues values = new ContentValues();
        values.put(IS_MUSIC, DUMMY_IS_MUSIC);
        values.put(IS_RECORDING, DUMMY_IS_RECORDING);
        values.put(IS_AUDIOBOOK, DUMMY_IS_AUDIOBOOK);
        values.put(IS_NOTIFICATION, DUMMY_IS_NOTIFICATION);
        values.put(IS_ALARM, DUMMY_IS_ALARM);
        values.put(SAMPLERATE, DUMMY_SAMPLERATE);
        values.put(BITS_PER_SAMPLE, DUMMY_BITS_PER_SAMPLE);
        values.put(BOOKMARK, DUMMY_BOOKMARK);
        values.put(IS_PODCAST, DUMMY_IS_PODCAST);
        values.put(IS_RINGTONE, DUMMY_IS_RINGTONE);

        mIsolatedResolver.update(uri, values, selection, selectionArgs);
    }

    private void updateDownloadUriValue(String path) {
        Uri uri = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL);
        String selection = MediaStore.Files.FileColumns.DATA + " LIKE ?";
        String[] selectionArgs = new String[]{path};

        ContentValues values = new ContentValues();
        values.put(DOWNLOAD_URI, DUMMY_DOWNLOAD_URI);

        mIsolatedResolver.update(uri, values, selection, selectionArgs);
    }
}
