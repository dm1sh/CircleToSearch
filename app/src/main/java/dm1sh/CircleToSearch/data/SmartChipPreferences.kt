/*
 *  * Copyright (C) 2026 dm1sh
 *  *
 *  * This program is free software: you can redistribute it and/or modify
 *  * it under the terms of the GNU General Public License as published by
 *  * the Free Software Foundation, either version 3 of the License, or
 *  * (at your option) any later version.
 */

package dm1sh.CircleToSearch.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Category of a smart chip, matching the SmartEntity types that can surface over a selection. */
enum class SmartChipKind(val label: String) {
    Qr("QR & barcodes"),
    Link("Links"),
    Email("Email addresses"),
    Phone("Phone numbers"),
    Upi("UPI IDs"),
}

/** Everything the overlay needs to draw chips, as one immutable snapshot. */
data class SmartChipSettings(
    val enabledKinds: Set<SmartChipKind>,
    val sizeDp: Int,
    val haptics: Boolean,
) {
    fun shows(kind: SmartChipKind?): Boolean = kind == null || enabledKinds.contains(kind)
}

/** Which chip kinds the user wants to see over a captured screen, plus how they look. */
class SmartChipPreferences(context: Context) {

    private val prefs = context.applicationContext
        .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    private val _settings = MutableStateFlow(read())

    /** Observable snapshot, so the overlay recomposes when settings change. */
    val settings: StateFlow<SmartChipSettings> = _settings.asStateFlow()

    private val enabledKinds: Set<SmartChipKind> get() = _settings.value.enabledKinds

    fun isEnabled(kind: SmartChipKind): Boolean = enabledKinds.contains(kind)

    fun setEnabled(kind: SmartChipKind, enabled: Boolean) {
        val updated = enabledKinds.toMutableSet().apply {
            if (enabled) add(kind) else remove(kind)
        }
        prefs.edit().putStringSet(KEY_ENABLED_KINDS, updated.map { it.name }.toSet()).apply()
        _settings.value = _settings.value.copy(enabledKinds = updated)
    }

    /** Chip diameter in dp: small enough to stay out of the way, large enough for a fingertip. */
    fun chipSizeDp(): Int = _settings.value.sizeDp

    fun setChipSizeDp(sizeDp: Int) {
        val clamped = sizeDp.coerceIn(MIN_CHIP_SIZE_DP, MAX_CHIP_SIZE_DP)
        prefs.edit().putInt(KEY_CHIP_SIZE_DP, clamped).apply()
        _settings.value = _settings.value.copy(sizeDp = clamped)
    }

    /** Haptic feedback when a chip is pressed, useful when chips are tiny or the screen is dim. */
    fun isHapticFeedbackEnabled(): Boolean = _settings.value.haptics

    fun setHapticFeedbackEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_HAPTICS, enabled).apply()
        _settings.value = _settings.value.copy(haptics = enabled)
    }

    private fun read(): SmartChipSettings {
        val stored = prefs.getStringSet(KEY_ENABLED_KINDS, null)
        // Unknown names (removed kinds) are dropped; an empty set is respected as "all off".
        val kinds = stored?.mapNotNull { name ->
            SmartChipKind.values().firstOrNull { it.name == name }
        }?.toSet() ?: SmartChipKind.values().toSet()
        return SmartChipSettings(
            enabledKinds = kinds,
            sizeDp = prefs.getInt(KEY_CHIP_SIZE_DP, DEFAULT_CHIP_SIZE_DP)
                .coerceIn(MIN_CHIP_SIZE_DP, MAX_CHIP_SIZE_DP),
            haptics = prefs.getBoolean(KEY_HAPTICS, true),
        )
    }

    companion object {
        private const val PREFS_NAME = "smart_chip_prefs"
        private const val KEY_ENABLED_KINDS = "enabled_kinds"
        private const val KEY_CHIP_SIZE_DP = "chip_size_dp"
        private const val KEY_HAPTICS = "haptics"

        const val DEFAULT_CHIP_SIZE_DP = 48
        const val MIN_CHIP_SIZE_DP = 36
        const val MAX_CHIP_SIZE_DP = 64
    }
}
