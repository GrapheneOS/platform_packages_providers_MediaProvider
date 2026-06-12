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

import android.util.Log;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;

import java.io.BufferedInputStream;
import java.io.EOFException;
import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.Optional;
import java.util.zip.CRC32;

/**
 * Utility class for detecting gainmaps in image files using robust header parsing.
 */
public final class GainmapUtils {
    private static final String TAG = "GainmapUtils";

    // JPEG Constants
    private static final int MARKER_PREFIX = 0xFF;
    private static final int MARKER_SOI = 0xD8;
    private static final int MARKER_SOS = 0xDA;
    private static final int MARKER_APP2 = 0xE2;
    private static final int MARKER_APP1 = 0xE1;

    // ISO 21496-1 Constants
    private static final String ISO_URN_IDENTIFIER = "urn:iso:std:iso:ts:21496:-1\0";
    private static final byte[] ISO_URN_BYTES = ISO_URN_IDENTIFIER.getBytes(StandardCharsets.UTF_8);
    private static final int ISO_MINIMUM_APP2_LENGTH = 32;
    private static final int ISO_SUPPORTED_VERSION_0 = 0;

    // Adobe / Google Ultra HDR Constants
    private static final String ADOBE_HDR_NAMESPACE = "http://ns.adobe.com/hdr-gain-map/1.0/";
    private static final String ADOBE_VERSION_ATTRIBUTE = "Version";
    private static final String ULTRA_HDR_VERSION_1_0 = "1.0";
    private static final String ULTRA_HDR_VERSION_1 = "1";

    // PNG Constants
    private static final byte[] PNG_SIGNATURE =
            {(byte) 0x89, 0x50, 0x4E, 0x47, 0x0D, 0x0A, 0x1A, 0x0A};
    private static final int CHUNK_TYPE_GMAP = 0x676D4150;
    private static final int CHUNK_TYPE_IEND = 0x49454E44;
    private static final long MAX_PNG_CHUNK_LENGTH = Integer.MAX_VALUE;

    // ISOBMFF Box Constants
    private static final int BOX_TYPE_FTYP = 0x66747970;
    private static final int BOX_TYPE_META = 0x6D657461;
    private static final int BOX_TYPE_IINF = 0x69696E66;
    private static final int BOX_TYPE_INFE = 0x696E6665;
    private static final int BOX_TYPE_ILOC = 0x696C6F63;
    private static final int BOX_TYPE_TMAP = 0x746D6170;
    private static final int BOX_TYPE_IDAT = 0x69646174;
    private static final int MISSING_IDENTIFIERS = -1;

    private static final String BRAND_HEIC = "heic";
    private static final String BRAND_HEIF = "heif";
    private static final String BRAND_AVIF = "avif";

    // Use a constant for the 12-byte box header offset (size + type + version/flags)
    private static final int BOX_HEADER_OFFSET_META = 12;

    /**
     * Returns true if the given file contains a gainmap.
     */
    public static boolean hasGainmap(@NonNull File file, @Nullable String mimeType,
            @Nullable XmpInterface xmpInterface) {
        if (mimeType == null) {
            Log.w(TAG, "MimeType is null for file: " + file.getName());
            return false;
        }

        try {
            if ("image/jpeg".equalsIgnoreCase(mimeType)) {
                return hasJpegGainmap(file, xmpInterface);
            } else if ("image/png".equalsIgnoreCase(mimeType)) {
                return hasPngGainmap(file);
            } else if ("image/heic".equalsIgnoreCase(mimeType)
                    || "image/heif".equalsIgnoreCase(mimeType)
                    || "image/avif".equalsIgnoreCase(mimeType)) {
                return hasHeifGainmap(file);
            } else {
                Log.d(TAG, "Unsupported MimeType for Gainmap check: " + mimeType);
            }
        } catch (Exception e) {
            Log.e(TAG, "Gainmap detection failed with exception for: " + file.getName(), e);
        }
        return false;
    }

