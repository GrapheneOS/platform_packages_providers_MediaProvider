/*
 * Copyright 2024 The Android Open Source Project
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

package com.android.photopicker.core.configuration

import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ResolveInfo
import android.media.ApplicationMediaCapabilities
import android.net.Uri
import android.os.Build
import android.os.SystemProperties
import android.os.UserHandle
import android.provider.MediaStore
import android.util.Log
import android.widget.photopicker.EmbeddedPhotoPickerUiCustomizationParams
import android.widget.photopicker.PhotoPickerSelectionParams
import android.widget.photopicker.PhotoPickerUiCustomizationParams
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import com.android.photopicker.core.navigation.PhotopickerDestinations
import com.android.photopicker.data.model.AspectRatio
import com.android.photopicker.features.highlightmediaresults.model.HighlightQuery
import com.android.photopicker.features.highlightmediaresults.model.HighlightQueryResultsParams
import com.android.photopicker.features.highlightmediaresults.model.QueryResultsHighlightType

/** Check system properties to determine if the device is considered debuggable */
private val buildIsDebuggable = SystemProperties.getInt("ro.debuggable", 0) == 1

/** The default selection maximum size if not set by the caller */
const val DEFAULT_SELECTION_LIMIT = 1

/** The default highlight media info param values in case the app doesn't set anything. */
val DEFAULT_HIGHLIGHT_QUERY_RESULTS_PARAMS =
    HighlightQueryResultsParams(
        queryResultsHighlightType = QueryResultsHighlightType.UNSET_HIGHLIGHT_TYPE,
        // nothing to highlight
        queryResultsHighlightQuery = HighlightQuery.Search(searchQuery = ""),
    )

/** Enum that describes the current runtime environment of the Photopicker. */
enum class PhotopickerRuntimeEnv {
    // Runs as a normal activity for Phones, tablets, etc with UI in a BottomSheet.
    ACTIVITY,

    // Still runs as a normal activity, this is meant for desktop capable devices where the
    // UI does not include the bottom sheet but is instead a floating window.
    DESKTOP,

    // Photopicker is being embedded inside of another app via remote-rendering.
    EMBEDDED,
}

/**
 * Data object that represents a possible configuration state of the Photopicker.
 *
 * @property runtimeEnv The current Photopicker runtime environment, this should never be changed
 *   during configuration updates.
 * @property action the [Intent#getAction] that Photopicker is currently serving.
 * @property callingPackage the package name of the caller
 * @property callingPackageUid the uid of the caller
 * @property callingPackageLabel the display label of the caller that can be shown to the user
 * @property callingPackageMediaCapabilities the value of [MediaStore.EXTRA_MEDIA_CAPABILITIES]. If
 *   set, represents the [ApplicationMediaCapabilities] of the calling package.
 * @property accentColor the accent color (if valid) from
 *   [MediaStore.EXTRA_PICK_IMAGES_ACCENT_COLOR]
 * @property mimeTypes the mimetypes to filter all media requests with for the current session.
 * @property pickImagesInOrder whether to show check marks as ordered number values for selected
 *   media.
 * @property selectionLimit the value of [MediaStore.EXTRA_PICK_IMAGES_MAX] with a default value of
 *   [DEFAULT_SELECTION_LIMIT], and max value of [MediaStore.getPickImagesMaxLimit()] if it was not
 *   set or set to too large a limit.
 * @property startDestination the start destination that should be consider the "home" view the user
 *   is shown for the session.
 * @property preSelectedUris an [ArrayList] of the [Uri]s of the items selected by the user in the
 *   previous photopicker sessions launched via the same calling app.
 * @property highlightQueryResultsParams a [HighlightQueryResultsParams] object from
 *   [MediaStore.EXTRA_PICK_IMAGES_HIGHLIGHT_QUERY_RESULTS] with default value signalling no media
 *   results are to be highlighted by the app.
 * @property embeddedPickerLaunchedInExpandedState if the embedded photopicker has to be launched in
 *   an expanded state.
 * @property locationMetadataAccessRequested whether access to location metadata has been requested
 *   for the current session, received as an intent extra from
 *   [MediaStore.EXTRA_PICK_IMAGES_REQUEST_LOCATION_METADATA_ACCESS]
 * @property selectionParams a [PhotoPickerSelectionParams] object from
 *   [MediaStore.EXTRA_PICK_IMAGES_SELECTION_PARAMS] with default value of null.
 * @property uiCustomizationParams a [PhotoPickerUiCustomizationParams] object from
 *   [MediaStore.EXTRA_PICK_IMAGES_UI_CUSTOMIZATION_PARAMS] with default value of null.
 * @property embeddedCollapsedModeScrollingEnabled whether the embedded photopicker allows scrolling
 *   when in a collapsed state.
 * @property embeddedUiCustomizationParams a [EmbeddedPhotoPickerUiCustomizationParams] object from
 *   [android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo] set by calling app for embedded
 *   photopicker with default value of null.
 * @property deviceIsDebuggable if the device is running a build which has [ro.debuggable == 1]
 * @property flags a snapshot of the relevant flags in [DeviceConfig]. These are not live values.
 * @property sessionId identifies the current photopicker session
 * @property intent the [Intent] that Photopicker was launched with. This property is private to
 *   restrict access outside of this class.
 */
