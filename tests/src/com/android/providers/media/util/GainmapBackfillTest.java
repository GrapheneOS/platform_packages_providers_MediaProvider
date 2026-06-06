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

package com.android.providers.media.util;

import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE;
import static android.provider.MediaStore.Images.ImageColumns.HAS_GAIN_MAP;

import static com.android.providers.media.scan.MediaScannerTest.stage;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assert.assertEquals;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import android.content.ContentValues;
import android.content.Context;
import android.database.Cursor;
import android.database.sqlite.SQLiteDatabase;
import android.os.Build;
import android.os.CancellationSignal;
import android.os.Environment;
import android.platform.test.annotations.RequiresFlagsEnabled;
import android.platform.test.flag.junit.CheckFlagsRule;
import android.platform.test.flag.junit.DeviceFlagsValueProvider;
import android.provider.MediaStore.Files.FileColumns;
import android.provider.MediaStore.MediaColumns;

import androidx.test.InstrumentationRegistry;
import androidx.test.filters.SdkSuppress;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.media.DatabaseHelper;
import com.android.providers.media.R;
import com.android.providers.media.flags.Flags;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.util.Objects;
import java.util.function.Function;

@RunWith(AndroidJUnit4.class)
@SdkSuppress(minSdkVersion = Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
public class GainmapBackfillTest {
    @Rule
    public final CheckFlagsRule mCheckFlagsRule = DeviceFlagsValueProvider.createCheckFlagsRule();

    private File mTestDir;
    private static final String TEST_JPG_GAINMAP = "test_jpg_gainmap.jpg";
    private static final String TEST_JPG_SDR = "test_jpg_sdr.jpg";

    private SQLiteDatabase mDb;
    private DatabaseHelper mDatabaseHelper;
    private static final String DATABASE_FILE = "test_gainmap_backfill.db";
    private File mTestFileGainmap;
    private File mTestFileNoGainmap;
    private Context mContext;

    @Before
    public void setUp() throws IOException {
        mContext = InstrumentationRegistry.getTargetContext();

        File downloadsDir = Environment.getExternalStoragePublicDirectory(
                Environment.DIRECTORY_DOWNLOADS);
        mTestDir = new File(downloadsDir, "test_gainmap_backfill_" + System.nanoTime());
        mTestDir.mkdirs();

        mTestFileGainmap = new File(mTestDir, TEST_JPG_GAINMAP);
        stage(R.raw.jpg_gainmap, mTestFileGainmap);

        mTestFileNoGainmap = new File(mTestDir, TEST_JPG_SDR);
        stage(R.raw.jpg_sdr, mTestFileNoGainmap);

        mContext.deleteDatabase(DATABASE_FILE);
        mDb = Objects.requireNonNull(
                mContext.openOrCreateDatabase(DATABASE_FILE, Context.MODE_PRIVATE, null));
        mDb.execSQL("DROP TABLE IF EXISTS files;");
        mDb.execSQL("CREATE TABLE files ("
                + FileColumns._ID + " INTEGER PRIMARY KEY, "
                + FileColumns.DATA + " TEXT, "
                + FileColumns.MEDIA_TYPE + " INTEGER, "
                + MediaColumns.MIME_TYPE + " TEXT, "
                + MediaColumns.GENERATION_MODIFIED + " INTEGER, "
                + HAS_GAIN_MAP + " INTEGER DEFAULT 0, "
                + FileColumns._MODIFIER + " INTEGER DEFAULT 0)");

        mDatabaseHelper = mock(DatabaseHelper.class);
        when(mDatabaseHelper.runWithTransaction(any())).thenAnswer(invocation -> {
            Function<SQLiteDatabase, Object> op = invocation.getArgument(0);
            return op.apply(mDb);
        });
    }

    @After
    public void tearDown() {
        if (mTestDir != null) {
            FileUtils.deleteContents(mTestDir);
        }

        if (mDb != null) {
            mDb.close();
        }
        mContext.deleteDatabase(DATABASE_FILE);
    }

    @Test
    @RequiresFlagsEnabled(Flags.FLAG_ENABLE_GAINMAP_DETECTION)
    public void updateGainmapColumn_updatesHdrFiles() {
        // Insert a file with a gainmap
        insertFile(1, mTestFileGainmap.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");
        // Insert a file without a gainmap
        insertFile(2, mTestFileNoGainmap.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");
        // Insert a file that is not an image (should be ignored by query)
        insertFile(3, mTestFileGainmap.getAbsolutePath(), /* mediaType */ 3, "video/mp4");

        // Call the method and capture the result object
        GainmapBackfill.BackfillResult result = GainmapBackfill.backfillGainmapColumns(
                mDatabaseHelper, 0, 5, new CancellationSignal());

        // Verify bookmark advancement and the number of rows evaluated
        assertThat(result.mNextIdToBeProcessed).isEqualTo(2);
        assertThat(result.mProcessedCount).isEqualTo(2);

        assertHasGainmap(/* id */ 1, /* expectedValue */ 1); // Updated
        assertHasGainmap(/* id */ 2, /* expectedValue */ 0); // Not updated (SDR)
        assertHasGainmap(/* id */ 3, /* expectedValue */ 0); // Not updated (Not image)
    }

    @Test
    @RequiresFlagsEnabled(Flags.FLAG_ENABLE_GAINMAP_DETECTION)
    public void updateGainmapColumn_respectsLastProcessedId() {
        insertFile(1, mTestFileGainmap.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");
        insertFile(2, mTestFileGainmap.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");

        // Only update files with id > 1
        GainmapBackfill.BackfillResult result = GainmapBackfill.backfillGainmapColumns(
                mDatabaseHelper, 1, 5, new CancellationSignal());

        assertThat(result.mNextIdToBeProcessed).isEqualTo(2);
        assertThat(result.mProcessedCount).isEqualTo(1);
        assertHasGainmap(/* id */ 1, /* expectedValue */ 0);
        assertHasGainmap(/* id */ 2, /* expectedValue */ 1);
    }

    @Test
    @RequiresFlagsEnabled(Flags.FLAG_ENABLE_GAINMAP_DETECTION)
    public void updateGainmapColumn_handlesMissingFiles() {
        File missingFile = new File(mTestDir, "missing.jpg");
        insertFile(1, missingFile.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");

        GainmapBackfill.BackfillResult result = GainmapBackfill.backfillGainmapColumns(
                mDatabaseHelper, 0, 5, new CancellationSignal());

        assertThat(result.mNextIdToBeProcessed).isEqualTo(1);
        assertThat(result.mProcessedCount).isEqualTo(1);
        assertHasGainmap(/* id */ 1, /* expectedValue */ 0); // Not updated because file missing
    }

    @Test
    @RequiresFlagsEnabled(Flags.FLAG_ENABLE_GAINMAP_DETECTION)
    public void updateGainmapColumns_skipsOutOfRangeIds() {
        insertFile(1, mTestFileGainmap.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");

        CancellationSignal signal = new CancellationSignal();
        GainmapBackfill.BackfillResult result = GainmapBackfill.backfillGainmapColumns(
                mDatabaseHelper, 10, 20, signal);

        // Since no items were found in the 10-20 range, the bookmark safely jumps to maxId + 1
        assertThat(result.mNextIdToBeProcessed).isEqualTo(21);
        assertThat(result.mProcessedCount).isEqualTo(0);
        assertHasGainmap(/* id */ 1, /* expectedValue */ 0);
    }

    @Test
    @RequiresFlagsEnabled(Flags.FLAG_ENABLE_GAINMAP_DETECTION)
    public void updateGainmapColumns_respectsCancellation() {
        insertFile(1, mTestFileGainmap.getAbsolutePath(), MEDIA_TYPE_IMAGE, "image/jpeg");

        CancellationSignal signal = new CancellationSignal();
        signal.cancel(); // Cancel before we even start

        GainmapBackfill.BackfillResult result = GainmapBackfill.backfillGainmapColumns(
                mDatabaseHelper, 0, 2, signal);

        assertThat(result.mNextIdToBeProcessed).isEqualTo(0);
        assertThat(result.mProcessedCount).isEqualTo(0);
        assertHasGainmap(/* id */ 1, /* expectedValue */ 0);
    }

    private void insertFile(long id, String path, int mediaType, String mimeType) {
        ContentValues values = new ContentValues();
        values.put(FileColumns._ID, id);
        values.put(FileColumns.DATA, path);
        values.put(FileColumns.MEDIA_TYPE, mediaType);
        values.put(MediaColumns.MIME_TYPE, mimeType);
        values.put(HAS_GAIN_MAP, 0);
        values.put(FileColumns._MODIFIER, FileColumns._MODIFIER_MEDIA_SCAN);
        mDb.insert("files", null, values);
    }

    private void assertHasGainmap(long id, int expectedValue) {
        try (Cursor c = mDb.query("files", new String[]{HAS_GAIN_MAP},
                FileColumns._ID + " = " + id, null, null, null, null)) {
            assertThat(c.moveToFirst()).isTrue();
            assertEquals(expectedValue, c.getInt(0));
        }
    }
}