    private static boolean hasJpegGainmap(@NonNull File file, @Nullable XmpInterface xmpInterface)
            throws IOException {
        // Stage 1: XMP Check (works if Gainmap is in the MAIN XMP block)
        if (xmpInterface != null) {
            String gainmapVersion = xmpInterface.getAttribute(
                    ADOBE_HDR_NAMESPACE, ADOBE_VERSION_ATTRIBUTE);
            if (ULTRA_HDR_VERSION_1_0.equals(gainmapVersion)
                    || ULTRA_HDR_VERSION_1.equals(gainmapVersion)) {
                Log.d(TAG, "JPEG: Gainmap detected via XMP Version: " + gainmapVersion
                        + " for file: " + file.getName());
                return true;
            }
        }

        // Stage 2: Binary Scan for ISO 21496-1 (APP2) AND Extended XMP (APP1)
        try (InputStream inputStream = new BufferedInputStream(new FileInputStream(file))) {
            if (inputStream.read() != MARKER_PREFIX || inputStream.read() != MARKER_SOI) {
                Log.d(TAG, "JPEG Check Failed: Missing valid SOI header.");
                return false;
            }
            while (true) {
                int headerByte = inputStream.read();
                if (headerByte == -1) {
                    break;
                }
                if (headerByte != MARKER_PREFIX) {
                    continue;
                }

                int segmentMarker = inputStream.read();
                if (segmentMarker == -1 || segmentMarker == MARKER_SOS) {
                    break;
                }

                if (hasLengthField(segmentMarker)) {
                    int lengthHi = inputStream.read();
                    int lengthLo = inputStream.read();
                    if (lengthHi == -1 || lengthLo == -1) {
                        break;
                    }

                    int segmentLength = (lengthHi << 8) | lengthLo;
                    int dataSize = segmentLength - 2;
                    if (dataSize < 0) {
                        break;
                    }

                    if (segmentMarker == MARKER_APP2 && segmentLength >= ISO_MINIMUM_APP2_LENGTH) {
                        // Handle ISO 21496-1 standard
                        byte[] urnSignature = new byte[ISO_URN_BYTES.length];
                        readFully(inputStream, urnSignature);

                        if (Arrays.equals(urnSignature, ISO_URN_BYTES)) {
                            int versionHi = inputStream.read();
                            int versionLo = inputStream.read();
                            // Verify ISO Version 0 (0x0000)
                            if (versionHi == 0 && versionLo == ISO_SUPPORTED_VERSION_0) {
                                Log.d(TAG, "JPEG: Gainmap detected via ISO 21496-1 APP2 Marker"
                                        + " for file: " + file.getName());
                                return true;
                            } else {
                                Log.w(TAG, "JPEG: Found unsupported ISO 21496-1 version: "
                                        + versionLo);
                                skipFully(inputStream, dataSize - urnSignature.length - 2);
                            }
                        } else {
                            skipFully(inputStream, dataSize - urnSignature.length);
                        }
                    } else if (segmentMarker == MARKER_APP1 && dataSize > 0) {
                        // Handle Extended XMP (Ultra HDR) that ExifInterface missed
                        byte[] payload = new byte[dataSize];
                        readFully(inputStream, payload);

                        String payloadStr = new String(payload, StandardCharsets.UTF_8);
                        if (payloadStr.contains(ADOBE_HDR_NAMESPACE)) {
                            boolean hasValidVersion =
                                    payloadStr.contains(ADOBE_VERSION_ATTRIBUTE + "=\""
                                            + ULTRA_HDR_VERSION_1_0 + "\"")
                                            || payloadStr.contains(ADOBE_VERSION_ATTRIBUTE + "=\""
                                            + ULTRA_HDR_VERSION_1 + "\"")
                                            || payloadStr.contains(">"
                                            + ULTRA_HDR_VERSION_1_0 + "<")
                                            || payloadStr.contains(">" + ULTRA_HDR_VERSION_1 + "<");

                            if (hasValidVersion) {
                                Log.d(TAG, "JPEG: Gainmap detected via APP1 binary scan"
                                        + " for file: " + file.getName());
                                return true;
                            } else {
                                Log.d(TAG, "JPEG: Found Adobe namespace in APP1, "
                                            + "but missing valid Version.");
                            }
                        }
                    } else {
                        skipFully(inputStream, dataSize);
                    }
                }
            }
        }
        Log.d(TAG, "No Gainmap found for the JPEG image.");
        return false;
    }

