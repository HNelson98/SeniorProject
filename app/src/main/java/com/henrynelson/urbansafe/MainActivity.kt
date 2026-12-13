package com.henrynelson.urbansafe

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.CompositionLocalProvider
import androidx.fragment.app.FragmentActivity
import com.henrynelson.urbansafe.ui.AppRoot
import com.henrynelson.urbansafe.ui.LocalAuthenticator
import com.henrynelson.urbansafe.ui.components.NoPersonalizedLearning
import com.henrynelson.urbansafe.ui.theme.UrbanSafeTheme

/** Single activity (SRS 1.7). FragmentActivity because BiometricPrompt needs it. */
class MainActivity : FragmentActivity() {

    private val authManager by lazy { AuthManager(this) }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // R-04: block screenshots, screen recording and the recent-apps thumbnail.
        window.setFlags(WindowManager.LayoutParams.FLAG_SECURE, WindowManager.LayoutParams.FLAG_SECURE)
        enableEdgeToEdge()
        setContent {
            UrbanSafeTheme {
                CompositionLocalProvider(LocalAuthenticator provides authManager) {
                    // R-41: every text field asks the keyboard not to learn what is typed.
                    NoPersonalizedLearning {
                        AppRoot()
                    }
                }
            }
        }
    }
}
