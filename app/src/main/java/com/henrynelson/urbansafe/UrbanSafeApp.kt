package com.henrynelson.urbansafe

import android.app.Application
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import androidx.core.content.ContextCompat
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.ProcessLifecycleOwner
import com.henrynelson.urbansafe.crypto.TinkKeys

class UrbanSafeApp : Application() {

    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        TinkKeys.register()
        container = AppContainer(this)

        // R-34: purge decrypted leftovers from a force-stop or crash, and any half-done restore.
        container.tempFiles.purgeAll()

        // R-03: 60 s in the background locks the vault.
        ProcessLifecycleOwner.get().lifecycle.addObserver(
            object : DefaultLifecycleObserver {
                override fun onStart(owner: LifecycleOwner) = container.session.onForeground()
                override fun onStop(owner: LifecycleOwner) = container.session.onBackground()
            },
        )

        // R-03: screen off locks immediately.
        ContextCompat.registerReceiver(
            this,
            object : BroadcastReceiver() {
                override fun onReceive(context: Context, intent: Intent) {
                    if (intent.action == Intent.ACTION_SCREEN_OFF) container.session.onScreenOff()
                }
            },
            IntentFilter(Intent.ACTION_SCREEN_OFF),
            ContextCompat.RECEIVER_NOT_EXPORTED,
        )
    }
}

val Context.appContainer: AppContainer get() = (applicationContext as UrbanSafeApp).container
