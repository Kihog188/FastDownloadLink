package com.fdv.videodownloader.core.data.prefs

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.mutablePreferencesOf
import androidx.datastore.preferences.core.stringPreferencesKey
import com.fdv.videodownloader.core.model.AudioContainer
import com.fdv.videodownloader.core.model.FormatChoice
import com.fdv.videodownloader.core.model.VideoContainer
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class UserPreferencesDataSourceTest {

    /** In-memory DataStore: same edit/read semantics, no file. */
    private class FakeDataStore(initial: Preferences = emptyPreferences()) : DataStore<Preferences> {
        val state = MutableStateFlow(initial)
        override val data: Flow<Preferences> = state
        override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences {
            val next = transform(state.value)
            state.value = next
            return next
        }
    }

    private val typeKey = stringPreferencesKey("last_choice_type")
    private val heightKey = intPreferencesKey("last_video_height")
    private val containerKey = stringPreferencesKey("last_audio_container")

    private suspend fun UserPreferencesDataSource.lastChoice() = preferences.first().lastChoice

    @Test
    fun `original choice round trips and clears the other choice columns`() = runTest {
        val store = FakeDataStore()
        val source = UserPreferencesDataSource(store)

        source.setLastChoice(FormatChoice.Audio(AudioContainer.MP3))
        source.setLastChoice(FormatChoice.Original)

        assertEquals(FormatChoice.Original, source.lastChoice())
        assertEquals("ORIGINAL", store.state.value[typeKey])
        assertNull(store.state.value[heightKey])
        assertNull(store.state.value[containerKey])
    }

    @Test
    fun `switching from original back to video or audio is stored normally`() = runTest {
        val source = UserPreferencesDataSource(FakeDataStore())

        source.setLastChoice(FormatChoice.Original)
        source.setLastChoice(FormatChoice.Video(720))
        assertEquals(FormatChoice.Video(720), source.lastChoice())

        source.setLastChoice(FormatChoice.Original)
        source.setLastChoice(FormatChoice.Audio(AudioContainer.M4A))
        assertEquals(FormatChoice.Audio(AudioContainer.M4A), source.lastChoice())
    }

    @Test
    fun `values written by 1_0_0 are still read`() = runTest {
        val video = UserPreferencesDataSource(
            FakeDataStore(mutablePreferencesOf(typeKey to "VIDEO", heightKey to 1080)),
        )
        assertEquals(FormatChoice.Video(1080), video.lastChoice())

        val audio = UserPreferencesDataSource(
            FakeDataStore(mutablePreferencesOf(typeKey to "AUDIO", containerKey to "MP3")),
        )
        assertEquals(FormatChoice.Audio(AudioContainer.MP3), audio.lastChoice())

        assertNull(UserPreferencesDataSource(FakeDataStore()).lastChoice())
    }

    @Test
    fun `container and conversion have defaults and are stored`() = runTest {
        val source = UserPreferencesDataSource(FakeDataStore())
        assertEquals(VideoContainer.MP4, source.preferences.first().videoContainer)
        assertEquals(true, source.preferences.first().autoConvert)

        source.setVideoContainer(VideoContainer.MKV)
        source.setAutoConvert(false)

        assertEquals(VideoContainer.MKV, source.preferences.first().videoContainer)
        assertEquals(false, source.preferences.first().autoConvert)
    }

    @Test
    fun `unknown container reads as MP4`() = runTest {
        val source = UserPreferencesDataSource(FakeDataStore(mutablePreferencesOf(stringPreferencesKey("video_container") to "AVI")))
        assertEquals(VideoContainer.MP4, source.preferences.first().videoContainer)
    }

    @Test
    fun `unknown choice type reads as no previous choice`() = runTest {
        val source = UserPreferencesDataSource(FakeDataStore(mutablePreferencesOf(typeKey to "SOMETHING_NEW")))
        assertNull(source.lastChoice())
    }
}
