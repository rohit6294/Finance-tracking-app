package com.guptafinance.app.ui.lock

import androidx.biometric.BiometricManager
import androidx.biometric.BiometricPrompt
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
// From lifecycle rather than compose.ui: the compose.ui copy is deprecated in favour of this
// one, and only this one is guaranteed to still be there in a future Compose release.
import androidx.lifecycle.compose.LocalLifecycleOwner

/**
 * Hides the ledger behind the device's own fingerprint or PIN.
 *
 * Two decisions worth stating.
 *
 * **The app has no PIN of its own.** It authenticates with `DEVICE_CREDENTIAL`, which means the
 * user's real screen lock. Inventing an app PIN would mean storing a secret this app is not
 * qualified to store, and would create a way to be locked out of your own records forever with
 * no reset path — there is no server to recover from.
 *
 * **A grace period, not an instant lock.** Re-prompting the moment the app loses focus is why
 * people switch app locks off: checking an amount in the SMS app and coming back should not
 * cost a fingerprint. The window is [graceSeconds] and defaults to a minute.
 *
 * If the device has no fingerprint *and* no screen lock set, this gate lets the user straight
 * through rather than trapping them: refusing to open would make the app unusable for a
 * setting the app cannot change.
 */
@Composable
fun AppLockGate(
    activity: FragmentActivity,
    enabled: Boolean,
    graceSeconds: Int,
    content: @Composable () -> Unit,
) {
    if (!enabled) {
        content()
        return
    }

    val canAuthenticate = remember(activity) {
        BiometricManager.from(activity).canAuthenticate(ALLOWED) == BiometricManager.BIOMETRIC_SUCCESS
    }
    if (!canAuthenticate) {
        content()
        return
    }

    var unlocked by remember { mutableStateOf(false) }
    var prompting by remember { mutableStateOf(false) }
    var lastUnlockedAt by remember { mutableLongStateOf(0L) }
    var lastError by remember { mutableStateOf<String?>(null) }

    // Re-lock on the way back to the foreground, not on the way out. Deciding at ON_STOP would
    // mean the check runs while the app is invisible and the grace window has not yet elapsed;
    // deciding at ON_START asks the only question that matters — has it been too long?
    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner, graceSeconds) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_START && unlocked) {
                val elapsed = System.currentTimeMillis() - lastUnlockedAt
                if (elapsed > graceSeconds * 1_000L) unlocked = false
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    LaunchedEffect(unlocked) {
        if (!unlocked && !prompting) prompting = true
    }

    if (prompting && !unlocked) {
        LaunchedEffect(Unit) {
            authenticate(
                activity = activity,
                onSuccess = {
                    lastUnlockedAt = System.currentTimeMillis()
                    unlocked = true
                    prompting = false
                    lastError = null
                },
                onFailed = { message ->
                    prompting = false
                    lastError = message
                },
            )
        }
    }

    if (unlocked) {
        content()
    } else {
        LockedScreen(
            error = lastError,
            onRetry = {
                lastError = null
                prompting = true
            },
        )
    }
}

@Composable
private fun LockedScreen(error: String?, onRetry: () -> Unit) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
        modifier = Modifier.fillMaxSize().padding(32.dp),
    ) {
        Text(text = "🔒", style = MaterialTheme.typography.displayMedium)
        Text(
            text = "Gupta Finance is locked",
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.padding(top = 12.dp),
        )
        Text(
            text = error ?: "Unlock with your fingerprint or screen lock to continue.",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp),
        )
        Button(onClick = onRetry, modifier = Modifier.padding(top = 20.dp)) { Text("Unlock") }
    }
}

/**
 * `BIOMETRIC_WEAK or DEVICE_CREDENTIAL`.
 *
 * Weak rather than strong because this gate protects a private record, not a key: requiring
 * `BIOMETRIC_STRONG` would refuse face unlock on a large number of Indian mid-range phones and
 * push those users onto the PIN every single time for no security the threat model needs.
 */
private const val ALLOWED =
    BiometricManager.Authenticators.BIOMETRIC_WEAK or
        BiometricManager.Authenticators.DEVICE_CREDENTIAL

private fun authenticate(
    activity: FragmentActivity,
    onSuccess: () -> Unit,
    onFailed: (String?) -> Unit,
) {
    val executor = ContextCompat.getMainExecutor(activity)
    val prompt = BiometricPrompt(
        activity,
        executor,
        object : BiometricPrompt.AuthenticationCallback() {
            override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                onSuccess()
            }

            override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                // A cancel is not an error worth reporting — the user chose it, and showing
                // "Authentication error" for their own back press reads as a bug.
                val silent = errorCode == BiometricPrompt.ERROR_USER_CANCELED ||
                    errorCode == BiometricPrompt.ERROR_NEGATIVE_BUTTON ||
                    errorCode == BiometricPrompt.ERROR_CANCELED
                onFailed(if (silent) null else errString.toString())
            }
        },
    )
    val info = BiometricPrompt.PromptInfo.Builder()
        .setTitle("Unlock Gupta Finance")
        .setSubtitle("Your records stay on this phone")
        .setAllowedAuthenticators(ALLOWED)
        // No negative button: setAllowedAuthenticators including DEVICE_CREDENTIAL makes one
        // illegal, because the PIN fallback occupies that slot.
        .build()
    prompt.authenticate(info)
}
