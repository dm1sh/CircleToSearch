/*
 * Copyright (C) 2026 dm1sh
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU General Public License for more details.
 *
 * You should have received a copy of the GNU General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */

package com.dm1sh.CircleToSearch

import android.content.Context

/**
 * User-facing appearance knobs for screen translation.
 *
 * Only the font scale is exposed today; the renderer reads it on every translation so a change
 * applies to the next translate without restarting the service.
 */
object TranslationAppearance {
    private const val PREFS_NAME = "translation_appearance"
    private const val KEY_FONT_SCALE = "font_scale"

    /** Range offered in the settings UI. */
    const val MIN_FONT_SCALE = 0.7f
    const val MAX_FONT_SCALE = 1.6f
    const val DEFAULT_FONT_SCALE = 1.0f

    fun fontScale(context: Context): Float {
        val stored = prefs(context).getFloat(KEY_FONT_SCALE, DEFAULT_FONT_SCALE)
        return stored.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE)
    }

    fun setFontScale(context: Context, scale: Float) {
        prefs(context).edit()
            .putFloat(KEY_FONT_SCALE, scale.coerceIn(MIN_FONT_SCALE, MAX_FONT_SCALE))
            .apply()
    }

    private fun prefs(context: Context) =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
}
