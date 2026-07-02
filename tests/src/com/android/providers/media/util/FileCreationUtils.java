/*
 * Copyright (C) 2023 The Android Open Source Project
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

import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.Context;
import android.net.Uri;
import android.os.Environment;
import android.os.UserHandle;
import android.provider.MediaStore;

import androidx.test.platform.app.InstrumentationRegistry;

import com.android.providers.media.photopicker.PickerSyncController;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;

/**
 * A utility class to assist creating files for tests
 */
public class FileCreationUtils {

    /**
     * Helper method to insert a test image/png into given {@code contentResolver}
     *
     * @param contentResolver ContentResolver to which file is inserted
     * @param name            file name
     * @return {@link Long} the files table {@link MediaStore.MediaColumns.ID}
     */
    public static Long insertFileInResolver(ContentResolver contentResolver, String name)
            throws IOException {
        return insertFileInResolver(contentResolver, name, "png");
    }

    /**
     * Helper method to insert a test item into given {@code contentResolver} with the provided
     * mimeType.
     *
     * @param contentResolver ContentResolver to which file is inserted
     * @param name            file name
     * @return {@link Long} the files table {@link MediaStore.MediaColumns.ID}
     */
    public static Long insertFileInResolver(ContentResolver contentResolver, String name,
            String mimeType)
            throws IOException {
        final File dir =
                Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
        final File file = new File(dir, name + System.nanoTime() + "." + mimeType);

        // Write 1 byte because 0 byte files are not valid in the db
        try (FileOutputStream fos = new FileOutputStream(file)) {
            fos.write(1);
        }

        Uri uri = MediaStore.scanFile(contentResolver, file);
        return ContentUris.parseId(uri);
    }

    /**
     * Assembles a valid picker content URI that resembels a content:// uri that would be returned
     * from photopicker.
     *
     * @param id The files table id
     * @return {@link Uri}
     */
    public static Uri buildValidPickerUri(Long id) {

        return initializeUriBuilder(MediaStore.AUTHORITY)
                .appendPath("picker")
                .appendPath(Integer.toString(UserHandle.myUserId()))
                .appendPath(PickerSyncController.LOCAL_PICKER_PROVIDER_AUTHORITY)
                .appendPath(MediaStore.AUTHORITY)
                .appendPath(Long.toString(id))
                .build();
    }

    /**
     * @param authority The authority to encode in the Uri builder.
     * @return {@link Uri.Builder} for a content:// uri for the passed authority.
     */
    private static Uri.Builder initializeUriBuilder(String authority) {
        final Uri.Builder builder = Uri.EMPTY.buildUpon();
        builder.scheme("content");
        builder.encodedAuthority(authority);

        return builder;
    }

    static File stageMp4File(int resId) throws Exception {
        final Context context = InstrumentationRegistry.getInstrumentation().getContext();
        final File file = File.createTempFile("test", ".mp4");
        try (InputStream in = context.getResources().openRawResource(resId);
                OutputStream out = new FileOutputStream(file)) {
            FileUtils.copy(in, out);
        }
        return file;
    }

    public static final String XMP_CLEAN_PAYLOAD =
            "<?xpacket begin=\"\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>"
            + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">"
            + " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
            + "  <rdf:Description rdf:about=\"\" xmlns:dc=\"http://purl.org/dc/elements/1.1/\">"
            + "   <dc:format>video/mp4</dc:format>"
            + "  </rdf:Description>"
            + " </rdf:RDF>"
            + "</x:xmpmeta>"
            + "<?xpacket end=\"w\"?>";

    public static final String XMP_DIRTY_PAYLOAD =
            "<?xpacket begin=\"\" id=\"W5M0MpCehiHzreSzNTczkc9d\"?>"
            + "<x:xmpmeta xmlns:x=\"adobe:ns:meta/\">"
            + " <rdf:RDF xmlns:rdf=\"http://www.w3.org/1999/02/22-rdf-syntax-ns#\">"
            + "  <rdf:Description rdf:about=\"\" xmlns:exif=\"http://ns.adobe.com/exif/1.0/\">"
            + "   <exif:GPSLatitude>37,47.2030N</exif:GPSLatitude>"
            + "   <exif:GPSLongitude>122,25.4040W</exif:GPSLongitude>"
            + "  </rdf:Description>"
            + " </rdf:RDF>"
            + "</x:xmpmeta>"
            + "<?xpacket end=\"w\"?>";

