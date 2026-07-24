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

package com.android.providers.media;

import static android.os.Environment.DIRECTORY_DOWNLOADS;
import static android.os.Environment.getExternalStorageDirectory;

import static androidx.test.InstrumentationRegistry.getTargetContext;

import static com.android.providers.media.PhotoPickerTranscodeHelper.ImageTranscoder;
import static com.android.providers.media.PhotoPickerTranscodeHelper.Media3Transcoder;
import static com.android.providers.media.PhotoPickerTranscodeHelper.MediaTranscoder.TRANSCODING_EXPORT_EXCEPTION;
import static com.android.providers.media.PhotoPickerTranscodeHelper.MediaTranscoder.TRANSCODING_OTHER_EXCEPTION;
import static com.android.providers.media.PhotoPickerTranscodeHelper.MediaTranscoder.TRANSCODING_SUCCESS;
import static com.android.providers.media.PhotoPickerTranscodeHelper.MediaTranscoder.TRANSCODING_TIMEOUT_EXCEPTION;
import static com.android.providers.media.flags.Flags.FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING;

import static com.google.common.truth.Truth.assertThat;

import static org.junit.Assert.assertThrows;

import android.content.Context;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.platform.test.annotations.DisableFlags;
import android.platform.test.annotations.EnableFlags;
import android.platform.test.flag.junit.SetFlagsRule;

import androidx.annotation.NonNull;
import androidx.test.runner.AndroidJUnit4;

import org.junit.After;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

@RunWith(AndroidJUnit4.class)
public class PhotoPickerTranscodeHelperTest {

    private final int mTestUserId = UserHandle.myUserId();
    private final String mTestHost = "test";
    private final String mTestMediaId = "123";
    private final Uri mTestUri = Uri.parse("content://media/picker/" + mTestUserId + "/"
            + mTestHost + "/media/" + mTestMediaId);
    private static final long LATCH_TIMEOUT_SECONDS = 5;
    private static final String TEST_RELATIVE_PATH_TRAVERSAL = "../outside_file.jpg";
    private static final String TEST_VALID_FILE_NAME = "test_valid_file.jpg";
    private PhotoPickerTranscodeHelper mHelper;
    private File mTestDirectory;

    @Rule
    public final SetFlagsRule mSetFlagsRule = new SetFlagsRule();

    @Before
    public void setUp() {
        mTestDirectory = new File(getExternalStorageDirectory(),
                DIRECTORY_DOWNLOADS + "/.picker_transcoded");
        mHelper = new PhotoPickerTranscodeHelper(mTestDirectory);
    }

    @After
    public void tearDown() {
        mTestDirectory.delete();
    }

