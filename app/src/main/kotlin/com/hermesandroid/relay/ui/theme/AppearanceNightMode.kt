package com.hermesandroid.relay.ui.theme

import androidx.appcompat.app.AppCompatDelegate

/** Keeps platform windows and Compose on light appearance. */
internal object AppearanceNightMode {
    const val mode = AppCompatDelegate.MODE_NIGHT_NO

    fun apply() {
        AppCompatDelegate.setDefaultNightMode(mode)
    }
}
