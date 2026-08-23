package com.guptafinance.app.ui

import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.guptafinance.app.appContainer
import com.guptafinance.app.data.repo.AppSettings
import com.guptafinance.app.data.repo.ThemeChoice
import com.guptafinance.app.ui.lock.AppLockGate
import com.guptafinance.app.ui.theme.GuptaFinanceTheme
import com.guptafinance.app.widget.GuptaWidget
import kotlinx.coroutines.launch

/**
 * The only Activity in the app.
 *
 * It extends [FragmentActivity] rather than `ComponentActivity` for exactly one reason:
 * `BiometricPrompt` accepts a `FragmentActivity` and nothing else, because it hosts its own
 * dialog fragment. The alternatives were worse — hand-rolling
 * `KeyguardManager.createConfirmDeviceCredentialIntent()` gives up fingerprint support on the
 * devices that have it, and `FingerprintManager` was deprecated in API 28. `FragmentActivity`
 * still extends `androidx.activity.ComponentActivity`, so `setContent` and edge-to-edge work
 * unchanged; the cost is one extra dependency.
 */
class MainActivity : FragmentActivity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        // Called before super so the window flags are in place before the first frame is
        // measured; calling it afterwards can produce one frame with the old insets.
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val container = appContainer

        setContent {
            // Lifecycle-aware so a backgrounded app stops collecting preferences it cannot
            // draw. The initial value matters: without it the first composition would have no
            // settings at all and would flash the light theme at a dark-theme user.
            val settings by container.settings.settings
                .collectAsStateWithLifecycle(initialValue = AppSettings())

            val dark = when (settings.theme) {
                ThemeChoice.SYSTEM -> isSystemInDarkTheme()
                ThemeChoice.LIGHT -> false
                ThemeChoice.DARK -> true
            }

            GuptaFinanceTheme(darkTheme = dark) {
                CompositionLocalProvider(LocalAppContainer provides container) {
                    AppLockGate(
                        activity = this,
                        enabled = settings.appLockEnabled,
                        graceSeconds = settings.appLockGraceSeconds,
                    ) {
                        GuptaApp()
                    }
                }
            }
        }
    }

    /**
     * Refreshes the widget as the app leaves the foreground.
     *
     * This is where the numbers are known to have settled: whatever the user added, confirmed or
     * deleted is committed by now. Updating on every write instead would redraw the home screen
     * several times while they are typing an amount, for no benefit to anyone.
     */
    override fun onStop() {
        super.onStop()
        // The application scope, not a lifecycle scope — the point is for this to finish after the
        // Activity has stopped.
        appContainer.applicationScope.launch { GuptaWidget.refresh(applicationContext) }
    }
}
