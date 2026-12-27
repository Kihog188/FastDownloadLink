package com.fdv.videodownloader.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import com.fdv.videodownloader.core.data.repository.UserPreferences
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.VideoContainer
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Preferences DataStore "user_prefs". */
@Singleton
class UserPreferencesDataSource @Inject constructor(
    private val dataStore: DataStore<Preferences>,
) {
    val preferences: Flow<UserPreferences> = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .map { it.toUserPreferences() }

    suspend fun setLastChoice(choice: FormatChoice) {
        dataStore.edit { prefs ->
            when (choice) {
                is FormatChoice.Video -> {
                    prefs[Keys.LAST_CHOICE_TYPE] = TYPE_VIDEO
                    prefs[Keys.LAST_VIDEO_HEIGHT] = choice.height
                    prefs.remove(Keys.LAST_AUDIO_CONTAINER)
                }
                is FormatChoice.Audio -> {
                    prefs[Keys.LAST_CHOICE_TYPE] = TYPE_AUDIO
                    prefs[Keys.LAST_AUDIO_CONTAINER] = choice.container.name
                    prefs.remove(Keys.LAST_VIDEO_HEIGHT)
                }
                FormatChoice.Original -> {
                    prefs[Keys.LAST_CHOICE_TYPE] = TYPE_ORIGINAL
                    prefs.remove(Keys.LAST_VIDEO_HEIGHT)
                    prefs.remove(Keys.LAST_AUDIO_CONTAINER)
                }
            }
        }
    }

    suspend fun setNotificationPermissionAsked() {
        dataStore.edit { it[Keys.NOTIFICATION_PERMISSION_ASKED] = true }
    }

    suspend fun setStoragePermissionAsked() {
        dataStore.edit { it[Keys.STORAGE_PERMISSION_ASKED] = true }
    }

    suspend fun setVideoContainer(container: VideoContainer) {
        dataStore.edit { it[Keys.VIDEO_CONTAINER] = container.name }
    }

    suspend fun setAutoConvert(enabled: Boolean) {
        dataStore.edit { it[Keys.AUTO_CONVERT] = enabled }
    }

    suspend fun engineLastCheckAt(): Long? = dataStore.data
        .catch { e -> if (e is IOException) emit(emptyPreferences()) else throw e }
        .first()[Keys.ENGINE_LAST_CHECK_AT]

    suspend fun setEngineLastCheckAt(epochMillis: Long) {
        dataStore.edit { it[Keys.ENGINE_LAST_CHECK_AT] = epochMillis }
    }

    private fun Preferences.toUserPreferences() = UserPreferences(
        lastChoice = when (this[Keys.LAST_CHOICE_TYPE]) {
            TYPE_VIDEO -> this[Keys.LAST_VIDEO_HEIGHT]?.let { FormatChoice.Video(it) }
            TYPE_AUDIO -> AudioContainer.entries
                .firstOrNull { it.name == this[Keys.LAST_AUDIO_CONTAINER] }
                ?.let { FormatChoice.Audio(it) }
            TYPE_ORIGINAL -> FormatChoice.Original
            else -> null
        },
        notificationPermissionAsked = this[Keys.NOTIFICATION_PERMISSION_ASKED] ?: false,
        storagePermissionAsked = this[Keys.STORAGE_PERMISSION_ASKED] ?: false,
        maxConcurrentDownloads = (this[Keys.MAX_CONCURRENT] ?: DEFAULT_MAX_CONCURRENT).coerceIn(1, 3),
        videoContainer = VideoContainer.entries.firstOrNull { it.name == this[Keys.VIDEO_CONTAINER] } ?: VideoContainer.MP4,
        autoConvert = this[Keys.AUTO_CONVERT] ?: true,
    )

    private object Keys {
        val LAST_CHOICE_TYPE = stringPreferencesKey("last_choice_type")
        val LAST_VIDEO_HEIGHT = intPreferencesKey("last_video_height")
        val LAST_AUDIO_CONTAINER = stringPreferencesKey("last_audio_container")
        val NOTIFICATION_PERMISSION_ASKED = booleanPreferencesKey("notification_permission_asked")
        val STORAGE_PERMISSION_ASKED = booleanPreferencesKey("storage_permission_asked")
        val MAX_CONCURRENT = intPreferencesKey("max_concurrent")
        val VIDEO_CONTAINER = stringPreferencesKey("video_container")
        val AUTO_CONVERT = booleanPreferencesKey("auto_convert")
        val ENGINE_LAST_CHECK_AT = longPreferencesKey("engine_last_check_at")
    }

    companion object {
        const val FILE_NAME = "user_prefs"
        const val DEFAULT_MAX_CONCURRENT = 2
        private const val TYPE_VIDEO = "VIDEO"
        private const val TYPE_AUDIO = "AUDIO"
        private const val TYPE_ORIGINAL = "ORIGINAL"
    }
}
