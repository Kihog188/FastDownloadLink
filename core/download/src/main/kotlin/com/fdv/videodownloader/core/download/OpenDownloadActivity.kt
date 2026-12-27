package com.fdv.videodownloader.core.download

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Bundle

/**
 * Tap on "Download complete": hands the file to another app, or opens this app with a message when none accepts
 * it. Shows nothing itself. It has to be an Activity: since Android 12 a service or receiver started by a
 * notification may not open one.
 */
class OpenDownloadActivity : Activity() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val uri = intent.data
        if (uri == null || !open(uri, intent.type)) openApp()
        finish() // Required before onResume by the NoDisplay theme.
    }

    private fun open(uri: Uri, mimeType: String?): Boolean = try {
        startActivity(
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, mimeType)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK),
        )
        true
    } catch (e: ActivityNotFoundException) {
        false
    } catch (e: SecurityException) {
        false // The only matching app does not accept calls from others.
    }

    private fun openApp() {
        val launch = packageManager.getLaunchIntentForPackage(packageName) ?: return
        startActivity(launch.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK).putExtra(DownloadIntentExtras.EXTRA_NO_APP, true))
    }

    companion object {
        fun intent(context: Context, contentUri: String, mimeType: String): Intent =
            Intent(context, OpenDownloadActivity::class.java)
                .setDataAndType(Uri.parse(contentUri), mimeType)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
    }
}
