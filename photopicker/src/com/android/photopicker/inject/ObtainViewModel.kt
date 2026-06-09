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
package com.android.photopicker.core

import android.util.Log
import androidx.activity.ComponentActivity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.ui.platform.LocalContext
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelStoreOwner
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.viewmodel.compose.LocalViewModelStoreOwner
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.compose.LocalSavedStateRegistryOwner
import com.android.photopicker.core.configuration.LocalPhotopickerConfiguration
import com.android.photopicker.core.configuration.PhotopickerRuntimeEnv
import com.android.photopicker.core.embedded.LocalEmbeddedLifecycle
import com.android.providers.media.flags.Flags

/**
 * A composable function that obtains the requested [ViewModel] based on the current
 * [PhotopickerRuntimeEnv]. This will re-use existing view models in the current [ViewModelStore]'s
 * context, or create a new view model if the correct type cannot be found.
 *
 * This should be used in place of all other view model constructors, both [hiltViewModel] and
 * [viewModel] as well as directly calling a ViewModel's public constructor. This ensures the
 * created view model is properly re-used, and it is cleared when the ViewModelStore is cleared.
 *
 * @param <VM> the type of the viewModel to obtain
 * @param isSessionScoped boolean value indicating if a session-scoped instance of this ViewModel
 *   type is required (session is Activity in activity mode, and EmbeddedLifecycle in embedded mode)
 * @return the current instance of the view model, or a newly created view model if none existed in
 *   the [ViewModelStore]
 */
@Composable
inline fun <reified VM : ViewModel> obtainViewModel(isSessionScoped: Boolean = false): VM {
    val configuration = LocalPhotopickerConfiguration.current
    var viewModel: VM =
        when (configuration.runtimeEnv) {
            // When the current runtime is embedded, override the current ViewModelStore to use
            // the [LocalEmbeddedLifecycle]'s store, and rely on the [EmbeddedViewModelFactory]
            // to create and inject view models.
            PhotopickerRuntimeEnv.EMBEDDED -> {
                val embeddedLifecycle = LocalEmbeddedLifecycle.current
                checkNotNull(embeddedLifecycle) {
                    "Cannot obtain view models in embedded runtime when" +
                        " LocalEmbeddedLifecycle is not set."
                }
                var embeddedViewModel: VM? = null
                // In Embedded mode, we don't have a standard Activity. By default, we scope
                // ViewModels to the session-scoped [EmbeddedLifecycle] (Activity-equivalent).
                // However, if the ViewModel is route-scoped (isSessionScoped = false), we try
                // to retrieve the current [NavBackStackEntry] from the Compose tree.
                // In Jetpack Navigation Compose, [NavHost] provides the current [NavBackStackEntry]
                // as the [LocalViewModelStoreOwner] via [NavBackStackEntry.LocalOwnersProvider].
                val shouldUseNavigationScope =
                    !isSessionScoped && Flags.photopickerLatencyImprovementsPhaseOne()

                val viewModelStoreOwner: ViewModelStoreOwner =
                    if (shouldUseNavigationScope) {
                        val currentOwner = LocalViewModelStoreOwner.current
                        if (currentOwner == null || currentOwner == embeddedLifecycle) {
                            Log.w(
                                "ObtainViewModel",
                                "Route-scoped ViewModel (${VM::class.simpleName}) requested but no " +
                                    "navigation owner found. Falling back to session scope.",
                            )
                        }
                        currentOwner ?: embeddedLifecycle
                    } else {
                        embeddedLifecycle
                    }

                val lifecycleOwner: LifecycleOwner =
                    if (shouldUseNavigationScope) {
                        (viewModelStoreOwner as? LifecycleOwner) ?: embeddedLifecycle
                    } else {
                        embeddedLifecycle
                    }

                val savedStateRegistryOwner: SavedStateRegistryOwner =
                    if (shouldUseNavigationScope) {
                        (viewModelStoreOwner as? SavedStateRegistryOwner) ?: embeddedLifecycle
                    } else {
                        embeddedLifecycle
                    }

                CompositionLocalProvider(
                    LocalViewModelStoreOwner provides viewModelStoreOwner,
                    LocalLifecycleOwner provides lifecycleOwner,
                    LocalSavedStateRegistryOwner provides savedStateRegistryOwner,
                ) {
                    embeddedViewModel =
                        viewModel(
                            viewModelStoreOwner,
                            factory = embeddedLifecycle.defaultViewModelProviderFactory,
                        )
                }
                // This should never actually be null, as the [EmbeddedViewModelFactory] will throw
                // an error rather than return a null value, but we need to de-null the type before
                // returning it to the calling composable.
                checkNotNull(embeddedViewModel) {
                    "Unable to obtain viewmodel from embedded factory: ${VM::class.simpleName}"
                }
            }
            // When the current run time is activity, rely on the standard hiltViewModel injection,
            // which scopes the view model to the navigation graph's current backstack entry.
            // However, if a session-scoped (embedded or activity-scoped) instance of the ViewModel
            // is required, we prevent the call from going to the ViewModelStore of the navigation
            // graph's current backstack entry and directly fetch the instance scoped to the
            // activity context (obtained from the activity's ViewModelStoreOwner). An example usage
            // here is the SearchViewModel.
            PhotopickerRuntimeEnv.ACTIVITY,
            PhotopickerRuntimeEnv.DESKTOP -> {
                if (isSessionScoped) {
                    val activity = LocalContext.current as? ComponentActivity
                    checkNotNull(activity) {
                        "Cannot obtain the session-scoped (activity-scoped) ViewModel when current context is " +
                            "not a ComponentActivity."
                    }
                    var activityScopedViewModel: VM? = null
                    CompositionLocalProvider(
                        LocalViewModelStoreOwner provides activity,
                        LocalLifecycleOwner provides activity,
                        LocalSavedStateRegistryOwner provides activity,
                    ) {
                        activityScopedViewModel =
                            viewModel(activity, factory = activity.defaultViewModelProviderFactory)
                    }
                    checkNotNull(activityScopedViewModel) {
                        "Unable to obtain session-scoped (activity-scoped)" +
                            " ViewModel for Activity: ${VM::class.simpleName}"
                    }
                } else {
                    hiltViewModel()
                }
            }
        }
    return viewModel
}
