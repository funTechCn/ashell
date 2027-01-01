package com.ashell.adb

import android.content.Context
import org.conscrypt.Conscrypt
import java.io.IOException
import java.security.Security
import java.util.concurrent.TimeUnit

/** Shared Conscrypt setup and wireless-debugging pairing for ADB sessions. */
object AdbRuntime {
    @Volatile
    private var providersReady = false

    @Synchronized
    fun ensureProviders() {
        if (providersReady) return
        runCatching {
            Security.removeProvider("Conscrypt")
            Security.insertProviderAt(Conscrypt.newProvider(), 1)
        }
        providersReady = true
    }

    fun pair(context: Context, host: String, port: Int, code: String) {
        ensureProviders()
        val manager = AshellAdbManager(context)
        try {
            manager.setTimeout(25, TimeUnit.SECONDS)
            if (!manager.pair(host, port, code.trim())) {
                throw IOException("配对失败，请检查配对端口和配对码")
            }
        } finally {
            runCatching { manager.close() }
        }
    }
}
