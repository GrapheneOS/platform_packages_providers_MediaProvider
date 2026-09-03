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
package com.android.photopicker.core.embedded

import android.app.KeyguardManager
import android.content.Context
import android.content.pm.PackageManager.ApplicationInfoFlags
import android.content.pm.PackageManager.NameNotFoundException
import android.content.res.Configuration
import android.hardware.display.DisplayManager
import android.net.Uri
import android.os.Build
import android.os.IBinder
import android.os.RemoteException
import android.util.Log
import android.view.Display
import android.view.SurfaceControlViewHost
import android.view.View
import android.widget.photopicker.EmbeddedPhotoPickerFeatureInfo
import android.widget.photopicker.IEmbeddedPhotoPickerClient
import android.widget.photopicker.IEmbeddedPhotoPickerSession
import android.widget.photopicker.ParcelableException
import androidx.annotation.RequiresApi
import androidx.annotation.VisibleForTesting
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.flowWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.lifecycle.setViewTreeViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.navigationevent.NavigationEventDispatcher
import androidx.navigationevent.OnBackInvokedDefaultInput
import androidx.navigationevent.compose.LocalNavigationEventDispatcherOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import com.android.photopicker.core.Background
import com.android.photopicker.core.EmbeddedServiceComponent
import com.android.photopicker.core.Main
import com.android.photopicker.core.PhotopickerApp
import com.android.photopicker.core.banners.BannerManager
import com.android.photopicker.core.configuration.ConfigurationManager
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.events.Event
import com.android.photopicker.core.events.Events
import com.android.photopicker.core.events.LocalEvents
import com.android.photopicker.core.events.PhotopickerEventLogger
import com.android.photopicker.core.events.Telemetry
import com.android.photopicker.core.events.dispatchPhotopickerExpansionStateChangedEvent
import com.android.photopicker.core.events.dispatchReportPhotopickerApiInfoEvent
import com.android.photopicker.core.events.dispatchReportPhotopickerMediaItemStatusEvent
import com.android.photopicker.core.events.dispatchReportPhotopickerSessionInfoEvent
import com.android.photopicker.core.events.dispatchReportPickerSearchBarStatus
import com.android.photopicker.core.features.FeatureManager
import com.android.photopicker.core.features.LocalFeatureManager
import com.android.photopicker.core.selection.LocalSelection
import com.android.photopicker.core.selection.Selection
import com.android.photopicker.core.theme.PhotopickerTheme
import com.android.photopicker.core.user.UserMonitor
import com.android.photopicker.data.DataService
import com.android.photopicker.data.model.Media
import com.android.photopicker.extensions.requireSystemService
import com.android.photopicker.features.locationmetadata.LocationAwarePickerUriUtils
import com.android.photopicker.features.locationmetadata.LocationConsentDialogOverlay
import com.android.photopicker.features.locationmetadata.LocationMetadataFeature
import com.android.photopicker.features.locationmetadata.LocationMetadataTelemetryMapper
import com.android.photopicker.features.locationmetadata.LocationMetadataViewModel
import com.android.photopicker.features.locationmetadata.LocationSharingState
import com.android.photopicker.util.LocalLocalizationHelper
import com.android.photopicker.util.rememberLocalizationHelper
import dagger.Lazy
import dagger.hilt.EntryPoint
import dagger.hilt.EntryPoints
import dagger.hilt.InstallIn
import java.util.NoSuchElementException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.runningFold
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext

/** Alias that describes a factory function that creates a Session. */
internal typealias SessionFactory =
    (
        packageName: String,
        uid: Int,
        hostToken: IBinder,
        displayId: Int,
        width: Int,
        height: Int,
        featureInfo: EmbeddedPhotoPickerFeatureInfo,
        clientCallback: IEmbeddedPhotoPickerClient,
    ) -> Session

