package com.lagradost.cloudstream3.ui.settings

import android.content.Context
import android.content.res.Configuration
import android.content.res.Resources
import android.content.res.Configuration.UI_MODE_TYPE_TELEVISION

/**
 * Minimal host-side compatibility surface for CloudStream extensions that link
 * against the app-only Globals object. Ultimate Player owns its own UI and does
 * not import CloudStream's application module, so app preference/resource access
 * is intentionally replaced with safe device-configuration defaults.
 */
object Globals {
    @JvmField
    var beneneCount: Int = 0

    const val PHONE: Int = 0b00001
    const val TV: Int = 0b00010
    const val EMULATOR: Int = 0b00100

    @Volatile
    private var layoutId: Int = PHONE

    fun Context.updateTv() {
        val type = resources.configuration.uiMode and Configuration.UI_MODE_TYPE_MASK
        layoutId = if (type == UI_MODE_TYPE_TELEVISION) TV else PHONE
    }

    /** Returns true if the current orientation is landscape. */
    @JvmStatic
    fun isLandscape(): Boolean =
        isLayout(TV or EMULATOR) ||
            Resources.getSystem().configuration.orientation == Configuration.ORIENTATION_LANDSCAPE

    /** Compatible with CloudStream's bit-flag layout query. */
    @JvmStatic
    fun isLayout(flags: Int): Boolean = (layoutId and flags) != 0
}
