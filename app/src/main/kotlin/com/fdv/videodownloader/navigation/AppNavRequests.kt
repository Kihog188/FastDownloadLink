package com.fdv.videodownloader.navigation

import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Navigation asked for by an incoming Intent (Share, notification). */
sealed interface AppNavRequest {
    /** Share: Home with the shared link (the text itself goes through SharedTextInbox). */
    data object Home : AppNavRequest

    /** Notification: Downloads, tab Active, optionally scrolled to [focusItemId]. */
    data class Downloads(val focusItemId: Long?) : AppNavRequest

    /** "Download complete" was tapped but no app accepts the file: Downloads, tab Completed, with a message. */
    data object NoAppToOpen : AppNavRequest
}

/**
 * Hand-off from MainActivity's intent handling to the Compose NavHost.
 * Holds at most one pending request. The UI collects [pending], navigates, then calls [consume]:
 * - Home -> navController.navigateToHome(top-level options)
 * - Downloads(id) -> navController.navigateToDownloads(DownloadsDestination(DownloadsStartTab.ACTIVE, id ?: NO_ITEM))
 * - NoAppToOpen -> the same with DownloadsStartTab.COMPLETED, then the snackbar
 */
@Singleton
class AppNavRequests @Inject constructor() {
    private val _pending = MutableStateFlow<AppNavRequest?>(null)
    val pending: StateFlow<AppNavRequest?> = _pending.asStateFlow()

    fun post(request: AppNavRequest) {
        _pending.value = request
    }

    fun consume(request: AppNavRequest) {
        _pending.compareAndSet(request, null)
    }
}
