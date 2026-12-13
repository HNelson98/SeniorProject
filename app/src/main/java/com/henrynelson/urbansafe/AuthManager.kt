package com.henrynelson.urbansafe

import android.os.Build
import androidx.biometric.BiometricManager
import androidx.biometric.BiometricManager.Authenticators.BIOMETRIC_STRONG
import androidx.biometric.BiometricManager.Authenticators.DEVICE_CREDENTIAL
import androidx.biometric.BiometricPrompt
import androidx.core.content.ContextCompat
import androidx.fragment.app.FragmentActivity
import com.henrynelson.urbansafe.crypto.AuthOutcome
import com.henrynelson.urbansafe.crypto.AuthRequest
import com.henrynelson.urbansafe.crypto.Authenticator
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import javax.crypto.Cipher
import kotlin.coroutines.resume

/**
 * BiometricPrompt bound to a Keystore cipher (R-01, R-06).
 *
 * Android 11+: Class 3 biometric or device PIN/pattern/password.
 * Android 9-10: Class 3 biometric; the negative button offers the recovery passphrase,
 * because those versions cannot combine a device credential with a CryptoObject.
 */
class AuthManager(private val activity: FragmentActivity) : Authenticator {

    override suspend fun authenticate(request: AuthRequest, cipher: Cipher): AuthOutcome =
        withContext(Dispatchers.Main) {
            suspendCancellableCoroutine { cont ->
                val prompt = BiometricPrompt(
                    activity,
                    ContextCompat.getMainExecutor(activity),
                    object : BiometricPrompt.AuthenticationCallback() {
                        override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult) {
                            val authed = result.cryptoObject?.cipher
                            if (!cont.isActive) return
                            cont.resume(
                                if (authed != null) {
                                    AuthOutcome.Success(authed)
                                } else {
                                    AuthOutcome.Error("Authentication returned no key")
                                },
                            )
                        }

                        override fun onAuthenticationError(errorCode: Int, errString: CharSequence) {
                            if (!cont.isActive) return
                            cont.resume(
                                when (errorCode) {
                                    BiometricPrompt.ERROR_NEGATIVE_BUTTON -> AuthOutcome.UsePassphrase
                                    BiometricPrompt.ERROR_USER_CANCELED,
                                    BiometricPrompt.ERROR_CANCELED,
                                    -> AuthOutcome.Canceled
                                    else -> AuthOutcome.Error(errString.toString())
                                },
                            )
                        }

                        // onAuthenticationFailed (wrong finger) keeps the prompt open; R-02.
                    },
                )
                prompt.authenticate(promptInfo(request), BiometricPrompt.CryptoObject(cipher))
                cont.invokeOnCancellation { prompt.cancelAuthentication() }
            }
        }

    private fun promptInfo(request: AuthRequest): BiometricPrompt.PromptInfo {
        val builder = BiometricPrompt.PromptInfo.Builder()
            .setTitle(request.title)
            .setSubtitle(request.subtitle)
            .setConfirmationRequired(false)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            builder.setAllowedAuthenticators(BIOMETRIC_STRONG or DEVICE_CREDENTIAL)
        } else {
            builder.setAllowedAuthenticators(BIOMETRIC_STRONG)
                .setNegativeButtonText("Use recovery passphrase")
        }
        return builder.build()
    }

    companion object {
        fun allowedAuthenticators(): Int =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) BIOMETRIC_STRONG or DEVICE_CREDENTIAL else BIOMETRIC_STRONG

        /** BIOMETRIC_SUCCESS when the device has a screen lock (and, on Android 9-10, a fingerprint). */
        fun availability(activity: FragmentActivity): Int =
            BiometricManager.from(activity).canAuthenticate(allowedAuthenticators())
    }
}
