/*
 * Copyright 2026 The Android Open Source Project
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

package com.android.photopicker.features.edit

import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.outlined.FileDownload
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.android.photopicker.R
import com.android.photopicker.core.features.LocationParams
import com.android.photopicker.core.navigation.LocalNavController
import com.android.photopicker.core.obtainViewModel
import com.android.photopicker.data.model.Media
import com.android.photopicker.extensions.navigateToEdit
import com.android.photopicker.features.overflowmenu.OverflowMenuItemWithIcon
import com.android.photopicker.features.preview.PreviewViewModel

private val EDIT_BUTTON_MIN_HEIGHT = 36.dp
private val EDIT_BUTTON_CORNER_PERCENT = 50
private val EDIT_BUTTON_CONTAINER_ALPHA = 0.2f
private val EDIT_BUTTON_CONTENT_PADDING = PaddingValues(horizontal = 16.dp, vertical = 8.dp)
private val EDIT_BUTTON_ICON_SIZE = 18.dp
private val EDIT_BUTTON_ICON_SPACER_WIDTH = 8.dp

/** Returns true if the media item is eligible for editing. */
fun Media?.isEditable(): Boolean = this is Media.Image

/**
 * Renders the Edit action button for the Preview screen top bar.
 *
 * Visible only when the previewed media item is editable ([Media.isEditable]). Clicking navigates
 * to the [EditFeature.EDIT_MEDIA] route with the selected image.
 *
 * @param modifier The [Modifier] applied to the edit button container.
 * @param params The [LocationParams] provided to the location composable, such as the media item
 *   ([LocationParams.WithMedia]).
 */
@Composable
fun PreviewEditButton(modifier: Modifier, params: LocationParams) {
    val media = (params as? LocationParams.WithMedia)?.media
    if (!media.isEditable()) return

    val navController = LocalNavController.current
    FilledTonalButton(
        onClick = { navController.navigateToEdit(media as Media.Image) },
        modifier = modifier.heightIn(min = EDIT_BUTTON_MIN_HEIGHT),
        shape = RoundedCornerShape(EDIT_BUTTON_CORNER_PERCENT),
        colors =
            ButtonDefaults.filledTonalButtonColors(
                containerColor = Color.White.copy(alpha = EDIT_BUTTON_CONTAINER_ALPHA),
                contentColor = Color.White,
            ),
        contentPadding = EDIT_BUTTON_CONTENT_PADDING,
    ) {
        Icon(
            imageVector = Icons.Filled.Edit,
            contentDescription = null,
            modifier = Modifier.size(EDIT_BUTTON_ICON_SIZE),
        )
        Spacer(modifier = Modifier.width(EDIT_BUTTON_ICON_SPACER_WIDTH))
        Text(
            text = stringResource(R.string.photopicker_preview_edit_button),
            style = MaterialTheme.typography.labelLarge,
        )
    }
}

/**
 * Renders the Download menu item for the Preview screen overflow menu.
 *
 * This menu item allows users to save newly edited images created by [EditFeature]. Visible only
 * when the previewed media item is editable ([Media.isEditable]).
 *
 * @param params The [LocationParams] provided to the location composable, such as click actions.
 * @param viewModel The [PreviewViewModel] providing the active media state.
 */
@Composable
fun PreviewDownloadMenuItem(
    params: LocationParams,
    viewModel: PreviewViewModel = obtainViewModel(),
) {
    val currentMedia by viewModel.currentMedia.collectAsStateWithLifecycle()
    val media = currentMedia
    if (!media.isEditable()) return

    val clickAction = params as? LocationParams.WithClickAction
    // TODO Edit download button will be disabled by default
    OverflowMenuItemWithIcon(
        label = stringResource(R.string.photopicker_preview_menu_download),
        onClick = {
            clickAction?.onClick()
            // TODO(b/535546996): Trigger media download/save action
        },
        leadingIcon = { Icon(imageVector = Icons.Outlined.FileDownload, contentDescription = null) },
    )
}
