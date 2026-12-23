package com.fdv.videodownloader

import android.content.Intent
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import com.fdv.videodownloader.core.common.SharedTextInbox
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.core.download.DownloadIntentExtras
import com.fdv.videodownloader.navigation.AppNavRequest
import com.fdv.videodownloader.navigation.AppNavRequests
import com.fdv.videodownloader.ui.FdvApp
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var sharedTextInbox: SharedTextInbox

    @Inject lateinit var navRequests: AppNavRequests

    @Inject lateinit var downloadScheduler: DownloadScheduler

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Only on a fresh start: a recreated Activity must not handle the same Share twice.
        if (savedInstanceState == null) {
            handleIntent(intent)
        }

        setContent {
            FdvTheme {
                FdvApp(navRequests = navRequests)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        // Foreground now, so the FGS may start: run QUEUED items left from earlier.
        // INTERRUPTED items are never restarted automatically.
        downloadScheduler.resumeIfQueued()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    /** singleTask: Share while the app is open arrives here, replacing the current link. */
    private fun handleIntent(intent: Intent?) {
        intent ?: return
        // Reopened from Recents after Back: the system replays the task's original intent (an old Share or
        // notification tap). It was already handled, so ignore it.
        if (intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY != 0) return
        when {
            intent.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true -> {
                val text = intent.getCharSequenceExtra(Intent.EXTRA_TEXT)?.toString()
                    ?: intent.getCharSequenceExtra(Intent.EXTRA_SUBJECT)?.toString()
                    ?: ""
                // Empty / link-less text still goes to Home, which shows "No link found".
                sharedTextInbox.offer(text)
                navRequests.post(AppNavRequest.Home)
            }
            intent.getBooleanExtra(DownloadIntentExtras.EXTRA_OPEN_DOWNLOADS, false) -> {
                val itemId = intent.getLongExtra(DownloadIntentExtras.EXTRA_ITEM_ID, NO_ITEM).takeIf { it != NO_ITEM }
                navRequests.post(AppNavRequest.Downloads(itemId))
            }
        }
    }

    private companion object {
        const val NO_ITEM = -1L
    }
}