    private static boolean hasPngGainmap(@NonNull File file) throws IOException {
        try (InputStream inputStream = new BufferedInputStream(new FileInputStream(file))) {
            byte[] signature = new byte[8];
            readFully(inputStream, signature);
            if (!Arrays.equals(signature, PNG_SIGNATURE)) {
                Log.d(TAG, "Invalid PNG file signature.");
                return false;
            }

            byte[] chunkHeader = new byte[8];
            while (true) {
                try {
                    readFully(inputStream, chunkHeader);
                } catch (EOFException e) {
                    break;
                }

                long chunkDataLength = convertBytesToLong(chunkHeader, 0);
                if (chunkDataLength > MAX_PNG_CHUNK_LENGTH) {
                    throw new IOException("PNG chunk size too big: " + chunkDataLength);
                }

                int chunkType = convertBytesToInt(chunkHeader, 4);

                if (chunkType == CHUNK_TYPE_GMAP) {
                    byte[] payload = new byte[(int) chunkDataLength];
                    readFully(inputStream, payload);

                    byte[] crcBuffer = new byte[4];
                    readFully(inputStream, crcBuffer);
                    long fileCrc = convertBytesToLong(crcBuffer, 0);

                    // Verify CRC using existing chunkHeader buffer for efficiency
                    CRC32 crc32 = new CRC32();
                    crc32.update(chunkHeader, 4, 4);
                    crc32.update(payload);

                    boolean isValid = crc32.getValue() == fileCrc;
                    if (isValid) {
                        Log.d(TAG, "PNG: Gainmap detected via 'gMAP' chunk"
                                + " for file: " + file.getName());
                    } else {
                        Log.e(TAG, "PNG: Found 'gMAP' chunk, but CRC validation failed.");
                    }
                    return isValid;

                } else if (chunkType == CHUNK_TYPE_IEND) {
                    Log.d(TAG, "PNG: Reached IEND chunk. No Gainmap found.");
                    break;
                }
                skipFully(inputStream, chunkDataLength + 4);
            }
        }
        return false;
    }

    private static boolean hasHeifGainmap(@NonNull File file) throws IOException {
        try (RandomAccessFile fileReader = new RandomAccessFile(file, "r")) {
            if (!isHeicMajorBrand(fileReader)) {
                Log.d(TAG, "Not a valid HEIC/HEIF/AVIF major brand.");
                return false;
            }

            // Find 'tmap' item ID
            int toneMapItemId = getHeifItemIdByType(fileReader, BOX_TYPE_TMAP);
            if (toneMapItemId == MISSING_IDENTIFIERS) {
                Log.d(TAG, "HEIF: No 'tmap' item found in 'iinf' box.");
                return false;
            }

            // Locate the physical data
            Optional<long[]> physicalLocation = getHeifItemOffsetAndLength(fileReader,
                    toneMapItemId);
            if (physicalLocation.isEmpty()) {
                Log.w(TAG, "HEIF: Found 'tmap' ID (" + toneMapItemId + ") but missing physical "
                        + "location in 'iloc'.");
                return false;
            }

            long[] location = physicalLocation.get();
            long tmapLength = location[1];
            if (tmapLength > Integer.MAX_VALUE) {
                Log.w(TAG, "tmapLength is > Integer.MAX_VALUE");
                return false;
            }

            if (tmapLength < 2) {
                // GainmapMetadata starts at the second byte of the 'tmap' item.
                return false;
            }

            // Verify Version 0 bytes
            fileReader.seek(location[0]);
            int toneMapVersion = fileReader.readByte() & 0xFF;
            if (toneMapVersion != 0) {
                Log.w(TAG, "HEIF: Unsupported tmap version: " + toneMapVersion);
                return false;
            }

            int gainMapMetadataVersion = fileReader.readByte() & 0xFF;
            if (gainMapMetadataVersion != 0) {
                Log.w(TAG, "HEIF: Unsupported GainmapMetadata version: " + gainMapMetadataVersion);
                return false;
            }

            Log.d(TAG, "HEIF/HEIC Gainmap detected via 'tmap' box"
                    + " for file: " + file.getName());
            return true;
        }
    }