    @Test
    public void transcode() throws IOException {
        // Act & Assert.
        PhotoPickerTranscodeHelper helper = getVideoTranscodeHelper(new Media3Transcoder() {
            @Override
            int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                    @NonNull String destinationPath, int timeoutSec, boolean useOpenGl) {
                return TRANSCODING_SUCCESS;
            }
        });
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isTrue();
    }

    @Test
    public void transcode_doNotUseTranscoder_whenCacheFileExists() throws IOException {
        // Pre-create corresponded cached transcoded file.
        final File cachedFile = new File(mTestDirectory, mTestHost + "_" + mTestMediaId);
        if (cachedFile.createNewFile()) {
            assertThat(cachedFile.exists()).isTrue();
        }

        // Act & Assert.
        PhotoPickerTranscodeHelper helper = getVideoTranscodeHelper(new Media3Transcoder() {
            @Override
            int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                    @NonNull String destinationPath, int timeoutSec, boolean useOpenGl) {
                return TRANSCODING_OTHER_EXCEPTION;
            }
        });
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isTrue();

        // Cleanup.
        cachedFile.delete();
    }

    @Test
    public void transcode_canRetry_whenOpenGlExportFailed() throws IOException {
        // Act & Assert.
        PhotoPickerTranscodeHelper helper = getVideoTranscodeHelper(new Media3Transcoder() {

            private boolean mHasTriedWithOpenGl = false;

            @Override
            int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                    @NonNull String destinationPath, int timeoutSec, boolean useOpenGl) {
                if (useOpenGl) {
                    mHasTriedWithOpenGl = true;
                    return TRANSCODING_EXPORT_EXCEPTION;
                } else if (mHasTriedWithOpenGl) {
                    return TRANSCODING_SUCCESS;
                } else {
                    return TRANSCODING_OTHER_EXCEPTION;
                }
            }
        });
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isTrue();
    }

    @Test
    public void transcode_returnFalse_whenTranscoderFailed() throws IOException {
        // Act & Assert.
        PhotoPickerTranscodeHelper helper = getVideoTranscodeHelper(new Media3Transcoder() {
            @Override
            int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                    @NonNull String destinationPath, int timeoutSec, boolean useOpenGl) {
                return TRANSCODING_EXPORT_EXCEPTION;
            }
        });
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isFalse();
    }

    @Test
    public void transcode_returnFalse_whenTimeout() throws IOException {
        // Act & Assert.
        PhotoPickerTranscodeHelper helper = getVideoTranscodeHelper(new Media3Transcoder() {
            @Override
            int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                    @NonNull String destinationPath, int timeoutSec, boolean useOpenGl) {
                return TRANSCODING_TIMEOUT_EXCEPTION;
            }
        });
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isFalse();
    }

    @Test
    public void transcode_throwsException_whenUserIdMismatch() throws IOException {
        int mismatchUserId = mTestUserId + 1;
        Uri mismatchUri = Uri.parse("content://media/picker/" + mismatchUserId + "/"
                + mTestHost + "/media/" + mTestMediaId);
        IllegalArgumentException exception = assertThrows(IllegalArgumentException.class,
                () -> mHelper.transcode(getTargetContext(), mismatchUri));
        assertThat(exception).hasMessageThat().contains("User id is not matched");
    }

    @Test
    public void openTranscodedFile() throws IOException {
        // Pre-create corresponded cached transcoded file.
        final File cachedFile = new File(mTestDirectory, mTestHost + "_" + mTestMediaId);
        if (cachedFile.createNewFile()) {
            assertThat(cachedFile.exists()).isTrue();
        }

        // Act & Assert.
        ParcelFileDescriptor pfd = mHelper.openTranscodedFile(mTestHost, mTestMediaId);
        assertThat(pfd).isNotNull();

        // Cleanup.
        cachedFile.delete();
    }

    @Test
    public void getTranscodedFileSize() throws IOException {
        // Pre-create corresponded cached transcoded file.
        final File cachedFile = new File(mTestDirectory, mTestHost + "_" + mTestMediaId);
        if (cachedFile.createNewFile()) {
            assertThat(cachedFile.exists()).isTrue();
        }
        final RandomAccessFile raf = new RandomAccessFile(cachedFile, "rw");
        raf.setLength(3);

        // Act & Assert.
        long fileSize = mHelper.getTranscodedFileSize(mTestHost, mTestMediaId);
        assertThat(fileSize).isEqualTo(3);

        // Cleanup.
        cachedFile.delete();
    }

    @Test
    public void freeCache() throws IOException {
        final List<String> fileNamesToBeFreed = Arrays.asList("100", "101", "102");
        createTestFiles(fileNamesToBeFreed);

        // Act.
        mHelper.freeCache(1024);

        // Assert.
        for (String fileName : fileNamesToBeFreed) {
            final File file = new File(mTestDirectory, fileName);
            assertThat(file.exists()).isFalse();
        }
    }

    @Test
    public void freeCache_returnCorrectBytesFreed() throws IOException {
        // Pre-create corresponded cached transcoded file.
        final File cachedFile = new File(mTestDirectory, mTestHost + "_" + mTestMediaId);
        if (cachedFile.createNewFile()) {
            assertThat(cachedFile.exists()).isTrue();
        }
        final RandomAccessFile raf = new RandomAccessFile(cachedFile, "rw");
        raf.setLength(17);

        // Act.
        final long bytesFreed = mHelper.freeCache(1024);

        // Assert.
        assertThat(cachedFile.exists()).isFalse();
        assertThat(bytesFreed).isEqualTo(17);
    }

    @Test
    public void cleanAllTranscodedFiles() throws IOException {
        final List<String> fileNamesToBeFreed = Arrays.asList("100", "101", "102");
        createTestFiles(fileNamesToBeFreed);

        // Act.
        mHelper.cleanAllTranscodedFiles(null);

        // Assert.
        for (String fileName : fileNamesToBeFreed) {
            final File file = new File(mTestDirectory, fileName);
            assertThat(file.exists()).isFalse();
        }
    }

    @Test
    public void cleanAllTranscodedFiles_notPerform_whenCancellationsSignalSet() throws IOException {
        final List<String> fileNamesToBeFreed = Arrays.asList("100", "101", "102");
        createTestFiles(fileNamesToBeFreed);

        // Act.
        CancellationSignal signal = new CancellationSignal();
        signal.cancel();
        mHelper.cleanAllTranscodedFiles(signal);

        // Assert.
        for (String fileName : fileNamesToBeFreed) {
            final File file = new File(mTestDirectory, fileName);
            assertThat(file.exists()).isTrue();

            // Cleanup.
            file.delete();
        }
    }

    @Test
    public void deleteCachedTranscodedFile() throws IOException {
        final long localId = 123;
        final File fileToBeDeleted = new File(mTestDirectory, mTestHost + "_" + "123");
        if (fileToBeDeleted.createNewFile()) {
            assertThat(fileToBeDeleted.exists()).isTrue();
        }

        // Act.
        mHelper.deleteCachedTranscodedFile(mTestHost, localId);

        // Assert.
        assertThat(fileToBeDeleted.exists()).isFalse();
    }

    @Test
    @EnableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image() throws IOException {
        // Arrange.
        PhotoPickerTranscodeHelper helper =
                getImageTranscodeHelper(new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        return TRANSCODING_SUCCESS;
                    }
                });

        // Act & Assert.
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isTrue();
    }

    @Test
    @EnableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image_returnFalse_whenTranscoderFailed() throws IOException {
        // Arrange.
        PhotoPickerTranscodeHelper helper =
                getImageTranscodeHelper(new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        return TRANSCODING_OTHER_EXCEPTION;
                    }
                });

        // Act & Assert.
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isFalse();
    }

    @Test
    @EnableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image_returnFalse_whenTranscoderThrowsException() throws IOException {
        // Arrange.
        PhotoPickerTranscodeHelper helper =
                getImageTranscodeHelper(new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        throw new RuntimeException("Unexpected transcoder crash");
                    }
                });

        // Act & Assert.
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isFalse();
    }

    @Test
    @EnableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image_returnFalse_whenTimeout() throws IOException {
        // Arrange.
        PhotoPickerTranscodeHelper helper =
                getImageTranscodeHelper(new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        return TRANSCODING_TIMEOUT_EXCEPTION;
                    }
                });

        // Act & Assert.
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isFalse();
    }

    @Test
    @DisableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image_returnFalse_whenFlagDisabled() throws IOException {
        // Arrange.
        PhotoPickerTranscodeHelper helper =
                getImageTranscodeHelper(new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        return TRANSCODING_SUCCESS;
                    }
                });

        // Act & Assert.
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isFalse();
    }

    @Test
    public void testTranscode_pathTraversal_returnsFalse() throws IOException {
        PhotoPickerTranscodeHelper helper = new PhotoPickerTranscodeHelper(mTestDirectory);
        Uri traversalUri = Uri.parse("content://media/picker/" + mTestUserId + "/"
                + mTestHost + "/media/" + TEST_RELATIVE_PATH_TRAVERSAL);
        assertThat(helper.transcode(getTargetContext(), traversalUri)).isFalse();
    }

    @Test
    public void testGetValidatedDestinationFile_validPath_returnsFile() throws IOException {
        File validFile = new File(mTestDirectory, TEST_VALID_FILE_NAME);
        File validatedFile = mHelper.getValidatedDestinationFile(validFile);

        assertThat(validatedFile).isNotNull();
        assertThat(validatedFile.getName()).isEqualTo(TEST_VALID_FILE_NAME);
    }

    @Test
    @EnableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image_doNotUseTranscoder_whenCacheFileExists() throws IOException {
        // Pre-create corresponded cached transcoded file.
        final File cachedFile = new File(mTestDirectory,
                mTestHost + "_" + mTestMediaId);
        if (cachedFile.createNewFile()) {
            assertThat(cachedFile.exists()).isTrue();
        }

        // Arrange.
        PhotoPickerTranscodeHelper helper =
                getImageTranscodeHelper(new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        throw new AssertionError(
                                "Should not call image transcoder when cache file exists");
                    }
                });

        // Act & Assert.
        assertThat(helper.transcode(getTargetContext(), mTestUri)).isTrue();

        // Cleanup.
        cachedFile.delete();
    }

    @Test
    @EnableFlags(FLAG_ENABLE_PHOTOPICKER_HEIF_IMAGE_TRANSCODING)
    public void transcode_image_interrupted_callsCancelRunningTask() throws Exception {
        CountDownLatch transcodeStartedLatch = new CountDownLatch(1);
        CountDownLatch testFinishedLatch = new CountDownLatch(1);
        CountDownLatch blockLatch = new CountDownLatch(1);
        boolean[] cancelCalled = new boolean[]{false};
        boolean[] transcodeResult = new boolean[]{true};

        ImageTranscoder mockTranscoder =
                new ImageTranscoder() {
                    @Override
                    int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                            @NonNull String destinationPath, int timeoutSec) {
                        transcodeStartedLatch.countDown();
                        try {
                            // Block on the shared latch which we can release in finally.
                            blockLatch.await();
                        } catch (InterruptedException e) {
                            // Expected
                        }
                        return TRANSCODING_SUCCESS;
                    }

                    @Override
                    public void cancelRunningTask() {
                        cancelCalled[0] = true;
                    }
                };

        PhotoPickerTranscodeHelper helper = getImageTranscodeHelper(mockTranscoder);

        try {
            Thread testThread = new Thread(() -> {
                try {
                    transcodeResult[0] = helper.transcode(getTargetContext(), mTestUri);
                } finally {
                    testFinishedLatch.countDown();
                }
            });

            testThread.start();

            assertThat(transcodeStartedLatch.await(
                    LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            testThread.interrupt();

            assertThat(testFinishedLatch.await(
                    LATCH_TIMEOUT_SECONDS, TimeUnit.SECONDS)).isTrue();

            assertThat(transcodeResult[0]).isFalse();
            assertThat(cancelCalled[0]).isTrue();
        } finally {
            // ALWAYS release the blocked executor thread to prevent thread leaks in the test suite.
            blockLatch.countDown();
        }
    }

    @NonNull
    private PhotoPickerTranscodeHelper getVideoTranscodeHelper(
            @NonNull Media3Transcoder transcoder) {
        PhotoPickerTranscodeHelper helper = new PhotoPickerTranscodeHelper(mTestDirectory) {
            @Override
            boolean isVideo(@NonNull Context context, @NonNull Uri uri) {
                return true;
            }
        };
        helper.setVideoTranscoder(transcoder);
        return helper;
    }

    @NonNull
    private PhotoPickerTranscodeHelper getImageTranscodeHelper(
            @NonNull ImageTranscoder transcoder) {
        PhotoPickerTranscodeHelper helper = new PhotoPickerTranscodeHelper(mTestDirectory) {
            @Override
            boolean isImage(@NonNull Context context, @NonNull Uri uri) {
                return true;
            }
        };
        helper.setImageTranscoder(transcoder);
        return helper;
    }

    private void createTestFiles(@NonNull List<String> fileNames) throws IOException {
        for (String fileName : fileNames) {
            File file = new File(mTestDirectory, fileName);
            if (file.createNewFile()) {
                assertThat(file.exists()).isTrue();
            }
        }
    }
}
