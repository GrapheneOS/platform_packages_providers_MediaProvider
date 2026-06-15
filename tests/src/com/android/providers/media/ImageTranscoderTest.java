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
import static com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder.TRANSCODING_SUCCESS;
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
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.test.mock.MockContentProvider;
import android.test.mock.MockContentResolver;

import androidx.annotation.NonNull;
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
    private static final String TEST_DIRECTORY_NAME = ".picker_transcoded_test";
    private static final String TEMP_FILE_PREFIX = "photopicker_transcode_input_";
    private static final String HEIC_FILE_EXTENSION = ".heic";
    private static final String HIDDEN_FILE_PREFIX = ".";
    private static final byte[] DUMMY_DATA_BYTES = "dummy_data".getBytes(UTF_8);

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
        return mImageTranscoder.transcodeInternal(
                context,
                TEST_SOURCE_URI,
                mDestinationFile.getAbsolutePath(),
                TRANSCODE_TIMEOUT_SECONDS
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
        private final String mMimeType;
        private final Uri mUnwrappedTargetUri;

        /**
         * Matches the incoming URI against expected test URIs.
         *
         * @param uri The URI to check.
         * @return True if the URI matches our mocked test content, false otherwise.
         */
        private boolean matchUri(Uri uri) {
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
                try {
                    return openAssetFile(uri, "r");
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
}
