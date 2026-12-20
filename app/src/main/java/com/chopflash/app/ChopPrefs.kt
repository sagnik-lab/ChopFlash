package com.chopflash.app

import android.content.Context
import android.content.SharedPreferences

/** Single source of truth shared by the activity and the service. */
object ChopPrefs {
    private const val FILE = "settings"

    /** 1 (needs a firm shake) to 10 (light shake works). */
    const val KEY_SENSITIVITY = "shake_sensitivity"
    const val KEY_STROBE_MS = "strobe_ms"

    /** Written by the service so the UI always reflects what is really running. */
    const val KEY_SHAKE_ON = "shake_on"
    const val KEY_STROBING = "strobing"

    const val DEFAULT_SENSITIVITY = 5f
    const val DEFAULT_STROBE_MS = 100L
    const val MIN_STROBE_MS = 20L
    const val MAX_STROBE_MS = 10_000L

    fun of(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(FILE, Context.MODE_PRIVATE)
}