/**
 * Session object for a single session/instance of the Embedded Photopicker.
 *
 * This class manages a single session of the embedded Photopicker and resolves all hilt
 * dependencies for the Photopicker views that run underneath it. It also holds the
 * [SurfaceControlViewHost] and ensures that its resources are released when the session is closed.
 *
 * Additionally, the Session drives the [EmbeddedLifecycle] from Session creation and signals from
 * the client app, such as notifyVisibilityChanged, and ultimately destroys the lifecycle when the
 * session is closed.
 *
 * Note: An embedded session cannot be opened when the device screen is locked. Attempting to
 * instantiate a [Session] while keyguard is locked will invoke
 * [IEmbeddedPhotoPickerClient.onSessionError] and throw an [IllegalStateException].
 *
 * @property context The service context which will be used for initializing Photopicker and the
 *   associated ComposeView.
 * @property component the [EmbeddedServiceComponent] which contains this session's individual hilt
 * @property clientPackageName The package name of the client application that is opening the
 *   embedded photopicker.
 * @property clientUid The uid of the client application that is opening the embedded photopicker.
 * @property hostToken Binder token from the client for the [SurfaceControlViewHost].
 * @property displayId the displayId to locate the display for the [SurfaceControlViewHost]. This
 *   must resolve to a corresponding display in [DisplayManager] or an [IllegalArgumentException]
 *   will be thrown.
 * @property width the width in pixels of the embedded view
 * @property height the height in pixels of the embedded view
 * @property featureInfo The API featureInfo from the client to set in [photopickerConfiguration]
 * @property clientCallback The Binder IPC callback for the session to send signals to the client.
 *   dependencies.
 * @property grantUriPermission A function to grant URI permissions to the client package.
 * @property revokeUriPermission A function to revoke URI permissions from the client package.
 * @property onSessionClosed A callback function to be invoked when the session is closed.
 * @see [EmbeddedServiceModule] for dependency implementations
 */
