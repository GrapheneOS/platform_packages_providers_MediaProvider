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

import static android.provider.MediaStore.MEDIA_IGNORE_FILENAME;

import static androidx.media3.transformer.Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC;
import static androidx.media3.transformer.Composition.HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL;

import static com.android.providers.media.PickerUriResolver.getUserId;
import static com.android.providers.media.PickerUriResolver.unwrapProviderUri;

import android.annotation.SuppressLint;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ImageDecoder;
import android.net.Uri;
import android.os.CancellationSignal;
import android.os.Handler;
import android.os.Looper;
import android.os.ParcelFileDescriptor;
import android.os.UserHandle;
import android.util.Log;
import android.util.Pair;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.VisibleForTesting;
import androidx.exifinterface.media.ExifInterface;
import androidx.media3.common.MediaItem;
import androidx.media3.common.MimeTypes;
import androidx.media3.transformer.Composition;
import androidx.media3.transformer.EditedMediaItem;
import androidx.media3.transformer.EditedMediaItemSequence;
import androidx.media3.transformer.ExportException;
import androidx.media3.transformer.ExportResult;
import androidx.media3.transformer.Transformer;

import com.android.providers.media.flags.Flags;
import com.android.providers.media.util.FileUtils;
import com.android.providers.media.util.StringUtils;

import java.io.File;
import java.io.FileNotFoundException;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

/**
 * Utility class to handle transcoding requests from PhotoPicker.
 */
public class PhotoPickerTranscodeHelper {

    private static final String TAG = "PickerTranscodeHelper";

    // Transcoding timeout configurations (in seconds)
    private static final int VIDEO_TRANSCODING_TIMEOUT_SECOND = 90;
    private static final int IMAGE_TRANSCODING_TIMEOUT_SECOND = 10;

    // Limit for image dimensions beyond which downscaling is triggered during transcoding.
    // MAX_SAFE_IMAGE_SIDE_PX is a safe limit that prevents OutOfMemory errors on devices with
    // low RAM while preserving excellent visual quality.
    static final int MAX_SAFE_IMAGE_SIDE_PX = 6000;

    // Default sample size indicating no downscaling.
    static final int DEFAULT_IMAGE_SAMPLE_SIZE = 1;

    /**
     * Calculates the sample size needed to downscale an image.
     *
     * @param width The width of the image.
     * @param height The height of the image.
     * @return The calculated sample size.
     */
    public static int getSampleSizeForDimensions(int width, int height) {
        int maxDimension = Math.max(width, height);
        // Round off the sample size calculation so that when the value is only slightly
        // greater than the required sample size (e.g. 1.02 or 1.23), it does not directly
        // jump to 2.
        int sampleSize = Math.round((float) maxDimension / MAX_SAFE_IMAGE_SIDE_PX);
        return Math.max(DEFAULT_IMAGE_SAMPLE_SIZE, sampleSize);
    }

    private static final String STORAGE_PREFIX = "/storage/emulated/";
    private static final String DIRECTORY_TRANSCODE = ".picker_transcoded";
    private static final long INVALID_FILE_SIZE = -1L;

    @NonNull
    private final File mTranscodeDirectory;
    @NonNull
    private final ExecutorService mExecutor = Executors.newSingleThreadExecutor();
    @NonNull
    private Media3Transcoder mVideoTranscoder = new Media3Transcoder();
    @NonNull
    private ImageTranscoder mImageTranscoder = new ImageTranscoder();

    public PhotoPickerTranscodeHelper() {
        this(new File(STORAGE_PREFIX + UserHandle.myUserId(), DIRECTORY_TRANSCODE));
    }

    @VisibleForTesting
    PhotoPickerTranscodeHelper(@NonNull File transcodeDirectory) {
        mTranscodeDirectory = transcodeDirectory;
        if (!mTranscodeDirectory.exists()) {
            mTranscodeDirectory.mkdir();
        }
    }

