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

package com.android.providers.media;

import static com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder.TRANSCODING_EXPORT_EXCEPTION;
import static com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder.TRANSCODING_OTHER_EXCEPTION;
import static com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder.TRANSCODING_TIMEOUT_EXCEPTION;
import static com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder.TRANSCODING_SUCCESS;
import static com.android.providers.media.PhotoPickerTranscodeHelper.MAX_SAFE_IMAGE_SIDE_PX;
import static com.android.providers.media.PickerUriResolver.isValidPickerUri;
import static com.android.providers.media.PickerUriResolver.unwrapProviderUri;
import static com.android.providers.media.photopicker.PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY;

import static com.google.common.truth.Truth.assertThat;
import static com.google.common.truth.Truth.assertWithMessage;

import static java.nio.charset.StandardCharsets.UTF_8;

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.AssetFileDescriptor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.test.mock.MockContentProvider;
import android.test.mock.MockContentResolver;

import androidx.annotation.NonNull;
import androidx.exifinterface.media.ExifInterface;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder;
import com.android.providers.media.util.FileUtils;

import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Integration tests for {@link ImageTranscoder}.
 *
 * <p>These tests verify the end-to-end image transcoding flow from a mocked ContentProvider,
 * through the ImageTranscoder engine, to the destination file. It tests metadata preservation,
 * error propagation, and file overwrite behaviors using real HEIC/HEIF assets.
 */
@RunWith(AndroidJUnit4.class)
public class ImageTranscoderTest {

    // Providers & Identity
    private static final String TEST_PROVIDER_AUTHORITY = LOCAL_PICKER_PROVIDER_AUTHORITY;
    private static final String TEST_SOURCE_MEDIA_ID = "123";
    private static final Uri TEST_SOURCE_URI = new Uri.Builder()
            .scheme("content")
            .authority("media")
            .appendPath("picker")
            .appendPath(String.valueOf(UserHandle.myUserId()))
            .appendPath(TEST_PROVIDER_AUTHORITY)
            .appendPath("media")
            .appendPath(TEST_SOURCE_MEDIA_ID)
            .build();