    private static boolean isHeicMajorBrand(RandomAccessFile reader) throws IOException {
        try {
            long ftypOffset = findHeifBox(reader, BOX_TYPE_FTYP, 0);
            if (ftypOffset == -1) {
                return false;
            }

            reader.seek(ftypOffset + 8);
            byte[] brandBuffer = new byte[4];
            reader.readFully(brandBuffer);
            String majorBrand = new String(brandBuffer, StandardCharsets.UTF_8);

            return BRAND_HEIC.equals(majorBrand) || BRAND_HEIF.equals(majorBrand)
                    || BRAND_AVIF.equals(majorBrand);
        } catch (IOException e) {
            Log.v(TAG, "isHeicMajorBrand - file not valid HEIC, returning false", e);
            return false;
        }
    }

    private static int getHeifItemIdByType(RandomAccessFile reader, int targetType)
            throws IOException {
        long metaOffset = findHeifBox(reader, BOX_TYPE_META, 0);
        if (metaOffset == -1) {
            return MISSING_IDENTIFIERS;
        }

        long iinfOffset = findHeifBox(reader, BOX_TYPE_IINF, metaOffset + BOX_HEADER_OFFSET_META);
        if (iinfOffset == -1) {
            return MISSING_IDENTIFIERS;
        }
        reader.seek(iinfOffset + 8);
        int iinfVersion = reader.readByte() & 0xFF;
        reader.skipBytes(3); // flags

        // Version 0 uses 16-bit count; Version 1 uses 32-bit count
        int entryCount = (iinfVersion == 0) ? (reader.readShort() & 0xFFFF) : reader.readInt();

        long currentSearchPos = reader.getFilePointer();
        for (int i = 0; i < entryCount; i++) {
            long entryOffset = findHeifBox(reader, BOX_TYPE_INFE, currentSearchPos);
            if (entryOffset == -1) {
                break;
            }

            reader.seek(entryOffset + 8);
            int boxVersion = reader.readByte() & 0xFF;
            reader.skipBytes(3);
            int itemId = (boxVersion <= 2) ? (reader.readShort() & 0xFFFF) : reader.readInt();
            reader.skipBytes(2);

            byte[] typeBuffer = new byte[4];
            reader.readFully(typeBuffer);
            if (ByteBuffer.wrap(typeBuffer).getInt() == targetType) {
                return itemId;
            }

            // Advance sequential search to end of current entry
            reader.seek(entryOffset);
            long size = reader.readInt() & 0xFFFFFFFFL;
            if (size == 1) {
                reader.skipBytes(4);
                size = reader.readLong();
            }
            currentSearchPos = entryOffset + size;
        }
        return MISSING_IDENTIFIERS;
    }

    private static Optional<long[]> getHeifItemOffsetAndLength(RandomAccessFile reader, int itemId)
            throws IOException {
        long metaOffset = findHeifBox(reader, BOX_TYPE_META, 0);
        if (metaOffset == -1) {
            return Optional.empty();
        }

        long ilocOffset = findHeifBox(reader, BOX_TYPE_ILOC, metaOffset + BOX_HEADER_OFFSET_META);
        if (ilocOffset == -1) {
            return Optional.empty();
        }

        reader.seek(ilocOffset + 8);
        int boxVersion = reader.readByte() & 0xFF;
        reader.skipBytes(3);
        int fieldSizes = reader.readByte() & 0xFF;
        int offsetSize = (fieldSizes >> 4) & 0x0F;
        int lengthSize = fieldSizes & 0x0F;
        int baseOffsetField = reader.readByte() & 0xFF;
        int baseOffsetSize = (baseOffsetField >> 4) & 0x0F;
        int indexSize = (boxVersion == 1 || boxVersion == 2) ? (baseOffsetField & 0x0F) : 0;

        int itemCount = (boxVersion < 2) ? (reader.readShort() & 0xFFFF) : reader.readInt();

        for (int i = 0; i < itemCount; i++) {
            int currentItemId = (boxVersion < 2) ? (reader.readShort() & 0xFFFF) : reader.readInt();
            int constructionMethod = 0;
            if (boxVersion >= 1) {
                constructionMethod = reader.readShort() & 0x000F;
            }

            reader.skipBytes(2);
            long baseOffset = readVariableSize(reader, baseOffsetSize);
            int extentCount = reader.readShort() & 0xFFFF;
            for (int j = 0; j < extentCount; j++) {
                if (indexSize > 0) {
                    readVariableSize(reader, indexSize);
                }
                long extentOffset = readVariableSize(reader, offsetSize);
                long extentLength = readVariableSize(reader, lengthSize);

                if (currentItemId == itemId && j == 0) {
                    long absoluteOffset;

                    if (constructionMethod == 0) {
                        absoluteOffset = baseOffset + extentOffset;
                    } else if (constructionMethod == 1) {
                        // Data is inside the 'idat' box payload
                        long idatOffset = findHeifBox(reader, BOX_TYPE_IDAT, metaOffset
                                + BOX_HEADER_OFFSET_META);
                        if (idatOffset == -1) {
                            Log.w(TAG, "Item uses constructionMethod=1 but 'idat' box not found.");
                            return Optional.empty();
                        }
                        reader.seek(idatOffset);
                        long idatSize = reader.readInt() & 0xFFFFFFFFL;
                        int idatHeaderSize = (idatSize == 1) ? 16 : 8;

                        absoluteOffset = idatOffset + idatHeaderSize + extentOffset;
                    } else {
                        Log.w(TAG, "Unsupported constructionMethod: " + constructionMethod);
                        return Optional.empty();
                    }

                    return Optional.of(new long[] {absoluteOffset, extentLength});
                }
            }
        }
        return Optional.empty();
    }

