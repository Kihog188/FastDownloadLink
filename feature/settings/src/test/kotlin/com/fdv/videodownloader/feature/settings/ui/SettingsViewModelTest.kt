package com.fdv.videodownloader.feature.settings.ui

import androidx.lifecycle.SavedStateHandle
import com.fdv.videodownloader.core.common.AppInfo
import com.fdv.videodownloader.core.data.repository.EngineRepository
import com.fdv.videodownloader.core.domain.EngineUpdateOutcome
import com.fdv.videodownloader.core.domain.UpdateEngineUseCase
import com.fdv.videodownloader.core.model.EngineState
import com.fdv.videodownloader.core.model.EngineUpdateState
import com.fdv.videodownloader.feature.settings.MainDispatcherRule
import com.fdv.videodownloader.feature.settings.licenses.LicenseCatalog
import com.fdv.videodownloader.feature.settings.licenses.LicenseTextSource
import io.mockk.coEvery
import io.mockk.mockk
import java.io.File
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test

class SettingsViewModelTest {

    @get:Rule
    val mainRule = MainDispatcherRule()

    private class FakeEngineRepository : EngineRepository {
        override val engineState = MutableStateFlow(EngineState.INITIALIZING)
        override val updateState = MutableStateFlow<EngineUpdateState>(EngineUpdateState.Idle)
        var version: String? = null
        override suspend fun initialize() = Unit
        override suspend fun currentVersion() = version
        override suspend fun update() = updateState.value
    }

    private val engine = FakeEngineRepository()
    private val updateEngine = mockk<UpdateEngineUseCase>()
    private val appInfo = object : AppInfo {
        override val versionName = "1.0.0"
    }
    private val effects = mutableListOf<SettingsEffect>()

    private fun TestScope.viewModel(): SettingsViewModel {
        val vm = SettingsViewModel(engine, updateEngine, appInfo)
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.uiState.collect {} }
        backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) { vm.effects.collect { effects += it } }
        return vm
    }

    @Test
    fun `shows app version and reads engine version once the engine is ready`() = runTest {
        val vm = viewModel()
        assertEquals("1.0.0", vm.uiState.value.appVersion)
        assertNull(vm.uiState.value.engineVersion)

        engine.version = "2026.12.01"
        engine.engineState.value = EngineState.READY
        assertEquals("2026.12.01", vm.uiState.value.engineVersion)
    }

    @Test
    fun `version is re-read after an update and update progress is shared`() = runTest {
        engine.version = "2026.12.01"
        engine.engineState.value = EngineState.READY
        coEvery { updateEngine() } coAnswers {
            engine.updateState.value = EngineUpdateState.InProgress
            engine.version = "2026.12.20"
            engine.updateState.value = EngineUpdateState.Updated("2026.12.20")
            EngineUpdateOutcome.Done(EngineUpdateState.Updated("2026.12.20"))
        }
        val vm = viewModel()
        vm.onEvent(SettingsEvent.UpdateEngine)

        assertEquals("2026.12.20", vm.uiState.value.engineVersion)
        assertEquals(EngineUpdateState.Updated("2026.12.20"), vm.uiState.value.engineUpdate)
        assertEquals(SettingsEffect.ShowMessage(SettingsMessage.EngineUpdated("2026.12.20")), effects.last())
    }

    @Test
    fun `update messages for up to date, failure and busy`() = runTest {
        val vm = viewModel()
        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.UpToDate)
        vm.onEvent(SettingsEvent.UpdateEngine)
        coEvery { updateEngine() } returns EngineUpdateOutcome.Done(EngineUpdateState.Failed)
        vm.onEvent(SettingsEvent.UpdateEngine)
        coEvery { updateEngine() } returns EngineUpdateOutcome.Busy
        vm.onEvent(SettingsEvent.UpdateEngine)
        assertEquals(
            listOf(SettingsMessage.EngineUpToDate, SettingsMessage.EngineUpdateFailed, SettingsMessage.EngineBusy)
                .map { SettingsEffect.ShowMessage(it) },
            effects,
        )
    }

    @Test
    fun `source code and licenses rows emit navigation effects`() = runTest {
        val vm = viewModel()
        vm.onEvent(SettingsEvent.OpenSourceCode)
        vm.onEvent(SettingsEvent.OpenLicenses)
        assertEquals(
            listOf(SettingsEffect.OpenUrl("https://github.com/Kihog188/FastDownloadLink"), SettingsEffect.NavigateToLicenses),
            effects,
        )
    }

    // --- Licenses ------------------------------------------------------------------------------

    @Test
    fun `licenses list shows the catalog`() {
        val state = LicensesViewModel().uiState.value
        assertEquals(LicenseCatalog.entries, state.entries)
        assertTrue(state.entries.any { it.id == "yt-dlp" })
        assertTrue(state.entries.any { it.id == "ffmpeg" })
    }

    @Test
    fun `catalog ids are unique and every asset exists in src main assets`() {
        val ids = LicenseCatalog.entries.map { it.id }
        assertEquals(ids.size, ids.toSet().size)
        // Gradle runs unit tests with the module directory as working directory.
        LicenseCatalog.entries.forEach { entry ->
            val file = File("src/main/assets/${entry.assetPath}")
            assertTrue("missing ${entry.assetPath}", file.isFile && file.length() > 0)
        }
    }

    @Test
    fun `license detail reads the text of the entry from the route arg`() = runTest {
        val read = mutableListOf<String>()
        val source = object : LicenseTextSource {
            override fun read(assetPath: String): String {
                read += assetPath
                return "license text"
            }
        }
        val vm = LicenseDetailViewModel(
            SavedStateHandle(mapOf("licenseId" to "yt-dlp")),
            source,
            UnconfinedTestDispatcher(testScheduler),
        )
        assertEquals(LicenseDetailUiState(component = "yt-dlp", text = "license text"), vm.uiState.value)
        assertEquals(listOf("licenses/unlicense.txt"), read)
    }

    @Test
    fun `license detail with an unknown id shows an empty text`() = runTest {
        val source = object : LicenseTextSource {
            override fun read(assetPath: String): String? = error("must not be called")
        }
        val vm = LicenseDetailViewModel(SavedStateHandle(mapOf("licenseId" to "nope")), source, UnconfinedTestDispatcher(testScheduler))
        assertEquals(LicenseDetailUiState(component = "", text = ""), vm.uiState.value)
    }
}
