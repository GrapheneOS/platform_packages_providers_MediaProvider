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

package com.android.photopicker.data.model

import android.net.Uri
import android.widget.photopicker.PhotoPickerSelectionParams
import androidx.test.platform.app.InstrumentationRegistry
import com.android.photopicker.R
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerFlags
import com.android.photopicker.util.LocalizationHelper
import com.google.common.truth.Truth.assertThat
import java.time.Duration
import java.util.Locale
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.junit.runners.JUnit4

@RunWith(JUnit4::class)
class SelectionDisabledReasonTest {

    companion object {
        private val DURATION_60S = Duration.ofSeconds(60)
        private val DURATION_10S = Duration.ofSeconds(10)
        private const val RESOLUTION_1000PX = 1000L
        private const val RESOLUTION_100PX = 100L
        private const val SIZE_512KB = 512 * 1024L
        private const val SIZE_5MB = 5 * 1024 * 1024L
        private const val SIZE_2GB = 2 * 1024 * 1024 * 1024L
        private const val SIZE_0_001KB = 2L
        private const val SIZE_3_999KB = (3.999 * 1024).toLong()
        private val DURATION_5_001S = Duration.ofNanos(5_001_000_000L)
        private val DURATION_5_556S = Duration.ofNanos(5_556_000_000L)
    }

    private val localizationHelper = LocalizationHelper(Locale.US)
    private val appName = "Test App"
    private val testableContext = InstrumentationRegistry.getInstrumentation().context
    private val resources = testableContext.resources

    @Test
    fun testPriorityOfMimeTypeNotAllowed() {
        val allowedMimeType = "image/png"
        val selectionParams =
            PhotoPickerSelectionParams.Builder()
                .setMaxMediaItemSizeInBytes(SIZE_512KB) // item size is 1MB
                .setMimeTypes(listOf(allowedMimeType)) // only png is allowed
                .build()

        // item size 1MB (exceeds 512KB) AND mimeType image/jpeg (not allowed)
        val image =
            Media.Image(
                mediaId = "image_id",
                pickerId = 123456789L,
                authority = "authority",
                userId = 1,
                mediaSource = MediaSource.LOCAL,
                mediaUri = Uri.EMPTY,
                glideLoadableUri = Uri.EMPTY,
                dateTakenMillisLong = 987654321L,
                sizeInBytes = SIZE_512KB * 2,
                mimeType = "image/jpeg",
                standardMimeTypeExtension = 1,
                width = 100,
                height = 100,
                selectionParams = selectionParams,
            )

        assertThat(image.disabledReason).isEqualTo(SelectionDisabledReason.MIME_TYPE_NOT_ALLOWED)
    }

