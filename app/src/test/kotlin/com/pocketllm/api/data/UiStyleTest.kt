package com.pocketllm.api.data

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class UiStyleTest {
    @Test
    fun materialIsTheDefaultForBothScreens() {
        val defaults = AppSettings()
        assertEquals(UiStyle.MATERIAL, defaults.appStyle)
        assertNull(defaults.settingsStyle)
        assertEquals(UiStyle.MATERIAL, defaults.effectiveSettingsStyle)
    }

    @Test
    fun settingsCanDifferFromHomeUntilFollowAppIsSelected() {
        val home = AppSettings(useDynamicColor = false)
        val mixed = home.copy(settingsStyle = UiStyle.MIUIX)
        assertEquals(UiStyle.MIUIX, mixed.effectiveSettingsStyle)
        assertEquals(UiStyle.MATERIAL, mixed.appStyle)
        assertEquals(home.toServerConfig(), mixed.toServerConfig())

        val reversed = mixed.copy(appStyle = UiStyle.MIUIX, settingsStyle = UiStyle.MATERIAL)
        assertEquals(UiStyle.MATERIAL, reversed.effectiveSettingsStyle)
        assertEquals(UiStyle.MIUIX, reversed.copy(settingsStyle = null).effectiveSettingsStyle)
        assertEquals(reversed.effectiveSettingsStyle, reversed.copy(useDynamicColor = true).effectiveSettingsStyle)
    }

    @Test
    fun storedStylesRoundTripAndUnknownValuesBehaveLikeMissingPreferences() {
        UiStyle.entries.forEach { style -> assertEquals(style, UiStyle.fromPreference(style.name)) }
        assertNull(UiStyle.fromPreference(null))
        assertNull(UiStyle.fromPreference("UNKNOWN_STYLE"))
    }
}
