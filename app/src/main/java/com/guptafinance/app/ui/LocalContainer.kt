package com.guptafinance.app.ui

import androidx.compose.runtime.staticCompositionLocalOf
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.viewModelFactory
import com.guptafinance.app.AppContainer

/**
 * The dependency graph, reachable from any composable.
 *
 * A CompositionLocal rather than a parameter threaded through every screen: the graph is
 * a process-wide singleton that never changes during a composition, and passing it down
 * fifteen call sites would add a parameter to every screen signature to serve the two or
 * three that build a ViewModel.
 *
 * `staticCompositionLocalOf` because it genuinely never changes — reads do not need to be
 * tracked. The default throws rather than building a container, since a container built
 * outside [com.guptafinance.app.ui.MainActivity] would open a second connection to the
 * database and a second DataStore, and DataStore throws on the second one anyway.
 */
val LocalAppContainer = staticCompositionLocalOf<AppContainer> {
    error("LocalAppContainer read outside MainActivity's content")
}

/**
 * Builds a one-off [ViewModelProvider.Factory] for a ViewModel with constructor arguments.
 *
 * The alternative in a no-Hilt app is a `companion object` factory on every ViewModel, which
 * is the same six lines repeated a dozen times. This collapses them to one:
 *
 * ```
 * val vm: HomeViewModel = viewModel(factory = vmFactory { HomeViewModel(container) })
 * ```
 *
 * `crossinline` because the lambda is stored in the factory and called later, off the stack
 * of this function — a non-local return out of it would return from a frame that is gone.
 */
inline fun <reified VM : ViewModel> vmFactory(
    crossinline build: () -> VM,
): ViewModelProvider.Factory = viewModelFactory { initializer { build() } }