@RequiresApi(Build.VERSION_CODES.UPSIDE_DOWN_CAKE)
open class Session(
    context: Context,
    private val component: EmbeddedServiceComponent,
    private val clientPackageName: String,
    private val clientUid: Int,
    private val hostToken: IBinder,
    private val displayId: Int,
    private val width: Int,
    private val height: Int,
    private val featureInfo: EmbeddedPhotoPickerFeatureInfo,
    private val clientCallback: IEmbeddedPhotoPickerClient,
    private val grantUriPermission: (packageName: String, uri: Uri) -> EmbeddedService.GrantResult,
    private val revokeUriPermission: (packageName: String, uri: Uri) -> EmbeddedService.GrantResult,
    private val onSessionClosed: (session: Session) -> Unit,
    // TODO(b/354929684): Replace AIDL implementations with wrapper classes.
) : IEmbeddedPhotoPickerSession.Stub(), IBinder.DeathRecipient {

    companion object {
        val TAG: String = "PhotopickerEmbeddedSession"
    }

    /**
     * Most dependencies are injected as [Dagger.Lazy] to avoid initializing classes in the wrong
     * order or before they are actually needed. This saves on initialization costs and ensures that
     * the sequence of initialization between [ConfigurationManager] -> [FeatureManager] flows in a
     * predictable manner.
     */
    @EntryPoint
    @InstallIn(EmbeddedServiceComponent::class)
    interface EmbeddedEntryPoint {

        @Background fun backgroundDispatcher(): CoroutineDispatcher

        fun bannerManager(): Lazy<BannerManager>

        fun configurationManager(): Lazy<ConfigurationManager>

        fun dataService(): Lazy<DataService>

        fun events(): Lazy<Events>

        fun featureManager(): Lazy<FeatureManager>

        fun lifecycle(): EmbeddedLifecycle

        @Main fun mainDispatcher(): CoroutineDispatcher

        @Main fun scope(): CoroutineScope

        @Background fun backgroundScope(): CoroutineScope

        fun selection(): Lazy<Selection<Media>>

        fun userMonitor(): Lazy<UserMonitor>

        fun viewModelFactory(): Lazy<EmbeddedViewModelFactory>
    }

    /** A set of Session specific dependencies that are only used by this session instance */
    private val _dependencies: EmbeddedEntryPoint =
        EntryPoints.get(component, EmbeddedEntryPoint::class.java)

    private val _embeddedViewLifecycle: EmbeddedLifecycle = _dependencies.lifecycle()
    private val _main: CoroutineDispatcher = _dependencies.mainDispatcher()
    private val _backgroundScope: CoroutineScope = _dependencies.backgroundScope()

    @VisibleForTesting(otherwise = VisibleForTesting.PRIVATE)
    lateinit var _locationMetadataViewModel: LocationMetadataViewModel

    private val isLocationMetadataFeatureEnabled: Boolean
        get() =
            _dependencies
                .featureManager()
                .get()
                .isFeatureEnabled(LocationMetadataFeature::class.java)

    // Wrap this in a lazy to prevent the [DataService] from getting initialized before the
    // ComposeView is started.
    // This flow is used to signal the UI when the DataService detects a provider update (or other
    // data change which should disrupt the UI)
    private val disruptiveDataNotification: Flow<Int> by lazy {
        _dependencies.dataService().get().disruptiveDataUpdateChannel.receiveAsFlow().runningFold(
            initial = 0
        ) { prev, _ ->
            prev + 1
        }
    }

    private val _host: SurfaceControlViewHost
    private val _view: ComposeView
    private val _stateManager: EmbeddedStateManager

    // Map to track the EXACT URI string that was granted to the client.
    // Key: The base mediaUri (e.g., content://media/picker/.../123)
    // Value: The granted URI (e.g., content://media/picker.location-true/.../123)
    private val grantedUrisMap = ConcurrentHashMap<Uri, Uri>()

    private var _viewAttachListener: View.OnAttachStateChangeListener? = null

    fun getView(): ComposeView = _view

    open val surfacePackage: SurfaceControlViewHost.SurfacePackage
        get() {
            return checkNotNull(_host.surfacePackage) { "SurfacePackage was null" }
        }

    /**
     * Whether the session is currently active and has active resources. Sessions cannot be
     * restarted once closed.
     */
    var isActive = AtomicBoolean(true)

    init {
        val keyguardManager = context.getSystemService(KeyguardManager::class.java)
        if (keyguardManager?.isKeyguardLocked == true) {
            // TODO(b/558732296):Provide mechanism or error guidance for Embedded Photopicker
            // client to dismiss keyguard.
            val exception =
                IllegalStateException(
                    "Cannot open EmbeddedPhotoPickerSession when device is locked."
                )
            try {
                clientCallback.onSessionError(ParcelableException(exception))
            } catch (e: RemoteException) {
                Log.e(TAG, "onSessionError failed: client binder is likely dead.", e)
            }
            isActive.set(false)
            throw exception
        }

        // Mark the [EmbeddedLifecycle] associated with the session as created when this class is
        // instantiated.
        runBlocking(_main) { _embeddedViewLifecycle.onCreate() }

        // After starting the Lifecycle, the next task is to initialize ConfigurationManager and
        // update the [PhotopickerConfiguration] with all the incoming parameters from the client
        // so that the configuration can be stable before the ComposeView & FeatureManager are
        // initialized.

        // Look up the client's package label for the Photopicker UI.
        val packageManager = context.getPackageManager()
        val clientPackageLabel =
            try {
                packageManager
                    .getApplicationLabel(
                        packageManager.getApplicationInfo(
                            clientPackageName,
                            ApplicationInfoFlags.of(0),
                        )
                    )
                    .toString() // convert CharSequence to String
            } catch (e: NameNotFoundException) {
                null
            }

        _dependencies
            .configurationManager()
            .get()
            .setCaller(
                callingPackage = clientPackageName,
                callingPackageUid = clientUid,
                callingPackageLabel = clientPackageLabel,
            )

        // Update the [PhotopickerConfiguration] associated with the session using the
        // [EmbeddedPhotopickerFeatureInfo].
        _dependencies.configurationManager().get().setEmbeddedPhotopickerFeatureInfo(featureInfo)

        // Configuration is now stable, so the view can be created.
        // NOTE: Do not update the configuration after this line, it will cause the UI to
        // re-initialize.
        Log.d(TAG, "EmbeddedConfiguration is stable, UI will now start.")

        if (isLocationMetadataFeatureEnabled) {
            _locationMetadataViewModel =
                androidx.lifecycle
                    .ViewModelProvider(
                        _embeddedViewLifecycle,
                        _dependencies.viewModelFactory().get(),
                    )
                    .get(LocationMetadataViewModel::class.java)
        }

        // Picker event logger starts listening for events dispatched throughout the session
        startListeningToTelemetryEvents()

        _view = createPhotopickerComposeView(context)

        val displayManager: DisplayManager = context.requireSystemService()
        val display = displayManager.getDisplay(displayId)
        if (display == null) {
            val exception =
                IllegalArgumentException(
                    "The displayId provided to openSession did not result in a valid display."
                )
            try {
                clientCallback.onSessionError(ParcelableException(exception))
            } catch (e: RemoteException) {
                Log.e(TAG, "onSessionError failed: client binder is likely dead.", e)
            }
            // Close the session to cleanup view/lifecycle
            runBlocking(_main) {
                _embeddedViewLifecycle.onStop()
                _embeddedViewLifecycle.onDestroy()
            }
            isActive.set(false)
            throw exception
        }

        _host = createSurfaceControlViewHost(context, display, hostToken)

        // This initialization should happen only after receiving the [_host]
        _stateManager =
            EmbeddedStateManager(
                host = _host,
                themeNightMode = featureInfo.themeNightMode,
                initialExpandedState = featureInfo.isPickerLaunchedInExpandedState,
            )

        setupViewAttachListenerForBackCallback()
        runBlocking(_main) { _host.setView(_view, width, height) }

        // Log the picker launch details
        reportPhotopickerApiInfo()

        reportPhotopickerSearchBarStatus()

        // Start listening to selection/deselection events for this Session so
        // we can grant/revoke permission to selected/deselected uris immediately.
        listenForSelectionEvents()

        // Initialize / Refresh the banner state.
        refreshBannerState()

        // Link death recipient on client callback to clean up the session resources
        // when client dies
        try {
            clientCallback.asBinder()?.linkToDeath(this, 0 /* flags*/)
        } catch (e: RemoteException) {
            this.binderDied()
        }
    }

    /**
     * Sets up a View attach state listener to attach the onBackInvokedCallback to the latest
     * [NavigationEventDispatcher] when the view is attached.
     */
    private fun setupViewAttachListenerForBackCallback() {
        // Store the listener so we can remove it on close to prevent memory leaks
        val listener =
            object : View.OnAttachStateChangeListener {
                override fun onViewAttachedToWindow(v: View) {
                    Log.d(TAG, "onViewAttachedToWindow")
                    val dispatcher = _view.findOnBackInvokedDispatcher()
                    if (dispatcher != null) {
                        _embeddedViewLifecycle.navigationEventDispatcher.addInput(
                            OnBackInvokedDefaultInput(dispatcher),
                            NavigationEventDispatcher.PRIORITY_DEFAULT,
                        )
                    } else {
                        Log.w(TAG, "findOnBackInvokedDispatcher returned null on view attach")
                    }
                }

                override fun onViewDetachedFromWindow(v: View) {
                    Log.d(TAG, "onViewDetachedFromWindow")
                }
            }
        _viewAttachListener = listener
        _view.addOnAttachStateChangeListener(listener)
    }

    override fun close() {
        if (!isActive.get()) {
            // session is already closed and the binder is still alive
            if (clientCallback.asBinder()?.isBinderAlive() ?: false) {
                callClosedSessionError()
            }
            return
        }
        Log.d(TAG, "Session close was requested")

        // Closing this session, and it can never be reactivated.
        isActive.set(false)

        // Call the callback to remove the session from service list
        onSessionClosed(this)

        if (isLocationMetadataFeatureEnabled) {
            // Explicitly clear the URI tracking map to free memory
            grantedUrisMap.clear()
        }

        // Log the final state of the session
        reportSessionInfo()

        // Mark the [EmbeddedLifecycle] associated with the session as destroyed when this class is
        // closed. Block until the call is complete to ensure the lifecycle is marked as destroyed.
        runBlocking(_main) {
            // Clean up the attach listener to prevent memory leaks
            _viewAttachListener?.let { _view.removeOnAttachStateChangeListener(it) }
            _viewAttachListener = null

            // Safely persist the user's location sharing choice before the underlying
            // SurfaceControlViewHost and lifecycle are completely destroyed.
            if (isLocationMetadataFeatureEnabled) {
                try {
                    _locationMetadataViewModel.persistLocationSharingChoice()
                } catch (e: Exception) {
                    Log.w(TAG, "Failed to persist location choice during session close", e)
                }
            }

            try {
                clientCallback.asBinder()?.unlinkToDeath(this@Session, 0)
            } catch (e: NoSuchElementException) {
                Log.w(TAG, "Failed to unlink death recipient during close", e)
            }
            _view.disposeComposition()
            _view.setViewTreeLifecycleOwner(null)
            _view.setViewTreeViewModelStoreOwner(null)
            _view.setViewTreeSavedStateRegistryOwner(null)
            _host.release()
            _embeddedViewLifecycle.onDestroy()
        }
    }

    override fun binderDied() {
        Log.d(TAG, "Client is no longer active. Cleaning up the session resources")
        if (isActive.get()) {
            // Binder died here, so close session
            close()
        }
    }

    /**
     * Creates the [SurfaceControlViewHost] which owns the [SurfacePackage] that will be used for
     * remote rendering the Photopicker's [ComposeView] inside the client app's [SurfaceView].
     *
     * SurfaceControlViewHost needs to be created on the Main thread, so this method will spawn a
     * coroutine on the @Main dispatcher and block until that coroutine has completed.
     *
     * @param context The service context
     * @param display the display for the [SurfaceControlViewHost].
     * @param hostToken A [Binder] token from the client to pass to the [SurfaceControlViewHost]
     */
    private fun createSurfaceControlViewHost(
        context: Context,
        display: Display,
        hostToken: IBinder,
    ): SurfaceControlViewHost {
        return runBlocking(_main) { SurfaceControlViewHost(context, display, hostToken) }
    }

    /**
     * Creates a ComposeView, and sets the internal content to the EmbeddedPhotopicker UI entrypoint
     * in the compose tree.
     *
     * NOTE: This method will start the UI immediately after view creation, so the
     * [PhotopickerConfiguration] should be stable before starting the UI.
     *
     * @param context The service context
     * @return A [ComposeView] that has the Photopicker compose UI running inside.
     */
    @OptIn(ExperimentalFoundationApi::class)
    private fun createPhotopickerComposeView(context: Context): ComposeView {
        // Creates embedded photopicker view and wraps it in [ComposeView].
        // This view is then wrapped in SurfacePackage by the [Session] and sent to client.
        return runBlocking(_main) {
            val composeView =
                ComposeView(context).apply {
                    _dependencies.lifecycle().attachView(this)
                    setViewCompositionStrategy(
                        ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed
                    )
                    setContent {
                        val photopickerConfiguration by
                            _dependencies
                                .configurationManager()
                                .get()
                                .configuration
                                .collectAsStateWithLifecycle()

                        val embeddedState by _stateManager.state.collectAsStateWithLifecycle()

                        // Provide values to the entire compose stack.
                        CompositionLocalProvider(
                            LocalFeatureManager provides _dependencies.featureManager().get(),
                            LocalPhotopickerConfiguration provides photopickerConfiguration,
                            LocalSelection provides _dependencies.selection().get(),
                            LocalEvents provides _dependencies.events().get(),

                            // Embedded photopicker specific providers
                            LocalEmbeddedLifecycle provides _embeddedViewLifecycle,
                            LocalViewModelStoreOwner provides _embeddedViewLifecycle,
                            LocalNavigationEventDispatcherOwner provides _embeddedViewLifecycle,
                            LocalEmbeddedState provides embeddedState,
                            LocalLocalizationHelper provides rememberLocalizationHelper(),
                        ) {
                            val currentEmbeddedState =
                                checkNotNull(LocalEmbeddedState.current) {
                                    "Embedded state cannot be null when runtime env is embedded."
                                }
                            PhotopickerTheme(
                                isDarkTheme = currentEmbeddedState.isDarkTheme,
                                config = photopickerConfiguration,
                            ) {
                                PhotopickerApp(
                                    disruptiveDataNotification = disruptiveDataNotification,
                                    onMediaSelectionConfirmed = {
                                        _backgroundScope.launch { onMediaSelectionConfirmed() }
                                    },
                                )

                                /**
                                 * Shows a user consent dialog when the calling app requests
                                 * location metadata for the first time.
                                 *
                                 * This dialog is shown only once per app upon its first request for
                                 * location metadata, asking the user for their location sharing
                                 * preference. While this dialog is visible, and until the user
                                 * makes a choice, all interactions with the underlying PhotoPicker
                                 * surface are blocked.
                                 *
                                 * After the user makes their choice, the location button status is
                                 * updated accordingly. The user can subsequently change their
                                 * choice at any time using the location button on the PhotoPicker.
                                 */
                                if (isLocationMetadataFeatureEnabled) {
                                    LocationConsentDialogOverlay(_locationMetadataViewModel)
                                }
                            }
                        }
                    }
                }
            Log.d(TAG, "ComposeView is ready.")
            // Mark the [EmbeddedLifecycle] associated with the session as resumed when
            // creating [ComposeView] for embedded content.
            _embeddedViewLifecycle.onStart()
            _embeddedViewLifecycle.onResume()
            composeView
        }
    }

    /**
     * A collector that starts for a Session in embedded mode. This collector will grant/revoke uri
     * permission when item is selected/deselected respectively.
     *
     * It emits both the previous and new selection of media items.
     */
    fun listenForSelectionEvents() {
        _backgroundScope.launch {
            _dependencies
                .selection()
                .get()
                .flow
                .flowWithLifecycle(_embeddedViewLifecycle.lifecycle, Lifecycle.State.STARTED)
                .runningFold(initial = emptySet<Media>()) { _prevSelection, _newSelection ->
                    // Get list of items removed/deselected by user so that we can revoke access to
                    // those uris.
                    var unselectedMedia: Set<Media> = _prevSelection.subtract(_newSelection)
                    Log.d(TAG, "Revoking uri permission to $unselectedMedia")

                    // Get list of items added/selected by user so that we can grant access to
                    // those uris.
                    var newlySelectedMedia: Set<Media> = _newSelection.subtract(_prevSelection)
                    Log.d(TAG, "Granting uri permission to $newlySelectedMedia")

                    val grantedUris: MutableList<Uri> = mutableListOf()
                    val revokedUris: MutableList<Uri> = mutableListOf()

                    val config = _dependencies.configurationManager().get().configuration.value

                    val locationState =
                        if (isLocationMetadataFeatureEnabled) {
                            _locationMetadataViewModel.locationSharingState.value
                        } else null

                    // If the user's location sharing preference is not yet initialized
                    // (Uninitialized), is still loading (Loading), or no user choice preference is
                    // found yet (Crash/NoState), location sharing will default to false.
                    val isLocationSharedByUser =
                        (locationState as? LocationSharingState.Loaded)?.isLocationEnabled ?: false

                    val shouldModifyUrisForLocation =
                        isLocationMetadataFeatureEnabled &&
                            config.locationMetadataAccessRequested &&
                            isLocationSharedByUser

                    // Grant uri to newly selected media and notify client
                    newlySelectedMedia.iterator().forEach { item ->
                        val uriToGrant =
                            if (shouldModifyUrisForLocation)
                                LocationAwarePickerUriUtils.modifyUriForLocation(item.mediaUri)
                            else item.mediaUri

                        val result = grantUriPermission(clientPackageName, uriToGrant)
                        if (result == EmbeddedService.GrantResult.SUCCESS) {
                            grantedUris.add(uriToGrant)

                            // Track the modified string!
                            grantedUrisMap[item.mediaUri] = uriToGrant

                            // Report media item selected
                            reportMediaItemStatus(item, Telemetry.MediaStatus.SELECTED)
                        } else {
                            Log.w(
                                TAG,
                                "Error granting permission to uri $uriToGrant " +
                                    "for package $clientPackageName",
                            )
                        }
                    }

                    // Revoke uri to newly selected media and notify client
                    unselectedMedia.iterator().forEach { item ->
                        // Look up the exact modified URI we granted from the map.
                        // Fallback to the base mediaUri if it isn't in the map.
                        val uriToRevoke = grantedUrisMap[item.mediaUri] ?: item.mediaUri

                        val result = revokeUriPermission(clientPackageName, uriToRevoke)
                        if (result == EmbeddedService.GrantResult.SUCCESS) {
                            revokedUris.add(uriToRevoke)

                            // Remove from tracking map
                            grantedUrisMap.remove(item.mediaUri)

                            // Report media item unselected
                            reportMediaItemStatus(item, Telemetry.MediaStatus.UNSELECTED)
                        } else {
                            Log.w(
                                TAG,
                                "Error revoking permission to uri $uriToRevoke " +
                                    "for package $clientPackageName",
                            )
                        }
                    }

                    // notify client about final selection
                    if (grantedUris.isNotEmpty()) {
                        try {
                            clientCallback.onUriPermissionGranted(grantedUris)
                        } catch (e: RemoteException) {
                            Log.e(TAG, "Failed to notify client of new permission grants", e)
                        }
                    }
                    if (revokedUris.isNotEmpty()) {
                        try {
                            clientCallback.onUriPermissionRevoked(revokedUris)
                        } catch (e: RemoteException) {
                            Log.e(TAG, "Failed to notify client of revoked permission grants", e)
                        }
                    }

                    // Update previous selection to current flow
                    _newSelection
                }
                .collect()
        }
    }

    override fun notifyVisibilityChanged(isVisible: Boolean) {
        if (!isActive.get()) {
            callClosedSessionError()
            return
        }
        Log.d(TAG, "Session visibility has changed: $isVisible")
        when (isVisible) {
            true ->
                runBlocking(_main) {
                    _embeddedViewLifecycle.onResume()

                    // Refresh the banner state, it's possible that the external state has changed
                    // if the activity is returning from the background.
                    refreshBannerState()
                }
            false -> runBlocking(_main) { _embeddedViewLifecycle.onStop() }
        }
    }

    override fun notifyResized(width: Int, height: Int) {
        if (!isActive.get()) {
            callClosedSessionError()
            return
        }
        _dependencies.scope().launch {
            withContext(_main) {
                _host.relayout(width, height)
                _stateManager.triggerRecompose()
            }
        }
    }

    override fun notifyConfigurationChanged(configuration: Configuration?) {
        if (!isActive.get()) {
            callClosedSessionError()
            return
        }
        if (configuration == null) return

        // Check for the theme override in featureInfo.
        // If not overridden, compute the theme using the configuration.uiMode night mask value
        // and update the same in _stateManager.
        if (featureInfo.themeNightMode == Configuration.UI_MODE_NIGHT_UNDEFINED) {
            val isNewThemeDark =
                (configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) ==
                    Configuration.UI_MODE_NIGHT_YES

            // Update embedded state manager
            _stateManager.setIsDarkTheme(isNewThemeDark)
        }

        // Pass the configuration change along to the view
        _view.dispatchConfigurationChanged(configuration)
    }

    override fun notifyPhotopickerExpanded(isExpanded: Boolean) {
        if (!isActive.get()) {
            callClosedSessionError()
            return
        }

        // Log picker expanded / collapsed
        reportPhotopickerExpansionStateChanged(isExpanded)

        _stateManager.setIsExpanded(isExpanded)
    }

    override fun requestRevokeUriPermission(uris: List<Uri>) {
        if (!isActive.get()) {
            callClosedSessionError()
            return
        }

        _backgroundScope.launch {
            val deselectedMediaItems =
                _dependencies.selection().get().snapshot().filter { media ->
                    uris.contains(media.mediaUri)
                }

            _dependencies.selection().get().removeAll(deselectedMediaItems)

            // Report media item unselected
            deselectedMediaItems.forEach { item ->
                reportMediaItemStatus(item, Telemetry.MediaStatus.UNSELECTED)
            }
        }
    }

    private fun callClosedSessionError() {
        try {
            clientCallback.onSessionError(
                ParcelableException(
                    IllegalStateException(
                        "Attempted to use a session that has already been closed."
                    )
                )
            )
        } catch (e: RemoteException) {
            Log.e(TAG, "onSessionError failed: client binder is likely dead.", e)
        }
    }

    private suspend fun onMediaSelectionConfirmed() {
        // Safely wait for the user's location preference to save to the database before
        // notifying the host app that the session is complete.
        if (isLocationMetadataFeatureEnabled) {
            _locationMetadataViewModel.persistLocationSharingChoice()
        }

        try {
            clientCallback.onSelectionComplete()
        } catch (e: RemoteException) {
            Log.e(TAG, "onSelectionComplete failed: client binder is likely dead.", e)
        }
    }

    private fun refreshBannerState() {
        _backgroundScope.launch {
            // Always ensure providers before requesting a banner refresh, banners depend on
            // having accurate provider information to generate the correct banners.
            _dependencies.dataService().get().ensureProviders()
            _dependencies.bannerManager().get().refreshBanners()
        }
    }

    // ---------- Begin Telemetry event functions ----------

    /** Picker event logger starts listening for events dispatched throughout the session */
    private fun startListeningToTelemetryEvents() {
        PhotopickerEventLogger(_dependencies.dataService())
            .start(
                scope = _backgroundScope,
                backgroundDispatcher = _dependencies.backgroundDispatcher(),
                events = _dependencies.events().get(),
            )
    }

    /** Log the picker launch details by dispatching [Event.ReportPhotopickerApiInfo] */
    private fun reportPhotopickerApiInfo() {
        dispatchReportPhotopickerApiInfoEvent(
            coroutineScope = _backgroundScope,
            lazyEvents = _dependencies.events(),
            photopickerConfiguration =
                _dependencies.configurationManager().get().configuration.value,
            lazyFeatureManager = _dependencies.featureManager(),
        )
    }

    private fun reportPhotopickerSearchBarStatus() {
        dispatchReportPickerSearchBarStatus(
            coroutineScope = _backgroundScope,
            lazyEvents = _dependencies.events(),
            photopickerConfiguration =
                _dependencies.configurationManager().get().configuration.value,
            lazyFeatureManager = _dependencies.featureManager(),
        )
    }

    /** Dispatch [Event.ReportPhotopickerSessionInfo] to log the final state of the session */
    private fun reportSessionInfo() {
        val pickerStatus =
            if (_dependencies.selection().get().flow.value.isNotEmpty())
                Telemetry.PickerStatus.CONFIRMED
            else Telemetry.PickerStatus.CANCELED

        val isLocationMetadataAccessRequested =
            _dependencies
                .configurationManager()
                .get()
                .configuration
                .value
                .locationMetadataAccessRequested

        val locationButtonInitialState =
            if (isLocationMetadataFeatureEnabled && isLocationMetadataAccessRequested) {
                LocationMetadataTelemetryMapper.map(
                    state = _locationMetadataViewModel.locationSharingInitialState.value
                )
            } else {
                Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNSPECIFIED
            }

        val locationButtonFinalState =
            if (isLocationMetadataFeatureEnabled && isLocationMetadataAccessRequested) {
                LocationMetadataTelemetryMapper.map(
                    state = _locationMetadataViewModel.locationSharingState.value
                )
            } else {
                Telemetry.LocationSharingState.LOCATION_SHARING_STATE_UNSPECIFIED
            }

        dispatchReportPhotopickerSessionInfoEvent(
            coroutineScope = _backgroundScope,
            lazyEvents = _dependencies.events(),
            photopickerConfiguration =
                _dependencies.configurationManager().get().configuration.value,
            lazyDataService = _dependencies.dataService(),
            lazyUserMonitor = _dependencies.userMonitor(),
            lazyMediaSelection = _dependencies.selection(),
            pickerStatus = pickerStatus,
            locationButtonInitialState = locationButtonInitialState,
            locationButtonFinalState = locationButtonFinalState,
        )
    }

    /** Dispatch [Event.ReportPhotopickerMediaItemStatus] to log media item selected / unselected */
    private fun reportMediaItemStatus(item: Media, mediaStatus: Telemetry.MediaStatus) {
        val pickerSize =
            if (_stateManager.state.value.isExpanded) Telemetry.PickerSize.EXPANDED
            else Telemetry.PickerSize.COLLAPSED

        dispatchReportPhotopickerMediaItemStatusEvent(
            coroutineScope = _backgroundScope,
            lazyEvents = _dependencies.events(),
            photopickerConfiguration =
                _dependencies.configurationManager().get().configuration.value,
            mediaItem = item,
            mediaStatus = mediaStatus,
            pickerSize = pickerSize,
        )
    }

    /** Dispatch [Event.LogPhotopickerUIEvent] to log picker expanded / collapsed */
    private fun reportPhotopickerExpansionStateChanged(isExpanded: Boolean) {
        dispatchPhotopickerExpansionStateChangedEvent(
            coroutineScope = _backgroundScope,
            lazyEvents = _dependencies.events(),
            photopickerConfiguration =
                _dependencies.configurationManager().get().configuration.value,
            isExpanded = isExpanded,
        )
    }

    // ---------- End Telemetry event functions ----------
}
