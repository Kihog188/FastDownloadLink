package com.fdv.videodownloader.core.common.locale

import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.annotation.RequiresApi
import com.fdv.videodownloader.core.model.AppLanguage
import dagger.Binds
import dagger.Module
import dagger.hilt.InstallIn
import dagger.hilt.android.qualifiers.ApplicationContext
import dagger.hilt.components.SingletonComponent
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Android 13+: the system stores the language and applies it to Activities; nothing is stored here.
 * Android 8-12: the choice is stored in SharedPreferences, because an Activity needs it before it is created,
 * and MainActivity applies [activityOverride]. A stored choice moves to the system after an upgrade to 13+.
 */
@Singleton
class AndroidAppLanguageController @Inject constructor(
    @ApplicationContext private val context: Context,
) : AppLanguageController {

    private val stored = context.getSharedPreferences(FILE_NAME, Context.MODE_PRIVATE)

    init {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) moveStoredChoiceToSystem()
    }

    private val _language = MutableStateFlow(readLanguage())
    override val language: StateFlow<AppLanguage> = _language.asStateFlow()

    private val _effectiveTag = MutableStateFlow(locales().toLanguageTags())
    override val effectiveTag: StateFlow<String> = _effectiveTag.asStateFlow()

    override fun set(language: AppLanguage) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            localeManager().applicationLocales = LocaleList.forLanguageTags(language.tag.orEmpty())
        } else {
            stored.edit().putString(KEY_TAG, language.tag).apply() // null removes the key
        }
        refresh()
    }

    override fun refresh() {
        _language.value = readLanguage()
        _effectiveTag.value = locales().toLanguageTags()
    }

    override fun localizedContext(): Context =
        context.createConfigurationContext(Configuration(context.resources.configuration).apply { setLocales(locales()) })

    override fun activityOverride(): Configuration? {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) return null
        val tag = language.value.tag ?: return null
        return Configuration().apply {
            // 0 = not set. The default of 1 would pin the font size; the other fields already start unset.
            fontScale = 0f
            setLocales(LocaleList.forLanguageTags(tag))
        }
    }

    private fun readLanguage(): AppLanguage = appLanguageOf(
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            localeManager().applicationLocales.takeIf { !it.isEmpty }?.get(0)?.toLanguageTag()
        } else {
            stored.getString(KEY_TAG, null)
        },
    )

    /** Locales in use now. Read from the system, because the configuration of this process follows a bit later. */
    private fun locales(): LocaleList {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            val manager = localeManager()
            return manager.applicationLocales.takeIf { !it.isEmpty } ?: manager.systemLocales
        }
        val tag = stored.getString(KEY_TAG, null) ?: return context.resources.configuration.locales
        return LocaleList.forLanguageTags(tag)
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun moveStoredChoiceToSystem() {
        val tag = stored.getString(KEY_TAG, null) ?: return
        val manager = localeManager()
        if (manager.applicationLocales.isEmpty) manager.applicationLocales = LocaleList.forLanguageTags(tag)
        stored.edit().remove(KEY_TAG).apply()
    }

    @RequiresApi(Build.VERSION_CODES.TIRAMISU)
    private fun localeManager(): LocaleManager = context.getSystemService(LocaleManager::class.java)

    private companion object {
        const val FILE_NAME = "app_language"
        const val KEY_TAG = "tag"
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class AppLanguageModule {
    @Binds
    abstract fun bindAppLanguageController(impl: AndroidAppLanguageController): AppLanguageController
}
