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

import static com.android.providers.media.scan.MediaScannerTest.stage;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import android.Manifest;
import android.content.ContentResolver;
import android.content.Context;
import android.media.ExifInterface;
import android.os.Environment;
import android.provider.MediaStore;

import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.AndroidJUnit4;

import com.android.providers.media.IsolatedContext;
import com.android.providers.media.R;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;

/**
 * Tests for {@link GainmapUtils}.
 */
@RunWith(AndroidJUnit4.class)
public class GainmapUtilsTest {

    private IsolatedContext mIsolatedContext;
    private ContentResolver mIsolatedResolver;
    private File mTestDir;

    @Before
    public void setUp() throws Exception {
        InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .adoptShellPermissionIdentity(Manifest.permission.LOG_COMPAT_CHANGE,
                        Manifest.permission.READ_COMPAT_CHANGE_CONFIG);

        final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mIsolatedContext = new IsolatedContext(context, "gainmap", /*asFuseThread*/ false);
        mIsolatedResolver = mIsolatedContext.getContentResolver();

        final File downloadDir = Environment
                .getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        mTestDir = new File(downloadDir, "test-" + System.nanoTime());
        mTestDir.mkdirs();

        MediaStore.scanFile(mIsolatedResolver, mTestDir);
    }

    @After
    public void tearDown() throws Exception {
        if (mTestDir != null) {
            FileUtils.deleteContents(mTestDir);
            mTestDir.delete();
        }
        InstrumentationRegistry.getInstrumentation()
                .getUiAutomation().dropShellPermissionIdentity();
    }

    private XmpInterface extractXmp(File file) throws Exception {
        try (FileInputStream is = new FileInputStream(file)) {
            ExifInterface exif = new ExifInterface(is);
            return XmpDataParser.createXmpInterface(exif);
        }
    }

    /**
     * Verifies detection of Adobe Ultra HDR gainmaps using pre-extracted
     * XMP metadata.
     */
    @Test
    public void hasGainmap_validUltraHdrImage_returnsTrue() throws Exception {
        final String originalName = "gainmap_" + System.nanoTime() + ".jpg";
        File file = stage(R.raw.jpg_gainmap, new File(mTestDir, originalName));
        XmpInterface xmp = extractXmp(file);

        assertTrue(GainmapUtils.hasGainmap(file, "image/jpeg", xmp));
    }

    /**
     * Verifies detection of standard ISO 21496-1 gainmaps using the binary header
     * scanner.
     */
    @Test
    public void hasGainmap_validIso21496_1_image_returnsTrue() throws Exception {
        final String originalName = "iso_" + System.nanoTime() + ".jpg";
        File file = stage(R.raw.jpg_iso_21496_1, new File(mTestDir, originalName));
        XmpInterface xmp = extractXmp(file);

        assertTrue(GainmapUtils.hasGainmap(file, "image/jpeg", xmp));
    }

    /**
     * Verifies that standard SDR JPEG images are correctly identified as having
     * no gainmap, preventing false positives.
     */
    @Test
    public void hasGainmap_sdrImage_returnsFalse() throws Exception {
        final String originalName = "sdr_" + System.nanoTime() + ".jpg";
        File file = stage(R.raw.jpg_sdr, new File(mTestDir, originalName));
        XmpInterface xmp = extractXmp(file);

        assertFalse(GainmapUtils.hasGainmap(file, "image/jpeg", xmp));
    }

    /**
     * Verifies detection of PNG gainmaps by scanning for the 'gmAP' chunk and
     * performing CRC-32 validation to ensure metadata integrity.
     */
    @Test
    public void hasGainmap_validUltraHdrPngImage_returnsTrue() throws Exception {
        final String originalName = "png_hdr_" + System.nanoTime() + ".png";
        File file = stage(R.raw.png_hdr, new File(mTestDir, originalName));

        assertTrue(GainmapUtils.hasGainmap(file, "image/png", /* xmpInterface */ null));
    }

    /**
     * Verifies that standard PNG images without the 'gmAP' chunk
     * are correctly rejected by the scanner.
     */
    @Test
    public void hasGainmap_sdrPngImage_returnsFalse() throws Exception {
        final String originalName = "png_sdr_" + System.nanoTime() + ".png";
        File file = stage(R.raw.png_sdr, new File(mTestDir, originalName));

        assertFalse(GainmapUtils.hasGainmap(file, "image/png", /* xmpInterface */ null));
    }

    /**
     * Verifies detection of HEIF/AVIF gainmaps using robust ISOBMFF box traversal.
     * Validates that the 'tmap' item is found and its version bytes are correct.
     */
    @Test
    public void hasGainmap_validUltraHdrHeicImage_returnsTrue() throws Exception {
        final String originalName = "heic_hdr_" + System.nanoTime() + ".heic";
        File file = stage(R.raw.heic_hdr, new File(mTestDir, originalName));

        assertTrue(GainmapUtils.hasGainmap(file, "image/heic", /* xmpInterface */ null));
    }

    /**
     * Verifies that standard high-efficiency (SDR) images without ToneMap
     * derivation items are correctly identified as having no gainmap.
     */
    @Test
    public void hasGainmap_sdrHeicImage_returnsFalse() throws Exception {
        final String originalName = "heic_sdr_" + System.nanoTime() + ".heic";
        File file = stage(R.raw.heic_sdr, new File(mTestDir, originalName));

        assertFalse(GainmapUtils.hasGainmap(file, "image/heic", /* xmpInterface */ null));
    }

    /**
     * Verifies that the utility returns false when no MIME type
     * is provided, preventing NullPointerExceptions during background scans.
     */
    @Test
    public void hasGainmap_nullMime_returnsFalse() throws Exception {
        final String originalName = "gainmap_" + System.nanoTime() + ".jpg";
        File file = stage(R.raw.jpg_gainmap, new File(mTestDir, originalName));
        XmpInterface xmp = extractXmp(file);

        assertFalse(GainmapUtils.hasGainmap(file, /* mimeType */ null, xmp));
    }

    /**
     * Verifies that the detector rejects files where the metadata type does
     * not match the provided MIME type, ensuring cross-format consistency.
     */
    @Test
    public void hasGainmap_ultraHdrXmpButHeicMime_returnsFalse() throws Exception {
        final String originalName = "gainmap_" + System.nanoTime() + ".jpg";
        File file = stage(R.raw.jpg_gainmap, new File(mTestDir, originalName));
        XmpInterface xmp = extractXmp(file);

        assertFalse(GainmapUtils.hasGainmap(file, "image/heic", xmp));
    }
}