    @Test
    fun testExceedsMaxDuration() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxVideoDuration(DURATION_60S).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_DURATION

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_video_duration_error,
                appName,
                localizationHelper.getLocalizedCount(DURATION_60S.toSeconds()),
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testFallsBelowMinDuration() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMinVideoDuration(DURATION_10S).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.FALLS_BELOW_MIN_DURATION

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_min_video_duration_error,
                appName,
                localizationHelper.getLocalizedCount(DURATION_10S.toSeconds()),
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testMaxDurationFloorsToNearestSecond() {
        val duration = DURATION_5_556S
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxVideoDuration(duration).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_DURATION

        // 5.556 should be floored to 5
        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_video_duration_error,
                appName,
                "5",
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testMinDurationCeilsToNearestSecond() {
        val duration = DURATION_5_001S
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMinVideoDuration(duration).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.FALLS_BELOW_MIN_DURATION

        // 5.001 should be ceiled to 6
        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_min_video_duration_error,
                appName,
                "6",
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testExceedsMaxResolution() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder()
                .setMaxMediaItemResolutionInPixels(RESOLUTION_1000PX)
                .build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_RESOLUTION

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_resolution_error,
                appName,
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testFallsBelowMinResolution() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder()
                .setMinMediaItemResolutionInPixels(RESOLUTION_100PX)
                .build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.FALLS_BELOW_MIN_RESOLUTION

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_min_media_item_resolution_error,
                appName,
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testMimeTypeNotAllowed() {
        val selectionParams = PhotoPickerSelectionParams.Builder().build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.MIME_TYPE_NOT_ALLOWED

        val expectedMessage =
            resources.getString(R.string.photopicker_selection_unsupported_mime_type_error, appName)

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testExceedsMaxSizeKb() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(SIZE_512KB).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_SIZE

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_size_error_kb,
                appName,
                localizationHelper.getLocalizedCount(512.0),
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testExceedsMaxSizeMb() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(SIZE_5MB).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_SIZE

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_size_error_mb,
                appName,
                localizationHelper.getLocalizedCount(5.0),
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testExceedsMaxSizeGb() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(SIZE_2GB).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_SIZE

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_size_error_gb,
                appName,
                localizationHelper.getLocalizedCount(2.0),
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testSizeWithThreeDecimalPlacesWhenFirstTwoAreZero() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(SIZE_0_001KB).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_SIZE

        // This is expected to be "4.001"
        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_size_error_kb,
                appName,
                "0.001",
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testSizeWithThreeDecimalPlacesWhenFirstTwoAreNotZeroFloorsToTwoDecimalPlace() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(SIZE_3_999KB).build()
        val config = createConfig(selectionParams, appName)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_SIZE

        // 3.999 should be rounded to 3.99 (limited to 2 decimal places)
        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_size_error_kb,
                appName,
                "3.99",
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testFallbackAppName() {
        val selectionParams = PhotoPickerSelectionParams.Builder().build()
        val config = createConfig(selectionParams, null)
        val reason = SelectionDisabledReason.MIME_TYPE_NOT_ALLOWED

        val genericAppName =
            resources.getString(R.string.photopicker_selection_param_generic_app_label)
        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_unsupported_mime_type_error,
                genericAppName,
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testNullSelectionParamsThrows() {
        val config = createConfig(null, appName)
        val reason = SelectionDisabledReason.MIME_TYPE_NOT_ALLOWED

        assertThrows(IllegalStateException::class.java) {
            reason.getDisabledMessage(config, localizationHelper, resources)
        }
    }

    @Test
    fun testSelectionBatchSizeLimitExceededKb() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxSelectionBatchSizeInBytes(SIZE_512KB).build()
        val config = createConfig(selectionParams, appName)

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_selection_batch_size_error_kb,
                appName,
                localizationHelper.getLocalizedCount(512.0),
            )

        val message =
            SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                config,
                localizationHelper,
                resources,
            )

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testSelectionBatchSizeLimitExceededMb() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxSelectionBatchSizeInBytes(SIZE_5MB).build()
        val config = createConfig(selectionParams, appName)

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_selection_batch_size_error_mb,
                appName,
                localizationHelper.getLocalizedCount(5.0),
            )

        val message =
            SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                config,
                localizationHelper,
                resources,
            )

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testSelectionBatchSizeLimitExceededGb() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxSelectionBatchSizeInBytes(SIZE_2GB).build()
        val config = createConfig(selectionParams, appName)

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_selection_batch_size_error_gb,
                appName,
                localizationHelper.getLocalizedCount(2.0),
            )

        val message =
            SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                config,
                localizationHelper,
                resources,
            )

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testNoSelectionBatchSizeLimitReturnsNull() {
        val selectionParams = PhotoPickerSelectionParams.Builder().build()
        val config = createConfig(selectionParams, appName)

        val message =
            SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                config,
                localizationHelper,
                resources,
            )

        assertThat(message).isNull()
    }

    @Test
    fun testSelectionBatchSizeMessageReturnsNullForNullSelectionParams() {
        val config = createConfig(null, appName)

        val message =
            SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                config,
                localizationHelper,
                resources,
            )

        assertThat(message).isNull()
    }

    @Test
    fun testMimeTypeNotAllowed_withAppIcon() {
        val selectionParams = PhotoPickerSelectionParams.Builder().build()
        val config = createConfig(selectionParams, appName, enableFollowUps = true)
        val reason = SelectionDisabledReason.MIME_TYPE_NOT_ALLOWED

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_unsupported_mime_type_error_with_app_icon
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testExceedsMaxSizeMb_withAppIcon() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxMediaItemSizeInBytes(SIZE_5MB).build()
        val config = createConfig(selectionParams, appName, enableFollowUps = true)
        val reason = SelectionDisabledReason.EXCEEDS_MAX_SIZE

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_media_item_size_error_mb_with_app_icon,
                localizationHelper.getLocalizedCount(5.0),
            )

        val message = reason.getDisabledMessage(config, localizationHelper, resources)

        assertThat(message).isEqualTo(expectedMessage)
    }

    @Test
    fun testSelectionBatchSizeLimitExceededMb_withAppIcon() {
        val selectionParams =
            PhotoPickerSelectionParams.Builder().setMaxSelectionBatchSizeInBytes(SIZE_5MB).build()
        val config = createConfig(selectionParams, appName, enableFollowUps = true)

        val expectedMessage =
            resources.getString(
                R.string.photopicker_selection_max_selection_batch_size_error_mb_with_app_icon,
                localizationHelper.getLocalizedCount(5.0),
            )

        val message =
            SelectionDisabledReason.getSelectionBatchSizeLimitExceededMessage(
                config,
                localizationHelper,
                resources,
            )

        assertThat(message).isEqualTo(expectedMessage)
    }

    private fun createConfig(
        selectionParams: PhotoPickerSelectionParams?,
        label: String?,
        enableFollowUps: Boolean = false,
    ): PhotopickerConfiguration {
        return PhotopickerConfiguration(
            action = "",
            sessionId = 0,
            selectionParams = selectionParams,
            callingPackageLabel = label,
            flags = PhotopickerFlags(ENABLE_SELECTION_PARAMS_FOLLOW_UPS = enableFollowUps),
        )
    }
}
