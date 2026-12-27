package com.fdv.videodownloader.core.common.locale

import com.fdv.videodownloader.core.model.AppLanguage
import org.junit.Assert.assertEquals
import org.junit.Test

class AppLanguageTest {

    @Test
    fun `regional variants count as their language`() {
        listOf("vi", "vi-VN", "VI-vn").forEach { assertEquals(it, AppLanguage.VIETNAMESE, appLanguageOf(it)) }
        listOf("en", "en-GB", "en-Latn-US").forEach { assertEquals(it, AppLanguage.ENGLISH, appLanguageOf(it)) }
    }

    @Test
    fun `anything else follows the device`() {
        listOf(null, "", "fr", "ja-JP", "vie", "und").forEach { assertEquals("$it", AppLanguage.SYSTEM, appLanguageOf(it)) }
    }
}