    private static void writeUuidBox(BufferedOutputStream out, String payload) throws IOException {
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        // Box size = 4 bytes (size) + 4 bytes (type 'uuid') + 16 bytes (UUID) + payload length
        int boxSize = 24 + payloadBytes.length;

        // Write Size (4 bytes, Big-Endian)
        out.write((boxSize >>> 24) & 0xFF);
        out.write((boxSize >>> 16) & 0xFF);
        out.write((boxSize >>> 8) & 0xFF);
        out.write(boxSize & 0xFF);

        // Write Type 'uuid' (User-defined box type)
        out.write("uuid".getBytes(StandardCharsets.US_ASCII));

        // Write XMP UUID (be7acfcb-97a9-42e8-9c71-999491e3afac)
        // This is the standard GUID used to identify XMP metadata boxes in MP4 files.
        long high = 0xbe7acfcb97a942e8L;
        long low = 0x9c71999491e3afacL;
        for (int i = 7; i >= 0; i--) {
            out.write((int) (high >>> (i * 8)) & 0xFF);
        }
        for (int i = 7; i >= 0; i--) {
            out.write((int) (low >>> (i * 8)) & 0xFF);
        }

        // Write Payload (the actual XMP XML data)
        out.write(payloadBytes);
    }

    /**
     * Creates a temporary MP4 file with two XMP UUID boxes:
     * 1. A clean XMP box (no sensitive metadata).
     * 2. A dirty XMP box (contains sensitive GPS metadata).
     *
     * @return The temporary File object.
     */
    public static File createMultiXmpTestFile() throws Exception {
        File file = File.createTempFile("multi_xmp_test", ".mp4");
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            // Write ftyp header (File Type Box)
            // A valid MP4 container must start with an ftyp box.
            // Here we write a minimal 8-byte empty ftyp box
            // (4 bytes size '8' + 4 bytes type 'ftyp') to satisfy the parser's structure checks.
            out.write(new byte[]{0x00, 0x00, 0x00, 0x08});
            out.write("ftyp".getBytes(StandardCharsets.US_ASCII));

            // Write Box A (Clean XMP)
            writeUuidBox(out, XMP_CLEAN_PAYLOAD);

            // Write Box B (Dirty XMP with GPS)
            writeUuidBox(out, XMP_DIRTY_PAYLOAD);
        }
        return file;
    }

    /**
     * Creates a temporary MP4 file with one XMP UUID box and one standard XMP box:
     * 1. A clean XMP UUID box (no sensitive metadata).
     * 2. A dirty standard XMP box (contains sensitive GPS metadata).
     *
     * @return The temporary File object.
     */
    public static File createMixedXmpTestFile() throws Exception {
        File file = File.createTempFile("mixed_xmp_test", ".mp4");
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(file))) {
            // Write ftyp header (File Type Box)
            // A valid MP4 container must start with an ftyp box.
            // Here we write a minimal 8-byte empty ftyp box
            // (4 bytes size '8' + 4 bytes type 'ftyp') to satisfy the parser's structure checks.
            out.write(new byte[]{0x00, 0x00, 0x00, 0x08});
            out.write("ftyp".getBytes(StandardCharsets.US_ASCII));

            // Write Box A (Clean XMP UUID)
            writeUuidBox(out, XMP_CLEAN_PAYLOAD);

            // Write Box B (Dirty standard XMP)
            writeXmpBox(out, XMP_DIRTY_PAYLOAD);
        }
        return file;
    }

    private static void writeXmpBox(BufferedOutputStream out, String payload) throws IOException {
        byte[] payloadBytes = payload.getBytes(StandardCharsets.UTF_8);
        int boxSize = 8 + payloadBytes.length;

        // Write Size (4 bytes, Big-Endian)
        out.write((boxSize >>> 24) & 0xFF);
        out.write((boxSize >>> 16) & 0xFF);
        out.write((boxSize >>> 8) & 0xFF);
        out.write(boxSize & 0xFF);

        // Write Type 'XMP_'
        out.write("XMP_".getBytes(StandardCharsets.US_ASCII));

        // Write Payload
        out.write(payloadBytes);
    }
}
