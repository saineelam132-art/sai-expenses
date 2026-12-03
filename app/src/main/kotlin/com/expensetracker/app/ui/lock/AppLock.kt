package com.expensetracker.app.ui.lock

import android.content.Context
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_WEAK
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.fragment.app.FragmentActivity

/** What the device can actually do, which decides what the lock screen offers. */
enum class LockCapability {
    /** A fingerprint or face is enrolled. The prompt offers it, with the device PIN behind it. */
    BIOMETRIC_AND_CREDENTIAL,

    /** No biometric enrolled or no sensor, but a PIN, pattern or password is set. The prompt
     * asks for that instead — never for a fingerprint that cannot be given. */
    CREDENTIAL_ONLY,

    /** The device has no lock of any kind. There is nothing to authenticate against, so the app
     * cannot lock itself and says so rather than trapping the user behind a prompt that can
     * never be satisfied. */
    NOTHING_ENROLLED,
}

/**
 * Wraps [BiometricManager]/[BiometricPrompt] — the same system dialog banking apps use — and
 * answers the one question the lock screen needs: what can this device authenticate with?
 *
 * **Why the authenticator set is chosen rather than fixed.** Asking for
 * `BIOMETRIC_WEAK or DEVICE_CREDENTIAL` on a device with no enrolled fingerprint is the standard
 * way to get stuck: on some versions the prompt reports an error immediately, on others it shows
 * a fingerprint dialog nothing can satisfy. So the capability is queried first and the request is
 * built to match — biometric with a credential fallback where that exists, a credential-only
 * prompt where it does not. That is the "detect this case and don't offer biometric at all if
 * it's unavailable" requirement, and it is also what stops an emulator with no sensor from
 * locking the user out of their own app.
 *
 * BIOMETRIC_WEAK rather than BIOMETRIC_STRONG: strong excludes face unlock and some perfectly
 * normal fingerprint sensors, and the app is not using the authentication to unwrap a key — it is
 * gating a screen, which is what weak is for.
 */
object AppLock {

    private const val ALLOWED = BIOMETRIC_WEAK or DEVICE_CREDENTIAL

    fun capability(context: Context): LockCapability {
        val manager = BiometricManager.from(context)
        return when (manager.canAuthenticate(BIOMETRIC_WEAK)) {
            BiometricManager.BIOMETRIC_SUCCESS -> LockCapability.BIOMETRIC_AND_CREDENTIAL
            else -> when (manager.canAuthenticate(DEVICE_CREDENTIAL)) {
                BiometricManager.BIOMETRIC_SUCCESS -> LockCapability.CREDENTIAL_ONLY
                else -> LockCapability.NOTHING_ENROLLED
            }
        }
    }

    /**
     * Shows the system authentication dialog.
     *
     * [onFailed] fires only for a terminal error or an explicit cancel — not for a fingerprint
     * that simply did not match, which [BiometricPrompt] retries by itself.
     */
    fun authenticate(
        activity: FragmentActivity,
        capability: LockCapability,
        onSucceeded: () -> Unit,
        onFailed: (CharSequence) -> Unit,
    ) {
        if (capability == LockCapability.NOTHING_ENROLLED) {
            onFailed("This device has no fingerprint, PIN or pattern set up.")
            return
        }

        val prompt = BiometricPrompt(
            activity,
            androidx.core.content.ContextCompat.getMainExecutor(activity),
            object : BiometricPrompt.AuthenticationCallback() {
                override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                    onSucceeded()
                }

                override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                    onFailed(errString)
                }
            },
        )

        val info = BiometricPrompt.PromptInfo.Builder()
            .setTitle("Unlock Expense Tracker")
            .setSubtitle(
                when (capability) {
                    LockCapability.BIOMETRIC_AND_CREDENTIAL -> "Use your fingerprint to see your accounts"
                    else -> "Enter your device PIN, pattern or password"
                },
            )
            .apply {
                // setAllowedAuthenticators with DEVICE_CREDENTIAL in the set provides the
                // fallback itself, and a negative button must NOT also be set — the combination
                // throws. This is the standard fallback behaviour rather than a hand-rolled one.
                setAllowedAuthenticators(
                    when (capability) {
                        LockCapability.BIOMETRIC_AND_CREDENTIAL -> ALLOWED
                        else -> DEVICE_CREDENTIAL
                    },
                )
            }
            .build()

        prompt.authenticate(info)
    }
}
