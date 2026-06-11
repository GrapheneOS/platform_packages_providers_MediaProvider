/*
 * Copyright (C) 2021 The Android Open Source Project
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

package com.android.providers.media.tools.photopicker;

import android.app.Activity;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.Intent;
import android.content.res.Configuration;
import android.database.Cursor;
import android.hardware.display.DisplayManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.util.Log;
import android.view.Gravity;
import android.view.SurfaceView;
import android.view.View;
import android.widget.Button;
import android.widget.CheckBox;
import android.widget.EditText;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.RadioButton;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;
import android.widget.VideoView;
import android.widget.photopicker.EmbeddedPhotoPickerClient;
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo;
import android.widget.photopicker.EmbeddedPhotoPickerProvider;
import android.widget.photopicker.EmbeddedPhotoPickerProviderFactory;
import android.widget.photopicker.EmbeddedPhotoPickerSession;
import android.widget.photopicker.EmbeddedPhotoPickerUiCustomizationParams;
import android.widget.photopicker.PhotoPickerUiCustomizationParams;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.annotation.RequiresApi;

import com.bumptech.glide.Glide;
import com.google.android.material.bottomsheet.BottomSheetBehavior;
import com.google.android.material.snackbar.Snackbar;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Executors;
import java.util.stream.Collectors;

public class PhotoPickerToolActivity extends Activity {

    private static final String TAG = "PhotoPickerToolActivity";
    private static final String EXTRA_PICK_IMAGES_MAX = "android.provider.extra.PICK_IMAGES_MAX";
    public static final String EXTRA_PICK_IMAGES_ACCENT_COLOR =
            "android.provider.extra.PICK_IMAGES_ACCENT_COLOR";

    private static final String ACTION_PICK_IMAGES = "android.provider.action.PICK_IMAGES";
    private static final String EXTRA_PICK_IMAGES_LAUNCH_TAB =
            "android.provider.extra.PICK_IMAGES_LAUNCH_TAB";
    private static final int PICK_IMAGES_MAX_LIMIT = 100;
    private static final int REQUEST_CODE = 42;

    private int mMaxCount = 10;
    private boolean mIsShowImageOnly;
    private boolean mIsShowVideoOnly;
    private boolean mSetMimeType;
    private ScrollView mScrollView;

    private CheckBox mSetImageOnlyCheckBox;
    private CheckBox mSetVideoOnlyCheckBox;
    private CheckBox mSetMimeTypeCheckBox;
    private CheckBox mSetSelectionCountCheckBox;
    private CheckBox mAllowMultipleCheckBox;
    private CheckBox mGetContentCheckBox;
    private CheckBox mEmbeddedPhotoPickerCheckBox;
    private CheckBox mEmbeddedPhotoPickerScrollCollapsedModeCheckBox;
    private CheckBox mEmbeddedPhotoPickerExpandedCheckBox;
    private CheckBox mEmbeddedPhotoPickerDisableSelectionBarCheckBox;

    private CheckBox mOrderedSelectionCheckBox;

    private CheckBox mPickerLaunchTabCheckBox;
    private CheckBox mPickerAccentColorCheckBox;
    private CheckBox mEmbeddedThemeNightModeCheckBox;
    private CheckBox mHighlightParamsCheckBox;
    private CheckBox mHighlightSearchCheckBox;
    private CheckBox mHighlightAlbumCheckBox;

    private EditText mMaxCountText;
    private EditText mMimeTypeText;
    private EditText mAccentColorText;
    private EditText mHighlightQueryText;

    private RadioButton mAlbumsRadioButton;
    private RadioButton mPhotosRadioButton;
    private RadioButton mSystemThemeRadioButton;
    private RadioButton mLightThemeRadioButton;
    private RadioButton mNightThemeRadioButton;
    private RadioButton mHighlightTypeCollapsedRadioButton;
    private RadioButton mHighlightTypeExpandedRadioButton;
    private RadioButton mHighlightAlbumScreenshotsRadioButton;
    private RadioButton mHighlightAlbumFavoritesRadioButton;
    private RadioButton mHighlightAlbumCameraRadioButton;
    private RadioButton mHighlightAlbumDownloadsRadioButton;
    private RadioButton mHighlightAlbumVideosRadioButton;
    private CheckBox mAspectRatioCheckBox;

    private RadioButton mAspectRatioSquareButton;
    private RadioButton mAspectRatioPortraitButton;

    private EmbeddedPhotoPickerProvider mEmbeddedPickerProvider;
    private SurfaceView mSurfaceView;
    private EmbeddedPhotoPickerSession mSession = null;
    private BottomSheetBehavior<View> mBottomSheetBehavior;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        mAllowMultipleCheckBox = findViewById(R.id.cbx_allow_multiple);
        mGetContentCheckBox = findViewById(R.id.cbx_get_content);
        mSetImageOnlyCheckBox = findViewById(R.id.cbx_set_image_only);
        mSetMimeTypeCheckBox = findViewById(R.id.cbx_set_mime_type);
        mSetSelectionCountCheckBox = findViewById(R.id.cbx_set_selection_count);
        mSetVideoOnlyCheckBox = findViewById(R.id.cbx_set_video_only);
        mOrderedSelectionCheckBox = findViewById(R.id.cbx_ordered_selection);
        mEmbeddedPhotoPickerCheckBox = findViewById(R.id.cbx_embedded_photopicker);
        mEmbeddedPhotoPickerScrollCollapsedModeCheckBox =
                findViewById(R.id.cbx_embedded_photopicker_scroll);
        mEmbeddedPhotoPickerExpandedCheckBox = findViewById(R.id.cbx_embedded_photopicker_expanded);
        mEmbeddedPhotoPickerDisableSelectionBarCheckBox =
                findViewById(R.id.cbx_embedded_photopicker_disable_selection_bar);
        mEmbeddedThemeNightModeCheckBox = findViewById(R.id.cbx_set_theme_night_mode);
        mHighlightParamsCheckBox = findViewById(R.id.cbx_set_hsr_params);
        mHighlightSearchCheckBox = findViewById(R.id.cbx_search_highlight);
        mHighlightAlbumCheckBox = findViewById(R.id.cbx_album_highlight);
        mMaxCountText = findViewById(R.id.edittext_max_count);
        mMimeTypeText = findViewById(R.id.edittext_mime_type);
        mHighlightQueryText = findViewById(R.id.edittext_hsr_query);
        mScrollView = findViewById(R.id.main_scroll_view);
        mPickerLaunchTabCheckBox = findViewById(R.id.cbx_set_picker_launch_tab);
        mAlbumsRadioButton = findViewById(R.id.rb_albums);
        mPhotosRadioButton = findViewById(R.id.rb_photos);
        mSystemThemeRadioButton = findViewById(R.id.rb_system);
        mLightThemeRadioButton = findViewById(R.id.rb_light);
        mNightThemeRadioButton = findViewById(R.id.rb_night);
        mHighlightTypeCollapsedRadioButton = findViewById(R.id.rb_hsr_collapsed_type);
        mHighlightTypeExpandedRadioButton = findViewById(R.id.rb_hsr_expanded_type);
        mHighlightAlbumCameraRadioButton = findViewById(R.id.rb_album_camera);
        mHighlightAlbumDownloadsRadioButton = findViewById(R.id.rb_album_downloads);
        mHighlightAlbumFavoritesRadioButton = findViewById(R.id.rb_album_favorites);
        mHighlightAlbumScreenshotsRadioButton = findViewById(R.id.rb_album_screenshots);
        mHighlightAlbumVideosRadioButton = findViewById(R.id.rb_album_videos);
        mPickerAccentColorCheckBox = findViewById(R.id.cbx_set_accent_color);
        mAccentColorText = findViewById(R.id.edittext_accent_color);

        mAspectRatioCheckBox = findViewById(R.id.cbx_aspect_ratio);

        mAspectRatioSquareButton = findViewById(R.id.rb_aspect_ratio_square);
        mAspectRatioPortraitButton = findViewById(R.id.rb_aspect_ratio_portrait);

        mSetImageOnlyCheckBox.setOnCheckedChangeListener(this::onShowImageOnlyCheckedChanged);
        mSetVideoOnlyCheckBox.setOnCheckedChangeListener(this::onShowVideoOnlyCheckedChanged);
        mSetMimeTypeCheckBox.setOnCheckedChangeListener(this::onSetMimeTypeCheckedChanged);
        mSetSelectionCountCheckBox.setOnCheckedChangeListener(
                this::onSetSelectionCountCheckedChanged);
        mPickerLaunchTabCheckBox.setOnCheckedChangeListener(
                this::onSetPickerLaunchTabCheckedChanged);
        mPickerAccentColorCheckBox.setOnCheckedChangeListener(
                this::onSetPickerAccentColorCheckedChanged);
        mEmbeddedThemeNightModeCheckBox.setOnCheckedChangeListener(
                this::onSetEmbeddedThemeCheckedChanged);
        mHighlightParamsCheckBox.setOnCheckedChangeListener(
                this::onSetHighlightParamsCheckedChanged);
        mHighlightSearchCheckBox.setOnCheckedChangeListener(
                this::onSetHighlightSearchCheckedChange);
        mHighlightAlbumCheckBox.setOnCheckedChangeListener(
                this::onSetHighlightAlbumCheckedChange);


        mAspectRatioCheckBox.setOnCheckedChangeListener((v, isChecked) -> {
            mAspectRatioSquareButton.setEnabled(isChecked);
            mAspectRatioPortraitButton.setEnabled(isChecked);
        });

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            enableEmbeddedPhotoPickerSupport();
        }
        final Button launchButton = findViewById(R.id.launch_button);
        launchButton.setOnClickListener(this::onLaunchButtonClicked);
    }


    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    /** Enable checkbox and initialise bottom sheet to support Embedded PhotoPicker */
    private void enableEmbeddedPhotoPickerSupport() {
        mEmbeddedPhotoPickerCheckBox.setVisibility(View.VISIBLE);
        mEmbeddedPhotoPickerScrollCollapsedModeCheckBox.setVisibility(View.VISIBLE);
        mEmbeddedPhotoPickerExpandedCheckBox.setVisibility(View.VISIBLE);
        mEmbeddedPhotoPickerDisableSelectionBarCheckBox.setVisibility(View.VISIBLE);

        // Prepare Bottom Sheet
        View bottomSheet = findViewById(R.id.bottomSheet);
        mBottomSheetBehavior = BottomSheetBehavior.from(bottomSheet);
        BottomSheetBehavior.BottomSheetCallback bottomSheetCallback =
                new BottomSheetBehavior.BottomSheetCallback() {
                    @Override
                    public void onStateChanged(@NonNull View bottomSheet, int newState) {
                        // notify current opened session about current bottom sheet state
                        if (newState == BottomSheetBehavior.STATE_EXPANDED) {
                            if (mSession != null) {
                                mSession.notifyPhotoPickerExpanded(true);
                            }
                        } else if (newState == BottomSheetBehavior.STATE_COLLAPSED) {
                            if (mSession != null) {
                                mSession.notifyPhotoPickerExpanded(false);
                            }
                        }
                    }

                    @Override
                    public void onSlide(@NonNull View bottomSheet, float slideOffset) {
                        // Optional: Handle sliding behavior here
                    }
                };
        mBottomSheetBehavior.addBottomSheetCallback(bottomSheetCallback);
        // Initially hide the BottomSheet
        mBottomSheetBehavior.setState(BottomSheetBehavior.STATE_HIDDEN);


        mEmbeddedPickerProvider =
                EmbeddedPhotoPickerProviderFactory.create(getApplicationContext());
        mSurfaceView = findViewById(R.id.surface);
        mSurfaceView.setZOrderOnTop(true);
    }

    private void onShowImageOnlyCheckedChanged(View view, boolean isChecked) {
        if (mIsShowImageOnly == isChecked) {
            return;
        }

        mIsShowImageOnly = isChecked;
        if (isChecked) {
            mSetVideoOnlyCheckBox.setChecked(false);
            mSetMimeTypeCheckBox.setChecked(false);
        }
    }

    private void onShowVideoOnlyCheckedChanged(View view, boolean isChecked) {
        if (mIsShowVideoOnly == isChecked) {
            return;
        }

        mIsShowVideoOnly = isChecked;
        if (isChecked) {
            mSetImageOnlyCheckBox.setChecked(false);
            mSetMimeTypeCheckBox.setChecked(false);
        }
    }

    private void onSetMimeTypeCheckedChanged(View view, boolean isChecked) {
        if (mSetMimeType == isChecked) {
            return;
        }

        mSetMimeType = isChecked;
        if (isChecked) {
            mSetImageOnlyCheckBox.setChecked(false);
            mSetVideoOnlyCheckBox.setChecked(false);
        }
        mMimeTypeText.setEnabled(isChecked);
    }

    private void onSetSelectionCountCheckedChanged(View view, boolean isChecked) {
        mMaxCountText.setEnabled(isChecked);
    }

    private void onSetPickerLaunchTabCheckedChanged(View view, boolean isChecked) {
        mAlbumsRadioButton.setEnabled(isChecked);
        mPhotosRadioButton.setEnabled(isChecked);
    }

    private void onSetPickerAccentColorCheckedChanged(View view, boolean isChecked) {
        mAccentColorText.setEnabled(isChecked);
    }

    private void onSetEmbeddedThemeCheckedChanged(View view, boolean isChecked) {
        mSystemThemeRadioButton.setEnabled(isChecked);
        mLightThemeRadioButton.setEnabled(isChecked);
        mNightThemeRadioButton.setEnabled(isChecked);
    }

    private void onSetHighlightParamsCheckedChanged(View view, boolean isChecked) {
        mHighlightTypeExpandedRadioButton.setEnabled(isChecked);
        mHighlightTypeCollapsedRadioButton.setEnabled(isChecked);
        mHighlightAlbumCheckBox.setEnabled(isChecked);
        mHighlightSearchCheckBox.setEnabled(isChecked);
    }

    private void onSetHighlightSearchCheckedChange(View view, boolean isChecked) {
        mHighlightQueryText.setEnabled(isChecked);
        mHighlightAlbumCheckBox.setEnabled(!isChecked);
    }

    private void onSetHighlightAlbumCheckedChange(View view, boolean isChecked) {
        mHighlightSearchCheckBox.setEnabled(!isChecked);
        mHighlightAlbumVideosRadioButton.setEnabled(isChecked);
        mHighlightAlbumScreenshotsRadioButton.setEnabled(isChecked);
        mHighlightAlbumCameraRadioButton.setEnabled(isChecked);
        mHighlightAlbumFavoritesRadioButton.setEnabled(isChecked);
        mHighlightAlbumDownloadsRadioButton.setEnabled(isChecked);
    }

    /** Implements {@link EmbeddedPhotoPickerClient} necessary methods to respond
     * the notifications sent by the service */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private class ClientCallback implements EmbeddedPhotoPickerClient {
        private final boolean mLaunchExpanded;

        ClientCallback(boolean launchExpanded) {
            mLaunchExpanded = launchExpanded;
        }

        @Override
        public void onSessionOpened(EmbeddedPhotoPickerSession session) {
            mSession = session;
            // Initially bottom sheet should be open in collapsed state
            if (mBottomSheetBehavior != null) {
                if (mLaunchExpanded) {
                    mBottomSheetBehavior.setState(BottomSheetBehavior.STATE_EXPANDED);
                } else {
                    mBottomSheetBehavior.setState(BottomSheetBehavior.STATE_COLLAPSED);
                }
            }
            // Ensure View APIs are always called from the main thread to avoid crashes
            runOnUiThread(() -> {
                if (mSurfaceView != null) {
                    mSurfaceView.setChildSurfacePackage(session.getSurfacePackage());
                }
            });
            Log.d(TAG, "Embedded PhotoPicker session opened successfully");
        }

        @Override
        public void onSessionError(@NonNull Throwable cause) {
            mSession = null;
            Log.e(TAG, "Error occurred in Embedded PhotoPicker session", cause);
        }

        @Override
        public void onUriPermissionGranted(@NonNull List<Uri> uris) {
            Log.d(TAG, "Uri permission granted for: " + uris);
        }

        @Override
        public void onUriPermissionRevoked(@NonNull List<Uri> uris) {
            Log.d(TAG, "Uri permission revoked for: " + uris);
        }

        @Override
        public void onSelectionComplete() {
            mSession.close();
            Log.d(TAG, "User is done with their selection in Embedded PhotoPicker");
        }
    }

    private void onLaunchButtonClicked(View view) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE
                && (mEmbeddedPhotoPickerCheckBox.isChecked()
                || mEmbeddedPhotoPickerExpandedCheckBox.isChecked())) {
            boolean launchExpanded = mEmbeddedPhotoPickerExpandedCheckBox.isChecked();
            launchEmbeddedPhotoPicker(launchExpanded);
            return;
        }
        final Intent intent;
        if (mGetContentCheckBox.isChecked()) {
            intent = new Intent(Intent.ACTION_GET_CONTENT);
            intent.setType("*/*");
        } else {
            intent = new Intent(ACTION_PICK_IMAGES);

            // This extra is not permitted in GET_CONTENT
            if (mPickerLaunchTabCheckBox.isChecked()) {
                int launchTab;
                if (mAlbumsRadioButton.isChecked()) {
                    launchTab = 0;
                } else {
                    launchTab = 1;
                }
                intent.putExtra(EXTRA_PICK_IMAGES_LAUNCH_TAB, launchTab);
            }

            if (mPickerAccentColorCheckBox.isChecked()) {
                long accentColor = Long.decode(mAccentColorText.getText().toString());
                intent.putExtra(EXTRA_PICK_IMAGES_ACCENT_COLOR, accentColor);
            }

            if (mHighlightParamsCheckBox.isChecked()) {
                Bundle highlightParamsBundle = new Bundle();
                int highlightType = -1;
                if (!mHighlightTypeCollapsedRadioButton.isChecked()
                        && !mHighlightTypeExpandedRadioButton.isChecked()) {
                    Toast toast = Toast.makeText(
                            getApplicationContext(),
                            "Select a highlight type, defaulting to COLLAPSED highlightType",
                            Toast.LENGTH_SHORT
                    );
                    toast.show();
                    highlightType = MediaStore.PICK_IMAGES_HIGHLIGHT_TYPE_COLLAPSED;
                } else if (mHighlightTypeCollapsedRadioButton.isChecked()) {
                    highlightType = MediaStore.PICK_IMAGES_HIGHLIGHT_TYPE_COLLAPSED;
                } else if (mHighlightTypeExpandedRadioButton.isChecked()) {
                    highlightType = MediaStore.PICK_IMAGES_HIGHLIGHT_TYPE_EXPANDED;
                }
                highlightParamsBundle.putInt(
                        MediaStore.KEY_PICK_IMAGES_HIGHLIGHT_TYPE,
                        highlightType
                );

                if (mHighlightSearchCheckBox.isChecked() && mHighlightAlbumCheckBox.isChecked()) {
                    Toast toast = Toast.makeText(
                            getApplicationContext(),
                            "Only one of album or search highlight is allowed",
                            Toast.LENGTH_SHORT
                    );
                    toast.show();
                } else if (mHighlightSearchCheckBox.isChecked()) {
                    String highlightQuery = mHighlightQueryText.getText().toString();
                    highlightParamsBundle.putString(
                            MediaStore.KEY_PICK_IMAGES_HIGHLIGHT_SEARCH_TEXT_QUERY, highlightQuery);

                    intent.putExtra(
                            MediaStore.EXTRA_PICK_IMAGES_HIGHLIGHT_SEARCH_RESULTS,
                            highlightParamsBundle
                    );
                } else if (mHighlightAlbumCheckBox.isChecked()) {
                    String highlightAlbum = "";
                    if (mHighlightAlbumCameraRadioButton.isChecked()) {
                        highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_CAMERA;
                    } else if (mHighlightAlbumDownloadsRadioButton.isChecked()) {
                        highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_DOWNLOADS;
                    } else if (mHighlightAlbumFavoritesRadioButton.isChecked()) {
                        highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_FAVORITES;
                    } else if (mHighlightAlbumScreenshotsRadioButton.isChecked()) {
                        highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_SCREENSHOTS;
                    } else if (mHighlightAlbumVideosRadioButton.isChecked()) {
                        highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_VIDEOS;
                    }
                    highlightParamsBundle.putString(
                            MediaStore.KEY_PICK_IMAGES_HIGHLIGHT_ALBUM_ID, highlightAlbum);

                    intent.putExtra(
                            MediaStore.EXTRA_PICK_IMAGES_HIGHLIGHT_ALBUM,
                            highlightParamsBundle
                    );
                }
            }
        }

        if (mAllowMultipleCheckBox.isChecked()) {
            if (mGetContentCheckBox.isChecked()) {
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
            } else {
                intent.putExtra(EXTRA_PICK_IMAGES_MAX, PICK_IMAGES_MAX_LIMIT);
                // ordered selection is not allowed in get content.
                if (mOrderedSelectionCheckBox.isChecked()) {
                    intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_IN_ORDER, true);
                }

            }
        }

        if (mSetImageOnlyCheckBox.isChecked()) {
            intent.setType("image/*");
        } else if (mSetVideoOnlyCheckBox.isChecked()) {
            intent.setType("video/*");
        } else if (mSetMimeTypeCheckBox.isChecked()) {
            final String mimeType = mMimeTypeText.getText().toString().trim();
            intent.setType(mimeType);
        }

        if (mSetSelectionCountCheckBox.isChecked()) {
            try {
                mMaxCount = Integer.parseInt(mMaxCountText.getText().toString().trim());
            } catch (NumberFormatException ex) {
                // The input is not an integer type, set the mMaxCount to -1.
                mMaxCount = -1;
                logErrorAndShowToast("The count format is wrong! Please input"
                        + " correct number!");
            }
            intent.putExtra(EXTRA_PICK_IMAGES_MAX, mMaxCount);
        }

        PhotoPickerUiCustomizationParams uiParams = buildUiCustomizationParams();
        if (uiParams != null) {
            intent.putExtra(MediaStore.EXTRA_PICK_IMAGES_UI_CUSTOMIZATION_PARAMS, uiParams);
        }

        try {
            startActivityForResult(intent, REQUEST_CODE);
        } catch (ActivityNotFoundException ex){
            final String errorMessage =
                    "No Activity found to handle Intent with type \"" + intent.getType() + "\"";
            logErrorAndShowToast(errorMessage);
        }
    }

    /** Set {@link EmbeddedPhotoPickerFeatureInfo} attributes and launch Embedded PhotoPicker */
    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    private void launchEmbeddedPhotoPicker(boolean launchExpanded) {
        EmbeddedPhotoPickerFeatureInfo.Builder embeddedPhotoPickerFeatureInfoBuilder =
                new EmbeddedPhotoPickerFeatureInfo.Builder();
        embeddedPhotoPickerFeatureInfoBuilder.setPickerLaunchedInExpandedState(launchExpanded);

        int displayId = getSystemService(DisplayManager.class).getDisplays()[0].getDisplayId();

        // Set feature info attributes in EmbeddedPhotoPickerFeatureInfo builder
        // TODO(b/365914283) Enable pre selected Uri feature

        // Set mime types
        List<String> mimeTypes = null;
        if (mSetImageOnlyCheckBox.isChecked()) {
            mimeTypes = List.of("image/*");
        } else if (mSetVideoOnlyCheckBox.isChecked()) {
            mimeTypes = List.of("video/*");
        } else if (mSetMimeTypeCheckBox.isChecked()) {
            final String inputText = mMimeTypeText.getText().toString();
            mimeTypes = Arrays.stream(inputText.split(","))
                    .map(String::trim)
                    .collect(Collectors.toList());
        }
        if (mimeTypes != null) {
            try {
                embeddedPhotoPickerFeatureInfoBuilder.setMimeTypes(mimeTypes);
            } catch (NullPointerException | IllegalArgumentException e) {
                logErrorAndShowToast(e.getMessage());
                return;
            }
        }

        if (mEmbeddedPhotoPickerScrollCollapsedModeCheckBox.isChecked()) {
            embeddedPhotoPickerFeatureInfoBuilder.setCollapsedModeScrollingEnabled(true);
        }

        // Set Embedded Picker Accent color
        if (mPickerAccentColorCheckBox.isChecked()) {
            try {
                long accentColor = Long.decode(mAccentColorText.getText().toString());
                embeddedPhotoPickerFeatureInfoBuilder.setAccentColor(accentColor);
            } catch (NumberFormatException e) {
                logErrorAndShowToast("Invalid accent color format");
                return;
            }
        }

        if (mHighlightParamsCheckBox.isChecked()) {
            int highlightType = -1;
            if (!mHighlightTypeCollapsedRadioButton.isChecked()
                    && !mHighlightTypeExpandedRadioButton.isChecked()) {
                Toast toast = Toast.makeText(
                        getApplicationContext(),
                        "Select a highlight type, defaulting to COLLAPSED highlightType",
                        Toast.LENGTH_SHORT
                );
                toast.show();
                highlightType = MediaStore.PICK_IMAGES_HIGHLIGHT_TYPE_COLLAPSED;
            }
            if (mHighlightTypeCollapsedRadioButton.isChecked()) {
                highlightType = MediaStore.PICK_IMAGES_HIGHLIGHT_TYPE_COLLAPSED;
            } else if (mHighlightTypeExpandedRadioButton.isChecked()) {
                highlightType = MediaStore.PICK_IMAGES_HIGHLIGHT_TYPE_EXPANDED;
            }
            embeddedPhotoPickerFeatureInfoBuilder.setHighlightType(highlightType);
            if (mHighlightSearchCheckBox.isChecked()) {
                String highlightQuery = mHighlightQueryText.getText().toString();
                embeddedPhotoPickerFeatureInfoBuilder
                        .setHighlightSearchMediaTextQuery(highlightQuery);
            } else if (mHighlightAlbumCheckBox.isChecked()) {
                String highlightAlbum = "";
                if (mHighlightAlbumCameraRadioButton.isChecked()) {
                    highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_CAMERA;
                } else if (mHighlightAlbumDownloadsRadioButton.isChecked()) {
                    highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_DOWNLOADS;
                } else if (mHighlightAlbumFavoritesRadioButton.isChecked()) {
                    highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_FAVORITES;
                } else if (mHighlightAlbumScreenshotsRadioButton.isChecked()) {
                    highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_SCREENSHOTS;
                } else if (mHighlightAlbumVideosRadioButton.isChecked()) {
                    highlightAlbum = MediaStore.PICK_IMAGES_HIGHLIGHT_ALBUM_VIDEOS;
                }
                embeddedPhotoPickerFeatureInfoBuilder.setHighlightAlbumId(highlightAlbum);
            }
        }

        // Set Embedded Picker Theme
        if (mEmbeddedThemeNightModeCheckBox.isChecked()) {
            if (mSystemThemeRadioButton.isChecked()) {
                embeddedPhotoPickerFeatureInfoBuilder.setThemeNightMode(
                        Configuration.UI_MODE_NIGHT_UNDEFINED);
            } else if (mLightThemeRadioButton.isChecked()) {
                embeddedPhotoPickerFeatureInfoBuilder.setThemeNightMode(
                        Configuration.UI_MODE_NIGHT_NO);
            } else if (mNightThemeRadioButton.isChecked()) {
                embeddedPhotoPickerFeatureInfoBuilder.setThemeNightMode(
                        Configuration.UI_MODE_NIGHT_YES);
            }
        }

        // Set if Ordered selection enabled in Embedded PhotoPicker
        if (mOrderedSelectionCheckBox.isChecked()) {
            embeddedPhotoPickerFeatureInfoBuilder.setOrderedSelection(true);
        }

        // Set selection limit in Embedded PhotoPicker
        if (mSetSelectionCountCheckBox.isChecked()) {
            try {
                mMaxCount = Integer.parseInt(mMaxCountText.getText().toString().trim());
                embeddedPhotoPickerFeatureInfoBuilder.setMaxSelectionLimit(mMaxCount);
            } catch (NumberFormatException ex) {
                logErrorAndShowToast("The count format is wrong!"
                        + " Please input correct number!");
                return;
            } catch (IllegalArgumentException e) {
                logErrorAndShowToast(e.getMessage());
                return;
            }
        }

        embeddedPhotoPickerFeatureInfoBuilder.setEmbeddedUiCustomizationParams(
                buildEmbeddedUiCustomizationParams());

        if (mPickerLaunchTabCheckBox.isChecked()) {
            int launchTab;
            if (mAlbumsRadioButton.isChecked()) {
                launchTab =  EmbeddedPhotoPickerFeatureInfo.TAB_ALBUMS;
            } else {
                launchTab =  EmbeddedPhotoPickerFeatureInfo.TAB_IMAGES;
            }
            embeddedPhotoPickerFeatureInfoBuilder.setLaunchTab(launchTab);
        }

        // open a new embedded PhotoPicker session
        mEmbeddedPickerProvider.openSession(
                mSurfaceView.getHostToken(),
                displayId, mSurfaceView.getWidth(),
                mSurfaceView.getHeight(),
                embeddedPhotoPickerFeatureInfoBuilder.build(),
                Executors.newSingleThreadExecutor(),
                new ClientCallback(launchExpanded));
    }

    private void logErrorAndShowToast(String errorMessage) {
        Log.e(TAG, errorMessage);
        Snackbar.make(mScrollView, errorMessage, Snackbar.LENGTH_LONG).show();
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (resultCode == RESULT_CANCELED) {
            Log.e(TAG, "The result code is canceled");
            return;
        };

        if (requestCode != REQUEST_CODE) {
            logErrorAndShowToast("The request code is not as we expected");
            return;
        }

        if (data == null) {
            logErrorAndShowToast("The result intent is null");
            return;
        }

        final Uri uri = data.getData();
        if (uri == null && data.getClipData() == null) {
            logErrorAndShowToast("The uri and clipData of result intent is null");
            return;
        }

        final LinearLayout itemContainer = findViewById(R.id.item_container);
        final int itemSize = (int) (300 * getResources().getDisplayMetrics().density);
        final LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(itemSize, itemSize);
        params.gravity = Gravity.CENTER;
        itemContainer.removeAllViews();
        if (uri != null) {
            itemContainer.addView(generateText(uri.toString()));
            itemContainer.addView(generateItems(uri, params));
        } else {
            final ClipData clipData = data.getClipData();
            final int count = clipData.getItemCount();
            for (int i = 0; i < count; i++) {
                Uri item = (Uri) clipData.getItemAt(i).getUri();
                itemContainer.addView(generateText("" + i + ". " + item.toString()));
                itemContainer.addView(generateItems(item, params));
            }
            // scroll to first item
            mScrollView.smoothScrollTo(0, 0);
        }
    }

    @Override
    public void onConfigurationChanged(@NonNull Configuration newConfig) {
        super.onConfigurationChanged(newConfig);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            if (mSession != null) {
                mSession.notifyConfigurationChanged(newConfig);
                mSession.notifyResized(mSurfaceView.getHeight(), mSurfaceView.getWidth());
            }
        }
    }


    private TextView generateText(String text) {
        final TextView textView = new TextView(this);
        textView.setTextAppearance(R.style.HeaderTitle);
        textView.setText(text);
        return textView;
    }

    private ImageView generateImageView(Uri uri, LinearLayout.LayoutParams params) {
        final ImageView image = new ImageView(this);
        image.setLayoutParams(params);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        Glide.with(this)
                .load(uri)
                .thumbnail()
                .into(image);
        return image;
    }

    private VideoView generateVideoView(Uri uri, LinearLayout.LayoutParams params) {
        final VideoView video = new VideoView(this);
        video.setLayoutParams(params);
        video.setVideoURI(uri);
        video.setOnPreparedListener(mp -> {
            mp.setLooping(true);
            mp.seekTo(0);
            mp.start();
        });
        return video;
    }

    private View generateItems(Uri uri, LinearLayout.LayoutParams params) {
        String mimeType = null;
        // TODO: after getType issue is fixed, change to use getType
        try (Cursor cursor = getContentResolver().query(uri,
                new String[]{MediaStore.Files.FileColumns.MIME_TYPE}, null, null, null, null)) {
            cursor.moveToFirst();
            mimeType = cursor.getString(0);
        }

        if (isVideoMimeType(mimeType)) {
            return generateVideoView(uri, params);
        } else {
            return generateImageView(uri, params);
        }
    }

    private static boolean isVideoMimeType(@Nullable String mimeType) {
        if (mimeType == null) {
            return false;
        }
        return startsWithIgnoreCase(mimeType, "video/");
    }

    /**
     * Variant of {@link String#startsWith(String)} but which tests with case-insensitivity.
     */
    private static boolean startsWithIgnoreCase(@Nullable String target, @Nullable String other) {
        if (target == null || other == null) {
            return false;
        }
        if (other.length() >= target.length()) {
            return false;
        }
        return target.regionMatches(true, 0, other, 0, other.length());
    }

    @Nullable
    private PhotoPickerUiCustomizationParams buildUiCustomizationParams() {
        if (!mAspectRatioCheckBox.isChecked()) {
            return null;
        }
        PhotoPickerUiCustomizationParams.Builder builder =
                new PhotoPickerUiCustomizationParams.Builder();
        if (mAspectRatioSquareButton.isChecked()) {
            builder.setAspectRatio(PhotoPickerUiCustomizationParams.ASPECT_RATIO_SQUARE_1_1);
        } else if (mAspectRatioPortraitButton.isChecked()) {
            builder.setAspectRatio(PhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16);
        }
        return builder.build();
    }

    @RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
    @Nullable
    private EmbeddedPhotoPickerUiCustomizationParams buildEmbeddedUiCustomizationParams() {
        if (!mAspectRatioCheckBox.isChecked()
                && !mEmbeddedPhotoPickerDisableSelectionBarCheckBox.isChecked()) {
            return null;
        }
        EmbeddedPhotoPickerUiCustomizationParams.Builder builder =
                new EmbeddedPhotoPickerUiCustomizationParams.Builder();
        if (mAspectRatioCheckBox.isChecked()) {
            if (mAspectRatioSquareButton.isChecked()) {
                builder.setAspectRatio(
                        EmbeddedPhotoPickerUiCustomizationParams.ASPECT_RATIO_SQUARE_1_1);
            } else if (mAspectRatioPortraitButton.isChecked()) {
                builder.setAspectRatio(
                        EmbeddedPhotoPickerUiCustomizationParams.ASPECT_RATIO_PORTRAIT_9_16);
            }
        }
        if (mEmbeddedPhotoPickerDisableSelectionBarCheckBox.isChecked()) {
            builder.setSelectionBarVisibleInExpandedMode(false);
        }
        return builder.build();
    }
}