data class PhotopickerConfiguration(
    val runtimeEnv: PhotopickerRuntimeEnv = PhotopickerRuntimeEnv.ACTIVITY,
    val action: String,
    val callingPackage: String? = null,
    val callingPackageUid: Int? = null,
    val callingPackageLabel: String? = null,
    val callingPackageMediaCapabilities: ApplicationMediaCapabilities? = null,
    val accentColor: Long? = null,
    val mimeTypes: ArrayList<String> = arrayListOf("image/*", "video/*"),
    val pickImagesInOrder: Boolean = false,
    val selectionLimit: Int = DEFAULT_SELECTION_LIMIT,
    val startDestination: PhotopickerDestinations = PhotopickerDestinations.DEFAULT,
    val preSelectedUris: ArrayList<Uri>? = null,
    val highlightQueryResultsParams: HighlightQueryResultsParams =
        DEFAULT_HIGHLIGHT_QUERY_RESULTS_PARAMS,
    val embeddedPickerLaunchedInExpandedState: Boolean = false,
    val locationMetadataAccessRequested: Boolean = false,
    val selectionParams: PhotoPickerSelectionParams? = null,
    val uiCustomizationParams: PhotoPickerUiCustomizationParams? = null,
    val embeddedCollapsedModeScrollingEnabled: Boolean = false,
    val embeddedUiCustomizationParams: EmbeddedPhotoPickerUiCustomizationParams? = null,
    val deviceIsDebuggable: Boolean = buildIsDebuggable,
    val flags: PhotopickerFlags = PhotopickerFlags(),
    val sessionId: Int,
    private val intent: Intent? = null,
) {

    /**
     * Use the internal Intent to see if the Intent can be resolved as a
     * CrossProfileIntentForwarderActivity for the target user.
     *
     * This method exists to limit the visibility of the intent field, but [UserMonitor] requires
     * the intent to check for CrossProfileIntentForwarder's. Rather than exposing intent as a
     * public field, this method can be called to do the check, if an Intent exists.
     *
     * @param packageManager the PM of the "from" user
     * @param targetUserHandle the [UserHandle] of the target user
     * @return Whether the current Intent Photopicker may be running under has a matching
     *   CrossProfileIntentForwarderActivity
     */
    fun doesCrossProfileIntentForwarderExists(
        packageManager: PackageManager,
        fromUserHandle: UserHandle,
        targetUserHandle: UserHandle,
    ): Boolean {

        val intentToCheck: Intent? =
            when (runtimeEnv) {
                PhotopickerRuntimeEnv.ACTIVITY,
                PhotopickerRuntimeEnv.DESKTOP ->
                    // clone() returns an object so cast back to an Intent
                    intent?.clone() as? Intent

                // For the EMBEDDED runtime, no intent exists, so generate cross profile forwarding
                // based upon Photopicker's standard api ACTION_PICK_IMAGES
                PhotopickerRuntimeEnv.EMBEDDED -> Intent(MediaStore.ACTION_PICK_IMAGES)
            }

        intentToCheck?.let {
            // Remove specific component / package info from the intent before querying
            // package manager. (This is going to look for all handlers of this intent,
            // and it shouldn't be scoped to a specific component or package)
            it.setComponent(null)
            it.setPackage(null)

            for (info: ResolveInfo? in
                packageManager.queryIntentActivitiesAsUser(
                    it,
                    PackageManager.MATCH_DEFAULT_ONLY,
                    fromUserHandle,
                )) {
                info?.let {
                    if (it.isCrossProfileIntentForwarderActivity()) {

                        /*
                         * IMPORTANT: This is a reflection based hack to ensure the profile is actually
                         * the installer of the CrossProfileIntentForwardingActivity.
                         *
                         * ResolveInfo.targetUserId exists, but is a hidden API not available to
                         * mainline modules, and no such API exists, so it is accessed via reflection
                         * below. All exceptions are caught to protect against reflection related
                         * issues such as:
                         * NoSuchFieldException / IllegalAccessException / SecurityException.
                         *
                         * In the event of an exception, the code fails "closed" for the current
                         * profile to avoid showing content that should not be visible.
                         */
                        val activityTargetUserId =
                            try {
                                val property =
                                    it::class.java.getDeclaredField("targetUserId").apply {
                                        isAccessible = true
                                    }
                                property.get(it) as? Int
                            } catch (e: Exception) {
                                when (e) {
                                    is NoSuchFieldException,
                                    is IllegalAccessException,
                                    is SecurityException -> {
                                        Log.e(
                                            ConfigurationManager.TAG,
                                            "Could not reflect targetUserId field for cross " +
                                                "profile checks.",
                                        )
                                        // Any time we are unable to obtain the cross profile
                                        // targetUserId, fail closed by returning false.
                                        return@doesCrossProfileIntentForwarderExists false
                                    }
                                    else -> {
                                        Log.e(
                                            ConfigurationManager.TAG,
                                            "Exception occurred during cross profile checks",
                                            e,
                                        )
                                        null
                                    }
                                }
                            }
                        if (activityTargetUserId == targetUserHandle.getIdentifier()) {
                            Log.d(
                                ConfigurationManager.TAG,
                                "Found matching CrossProfileIntentForwarderActivity for " +
                                    "targetUserId ${targetUserHandle.getIdentifier()}",
                            )
                            // This profile can handle cross profile content
                            // from the current context profile
                            return true
                        }
                    }
                }
            }
        }
            // Log a warning that the intent was null, but probably shouldn't have been.
            ?: Log.w(
                ConfigurationManager.TAG,
                "No intent available for checking cross-profile access.",
            )

        // Nothing left to check
        return false
    }

    /**
     * Checks if mimeTypes contains only video MIME types and no image MIME types.
     *
     * @return `true` if mimeTypes list contains only video MIME types (starting with "video/") and
     *   no image MIME types (starting with "image/"), `false` otherwise.
     */
    fun hasOnlyVideoMimeTypes(): Boolean {
        return mimeTypes.isNotEmpty() && mimeTypes.all { it.startsWith("video/") }
    }

    /**
     * Returns the target aspect ratio for all grids displaying media items in the current session.
     * If neither [PhotoPickerUiCustomizationParams] (for ACTIVITY/DESKTOP runtime) nor
     * [EmbeddedPhotoPickerUiCustomizationParams] or [PhotoPickerUiCustomizationParams] (for
     * EMBEDDED runtime) is set, it defaults to 1:1 (Square).
     *
     * @return The target [AspectRatio] for media grid items.
     */
    fun getAspectRatioForMediaItemGrids(): AspectRatio {
        val aspectRatioParam: Int? =
            when (runtimeEnv) {
                PhotopickerRuntimeEnv.EMBEDDED -> {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
                        embeddedUiCustomizationParams?.aspectRatio
                            ?: uiCustomizationParams?.aspectRatio
                    } else {
                        // EMBEDDED runtime is only supported from Android U+.
                        null
                    }
                }

                PhotopickerRuntimeEnv.ACTIVITY,
                PhotopickerRuntimeEnv.DESKTOP -> uiCustomizationParams?.aspectRatio
            }

        return if (
            aspectRatioParam == EmbeddedPhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16
        ) {
            // If params exist AND the ratio is set to 9:16, return 9:16.
            AspectRatio.PORTRAIT_9_16
        } else {
            // For everything else
            AspectRatio.SQUARE_1_1
        }
    }

    /**
     * Returns whether the selection bar should be visible in embedded picker in expanded mode
     *
     * @return `true` if the selection bar should be visible, `false` otherwise.
     */
    @VisibleForTesting
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    fun getSelectionBarVisibilityInExpanded(): Boolean {
        // Return true if embeddedUiCustomizationParams is null, otherwise return the
        // value of isSelectionBarVisibleInExpandedMode.
        return embeddedUiCustomizationParams?.isSelectionBarVisibleInExpandedMode ?: true
    }
}
