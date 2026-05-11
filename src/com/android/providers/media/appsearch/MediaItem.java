/*
 * Copyright (C) 2025 The Android Open Source Project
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

package com.android.providers.media.appsearch;

import static android.provider.MediaStore.Files.FileColumns.MEDIA_TYPE_NONE;

import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_ANCHORS;
import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_ANCHORS_DATE_TAKEN;
import static com.android.providers.media.localsearch.ProcessingConstants.SAFETY_ANCHOR_VOLUME;

import androidx.annotation.NonNull;
import androidx.appsearch.app.EmbeddingVector;
import androidx.appsearch.app.GenericDocument;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

public class MediaItem {
    public static final String SCHEMA_TYPE = "MediaItem";
    public static final String PROPERTY_ID = "id";
    public static final String PROPERTY_NAMESPACE = "namespace";
    public static final String PROPERTY_FILE_ID = "fileId";
    public static final String PROPERTY_DATE_TAKEN = "dateTaken";
    public static final String PROPERTY_MEDIA_TYPE = "mediaType";
    public static final String PROPERTY_METADATA_EXTRACTED = "metadataExtracted";
    public static final String PROPERTY_LOCATION_EXTRACTED = "locationExtracted";
    public static final String PROPERTY_LABELS_EXTRACTED = "labelsExtracted";
    public static final String PROPERTY_MEDIA_DESCRIPTION = "mediaDescription";
    public static final String PROPERTY_DIRTY = "dirty";
    public static final String PROPERTY_EMBEDDINGS = "embeddings";
    public static final String PROPERTY_VOLUME_NAME = "volumeName";

    /**
     * The namespace of the document. This is required for AppSearch documents.
     */
    final String namespace;

    /**
     * The unique identifier for the document.
     */
    final String id;

    /**
     * The file id corresponding to media item present in files table.
     */
    final long fileId;

    /**
     * The date taken of the media item.
     */
    Long dateTaken;

    /**
     * The media type of the media item.
     */
    Long mediaType;

    /**
     * Metadata labels extracted from file metadata.
     * This includes file name, directory names, and file extension (e.g., "pdf") etc.
     */
    String metadataExtracted;

    /**
     * Location labels corresponding to the file.
     * This includes country name, locality name, country code etc.
     */
    String locationExtracted;

    /**
     * These are machine-generated labels (e.g., "water", "dog", "pet").
     */
    String labelsExtracted;

    /**
     * Machine generated image description. This is NOT indexed.
     */
    String mediaDescription;

    /**
     * Whether the media item is dirty.
     * This value is stored as long values (0L/1L) in appsearch.
     */
    Boolean dirty;

    /**
     * The volume to which the media item belongs to.
     */
    String volumeName;

    /**
     * These are machine-generated embeddings. They are used for semantic search.
     */
    List<EmbeddingVector> embeddings;

    /**
     * Constructs a new {@code MediaItem}.
     *
     * @throws IllegalArgumentException if {@code fileId} or {@code dateTaken} are invalid values
     *                                  (less than or equal to 0).
     */
    public MediaItem(long fileId, long mediaType, long dateTaken, @NonNull String volumeName) {
        this.fileId = fileId;
        this.id = String.valueOf(fileId);
        this.namespace = AppSearchDbManager.NAMESPACE;
        this.mediaType = mediaType;
        this.dateTaken = dateTaken;
        this.volumeName = volumeName;
        this.dirty = false;
    }

    public MediaItem(long fileId) {
        this.fileId = fileId;
        this.id = String.valueOf(fileId);
        this.namespace = AppSearchDbManager.NAMESPACE;
    }

    public MediaItem(@NonNull GenericDocument doc) {
        this.fileId = doc.getPropertyLong(MediaItem.PROPERTY_FILE_ID);
        this.id = doc.getId();
        this.namespace = doc.getNamespace();
        this.mediaType = doc.getPropertyLong(MediaItem.PROPERTY_MEDIA_TYPE);
        this.dateTaken = doc.getPropertyLong(MediaItem.PROPERTY_DATE_TAKEN);
        this.volumeName = doc.getPropertyString(MediaItem.PROPERTY_VOLUME_NAME);
        this.metadataExtracted = doc.getPropertyString(MediaItem.PROPERTY_METADATA_EXTRACTED);
        this.locationExtracted = doc.getPropertyString(MediaItem.PROPERTY_LOCATION_EXTRACTED);
        this.labelsExtracted = doc.getPropertyString(MediaItem.PROPERTY_LABELS_EXTRACTED);
        this.mediaDescription = doc.getPropertyString(MediaItem.PROPERTY_MEDIA_DESCRIPTION);
        this.dirty = doc.getPropertyLong(MediaItem.PROPERTY_DIRTY) == 1L;

        EmbeddingVector[] embeddings = doc.getPropertyEmbeddingArray(MediaItem.PROPERTY_EMBEDDINGS);
        if (embeddings != null) {
            this.embeddings = Arrays.asList(embeddings);
        }
    }

    public String getNamespace() {
        return namespace;
    }

    public String getId() {
        return id;
    }

    public long getFileId() {
        return fileId;
    }

    public Long getDateTaken() {
        return dateTaken;
    }

    public Long getMediaType() {
        return mediaType;
    }

    public String getMetadataExtracted() {
        return metadataExtracted;
    }

    public void setMetadataExtracted(String metadataExtracted) {
        this.metadataExtracted = metadataExtracted;
    }

    public String getLocationExtracted() {
        return locationExtracted;
    }

    public void setLocationExtracted(String locationExtracted) {
        this.locationExtracted = locationExtracted;
    }

    public String getLabelsExtracted() {
        return labelsExtracted;
    }

    public void setLabelsExtracted(String labelsExtracted) {
        this.labelsExtracted = labelsExtracted;
    }

    public String getMediaDescription() {
        return mediaDescription;
    }

    public void setMediaDescription(String mediaDescription) {
        this.mediaDescription = mediaDescription;
    }

    public Boolean isDirty() {
        return dirty;
    }

    public void setDirty(Boolean dirty) {
        this.dirty = dirty;
    }

    public String getVolumeName() {
        return volumeName;
    }

    public List<EmbeddingVector> getEmbeddings() {
        return embeddings;
    }

    public void setEmbeddings(List<EmbeddingVector> embeddings) {
        this.embeddings = embeddings;
    }


    /**
     * Adds embedding vectors to the media item.
     *
     * @param embeddingVectors The embedding vectors to add.
     */
    public void addEmbeddings(EmbeddingVector... embeddingVectors) {
        if (this.embeddings == null) {
            this.embeddings = new ArrayList<>();
        }
        embeddings.addAll(Arrays.asList(embeddingVectors));
    }

    @Override
    public String toString() {
        return "MediaItem{"
                + "namespace='" + namespace + '\''
                + ", id='" + id + '\''
                + ", fileId=" + fileId
                + ", dateTaken=" + dateTaken
                + ", mediaType=" + mediaType
                + ", metadataExtracted='" + metadataExtracted + '\''
                + ", locationExtracted='" + locationExtracted + '\''
                + ", labelsExtracted='" + labelsExtracted + '\''
                + ", mediaDescription='" + mediaDescription + '\''
                + ", dirty=" + dirty
                + ", volumeName='" + volumeName + '\''
                + ", embeddings=" + embeddings
                + '}';
    }

    /**
     * Converts this {@link MediaItem} object into a {@link GenericDocument}.
     *
     * @return The {@link GenericDocument} representation of this media item.
     */
    public GenericDocument toGenericDocument() {
        validateMediaItem();

        GenericDocument.Builder<?> builder =
                new GenericDocument.Builder<>(namespace, id, SCHEMA_TYPE)
                        .setPropertyLong(PROPERTY_FILE_ID, fileId)
                        .setPropertyLong(PROPERTY_DATE_TAKEN, dateTaken)
                        .setPropertyLong(PROPERTY_MEDIA_TYPE, mediaType)
                        .setPropertyLong(PROPERTY_DIRTY, dirty ? 1L : 0L)
                        .setPropertyString(PROPERTY_VOLUME_NAME, volumeName);

        if (metadataExtracted != null) {
            builder.setPropertyString(PROPERTY_METADATA_EXTRACTED, metadataExtracted);
        }
        if (locationExtracted != null) {
            builder.setPropertyString(PROPERTY_LOCATION_EXTRACTED, locationExtracted);
        }
        if (labelsExtracted != null) {
            builder.setPropertyString(PROPERTY_LABELS_EXTRACTED, labelsExtracted);
        }
        if (mediaDescription != null) {
            builder.setPropertyString(PROPERTY_MEDIA_DESCRIPTION, mediaDescription);
        }
        if (embeddings != null && !embeddings.isEmpty()) {
            builder.setPropertyEmbedding(PROPERTY_EMBEDDINGS,
                    embeddings.toArray(new EmbeddingVector[0]));
        }

        return builder.build();
    }

    private void validateMediaItem() {
        if (isSafetyAnchorItem()) {
            return;
        }

        List<String> invalidFields = new ArrayList<>();

        if (this.fileId <= 0) {
            invalidFields.add("fileId (must be > 0)");
        }
        if (this.dateTaken == null || this.dateTaken <= 0) {
            invalidFields.add("dateTaken (must be > 0)");
        }
        if (this.mediaType == null) {
            invalidFields.add("mediaType (cannot be null)");
        }
        if (this.volumeName == null) {
            invalidFields.add("volumeName (cannot be null)");
        }
        if (this.id == null) {
            invalidFields.add("id (cannot be null)");
        }
        if (this.namespace == null) {
            invalidFields.add("namespace (cannot be null)");
        }
        if (this.dirty == null) {
            invalidFields.add("dirty (cannot be null)");
        }

        if (!invalidFields.isEmpty()) {
            throw new IllegalArgumentException("Invalid MediaItem found. Issues: " + invalidFields);
        }
    }

    private boolean isSafetyAnchorItem() {
        return SAFETY_ANCHORS.containsKey(this.fileId) && this.mediaType == MEDIA_TYPE_NONE
                && this.dateTaken == SAFETY_ANCHORS_DATE_TAKEN
                && SAFETY_ANCHOR_VOLUME.equals(this.volumeName);
    }

    public void updateMediaItemFields(MediaItem itemToUpdate) {
        if (itemToUpdate.getMetadataExtracted() != null) {
            this.metadataExtracted = itemToUpdate.getMetadataExtracted();
        }
        if (itemToUpdate.getLocationExtracted() != null) {
            this.locationExtracted = itemToUpdate.getLocationExtracted();
        }
        if (itemToUpdate.getLabelsExtracted() != null) {
            this.labelsExtracted = itemToUpdate.getLabelsExtracted();
        }
        if (itemToUpdate.getMediaDescription() != null) {
            this.mediaDescription = itemToUpdate.getMediaDescription();
        }
        if (itemToUpdate.isDirty() != null) {
            this.dirty = itemToUpdate.isDirty();
        }
        if (itemToUpdate.getEmbeddings() != null) {
            this.embeddings = itemToUpdate.getEmbeddings();
        }
    }
}
