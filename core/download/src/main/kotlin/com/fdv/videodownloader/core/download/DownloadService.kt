package com.fdv.videodownloader.core.download

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.fdv.videodownloader.core.common.di.ApplicationScope
import com.fdv.videodownloader.core.common.locale.AppLanguageController
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/** Starts DownloadService. Interface so the queue is unit-testable without Android. */
interface DownloadServiceLauncher {
    /** @return false when Android refuses to start a foreground service now (app in background, API 31+). */
    fun launch(): Boolean
}

class AndroidDownloadServiceLauncher @Inject constructor(
    @ApplicationContext private val context: Context,
) : DownloadServiceLauncher {
    override fun launch(): Boolean = try {
        ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        true
    } catch (e: IllegalStateException) {
        // ForegroundServiceStartNotAllowedException (API 31+) extends IllegalStateException. Items stay QUEUED
        // and run when MainActivity.onStart calls resumeIfQueued().
        false
    }
}

/**
 * Foreground service (type dataSync) that keeps the process alive while downloads run.
 * Only a lifecycle shell: queue logic lives in [DownloadQueueManager], jobs run in the application scope.
 */
@AndroidEntryPoint
class DownloadService : Service() {

    @Inject lateinit var manager: DownloadQueueManager

    @Inject lateinit var notifier: DownloadNotifier

    @Inject lateinit var locks: DownloadLocks

    @Inject lateinit var language: AppLanguageController

    @Inject @ApplicationScope
    lateinit var appScope: CoroutineScope

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var observing = false
    private var lastStartId = 0

    /** Posts the ongoing notification; cancelled before leaving the foreground so no stray update survives. */
    private var notificationJob: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStartId = startId
        if (intent?.action == ACTION_CANCEL_ALL) {
            // Started through startService from the notification action: no startForeground needed.
            appScope.launch { manager.cancelAll() }
            observe()
            return START_NOT_STICKY
        }
        if (!enterForeground()) {
            stopSelf(startId)
            return START_NOT_STICKY
        }
        manager.onServiceStarted()
        observe()
        // Never recreated by the system after process death: running rows become INTERRUPTED.
        return START_NOT_STICKY
    }

    private fun enterForeground(): Boolean = try {
        ServiceCompat.startForeground(
            this,
            DownloadNotifier.NOTIFICATION_ID_ONGOING,
            notifier.ongoing(manager.runningDownloads.value.values),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        true
    } catch (e: Exception) {
        // ForegroundServiceStartNotAllowedException / missing type permission: keep items QUEUED.
        false
    }

    private fun observe() {
        // Ongoing notification, at most once per second: values emitted during the delay collapse into the latest
        // one. A language change also posts it again, even when the progress stands still. Restarted when the service is started again after
        // leaveForeground() but before onDestroy().
        if (notificationJob == null) {
            notificationJob = serviceScope.launch {
                combine(manager.runningDownloads, language.effectiveTag) { running, _ -> running }.conflate().collect { running ->
                    notifier.updateOngoing(running.values)
                    delay(NOTIFICATION_INTERVAL_MS)
                }
            }
        }
        if (observing) return
        observing = true
        // Locks only while something runs.
        serviceScope.launch {
            manager.runningDownloads.map { it.isNotEmpty() }.distinctUntilChanged().collect { busy ->
                if (busy) locks.acquire() else locks.release()
            }
        }
        // Stop when nothing runs and nothing waits.
        // `idle` may be stale: re-check synchronously and only stop for the start request seen before the check.
        serviceScope.launch {
            manager.idle.filter { it }.collect {
                val startId = lastStartId
                if (manager.isIdleNow() && startId == lastStartId) stopNow(startId)
            }
        }
    }

    private fun stopNow(startId: Int) {
        leaveForeground()
        stopSelf(startId)
    }

    /** Android 15+: the 6 h / 24 h dataSync budget is used up. Must stop within seconds. */
    override fun onTimeout(startId: Int, fgsType: Int) {
        appScope.launch { manager.interruptAllForTimeout() }
        leaveForeground()
        stopSelf()
    }

    override fun onDestroy() {
        serviceScope.cancel()
        locks.release()
        notifier.cancelOngoing()
        super.onDestroy()
    }

    /**
     * Stops the notification updates first: otherwise an update posted after stopForeground would leave an
     * ongoing notification that is no longer tied to the service and never removed.
     */
    private fun leaveForeground() {
        notificationJob?.cancel()
        notificationJob = null
        locks.release()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        notifier.cancelOngoing()
    }

    companion object {
        const val ACTION_CANCEL_ALL = "com.fdv.videodownloader.action.CANCEL_ALL"
        private const val NOTIFICATION_INTERVAL_MS = 1_000L
    }
}