    /**
     * Opens the transcoded file for the given host and media ID.
     *
     * @param host The host of the transcoded file.
     * @param mediaId The media ID of the transcoded file.
     * @return The ParcelFileDescriptor of the transcoded file.
     * @throws FileNotFoundException If the transcoded file does not exist.
     */
    public ParcelFileDescriptor openTranscodedFile(@NonNull String host, @NonNull String mediaId)
            throws FileNotFoundException {
        final String transcodedFilePath = toTranscodedFilePath(host, mediaId);
        final File transcodedFile = new File(transcodedFilePath);

        return FileUtils.openSafely(transcodedFile, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    /**
     * Gets the size of the transcoded file for the given host and media ID.
     *
     * @param host The host of the transcoded file.
     * @param mediaId The media ID of the transcoded file.
     * @return The size of the transcoded file in bytes, or -1 if the file does not exist.
     */
    public long getTranscodedFileSize(@NonNull String host, @NonNull String mediaId) {
        final String transcodedFilePath = toTranscodedFilePath(host, mediaId);
        final File transcodedFile = new File(transcodedFilePath);

        if (transcodedFile.exists()) {
            return transcodedFile.length();
        }

        return INVALID_FILE_SIZE;
    }

    /**
     * Gets the size of the transcoded file for the given source URI.
     *
     * @param sourceUri The content URI of the source media item.
     * @return The size of the transcoded file in bytes, or {@link #INVALID_FILE_SIZE} if not found.
     */
    public long getTranscodedFileSize(@NonNull Uri sourceUri) {
        final Pair<String, String> hostAndId = FileUtils.extractHostAndMediaId(sourceUri);
        if (hostAndId != null) {
            return getTranscodedFileSize(hostAndId.first, hostAndId.second);
        }
        return INVALID_FILE_SIZE;
    }

    /**
     * Transcodes the given media URI and caches the result.
     *
     * @param context The current context.
     * @param source The URI of the media to transcode.
     * @return True if the transcoding was successful, false otherwise.
     */
    @SuppressLint("NewApi")
    public boolean transcode(@NonNull Context context, @NonNull Uri source) {
        // Check the user id.
        if (getUserId(source) != context.getUser().getIdentifier()) {
            throw new IllegalArgumentException(
                    "User id is not matched, not able to handle the uri : " + source);
        }

        final String destination;
        final File transcodedFile;
        try {
            destination = toTranscodedFilePath(source);
            transcodedFile = getValidatedDestinationFile(new File(destination));
        } catch (IllegalArgumentException | IOException | SecurityException e) {
            Log.e(TAG, "Failed to resolve or validate destination file path for URI: " + source, e);
            return false;
        }

        // No need to transcode if transcoded file is already cached.
        if (transcodedFile.exists()) {
            return true;
        }

        final MediaTranscoder transcoder;
        final int timeout;
        final String mediaType;

        if (Flags.enablePhotopickerHeifImageTranscoding() && isImage(context, source)) {
            transcoder = mImageTranscoder;
            timeout = IMAGE_TRANSCODING_TIMEOUT_SECOND;
            mediaType = "Image";
        } else if (isVideo(context, source)) {
            transcoder = mVideoTranscoder;
            timeout = VIDEO_TRANSCODING_TIMEOUT_SECOND;
            mediaType = "Video";
        } else {
            Log.w(TAG, "Unsupported media type for transcoding: " + source);
            return false;
        }

        Future<Boolean> future = mExecutor.submit(() -> {
            return transcoder.transcode(context, source, destination, timeout);
        });

        try {
            return future.get();
        } catch (InterruptedException e) {
            Log.w(TAG, mediaType + " transcoding interrupted.", e);
            transcoder.cancelRunningTask();
            future.cancel(true);
            Thread.currentThread().interrupt();
            return false;
        } catch (ExecutionException e) {
            Log.e(TAG, "Unexpected error from Transcoder.", e);
            return false;
        }
    }

    /**
     * Frees up cache space for the given number of bytes.
     *
     * @param bytes The number of bytes to free.
     * @return The number of bytes freed.
     */
    public long freeCache(long bytes) {
        final File[] files = mTranscodeDirectory.listFiles();

        if (files == null) {
            return 0;
        }

        long bytesFreed = 0;
        for (File file : files) {
            if (bytes - bytesFreed <= 0) {
                break;
            }

            if (Objects.equals(file.getName(), MEDIA_IGNORE_FILENAME)) continue;

            if (file.exists() && file.isFile()) {
                final long size = file.length();
                if (file.delete()) {
                    bytesFreed += size;
                }
            }
        }

        return bytesFreed;
    }

    /**
     * Cleans all transcoded files.
     *
     * @param signal the cancellation signal.
     */
    public void cleanAllTranscodedFiles(@Nullable CancellationSignal signal) {
        final File[] files = mTranscodeDirectory.listFiles();

        if (files == null) {
            return;
        }

        for (File file : files) {
            if (signal != null && signal.isCanceled()) {
                Log.i(TAG, "Received a cancellation signal during cleaning cache.");
                break;
            }

            if (Objects.equals(file.getName(), MEDIA_IGNORE_FILENAME)) continue;

            if (file.exists() && file.isFile()) {
                file.delete();
            }
        }
    }

    /**
     * Deletes the cached transcoded file for the given host and media ID.
     *
     * @param host The host of the transcoded file to delete.
     * @param mediaId The media ID of the transcoded file to delete.
     * @return True if the file was deleted, false otherwise.
     */
    public boolean deleteCachedTranscodedFile(@NonNull String host, long mediaId) {
        final String transcodedFilePath = toTranscodedFilePath(host, String.valueOf(mediaId));
        return new File(transcodedFilePath).delete();
    }

    @NonNull
    private String toTranscodedFilePath(@NonNull Uri pickerUri) {
        // Unwrap picker uri to get host and id.
        final Uri unwrappedSourceUri = unwrapProviderUri(pickerUri);
        final String host = unwrappedSourceUri.getHost();
        final String mediaId = unwrappedSourceUri.getLastPathSegment();

        return toTranscodedFilePath(host, mediaId);
    }

    @NonNull
    private String toTranscodedFilePath(@NonNull String host, @NonNull String mediaId) {
        String transcodedId = host + "_" + mediaId;
        return new File(mTranscodeDirectory, transcodedId).getAbsolutePath();
    }

    /**
     * Validates that the given destination file resides strictly within mTranscodeDirectory.
     *
     * @param destinationFile The destination file to validate.
     * @return The validated destination file.
     * @throws IOException If retrieving canonical paths fails.
     * @throws SecurityException If the destination file is outside mTranscodeDirectory.
     */
    @NonNull
    @VisibleForTesting
    File getValidatedDestinationFile(@NonNull File destinationFile)
            throws IOException {
        final String canonicalDest = destinationFile.getCanonicalPath();
        final String canonicalDir = mTranscodeDirectory.getCanonicalPath();
        if (!canonicalDest.startsWith(canonicalDir + File.separator)) {
            throw new SecurityException("Destination file is outside transcode directory: "
                    + destinationFile);
        }
        return destinationFile;
    }

    /**
     * Checks if the given URI represents an image.
     */
    @VisibleForTesting
    boolean isImage(@NonNull Context context, @NonNull Uri uri) {
        final String mimeType = context.getContentResolver().getType(uri);
        return StringUtils.startsWithIgnoreCase(mimeType, "image/");
    }

    @VisibleForTesting
    boolean isVideo(@NonNull Context context, @NonNull Uri uri) {
        final String mimeType = context.getContentResolver().getType(uri);
        return StringUtils.startsWithIgnoreCase(mimeType, "video/");
    }

    @VisibleForTesting
    void setVideoTranscoder(@NonNull Media3Transcoder videoTranscoder) {
        mVideoTranscoder = videoTranscoder;
    }

    @VisibleForTesting
    void setImageTranscoder(@NonNull ImageTranscoder imageTranscoder) {
        mImageTranscoder = imageTranscoder;
    }

    @VisibleForTesting
    static class Media3Transcoder implements MediaTranscoder {

        @Nullable
        private Transformer mTransformer = null;

        @Override
        public boolean transcode(@NonNull Context context, @NonNull Uri sourceUri,
                @NonNull String destinationPath, int timeoutSec) {
            int status = transcodeInternal(context, sourceUri, destinationPath, timeoutSec, true);
            if (status == TRANSCODING_EXPORT_EXCEPTION) {
                // Retry transcoding without using OpenGL.
                status = transcodeInternal(context, sourceUri, destinationPath, timeoutSec, false);
            }
            return status == TRANSCODING_SUCCESS;
        }

        @VisibleForTesting
        int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                @NonNull String destinationPath, int timeoutSec, boolean useOpenGl) {
            // Cancel previous unfinished task (if existed).
            cancelRunningTask();

            final CompletableFuture<Void> future = new CompletableFuture<>();

            // Start transcoding.
            final Transformer.Listener listener = createListener(destinationPath, future);
            mTransformer = createTransformer(context, listener);
            final Composition composition = createComposition(sourceUri, useOpenGl);
            final Handler handler = new Handler(Looper.getMainLooper());
            handler.post(() -> mTransformer.start(composition, destinationPath));
            Log.d(TAG, "Transformer started, useOpenGl: " + useOpenGl);

            // Wait for transcoding.
            try {
                future.get(timeoutSec, TimeUnit.SECONDS);
                return TRANSCODING_SUCCESS;
            } catch (ExecutionException e) {
                Log.w(TAG, "Transformer execution failed.", e);
                return TRANSCODING_EXPORT_EXCEPTION;
            } catch (TimeoutException e) {
                Log.w(TAG, "Transformer execution timeout.", e);
                cancelRunningTask();
                return TRANSCODING_TIMEOUT_EXCEPTION;
            } catch (InterruptedException e) {
                // Should not go here.
                Log.e(TAG, "Unexpected error. Transformer execution interrupted.", e);
                return TRANSCODING_OTHER_EXCEPTION;
            } finally {
                mTransformer = null;
            }
        }

        @Override
        public void cancelRunningTask() {
            if (mTransformer != null) {
                final Transformer transformer = mTransformer;
                mTransformer = null;

                // Cancel transformer;
                final Handler handler = new Handler(Looper.getMainLooper());
                handler.post(transformer::cancel);
                Log.d(TAG, "Transformer canceled.");
            }
        }

        private Transformer.Listener createListener(@NonNull String destinationPath,
                @NonNull CompletableFuture<Void> future) {
            return new Transformer.Listener() {
                @Override
                public void onCompleted(@NonNull Composition composition,
                        @NonNull ExportResult exportResult) {
                    future.complete(null);

                    Log.d(TAG, "Transformer exported file successfully.");
                }

                @Override
                public void onError(@NonNull Composition composition,
                        @NonNull ExportResult exportResult,
                        @NonNull ExportException exportException) {
                    future.completeExceptionally(exportException);

                    Log.w(TAG, "Transformer failed to export file: ", exportException);

                    // Cleanup.
                    boolean isCacheDeleted = new File(destinationPath).delete();
                    if (isCacheDeleted) {
                        Log.d(TAG, "The destination file is deleted.");
                    } else {
                        Log.e(TAG, "Failed to delete the destination file.");
                    }
                }
            };
        }

        private Transformer createTransformer(@NonNull Context context,
                @NonNull Transformer.Listener transformerListener) {
            return new Transformer.Builder(context)
                    // Note that H.264/AVC is used here to make the logic simple and provide broad
                    // compatibility, but at the cost of reduced quality or increased size (compared
                    // to H.265/HEVC). If the purposes are no longer considerations, the video mime
                    // type should not be fixed as AVC.
                    .setVideoMimeType(MimeTypes.VIDEO_H264)
                    .addListener(transformerListener)
                    .build();
        }

        private Composition createComposition(@NonNull Uri sourceUri, boolean useOpenGl) {
            final int hdrMode = useOpenGl ? HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_OPEN_GL
                    : HDR_MODE_TONE_MAP_HDR_TO_SDR_USING_MEDIACODEC;
            final EditedMediaItem editedMediaItem = new EditedMediaItem.Builder(
                    MediaItem.fromUri(sourceUri)).build();

            return new Composition
                    .Builder(new EditedMediaItemSequence.Builder(editedMediaItem).build())
                    .setHdrMode(hdrMode)
                    .build();
        }
    }

    /**
     * Handles synchronous HEIF to JPEG image transcoding.
     */
    @VisibleForTesting
    static class ImageTranscoder implements MediaTranscoder {

        // 85% compression quality offers the best balance between file size and visual quality.
        // Higher values (e.g., 90%) increase output file size significantly with negligible
        // improvement in perceived image quality.
        private static final int JPEG_COMPRESSION_QUALITY = 85;
        // 2 seconds is chosen as a balance between giving the background thread enough
        // time to clean up (e.g. close file descriptors) and not blocking the
        // coordinator thread for too long if the background thread is stuck.
        private static final long TRANSCODE_THREAD_JOIN_TIMEOUT_MS = 2000;

        private static final String THREAD_NAME_PREFIX = "ImageTranscoder-Thread-";
        private static final String UNKNOWN_SEGMENT = "unknown";

        /**
         * An allowlist of essential EXIF metadata tags to copy from the original HEIF image to the
         * transcoded JPEG output. Intentionally restricted to important attributes (date/time,
         * location, camera/lens hardware, capture settings, and copyright) to preserve critical
         * photo metadata.
         */
        @VisibleForTesting
        static final String[] EXIF_TAGS_TO_COPY = {
                // Date and Time info
                ExifInterface.TAG_DATETIME,
                ExifInterface.TAG_DATETIME_ORIGINAL,
                ExifInterface.TAG_DATETIME_DIGITIZED,
                ExifInterface.TAG_OFFSET_TIME,
                ExifInterface.TAG_OFFSET_TIME_ORIGINAL,
                ExifInterface.TAG_OFFSET_TIME_DIGITIZED,
                ExifInterface.TAG_SUBSEC_TIME,
                ExifInterface.TAG_SUBSEC_TIME_ORIGINAL,
                ExifInterface.TAG_SUBSEC_TIME_DIGITIZED,

                // Note: Location/GPS tags stored in the transcoded file are not exposed
                // directly to caller apps. MediaProvider's PickerUriResolver enforces location
                // redaction via isPickerFileRedactionNeeded() before serving file descriptors
                // to external applications without location permissions.
                // TODO(b/540622391): Preserve EXIF location metadata during transcoding
                // when caller identity has media location access.
                // Location / GPS info
                ExifInterface.TAG_GPS_LATITUDE,
                ExifInterface.TAG_GPS_LATITUDE_REF,
                ExifInterface.TAG_GPS_LONGITUDE,
                ExifInterface.TAG_GPS_LONGITUDE_REF,
                ExifInterface.TAG_GPS_ALTITUDE,
                ExifInterface.TAG_GPS_ALTITUDE_REF,
                ExifInterface.TAG_GPS_TIMESTAMP,
                ExifInterface.TAG_GPS_DATESTAMP,
                ExifInterface.TAG_GPS_PROCESSING_METHOD,

                // Camera Hardware & Lens info
                ExifInterface.TAG_MAKE,
                ExifInterface.TAG_MODEL,
                ExifInterface.TAG_LENS_MAKE,
                ExifInterface.TAG_LENS_MODEL,
                ExifInterface.TAG_LENS_SPECIFICATION,
                ExifInterface.TAG_SOFTWARE,

                // Capture Settings
                ExifInterface.TAG_EXPOSURE_TIME,
                ExifInterface.TAG_F_NUMBER,
                ExifInterface.TAG_ISO_SPEED_RATINGS,
                ExifInterface.TAG_FOCAL_LENGTH,
                ExifInterface.TAG_FOCAL_LENGTH_IN_35MM_FILM,
                ExifInterface.TAG_FLASH,
                ExifInterface.TAG_WHITE_BALANCE,
                ExifInterface.TAG_EXPOSURE_BIAS_VALUE,
                ExifInterface.TAG_METERING_MODE,
                ExifInterface.TAG_EXPOSURE_PROGRAM,
                ExifInterface.TAG_SCENE_CAPTURE_TYPE,

                // Creator info
                ExifInterface.TAG_COPYRIGHT,
        };

        @Nullable
        private volatile Thread mTranscodeThread = null;
        private volatile FileOutputStream mCurrentOutputStream = null;
        @Override
        public boolean transcode(@NonNull Context context, @NonNull Uri sourceUri,
                @NonNull String destinationPath, int timeoutSec) {
            int status = transcodeInternal(context, sourceUri, destinationPath, timeoutSec);
            return status == TRANSCODING_SUCCESS;
        }

        /**
         * Transcodes the specified image URI to a JPEG destination file on a background worker
         * thread within the given timeout duration.
         *
         * <p>Any previous unfinished task is cancelled before starting. If transcoding fails,
         * times out, or is interrupted, the background worker thread is cancelled and the partial
         * destination file is cleaned up.
         *
         * @param context The application context.
         * @param sourceUri The content URI of the source image to transcode.
         * @param destinationPath The absolute file system path where the transcoded JPEG
         *         should be written.
         * @param timeoutSec The maximum time in seconds to wait for the transcoding to complete.
         * @return An integer status code indicating success ({@link #TRANSCODING_SUCCESS}) or the
         *         specific failure reason ({@link #TRANSCODING_EXPORT_EXCEPTION},
         *         {@link #TRANSCODING_TIMEOUT_EXCEPTION}, {@link #TRANSCODING_OTHER_EXCEPTION}).
         */
        @VisibleForTesting
        int transcodeInternal(@NonNull Context context, @NonNull Uri sourceUri,
                @NonNull String destinationPath, int timeoutSec) {
            // Cancel previous unfinished task (if existed). This is for safety
            // during testing or if the transcoder is reused.
            cancelRunningTask();

            final File destinationFile = new File(destinationPath);

            // Ensure any stale or incomplete file from a prior crash is deleted before starting.
            if (destinationFile.exists()) {
                Log.w(TAG, "ImageTranscoder: Stale destination file exists, deleting: "
                        + destinationFile);
                destinationFile.delete();
            }

            final CompletableFuture<Void> future = new CompletableFuture<>();

            // Spawn a helper thread for the actual transcoding work. Since ImageDecoder and bitmap
            // compression are blocking and synchronous APIs, running them on a separate thread is
            // the only way to enforce a timeout on the coordinator thread.
            final Thread thread = createTranscodeThread(
                    context, sourceUri, destinationFile, future);
            mTranscodeThread = thread;
            thread.start();

            boolean success = false;
            try {
                future.get(timeoutSec, TimeUnit.SECONDS);
                success = true;
                return TRANSCODING_SUCCESS;
            } catch (ExecutionException e) {
                // Thrown by future.get() when the worker thread completes exceptionally
                // (e.g. via future.completeExceptionally(t)), indicating an export or
                // decoding failure.
                Log.w(TAG, "ImageTranscoder: Transcoding failed for " + sourceUri, e);
                return TRANSCODING_EXPORT_EXCEPTION;
            } catch (TimeoutException e) {
                Log.w(TAG, "ImageTranscoder: Transcoding timed out for " + sourceUri, e);
                return TRANSCODING_TIMEOUT_EXCEPTION;
            } catch (InterruptedException e) {
                Log.e(TAG, "ImageTranscoder: Transcoding interrupted for " + sourceUri, e);
                Thread.currentThread().interrupt();
                return TRANSCODING_OTHER_EXCEPTION;
            } finally {
                if (!success) {
                    // Transcoding failed, was interrupted, or timed out.
                    // We must manually cancel the helper thread and delete the incomplete
                    // file from disk, as standard file stream APIs do not handle cleanup
                    // automatically.
                    Log.w(TAG, "ImageTranscoder: Transcoding failed/timedout/interrupted, "
                            + "cleaning up destination: " + destinationFile);
                    cancelRunningTask();
                    destinationFile.delete();
                } else {
                    // Transcoding succeeded. Clear the thread reference so we don't
                    // leak it or run unnecessary cleanup (interrupt/join) on the next run.
                    mTranscodeThread = null;
                }
            }
        }

        /**
         * Cancels the currently running transcoding task.
         */
        @Override
        public void cancelRunningTask() {
            final Thread thread = mTranscodeThread;
            if (thread != null) {
                // Closing the stream immediately aborts native Bitmap.compress(),
                // which cannot be interrupted by Thread.interrupt().
                abortActiveWrite();
                // Cancel transcode thread.
                thread.interrupt();
                try {
                    // Wait for the thread to terminate to avoid race conditions on the
                    // destination file. Use a timeout to prevent hanging the coordinator
                    // thread indefinitely.
                    thread.join(TRANSCODE_THREAD_JOIN_TIMEOUT_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                    Log.w(TAG, "Interrupted while waiting for transcode thread to exit", e);
                }
                mTranscodeThread = null;
            }
        }

        /**
         * Aborts the active file write by force-closing the current output stream.
         * This causes any ongoing compressBitmap write operation on the worker thread to fail.
         */
        private void abortActiveWrite() {
            final FileOutputStream fos = mCurrentOutputStream;
            if (fos != null) {
                Log.d(TAG, "Force closing output stream to abort transcoding");
                FileUtils.closeQuietly(fos);
            }
        }

        /**
         * Creates a background worker thread that performs the synchronous image transcoding work.
         * The thread decodes the source image, compresses it to JPEG, and completes the future
         * when done. It ensures resources are cleaned up on failure.
         *
         * @param context The current context.
         * @param sourceUri The URI of the source image to transcode.
         * @param destinationFile The destination file where the JPEG will be saved.
         * @param future The future to complete when transcoding succeeds or fails.
         * @return The initialized but unstarted worker Thread.
         */
        @NonNull
        private Thread createTranscodeThread(
                @NonNull Context context,
                @NonNull Uri sourceUri,
                @NonNull File destinationFile,
                @NonNull CompletableFuture<Void> future) {
            final Thread thread = new Thread(() -> {
                Bitmap decodedBitmap = null;
                try {
                    checkInterrupted();

                    decodedBitmap = decodeSourceToBitmap(context, sourceUri);

                    checkInterrupted();
                    if (decodedBitmap == null) {
                        throw new IOException("Decoded bitmap is null.");
                    }
                    compressBitmapToFile(decodedBitmap, destinationFile);
                    Log.d(TAG, "ImageTranscoder-Thread: Compressed successfully. "
                            + "Output file size=" + destinationFile.length());

                    try {
                        copyEssentialExif(context, sourceUri, destinationFile);
                        Log.d(TAG, "ImageTranscoder-Thread: "
                                + "EXIF metadata copied successfully.");
                    } catch (IOException e) {
                        Log.w(TAG, "ImageTranscoder-Thread: Failed to copy EXIF metadata for "
                                + sourceUri, e);
                    }

                    checkInterrupted();
                    future.complete(null);
                } catch (Throwable t) {
                    Log.e(TAG, "ImageTranscoder-Thread: Error during transcoding of "
                            + sourceUri, t);
                    // Completing exceptionally causes future.get() on the coordinator thread to
                    // throw an ExecutionException, returning TRANSCODING_EXPORT_EXCEPTION (1).
                    future.completeExceptionally(t);
                } finally {
                    cleanupResources(decodedBitmap);
                }
            });
            final String lastSegment = sourceUri.getLastPathSegment();
            thread.setName(THREAD_NAME_PREFIX
                    + (lastSegment != null ? lastSegment : UNKNOWN_SEGMENT));
            return thread;
        }

        /**
         * Decodes the source image to a Bitmap.
         *
         * @param context The current context.
         * @param sourceUri The URI of the source image.
         * @return The decoded Bitmap.
         */
        @NonNull
        private Bitmap decodeSourceToBitmap(
                @NonNull Context context,
                @NonNull Uri sourceUri)
                throws IOException {
            final ImageDecoder.Source decoderSource =
                    ImageDecoder.createSource(context.getContentResolver(), sourceUri);

            return ImageDecoder.decodeBitmap(
                    decoderSource,
                    createHeaderDecodedListener(sourceUri));
        }

        /**
         * Creates an {@link ImageDecoder.OnHeaderDecodedListener} configured to decode the image
         * safely.
         *
         * Configurations:
         * 1. Uses {@link ImageDecoder#ALLOCATOR_SOFTWARE} to ensure the resulting bitmap can be
         *    compressed and modified.
         * 2. Registers a partial image listener that gracefully ignores gainmap extraction failures
         *    (error code 4) to fall back to SDR rendering instead of aborting the entire decode.
         * 3. Calculates the appropriate sample size and sets the target size to downscale the image
         *    if its dimensions exceed the safe limits (preventing native OOMs).
         *
         * @param sourceUri The URI of the source image (used for logging context).
         * @return The configured header decoded listener.
         */
        @NonNull
        private ImageDecoder.OnHeaderDecodedListener createHeaderDecodedListener(
                @NonNull Uri sourceUri) {
            return (decoder, imageInfo, source) -> {
                // Force software allocator because Bitmap.compress() requires CPU-accessible
                // pixel memory.
                decoder.setAllocator(ImageDecoder.ALLOCATOR_SOFTWARE);

                registerPartialImageListener(decoder, sourceUri);
                applyDownscaling(decoder, imageInfo, sourceUri);
            };
        }

        /**
         * Registers an {@link ImageDecoder.OnPartialImageListener} on the decoder to handle
         * partial image errors gracefully.
         *
         * If the error is {@link ImageDecoder.DecodeException#GAINMAP_EXTRACTION_FAILED},
         * the listener returns {@code true} to ignore the error and proceed with decoding
         * the base SDR image.
         * For all other errors, it returns {@code false} to let the decoder fail.
         *
         * @param decoder The image decoder.
         * @param sourceUri The URI of the source image (used for logging context).
         */
        private void registerPartialImageListener(
                @NonNull ImageDecoder decoder,
                @NonNull Uri sourceUri) {
            // Handle partial errors during decoding.
            decoder.setOnPartialImageListener((exception) -> {
                Log.w(TAG, "ImageTranscoder: Partial image error for " + sourceUri
                        + ". Error code: " + exception.getError(), exception);
                // If the gainmap (HDR layer) failed to extract, ignore the error and
                // continue decoding the base SDR image. This is much better than failing
                // the entire transcoding process (which would block sharing).
                if (exception.getError()
                        == ImageDecoder.DecodeException.GAINMAP_EXTRACTION_FAILED) {
                    Log.w(TAG, "ImageTranscoder: Ignoring gainmap extraction failure "
                            + "to proceed with SDR decoding for " + sourceUri);
                    return true; // Ignore and proceed
                }
                return false; // Fail for other critical format errors
            });
        }

        /**
         * Checks the dimensions of the image and applies downscaling if they exceed the
         * safe pixel limit ({@link #MAX_SAFE_IMAGE_SIDE_PX}) to prevent OutOfMemory crashes.
         *
         * @param decoder The image decoder to configure.
         * @param imageInfo The decoded image header metadata containing original dimensions.
         * @param sourceUri The URI of the source image (used for logging context).
         */
        private void applyDownscaling(
                @NonNull ImageDecoder decoder,
                @NonNull ImageDecoder.ImageInfo imageInfo,
                @NonNull Uri sourceUri) {
            int width = imageInfo.getSize().getWidth();
            int height = imageInfo.getSize().getHeight();
            Log.d(TAG, "ImageTranscoder: Header decoded. Original size: "
                    + width + "x" + height);

            // Calculate sample size to downscale the image if it exceeds the
            // MAX_SAFE_IMAGE_SIDE_PX safety limit.
            int sampleSize = getSampleSizeForDimensions(width, height);
            if (sampleSize > DEFAULT_IMAGE_SAMPLE_SIZE) {
                int targetWidth = Math.max(1, width / sampleSize);
                int targetHeight = Math.max(1, height / sampleSize);
                decoder.setTargetSize(targetWidth, targetHeight);
                Log.d(TAG, String.format(
                        "ImageTranscoder: Scaling image to %dx%d (sampleSize %d) for %s",
                        targetWidth, targetHeight, sampleSize, sourceUri));
            }
        }

        /**
         * Compresses the given Bitmap into the destination file as a JPEG.
         * Stores the output stream in a member variable during compression to allow cancellation.
         *
         * @param bitmap The Bitmap to compress.
         * @param destinationFile The destination file where the JPEG will be saved.
         * @throws IOException If compression fails.
         */
        private void compressBitmapToFile(@NonNull Bitmap bitmap, @NonNull File destinationFile)
                throws IOException {
            try (FileOutputStream outputStream = new FileOutputStream(destinationFile)) {
                mCurrentOutputStream = outputStream;
                if (!bitmap.compress(
                        Bitmap.CompressFormat.JPEG, JPEG_COMPRESSION_QUALITY, outputStream)) {
                    throw new IOException("Failed to compress bitmap to JPEG.");
                }
            } finally {
                mCurrentOutputStream = null;
            }
        }

        /**
         * Safely recycles the given Bitmap if it is not null.
         *
         * @param bitmap The Bitmap to recycle.
         */
        private void cleanupResources(@Nullable Bitmap bitmap) {
            if (bitmap != null) {
                bitmap.recycle();
            }
        }

        private static void checkInterrupted() throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
        }

        /**
         * Copies essential EXIF metadata (Date/Time, Camera specs) from source URI
         * to destination JPEG file using an InputStream.
         *
         * @param context The context for content resolution.
         * @param sourceUri The source image URI.
         * @param destinationFile The destination JPEG file.
         * @throws IOException If reading or writing EXIF metadata fails.
         */
        @VisibleForTesting
        static void copyEssentialExif(
                @NonNull Context context,
                @NonNull Uri sourceUri,
                @NonNull File destinationFile) throws IOException {
            try (InputStream inputStream =
                    context.getContentResolver().openInputStream(sourceUri)) {
                if (inputStream == null) {
                    throw new IOException("Failed to open InputStream for source URI: "
                            + sourceUri);
                }

                final ExifInterface sourceExif = new ExifInterface(inputStream);
                final ExifInterface destExif = new ExifInterface(destinationFile);

                // Copy essential metadata tags (Date, Camera, Capture settings)
                for (String tag : EXIF_TAGS_TO_COPY) {
                    final String value = sourceExif.getAttribute(tag);
                    if (value != null) {
                        destExif.setAttribute(tag, value);
                    }
                }

                // Reset orientation to NORMAL (pixels are already decoded/rotated)
                destExif.setAttribute(
                        ExifInterface.TAG_ORIENTATION,
                        String.valueOf(ExifInterface.ORIENTATION_NORMAL));

                destExif.saveAttributes();
            }
        }
    }

    public interface MediaTranscoder {
        int TRANSCODING_SUCCESS = 0;
        int TRANSCODING_EXPORT_EXCEPTION = 1;
        int TRANSCODING_TIMEOUT_EXCEPTION = 2;
        int TRANSCODING_OTHER_EXCEPTION = 3;

        /**
         * Transcodes the source URI to the destination path.
         *
         * @param context The current context.
         * @param source The source media URI.
         * @param destination The local destination file path.
         * @param timeoutSeconds The timeout for the operation. If a timeout occurs (e.g. during
         *                       image transcoding), the operation is cancelled, any partial
         *                       destination file is deleted, and this method returns false.
         * @return true if transcoding succeeded, false otherwise.
         */
        boolean transcode(
                @NonNull Context context,
                @NonNull Uri source,
                @NonNull String destination,
                int timeoutSeconds);

        /**
         * Cancels the currently running transcoding task.
         */
        void cancelRunningTask();
    }
}
