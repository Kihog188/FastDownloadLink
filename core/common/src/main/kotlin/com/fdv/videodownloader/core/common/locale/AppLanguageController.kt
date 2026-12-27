package com.fdv.videodownloader.core.common.locale

import android.content.Context
import android.content.res.Configuration
import com.fdv.videodownloader.core.model.AppLanguage
import kotlinx.coroutines.flow.StateFlow

/** Language of the app, for Activities and for text outside of them (notifications). */
interface AppLanguageController {
    val language: StateFlow<AppLanguage>

    /** Changes whenever the language actually shown changes, whatever the cause. */
    val effectiveTag: StateFlow<String>

    fun set(language: AppLanguage)

    /** Re-reads the system value (Android 13+ settings page, device language). */
    fun refresh()

    /**
     * Application context in the app language. Every text shown outside an Activity must come from it: the plain
     * application context only knows the device language on Android 8-12.
     */
    fun localizedContext(): Context

    /** Android 8-12 with a chosen language: only the values an Activity has to override. null otherwise. */
    fun activityOverride(): Configuration?
}

/** Any regional variant counts as its language; everything else follows the device. */
internal fun appLanguageOf(tag: String?): AppLanguage {
    val language = tag.orEmpty().substringBefore('-').lowercase()
    return AppLanguage.entries.firstOrNull { it.tag == language } ?: AppLanguage.SYSTEM
}