    private static final Uri EXPECTED_MEDIA_STORE_URI = ContentUris.withAppendedId(
            MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL),
            Long.parseLong(TEST_SOURCE_MEDIA_ID));

    // MimeTypes & Assets
    private static final String MIME_TYPE_HEIC = "image/heic";
    private static final String MIME_TYPE_HEIF = "image/heif";
    private static final String MIME_TYPE_JPEG = "image/jpeg";
    private static final int TEST_HEIC_SDR_RES_ID = R.raw.heic_sdr;
    private static final int TEST_HEIC_HDR_RES_ID = R.raw.heic_hdr;

    // Validation Constants
    // Minimum threshold (1 KB) for a valid JPEG. A valid JPEG contains headers, quantization
    // tables, and metadata that exceed 1 KB even for tiny images. Any file smaller than this
    // is considered truncated, empty, or corrupted.
    private static final long MIN_JPEG_SIZE_BYTES = 1024;
    private static final byte[] JPEG_MAGIC_BYTES = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};

    // Test Configuration
    private static final int TRANSCODE_TIMEOUT_SECONDS = 10;
    private static final int SHORT_TRANSCODE_TIMEOUT_SECONDS = 1;
    private static final int LATCH_AWAIT_TIMEOUT_SECONDS = 5;
    // Quality of 50 is sufficient for dynamically generating dummy large/boundary JPEG images
    // to test downscaling logic without excessive temp file sizes.
    private static final int JPEG_QUALITY = 50;
    private static final String TEST_DIRECTORY_NAME = ".picker_transcoded_test";
    private static final String TEMP_FILE_PREFIX = "photopicker_transcode_input_";
    private static final String HEIC_FILE_EXTENSION = ".heic";
    private static final String JPEG_FILE_EXTENSION = ".jpg";
    private static final String HIDDEN_FILE_PREFIX = ".";
    private static final String FILE_MODE_READ_ONLY = "r";
    private static final byte[] DUMMY_DATA_BYTES = "dummy_data".getBytes(UTF_8);

    // Dimension Constants
    private static final int MIN_IMAGE_DIMENSION_PX = 1;

    // Test File Prefixes for Dynamic Generation
    private static final String PREFIX_LARGE_IMAGE = "large_";
    private static final String PREFIX_LARGE_PORTRAIT_IMAGE = "large_portrait_";
    private static final String PREFIX_BOUNDARY_IMAGE = "boundary_";
    private static final String PREFIX_EXTREME_THIN_IMAGE = "extreme_thin_";
    private static final String PREFIX_ULTRA_HIGH_RES_IMAGE = "ultra_high_res_";
    private static final String PREFIX_EXTREME_RES_IMAGE = "extreme_res_";
    private static final String PREFIX_STANDARD_RES_IMAGE = "standard_res_";
    private static final String PREFIX_CORRUPT_HEIF_IMAGE = "corrupt_heif_";

    private ImageTranscoder mImageTranscoder;
    private File mTestDirectory;
    private File mDestinationFile;
    private Context mContext;

    @Before
    public void setUp() {
        mContext = InstrumentationRegistry.getInstrumentation().getTargetContext();
        mTestDirectory = new File(mContext.getCacheDir(), TEST_DIRECTORY_NAME);
        recreateEmptyDirectory(mTestDirectory);
        mImageTranscoder = new ImageTranscoder();
        mDestinationFile = new File(mTestDirectory,
                TEST_PROVIDER_AUTHORITY + "_" + TEST_SOURCE_MEDIA_ID);
    }

    @After
    public void tearDown() {
        deleteDirectory(mTestDirectory);
    }

    @Test
    public void testTranscode_validHeic_succeeds() throws Exception {
        runTranscodeTestWithResource(TEST_HEIC_SDR_RES_ID, MIME_TYPE_HEIC, (provider) -> {
            // Verify the transcoded file is a valid JPEG
            assertTranscodeOutputIsValidJpeg(mDestinationFile);
        });
        // Verify that only the final output file exists and no temp leaks are left behind
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_validHeic_preservesExifMetadataAndResetsOrientation()
            throws Exception {
        runTranscodeTestWithResource(TEST_HEIC_SDR_RES_ID, MIME_TYPE_HEIC, (provider) -> {
            // Verify the transcoded file is a valid JPEG
            assertTranscodeOutputIsValidJpeg(mDestinationFile);

            try {
                File sourceFile = copyResourceToTempFile(TEST_HEIC_SDR_RES_ID);
                try {
                    ExifInterface sourceExif = new ExifInterface(sourceFile.getAbsolutePath());
                    ExifInterface destExif = new ExifInterface(mDestinationFile.getAbsolutePath());

                    // Verify all present whitelisted EXIF tags were copied accurately
                    assertExifAttributesCopied(sourceExif, destExif);

                    // Verify orientation is reset to NORMAL (1)
                    assertThat(destExif.getAttribute(ExifInterface.TAG_ORIENTATION))
                            .isEqualTo(String.valueOf(ExifInterface.ORIENTATION_NORMAL));
                } finally {
                    sourceFile.delete();
                }
            } catch (IOException e) {
                throw new RuntimeException(e);
            }
        });
        // Verify that only the final output file exists and no temp leaks are left behind
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_validHeif_succeeds() throws Exception {
        runTranscodeTestWithResource(TEST_HEIC_SDR_RES_ID, MIME_TYPE_HEIF, (provider) -> {
            // Verify the transcoded file is a valid JPEG
            assertTranscodeOutputIsValidJpeg(mDestinationFile);
        });
        // Verify that only the final output file exists and no temp leaks are left behind
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_hdrHeic_succeeds() throws Exception {
        runTranscodeTestWithResource(TEST_HEIC_HDR_RES_ID, MIME_TYPE_HEIC, (provider) -> {
            // Verify the transcoded file is a valid JPEG
            assertTranscodeOutputIsValidJpeg(mDestinationFile);
        });
        // Verify that only the final output file exists and no temp leaks are left behind
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_whenDestinationExists_overwrites() throws Exception {
        File sourceFile = copyResourceToTempFile(TEST_HEIC_SDR_RES_ID);
        try {
            Context mockContext = createMockContextWithFileProvider(sourceFile);

            // Pre-create the destination file and fill it with dummy data.
            try (FileOutputStream fileOutputStream = new FileOutputStream(mDestinationFile)) {
                fileOutputStream.write(DUMMY_DATA_BYTES);
            }

            // Run transcoding.
            assertThat(executeTranscode(mockContext)).isEqualTo(TRANSCODING_SUCCESS);

            // Verify the file was overwritten with a valid JPEG.
            assertTranscodeOutputIsValidJpeg(mDestinationFile);
        } finally {
            sourceFile.delete();
        }
        // Verify that only the final output file exists and no temp leaks are left behind
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_missingDestDir_returnsExportException() throws Exception {
        // Prepare source file OUTSIDE mTestDirectory so it survives mTestDirectory deletion
        File sourceFile = copyResourceToTempFile(TEST_HEIC_SDR_RES_ID, mContext.getCacheDir());

        try {
            Context mockContext = createMockContextWithFileProvider(sourceFile);

            // Delete the parent test directory to ensure it doesn't exist
            deleteDirectory(mTestDirectory);
            assertThat(mTestDirectory.exists()).isFalse();

            // Run transcoding and verify it returns TRANSCODING_EXPORT_EXCEPTION
            assertThat(executeTranscode(mockContext)).isEqualTo(TRANSCODING_EXPORT_EXCEPTION);

            // Verify that no partial or "ghost" files were left behind in the filesystem
            assertThat(mDestinationFile.exists()).isFalse();
        } finally {
            sourceFile.delete();
        }
    }

    @Test
    public void testTranscode_whenProviderThrowsSecurityException_failsWithExportException()
            throws Exception {
        TestFileContentProvider securityExceptionProvider = new TestFileContentProvider(
                mContext, TEST_SOURCE_URI, null, MIME_TYPE_HEIC) {
            @Override
            public ParcelFileDescriptor openFile(Uri uri, String mode) {
                throw new SecurityException("Simulated security exception for testing");
            }
            @Override
            public AssetFileDescriptor openTypedAssetFile(Uri uri, String modeFilter, Bundle opts) {
                throw new SecurityException("Simulated security exception for testing");
            }
        };

        Context mockContext = createMockContextWithProvider(securityExceptionProvider);

        // Transcoding should fail and return TRANSCODING_EXPORT_EXCEPTION, not crash
        assertThat(executeTranscode(mockContext)).isEqualTo(TRANSCODING_EXPORT_EXCEPTION);
        assertThat(mDestinationFile.exists()).isFalse();
    }

    @Test
    public void testTranscode_nonHeic_returnsExportException() throws Exception {
        // Create a dummy file to simulate a non-HEIC/HEIF source.
        File sourceFile = new File(mTestDirectory, "test.jpg");
        try (FileOutputStream fos = new FileOutputStream(sourceFile)) {
            fos.write(DUMMY_DATA_BYTES);
        }

        try {
            TestFileContentProvider provider = new TestFileContentProvider(
                    mContext, TEST_SOURCE_URI, sourceFile, MIME_TYPE_JPEG);
            Context mockContext = createMockContextWithProvider(provider);

            // Transcoding should fail for non-HEIC/HEIF types with TRANSCODING_EXPORT_EXCEPTION.
            assertThat(executeTranscode(mockContext)).isEqualTo(TRANSCODING_EXPORT_EXCEPTION);

            // Verify that no destination file was created.
            assertThat(mDestinationFile.exists()).isFalse();
            // Verify that only the source file exists.
            assertDirectoryContainsOnlyExpectedFile(mTestDirectory, sourceFile.getName());
        } finally {
            sourceFile.delete();
        }
    }

    @Test
    public void getSampleSizeForDimensions_smallImages_returnsDefaultSampleSize() {
        // Small and standard valid images (>= 1px to < 9000px) require no downscaling
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(1, 1)).isEqualTo(1);
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(1920, 1080)).isEqualTo(1);
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(6000, 4000)).isEqualTo(1);
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(8000, 6000)).isEqualTo(1);
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(8999, 4000)).isEqualTo(1);
    }

    @Test
    public void getSampleSizeForDimensions_highResolutionImages_returnsSampleSizeTwo() {
        // High-resolution images (9000px to < 15000px) scale to sample size = 2
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(9000, 6000)).isEqualTo(2);
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(12000, 8000)).isEqualTo(2);
    }

    @Test
    public void getSampleSizeForDimensions_ultraHighResolutionImages_returnsSampleSizeThree() {
        // Ultra-high resolution (15000px to < 21000px, e.g. 200MP camera shots) scale to 3
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(16384, 12288))
                .isEqualTo(3);
    }

    @Test
    public void getSampleSizeForDimensions_extremeResolutionImages_returnsSampleSizeFour() {
        // Extreme resolutions (21000px to < 27000px) scale to sample size = 4
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(24000, 18000))
                .isEqualTo(4);
    }

    @Test
    public void getSampleSizeForDimensions_orientationInvariance_returnsSameSampleSize() {
        // Landscape vs Portrait calculate exact same sample size
        assertThat(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(12000, 4000))
                .isEqualTo(PhotoPickerTranscodeHelper.getSampleSizeForDimensions(4000, 12000));
    }

    @Test
    public void testTranscode_largeImage_downscalesAndSucceeds() throws Exception {
        // Verify 2x downscaling for a large image exceeding the safe limit
        int sampleSize = 2;
        int sourceWidth = sampleSize * MAX_SAFE_IMAGE_SIDE_PX;
        int sourceHeight = MAX_SAFE_IMAGE_SIDE_PX;
        int expectedWidth = sourceWidth / sampleSize;
        int expectedHeight = sourceHeight / sampleSize;

        runTranscodeTestWithDynamicImage(PREFIX_LARGE_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify downscaled dimensions and double-pass read (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, expectedWidth, expectedHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_largePortraitImage_downscalesAndSucceeds() throws Exception {
        // Verify 2x downscaling for a tall portrait image exceeding the safe height limit
        int sampleSize = 2;
        int sourceWidth = MAX_SAFE_IMAGE_SIDE_PX / 2;
        int sourceHeight = sampleSize * MAX_SAFE_IMAGE_SIDE_PX;
        int expectedWidth = sourceWidth / sampleSize;
        int expectedHeight = sourceHeight / sampleSize;

        runTranscodeTestWithDynamicImage(PREFIX_LARGE_PORTRAIT_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify downscaled dimensions and double-pass read (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, expectedWidth, expectedHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_extremelyThinLargeImage_clampsDimensionToOneAndSucceeds()
            throws Exception {
        // Verify 1px width clamping when downscaling an extremely thin image
        int sampleSize = 2;
        int sourceWidth = MIN_IMAGE_DIMENSION_PX;
        int sourceHeight = sampleSize * MAX_SAFE_IMAGE_SIDE_PX;
        int expectedWidth = MIN_IMAGE_DIMENSION_PX; // targetWidth is safely clamped to 1px
        int expectedHeight = sourceHeight / sampleSize;

        runTranscodeTestWithDynamicImage(PREFIX_EXTREME_THIN_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify clamped width and double-pass read (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, expectedWidth, expectedHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_imageAtSafeDimensionBoundary_doesNotDownscale() throws Exception {
        // Verify images at the exact inclusive safe boundary (6000x6000px) are not downscaled
        int sourceWidth = MAX_SAFE_IMAGE_SIDE_PX;
        int sourceHeight = MAX_SAFE_IMAGE_SIDE_PX;

        runTranscodeTestWithDynamicImage(PREFIX_BOUNDARY_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify original dimensions and double-pass read (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, sourceWidth, sourceHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_ultraHighResImage_3xDownscalesAndSucceeds() throws Exception {
        // Verify 3x downscaling for an ultra-high resolution image (e.g. 18,000 x 6,000px)
        int sampleSize = 3;
        int sourceWidth = sampleSize * MAX_SAFE_IMAGE_SIDE_PX;
        int sourceHeight = MAX_SAFE_IMAGE_SIDE_PX;
        int expectedWidth = sourceWidth / sampleSize;
        int expectedHeight = sourceHeight / sampleSize;

        runTranscodeTestWithDynamicImage(PREFIX_ULTRA_HIGH_RES_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify 3x downscaled dimensions and double-pass read (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, expectedWidth, expectedHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_extremeResolutionImage_4xDownscalesAndSucceeds() throws Exception {
        // Verify 4x downscaling for an extreme resolution image (e.g. 24,000 x 6,000px)
        int sampleSize = 4;
        int sourceWidth = sampleSize * MAX_SAFE_IMAGE_SIDE_PX;
        int sourceHeight = MAX_SAFE_IMAGE_SIDE_PX;
        int expectedWidth = sourceWidth / sampleSize;
        int expectedHeight = sourceHeight / sampleSize;

        runTranscodeTestWithDynamicImage(PREFIX_EXTREME_RES_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify 4x downscaled dimensions and double-pass read (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, expectedWidth, expectedHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test
    public void testTranscode_standardImage_1xNoDownscalingSucceeds() throws Exception {
        // Verify 1x (no downscaling) for standard images well within the safe limit
        int sourceWidth = MAX_SAFE_IMAGE_SIDE_PX / 2;
        int sourceHeight = MAX_SAFE_IMAGE_SIDE_PX / 3;

        runTranscodeTestWithDynamicImage(PREFIX_STANDARD_RES_IMAGE, sourceWidth, sourceHeight,
                (provider) -> {
                    // Verify original dimensions preserved and double-pass read
                    // (pixels + EXIF metadata)
                    assertScaledImageDimensions(mDestinationFile, sourceWidth, sourceHeight);
                    assertThat(provider.getOpenTypedAssetFileCallCount()).isEqualTo(2);
                });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    @Test(timeout = 20000)
    public void testTranscode_transcodingTimesOut_returnsTimeoutException() throws Exception {
        // Configure blocking content provider to simulate slow file reading
        runBlockingTranscodeTest((context, openLatch, startedLatch, sourceFile) -> {
            // Verify transcoding times out and returns timeout exception code
            int result = executeTranscodeWithTimeout(context, SHORT_TRANSCODE_TIMEOUT_SECONDS);
            assertThat(result).isEqualTo(TRANSCODING_TIMEOUT_EXCEPTION);
            assertThat(mDestinationFile.exists()).isFalse();

            // Verify no temporary files leaked in the test directory
            assertDirectoryContainsOnlyExpectedFile(mTestDirectory, sourceFile.getName());
        });
    }

    @Test(timeout = 20000)
    public void testTranscode_threadInterrupted_returnsOtherException() throws Exception {
        // Configure background worker thread to run transcoding with blocking provider
        runBlockingTranscodeTest((context, openLatch, startedLatch, sourceFile) -> {
            AtomicInteger transcodeExitCode = new AtomicInteger(-1);
            CountDownLatch testFinishedLatch = new CountDownLatch(1);

            Thread testThread = new Thread(() -> {
                try {
                    transcodeExitCode.set(executeTranscode(context));
                } finally {
                    testFinishedLatch.countDown();
                }
            });
            testThread.start();

            assertThat(startedLatch.await(
                    LATCH_AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            // Interrupt blocked transcoding thread and verify it exits with error code
            testThread.interrupt();

            assertThat(testFinishedLatch.await(
                    LATCH_AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(transcodeExitCode.get()).isEqualTo(TRANSCODING_OTHER_EXCEPTION);
            assertThat(mDestinationFile.exists()).isFalse();

            // Verify no temporary files leaked in the test directory
            assertDirectoryContainsOnlyExpectedFile(mTestDirectory, sourceFile.getName());
        });
    }

    @Test
    public void testTranscode_corruptSourceImage_returnsExportException() throws Exception {
        // Create temporary source file containing invalid corrupted bytes
        File corruptedSourceFile = createCorruptTempFile(
                PREFIX_CORRUPT_HEIF_IMAGE, HEIC_FILE_EXTENSION);
        try {
            TestFileContentProvider provider = new TestFileContentProvider(
                    mContext, TEST_SOURCE_URI, corruptedSourceFile, MIME_TYPE_HEIF);
            Context mockContext = createMockContextWithProvider(provider);

            // Verify corrupted image fails gracefully without crashing
            int result = executeTranscode(mockContext);
            assertThat(result).isEqualTo(TRANSCODING_EXPORT_EXCEPTION);
            assertThat(mDestinationFile.exists()).isFalse();

            // Verify no temporary files leaked in the test directory
            assertDirectoryContainsOnlyExpectedFile(mTestDirectory, corruptedSourceFile.getName());
        } finally {
            corruptedSourceFile.delete();
        }
    }

    @Test(timeout = 20000)
    public void testTranscode_cancelRunningTask_abortsTranscodingImmediately()
            throws Exception {
        // Configure background worker thread to run transcoding with blocking provider
        runBlockingTranscodeTest((context, openLatch, startedLatch, sourceFile) -> {
            AtomicInteger transcodeExitCode = new AtomicInteger(-1);
            CountDownLatch testFinishedLatch = new CountDownLatch(1);

            Thread testThread = new Thread(() -> {
                try {
                    transcodeExitCode.set(executeTranscode(context));
                } finally {
                    testFinishedLatch.countDown();
                }
            });
            testThread.start();

            assertThat(startedLatch.await(
                    LATCH_AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            // Directly invoke cancelRunningTask and verify worker thread aborts with error code
            mImageTranscoder.cancelRunningTask();
            openLatch.countDown();

            assertThat(testFinishedLatch.await(
                    LATCH_AWAIT_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
            assertThat(transcodeExitCode.get()).isEqualTo(TRANSCODING_EXPORT_EXCEPTION);
            assertThat(mDestinationFile.exists()).isFalse();

            // Verify no temporary files leaked in the test directory
            assertDirectoryContainsOnlyExpectedFile(mTestDirectory, sourceFile.getName());
        });
    }

    @Test
    public void testTranscode_sequentialTranscodesOnSameInstance_bothSucceed()
            throws Exception {
        // Configure and execute first transcoding job and verify valid JPEG output
        runTranscodeTestWithResource(TEST_HEIC_SDR_RES_ID, MIME_TYPE_HEIC, (provider) -> {
            assertTranscodeOutputIsValidJpeg(mDestinationFile);
        });

        mDestinationFile.delete();

        // Configure and execute second transcoding job to verify clean reuse
        runTranscodeTestWithResource(TEST_HEIC_HDR_RES_ID, MIME_TYPE_HEIC, (provider) -> {
            assertTranscodeOutputIsValidJpeg(mDestinationFile);
        });

        // Verify no temporary files leaked in the test directory
        assertDirectoryContainsOnlyExpectedFile(mTestDirectory, mDestinationFile.getName());
    }

    /**
     * Creates a mock Context that registers the given TestFileContentProvider for
     * standard MediaStore, picker, and multi-user authorities.
     *
     * @param provider The mock content provider to register.
     * @return A wrapped mock Context.
     */
    private Context createMockContextWithProvider(TestFileContentProvider provider) {
        MockContentResolver resolver = new MockContentResolver(mContext);
        resolver.addProvider(MediaStore.AUTHORITY, provider);
        int userId = UserHandle.myUserId();
        resolver.addProvider(userId + "@" + MediaStore.AUTHORITY, provider);
        resolver.addProvider(TEST_PROVIDER_AUTHORITY, provider);
        return new ContextWrapper(mContext) {
            @Override
            public ContentResolver getContentResolver() {
                return resolver;
            }
        };
    }

    /**
     * Helper to create a mock Context with a TestFileContentProvider serving the specified file.
     *
     * @param file The source file to be served by the mock provider.
     * @return A wrapped mock Context.
     */
    private Context createMockContextWithFileProvider(@NonNull File file) {
        TestFileContentProvider provider = new TestFileContentProvider(
                mContext, TEST_SOURCE_URI, file, MIME_TYPE_HEIC);
        return createMockContextWithProvider(provider);
    }

    /**
     * Executes the transcode engine operation synchronously with a default timeout.
     *
     * @param context The mock context containing content provider registrations.
     * @return The transcoding exit status (success or error codes).
     */
    private int executeTranscode(Context context) {
        return executeTranscodeWithTimeout(context, TRANSCODE_TIMEOUT_SECONDS);
    }

    private int executeTranscodeWithTimeout(Context context, int timeoutSec) {
        return mImageTranscoder.transcodeInternal(
                context,
                TEST_SOURCE_URI,
                mDestinationFile.getAbsolutePath(),
                timeoutSec
        );
    }

    /**
     * Copies a raw resource image to a temporary file in the default test directory.
     *
     * @param rawResId The raw resource ID of the image to copy.
     * @return The created temporary File.
     * @throws IOException If file operations fail.
     */
    private File copyResourceToTempFile(int rawResId) throws IOException {
        return copyResourceToTempFile(rawResId, mTestDirectory);
    }

    /**
     * Copies a raw resource image to a temporary file in the specified parent directory.
     *
     * @param rawResId The raw resource ID of the image to copy.
     * @param parentDir The parent directory where the temp file should be created.
     * @return The created temporary File.
     * @throws IOException If file operations fail.
     */
    private File copyResourceToTempFile(int rawResId, File parentDir) throws IOException {
        File tempFile = File.createTempFile(
                TEMP_FILE_PREFIX, HEIC_FILE_EXTENSION, parentDir);
        try (InputStream inputStream = mContext.getResources().openRawResource(rawResId);
                OutputStream outputStream = new FileOutputStream(tempFile)) {
            FileUtils.copy(inputStream, outputStream);
        }
        return tempFile;
    }

    /**
     * Verifies that the transcoded output file is a valid, decodable JPEG image.
     *
     * @param file The output transcoded file to verify.
     * @throws IOException If file reading or decoding fails.
     */
    private void assertTranscodeOutputIsValidJpeg(@NonNull File file) throws IOException {
        assertWithMessage("Transcoded file " + file.getName() + " should exist")
                .that(file.exists()).isTrue();
        assertWithMessage("Transcoded file size for " + file.getName())
                .that(file.length()).isAtLeast(MIN_JPEG_SIZE_BYTES);
        assertJpegMagicBytes(file);

        // Verify MIME-type and that image headers are decodable
        BitmapFactory.Options bitmapOptions = new BitmapFactory.Options();
        bitmapOptions.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bitmapOptions);
        assertWithMessage("Transcoded file MIME type for " + file.getName())
                .that(bitmapOptions.outMimeType).isEqualTo(MIME_TYPE_JPEG);
        assertWithMessage("Transcoded image width for " + file.getName())
                .that(bitmapOptions.outWidth).isGreaterThan(0);
        assertWithMessage("Transcoded image height for " + file.getName())
                .that(bitmapOptions.outHeight).isGreaterThan(0);
    }

    /**
     * Asserts that the given file starts with the standard JPEG magic bytes.
     */
    private static void assertJpegMagicBytes(@NonNull File file) throws IOException {
        try (FileInputStream fileInputStream = new FileInputStream(file)) {
            byte[] header = new byte[JPEG_MAGIC_BYTES.length];
            assertWithMessage("Read header size from JPEG " + file.getName())
                    .that(fileInputStream.read(header)).isEqualTo(JPEG_MAGIC_BYTES.length);
            assertWithMessage("Magic bytes for JPEG " + file.getName())
                    .that(header).isEqualTo(JPEG_MAGIC_BYTES);
        }
    }

    /**
     * Asserts that the specified directory contains exactly one file with the expected name,
     * ignoring hidden files (e.g. {@code .nomedia} or scanner artifacts).
     */
    private static void assertDirectoryContainsOnlyExpectedFile(
            @NonNull File dir, @NonNull String expectedFileName) {
        // Filter out hidden files starting with "." to avoid flakiness from system components
        File[] files = dir.listFiles((parentDir, name) -> !name.startsWith(HIDDEN_FILE_PREFIX));
        assertWithMessage("Directory list files for " + dir.getName()).that(files).isNotNull();
        assertWithMessage("Number of non-hidden files in directory " + dir.getName())
                .that(files).hasLength(1);
        assertWithMessage("Expected file name in directory " + dir.getName())
                .that(files[0].getName()).isEqualTo(expectedFileName);
    }

    /**
     * Asserts that all present EXIF metadata tags in
     * {@link PhotoPickerTranscodeHelper#EXIF_TAGS_TO_COPY} were accurately copied from the source
     * EXIF container to the destination EXIF container.
     *
     * @param sourceExif The source ExifInterface instance.
     * @param destExif The destination ExifInterface instance.
     */
    private static void assertExifAttributesCopied(
            @NonNull ExifInterface sourceExif, @NonNull ExifInterface destExif) {
        for (String tag : ImageTranscoder.EXIF_TAGS_TO_COPY) {
            String sourceValue = sourceExif.getAttribute(tag);
            if (sourceValue != null) {
                assertWithMessage("EXIF Tag: " + tag)
                        .that(destExif.getAttribute(tag))
                        .isEqualTo(sourceValue);
            }
        }
    }

    /**
     * Ensures the directory exists and is empty (clears it if it exists, creates it if not).
     */
    private static void recreateEmptyDirectory(@NonNull File dir) {
        deleteDirectory(dir);
        assertThat(dir.mkdirs()).isTrue();
    }

    /**
     * Deletes the specified directory and all its contents.
     */
    private static void deleteDirectory(@NonNull File dir) {
        if (dir.exists()) {
            if (dir.isDirectory()) {
                FileUtils.deleteContents(dir);
            }
            dir.delete();
        }
    }

    private static class TestFileContentProvider extends MockContentProvider {

        private final File mFile;
        // Tracks ContentProvider open requests to ensure the transcoder decodes in a single pass.
        private int mOpenTypedAssetFileCallCount = 0;

        /**
         * Returns how many times openTypedAssetFile() was invoked by the transcoding engine.
         * Note: This method only tracks openTypedAssetFile() and does not track openFile() or
         * openAssetFile().
         */
        int getOpenTypedAssetFileCallCount() {
            return mOpenTypedAssetFileCallCount;
        }

        private final String mMimeType;
        private final Uri mUnwrappedTargetUri;

        /**
         * Matches the incoming URI against expected test URIs.
         *
         * @param uri The URI to check.
         * @return True if the URI matches our mocked test content, false otherwise.
         */
        boolean matchUri(Uri uri) {
            if (uri == null) return false;

            if (isValidPickerUri(uri)) {
                return Objects.equals(mUnwrappedTargetUri, unwrapProviderUri(uri));
            }

            String authority = uri.getAuthority();
            if (authority != null) {
                authority = android.content.ContentProvider.getAuthorityWithoutUserId(authority);
            }

            // Route standard MediaStore queries to the expected MediaStore file path
            if (MediaStore.AUTHORITY.equals(authority)) {
                return Objects.equals(uri.getPath(), EXPECTED_MEDIA_STORE_URI.getPath());
            }

            // Route direct local provider queries to the expected unwrapped local path
            if (TEST_PROVIDER_AUTHORITY.equals(authority)) {
                return Objects.equals(uri.getPath(), mUnwrappedTargetUri.getPath());
            }

            return false;
        }

        /**
         * Constructs a mock provider representing a single HEIC/HEIF source file for picker tests.
         */
        TestFileContentProvider(Context context, Uri targetUri, File file, String mimeType) {
            super(context);
            mUnwrappedTargetUri = unwrapProviderUri(targetUri);
            mFile = file;
            mMimeType = mimeType;
        }

        @Override
        public String getType(Uri uri) {
            if (matchUri(uri)) {
                return mMimeType;
            }
            throw new UnsupportedOperationException("Unexpected URI in mock getType: " + uri);
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode)
                throws FileNotFoundException {
            if (matchUri(uri)) {
                if (mFile == null) {
                    throw new FileNotFoundException("Simulated failure to open descriptor.");
                }
                return ParcelFileDescriptor.open(mFile, ParcelFileDescriptor.MODE_READ_ONLY);
            }
            throw new FileNotFoundException("Unexpected URI in mock openFile: " + uri);
        }

        @Override
        public AssetFileDescriptor openAssetFile(Uri uri, String mode)
                throws FileNotFoundException {
            if (matchUri(uri)) {
                final ParcelFileDescriptor pfd = openFile(uri, mode);
                return new AssetFileDescriptor(pfd, 0, mFile.length());
            }
            throw new FileNotFoundException("Unexpected URI in mock openAssetFile: " + uri);
        }

        @Override
        public AssetFileDescriptor openTypedAssetFile(Uri uri,
                String modeFilter, Bundle opts) {
            if (matchUri(uri)) {
                mOpenTypedAssetFileCallCount++;
                try {
                    return openAssetFile(uri, FILE_MODE_READ_ONLY);
                } catch (FileNotFoundException e) {
                    throw new RuntimeException("Mock provider failed to open staged file", e);
                }
            }
            throw new UnsupportedOperationException(
                    "Unexpected URI in mock openTypedAssetFile: " + uri);
        }
    }

    @FunctionalInterface
    private interface TranscodeTestRunnable {
        void run(TestFileContentProvider provider) throws Exception;
    }

    /**
     * Executes the transcode operation on a given source file and runs verifying assertions.
     * It configures a mock context with a TestFileContentProvider, checks that the
     * transcoding returns success, executes the assertions, and cleans up the source file.
     *
     * @param sourceFile The file containing the source image.
     * @param mimeType The mime type of the source image.
     * @param assertions The runnable containing assertions to verify.
     */
    private void runTranscodeTestWithFile(File sourceFile, String mimeType,
            TranscodeTestRunnable assertions) throws Exception {
        TestFileContentProvider provider = new TestFileContentProvider(
                mContext, TEST_SOURCE_URI, sourceFile, mimeType);
        Context mockContext = createMockContextWithProvider(provider);
        try {
            assertThat(executeTranscode(mockContext)).isEqualTo(TRANSCODING_SUCCESS);
            assertions.run(provider);
        } finally {
            sourceFile.delete();
        }
    }

    /**
     * Helper to run transcoding tests using a source raw resource.
     *
     * @param resId The raw resource ID of the source image.
     * @param mimeType The MIME type of the source image.
     * @param assertions The runnable containing the assertions to verify.
     */
    private void runTranscodeTestWithResource(int resId, String mimeType,
            TranscodeTestRunnable assertions) throws Exception {
        File sourceFile = copyResourceToTempFile(resId);
        runTranscodeTestWithFile(sourceFile, mimeType, assertions);
    }

    /**
     * Creates a temporary dummy JPEG file with the specified dimensions.
     *
     * <p>Note: We generate a JPEG file instead of a HEIC/HEIF file because JPEG encoding is
     * software-based and universally supported across all test devices and emulators.
     * HEIC/HEIF encoding requires hardware codec support which is typically missing in
     * emulator environments (e.g. Cuttlefish).
     *
     * <p>It uses a simple RGB_565 bitmap compressed as JPEG to avoid high memory usage
     * during generation.
     *
     * @param prefix The prefix for the temporary file name.
     * @param width The width of the dummy image to generate.
     * @param height The height of the dummy image to generate.
     * @return The created dummy JPEG file.
     * @throws IOException If file writing fails.
     */
    private File generateDummyJpegFile(String prefix, int width, int height) throws IOException {
        File file = File.createTempFile(prefix, JPEG_FILE_EXTENSION, mTestDirectory);
        // Use RGB_565 to reduce memory pressure during test file generation
        Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.RGB_565);
        try (FileOutputStream fileOutputStream = new FileOutputStream(file)) {
            bitmap.compress(Bitmap.CompressFormat.JPEG, JPEG_QUALITY, fileOutputStream);
        } finally {
            bitmap.recycle();
        }
        return file;
    }

    /**
     * Helper to run transcoding tests using a dynamically generated source image.
     *
     * @param prefix The prefix for the temporary source file name.
     * @param width The width of the dynamically generated source image.
     * @param height The height of the dynamically generated source image.
     * @param assertions The runnable containing the assertions to verify.
     */
    private void runTranscodeTestWithDynamicImage(String prefix, int width, int height,
            TranscodeTestRunnable assertions) throws Exception {
        runTranscodeTestWithDynamicImage(prefix, width, height, MIME_TYPE_HEIC, assertions);
    }

    private void runTranscodeTestWithDynamicImage(String prefix, int width, int height,
            String mimeType, TranscodeTestRunnable assertions) throws Exception {
        // We use a dynamically generated JPEG file as the source but report its MIME type
        // as HEIC/HEIF to the transcoder. This allows us to test different image dimensions
        // (including very large ones) without needing large HEIC assets in test resources.
        File sourceFile = generateDummyJpegFile(prefix, width, height);
        runTranscodeTestWithFile(sourceFile, mimeType, assertions);
    }

    /**
     * Asserts that the transcoded output JPEG exists, matches basic JPEG properties,
     * and has the expected dimensions.
     *
     * <p>Note: This helper is specifically designed for testing large image
     * scenarios where the expected dimensions are calculated dynamically at runtime.
     *
     * @param file The transcoded output file to verify.
     * @param expectedWidth The expected width of the image.
     * @param expectedHeight The expected height of the image.
     */
    private void assertScaledImageDimensions(File file, int expectedWidth,
            int expectedHeight) throws Exception {
        assertTranscodeOutputIsValidJpeg(file);

        BitmapFactory.Options bitmapOptions = new BitmapFactory.Options();
        bitmapOptions.inJustDecodeBounds = true;
        BitmapFactory.decodeFile(file.getAbsolutePath(), bitmapOptions);

        // Verify dimensions
        assertWithMessage("Transcoded image width for " + file.getName())
                .that(bitmapOptions.outWidth).isEqualTo(expectedWidth);
        assertWithMessage("Transcoded image height for " + file.getName())
                .that(bitmapOptions.outHeight).isEqualTo(expectedHeight);
    }
    /**
     * A mock {@link ContentProvider} that blocks on {@link #openFile} operations
     * for matching test URIs. This is used to simulate slow or blocking content
     * providers to test transcoding timeout and thread interruption behaviors.
     */
    private static class BlockingTestFileContentProvider extends TestFileContentProvider {
        private static final int PROVIDER_BLOCK_TIMEOUT_SECONDS = 30;

        private final CountDownLatch mOpenFileBlockLatch;
        private final CountDownLatch mTranscodeStartedLatch;

        BlockingTestFileContentProvider(Context context, Uri targetUri, File file, String mimeType,
                CountDownLatch openFileBlockLatch, CountDownLatch transcodeStartedLatch) {
            super(context, targetUri, file, mimeType);
            mOpenFileBlockLatch = openFileBlockLatch;
            mTranscodeStartedLatch = transcodeStartedLatch;
        }

        @Override
        public ParcelFileDescriptor openFile(Uri uri, String mode)
                throws FileNotFoundException {
            if (matchUri(uri)) {
                if (mTranscodeStartedLatch != null) {
                    mTranscodeStartedLatch.countDown();
                }
                if (mOpenFileBlockLatch != null) {
                    try {
                        assertThat(mOpenFileBlockLatch.await(
                                PROVIDER_BLOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                        throw new FileNotFoundException("Interrupted during open");
                    }
                }
            }
            return super.openFile(uri, mode);
        }
    }

    /**
     * Functional callback interface used for executing timeout and interruption tests.
     */
    @FunctionalInterface
    private interface BlockingTestRunnable {
        /**
         * Runs test operations and assertions using a mock context and latch synchronization.
         *
         * @param context The mock context configured with a
         *                {@link BlockingTestFileContentProvider}.
         * @param openLatch The latch controlling when openFile() is allowed to unblock.
         * @param startedLatch The latch signaled as soon as transcoding attempts to open the file.
         * @param sourceFile The temporary source file being served by the provider.
         * @throws Exception If any test operation fails.
         */
        void run(Context context, CountDownLatch openLatch,
                CountDownLatch startedLatch, File sourceFile) throws Exception;
    }

    /**
     * Helper to execute timeout and interruption tests with a blocking content provider.
     * It manages source file staging, latches, mock context registration, cleanup, and leak checks.
     *
     * @param testRunnable The functional callback containing test assertions.
     * @throws Exception If transcoding or test execution fails.
     */
    private void runBlockingTranscodeTest(BlockingTestRunnable testRunnable) throws Exception {
        File sourceHeifFile = copyResourceToTempFile(TEST_HEIC_SDR_RES_ID);
        CountDownLatch openFileBlockLatch = new CountDownLatch(1);
        CountDownLatch transcodeStartedLatch = new CountDownLatch(1);
        try {
            TestFileContentProvider blockingProvider = new BlockingTestFileContentProvider(
                    mContext, TEST_SOURCE_URI, sourceHeifFile, MIME_TYPE_HEIF,
                    openFileBlockLatch, transcodeStartedLatch);
            Context blockingContext = createMockContextWithProvider(blockingProvider);

            testRunnable.run(blockingContext, openFileBlockLatch,
                    transcodeStartedLatch, sourceHeifFile);
        } finally {
            openFileBlockLatch.countDown();
            sourceHeifFile.delete();
        }
    }

    /**
     * Creates a temporary file populated with invalid bytes to test graceful error recovery.
     *
     * @param prefix The prefix for the temporary file name.
     * @param extension The file extension (e.g. {@code .heic}).
     * @return The created temporary file containing corrupted bytes.
     * @throws IOException If file creation or writing fails.
     */
    private File createCorruptTempFile(String prefix, String extension) throws IOException {
        File file = File.createTempFile(prefix, extension, mTestDirectory);
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write("this is not an image file! corrupted bytes 12345".getBytes(UTF_8));
            return file;
        } catch (Throwable t) {
            file.delete();
            throw t;
        }
    }
}
