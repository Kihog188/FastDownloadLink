package com.fdv.videodownloader.core.download

import android.content.Context
import android.net.wifi.WifiManager
import android.os.Build
import android.os.PowerManager
import dagger.hilt.android.qualifiers.ApplicationContext
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Keeps CPU (and Wi-Fi on API 26-33) awake only while at least one download runs (never held with an
 * empty queue). Both locks are non reference-counted, so acquire/release are
 * idempotent.
 */
@Singleton
class DownloadLocks @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val wakeLock: PowerManager.WakeLock by lazy {
        (context.getSystemService(Context.POWER_SERVICE) as PowerManager)
            .newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, TAG)
            .apply { setReferenceCounted(false) }
    }

    /** WIFI_MODE_FULL_HIGH_PERF has no effect from API 34, so the lock is only used below it. */
    private val wifiLock: WifiManager.WifiLock? by lazy {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) return@lazy null
        val wifi = context.applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
        @Suppress("DEPRECATION")
        wifi?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, TAG)?.apply { setReferenceCounted(false) }
    }

    @Synchronized
    fun acquire() {
        if (!wakeLock.isHeld) wakeLock.acquire(WAKE_LOCK_TIMEOUT_MS)
        wifiLock?.let { if (!it.isHeld) it.acquire() }
    }

    @Synchronized
    fun release() {
        if (wakeLock.isHeld) wakeLock.release()
        wifiLock?.let { if (it.isHeld) it.release() }
    }

    private companion object {
        const val TAG = "fdv:download"

        /** Safety net in case release is never reached: 6 h 10 min (dataSync limit on Android 15 is 6 h / 24 h). */
        val WAKE_LOCK_TIMEOUT_MS: Long = TimeUnit.MINUTES.toMillis(6 * 60 + 10)
    }
}