    private static long findHeifBox(RandomAccessFile reader, int targetType, long startOffset)
            throws IOException {
        reader.seek(startOffset);
        while (reader.getFilePointer() < reader.length()) {
            long pos = reader.getFilePointer();
            long boxSize = reader.readInt() & 0xFFFFFFFFL;
            int boxType = reader.readInt();
            if (boxType == targetType) {
                return pos;
            }

            if (boxSize == 1) { // 64-bit size
                boxSize = reader.readLong();
                reader.seek(pos + boxSize);
            } else if (boxSize == 0) {
                break; // Extends to end of file
            } else {
                reader.seek(pos + boxSize);
            }
        }
        return -1;
    }

    private static long readVariableSize(RandomAccessFile reader, int fieldSize)
            throws IOException {
        if (fieldSize == 4) {
            return reader.readInt() & 0xFFFFFFFFL;
        }
        if (fieldSize == 8) {
            return reader.readLong();
        }
        if (fieldSize == 2) {
            return reader.readShort() & 0xFFFF;
        }
        return 0;
    }

    private static long convertBytesToLong(byte[] buffer, int offset) {
        return ((buffer[offset] & 0xFFL) << 24)
                | ((buffer[offset + 1] & 0xFFL) << 16)
                | ((buffer[offset + 2] & 0xFFL) << 8)
                | (buffer[offset + 3] & 0xFFL);
    }

    private static int convertBytesToInt(byte[] buffer, int offset) {
        return ((buffer[offset] & 0xFF) << 24)
                | ((buffer[offset + 1] & 0xFF) << 16)
                | ((buffer[offset + 2] & 0xFF) << 8)
                | (buffer[offset + 3] & 0xFF);
    }

    private static boolean hasLengthField(int segmentMarker) {
        return switch (segmentMarker) {
            case MARKER_SOI, 0xD9, 0x01,
                 0xD0, 0xD1, 0xD2, 0xD3,
                 0xD4, 0xD5, 0xD6, 0xD7 -> false;
            default -> true;
        };
    }

    private static void readFully(InputStream is, byte[] b) throws IOException {
        int offset = 0;
        while (offset < b.length) {
            int readCount = is.read(b, offset, b.length - offset);
            if (readCount == -1) {
                throw new EOFException();
            }
            offset += readCount;
        }
    }

    private static void skipFully(InputStream is, long bytesToSkip) throws IOException {
        while (bytesToSkip > 0) {
            long actualSkipped = is.skip(bytesToSkip);
            if (actualSkipped <= 0) {
                if (is.read() == -1) {
                    throw new EOFException();
                }
                bytesToSkip--;
            } else {
                bytesToSkip -= actualSkipped;
            }
        }
    }
}
