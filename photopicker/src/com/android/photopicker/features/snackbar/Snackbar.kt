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

package com.android.photopicker.features.snackbar

import android.util.Log
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarData
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarVisuals
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.unit.dp
import androidx.core.graphics.drawable.toBitmap
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerConfiguration
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.selection.LocalSelection
import com.android.photopicker.util.applyWhen
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private val TAG = "PhotopickerSnackbar"
private val SNACKBAR_PADDING_HORIZONTAL = 16.dp
private val SNACKBAR_PADDING_BOTTOM = 8.dp
private val APP_ICON_PADDING_END = 8.dp
private val SNACKBAR_SHAPE_CORNER_RADIUS = 28.dp
private val APP_ICON_SIZE = 32.dp

/** Custom SnackbarVisuals to carry the isSelectionParams state. */
private class PhotopickerSnackbarVisuals(
    override val message: String,
    override val actionLabel: String? = null,
    override val withDismissAction: Boolean = false,
    override val duration: SnackbarDuration = SnackbarDuration.Short,
    val isSelectionParams: Boolean = false,
) : SnackbarVisuals

@Composable
fun Snackbar(modifier: Modifier, backgroundDispatcher: CoroutineDispatcher = Dispatchers.IO) {

    /** SnackbarHost api for launching Snackbars */
    val snackbarHostState = remember { SnackbarHostState() }

    val snackbarEvents = LocalEvents.current.flow
    val configuration = LocalPhotopickerConfiguration.current
    val context = LocalContext.current
    val selectionState = LocalSelection.current.flow

    /*
     * Snackbars need to be opened in a separate scope from the launched effect to avoid blocking
     * the collection during suspend
     */
    val scope = rememberCoroutineScope()

    LaunchedEffect(snackbarHostState) {
        snackbarEvents.collect {
            when (it) {
                is Event.ShowSnackbarMessage -> {
                    // Only enqueue a new snackbar if its message does not match the current
                    // snackbar
                    // to ensure that duplicate events are suppressed.
                    if (snackbarHostState.currentSnackbarData?.visuals?.message != it.message) {
                        snackbarHostState.currentSnackbarData?.dismiss()
                        scope.launch {
                            snackbarHostState.showSnackbar(
                                PhotopickerSnackbarVisuals(
                                    message = it.message,
                                    isSelectionParams = it.isSelectionParams,
                                )
                            )
                        }
                    }
                }
                is Event.DismissSnackbar -> {
                    snackbarHostState.currentSnackbarData?.dismiss()
                }
                else -> {}
            }
        }
    }

    val isSelectionBarVisible = selectionState.collectAsStateWithLifecycle().value.isNotEmpty()

    SnackbarHost(
        hostState = snackbarHostState,
        modifier =
            modifier
                .wrapContentWidth(Alignment.CenterHorizontally)
                .padding(horizontal = SNACKBAR_PADDING_HORIZONTAL)
                .applyWhen(
                    condition = isSelectionBarVisible,
                    block = { padding(bottom = SNACKBAR_PADDING_BOTTOM) },
                )
                .navigationBarsPadding(),
    ) { data ->
        PhotopickerSnackbar(
            data = data,
            configuration = configuration,
            backgroundDispatcher = backgroundDispatcher,
        )
    }
}

@Composable
private fun PhotopickerSnackbar(
    data: SnackbarData,
    configuration: PhotopickerConfiguration,
    backgroundDispatcher: CoroutineDispatcher,
) {
    val visuals = data.visuals as? PhotopickerSnackbarVisuals
    val useAppIcon =
        visuals?.isSelectionParams == true && configuration.flags.ENABLE_SELECTION_PARAMS_FOLLOW_UPS

    if (useAppIcon) {
        val context = LocalContext.current
        var appIcon by remember { mutableStateOf<ImageBitmap?>(null) }
        LaunchedEffect(configuration.callingPackage) {
            configuration.callingPackage?.let { packageName ->
                withContext(backgroundDispatcher) {
                    try {
                        appIcon =
                            context.packageManager
                                .getApplicationIcon(packageName)
                                .toBitmap()
                                .asImageBitmap()
                    } catch (e: Exception) {
                        // Silently fail if icon can't be loaded
                        Log.w(TAG, "Could not fetch appIcon for $packageName", e)
                    }
                }
            }
        }
        Snackbar(
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = RoundedCornerShape(SNACKBAR_SHAPE_CORNER_RADIUS),
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
                modifier = Modifier.clearAndSetSemantics { contentDescription = visuals!!.message },
            ) {
                appIcon?.let {
                    Image(
                        bitmap = it,
                        contentDescription = configuration.callingPackageLabel,
                        modifier = Modifier.size(APP_ICON_SIZE).padding(end = APP_ICON_PADDING_END),
                    )
                }
                Text(text = visuals.message)
            }
        }
    } else {
        Snackbar(
            snackbarData = data,
            containerColor = MaterialTheme.colorScheme.inverseSurface,
            contentColor = MaterialTheme.colorScheme.inverseOnSurface,
            shape = RoundedCornerShape(SNACKBAR_SHAPE_CORNER_RADIUS),
        )
    }
}
