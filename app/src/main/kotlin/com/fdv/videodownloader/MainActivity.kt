package com.fdv.videodownloader

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.lifecycle.lifecycleScope
import com.fdv.videodownloader.core.common.SharedTextInbox
import com.fdv.videodownloader.core.common.locale.AppLanguageController
import com.fdv.videodownloader.core.data.scheduler.DownloadScheduler
import com.fdv.videodownloader.core.designsystem.theme.FdvTheme
import com.fdv.videodownloader.core.download.DownloadIntentExtras
import com.fdv.videodownloader.navigation.AppNavRequest
import com.fdv.videodownloader.navigation.AppNavRequests
import com.fdv.videodownloader.ui.FdvApp
import com.fdv.videodownloader.core.model.AppLanguage
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.AndroidEntryPoint
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject lateinit var sharedTextInbox: SharedTextInbox

    @Inject lateinit var navRequests: AppNavRequests

    @Inject lateinit var downloadScheduler: DownloadScheduler

    private lateinit var appLanguage: AppLanguageController

    /** Language this instance was created with. */
    private lateinit var shownLanguage: AppLanguage

    /** Runs before field injection, so the controller comes from an entry point. */
    override fun attachBaseContext(newBase: Context) {
        super.attachBaseContext(newBase)
        appLanguage = EntryPointAccessors
            .fromApplication(newBase.applicationContext, LanguageEntryPoint::class.java)
            .appLanguage()
        shownLanguage = appLanguage.language.value
        appLanguage.activityOverride()?.let(::applyOverrideConfiguration)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        // Only on a fresh start: a recreated Activity must not handle the same Share twice.
        if (savedInstanceState == null) {
            handleIntent(intent)
        }

        // Android 13+ recreates the Activity by itself.
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            lifecycleScope.launch {
                appLanguage.language.first { it != shownLanguage }
                recreate()
            }
        }

        setContent {
            FdvTheme {
                FdvApp(navRequests = navRequests)
            }
        }
    }

    override fun onStart() {
        super.onStart()
        appLanguage.refresh() // It may have been changed in system settings.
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
            intent.getBooleanExtra(DownloadIntentExtras.EXTRA_NO_APP, false) -> navRequests.post(AppNavRequest.NoAppToOpen)
            intent.getBooleanExtra(DownloadIntentExtras.EXTRA_OPEN_DOWNLOADS, false) -> {
                val itemId = intent.getLongExtra(DownloadIntentExtras.EXTRA_ITEM_ID, NO_ITEM).takeIf { it != NO_ITEM }
                navRequests.post(AppNavRequest.Downloads(itemId))
            }
        }
    }

    @EntryPoint
    @InstallIn(SingletonComponent::class)
    interface LanguageEntryPoint {
        fun appLanguage(): AppLanguageController
    }

    private companion object {
        const val NO_ITEM = -1L
    }
}
