package com.henrynelson.urbansafe.crypto

import javax.crypto.Cipher

/** Abstraction over BiometricPrompt so services stay testable and Activity-free. */
interface Authenticator {
    suspend fun authenticate(request: AuthRequest, cipher: Cipher): AuthOutcome
}

data class AuthRequest(val title: String, val subtitle: String)

sealed interface AuthOutcome {
    data class Success(val cipher: Cipher) : AuthOutcome
    data object Canceled : AuthOutcome
    data object UsePassphrase : AuthOutcome
    data class Error(val message: String) : AuthOutcome
}
