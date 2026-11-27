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

import kotlin.math.roundToInt

/**
 * Horizontal alignment of the replacement text.
 *
 * The previous renderer always centred translated text inside the source box, which is what
 * made translations look "floating": a left-aligned sentence in the original screen turned into
 * a centred block in the overlay.
 */
internal enum class TranslationTextAlignment { START, CENTER, END }

/**
 * Everything the renderer needs to know about *how* to draw one translated block, computed
 * without touching any Android class so it can be unit tested on the JVM.
 *
 * @param contentWidth width available for text (source box minus padding)
 * @param contentHeight height available for text (source box minus padding)
 * @param preferredFontPx the size the text should ideally be drawn at. The renderer uses this
 *   size and only ever shrinks from here, never grows, which stops short translations of long
 *   lines from ballooning to fill the whole box.
 * @param minFontPx hard floor for the shrink loop; below this the block is left untranslated.
 * @param alignment alignment inferred from the original text, not the box.
 * @param lineSpacingMultiplier line spacing; the old renderer used 1.0 which crams wrapped lines.
 * @param backgroundPadding how far the erased background extends past the source box.
 * @param cornerRadius rounded corners for the erased background (0 = sharp rectangle).
 */
internal data class TranslationLayoutPlan(
    val contentWidth: Int,
    val contentHeight: Int,
    val contentInsetX: Int,
    val contentInsetY: Int,
    val preferredFontPx: Int,
    val minFontPx: Int,
    val maxFontPx: Int,
    val alignment: TranslationTextAlignment,
    val lineSpacingMultiplier: Float,
    val backgroundPadding: Int,
    val cornerRadius: Int,
) {
    val isRenderable: Boolean
        get() = contentWidth > 0 && contentHeight > 0 && maxFontPx >= minFontPx
}

internal object TranslationLayoutPlanner {
    /** Shared with the renderer: text never shrinks below this, it stays legible or is skipped. */
    const val MIN_FONT_PX = 8

    /** Upper clamp for the preferred size, far above any sane screen text. */
    const val MAX_FONT_PX = 160

    /** Line spacing for wrapped translations (Android's multiplier semantics). */
    const val LINE_SPACING_MULTIPLIER = 1.12f

    /**
     * Plans one block.
     *
     * @param boxWidth source box width in bitmap pixels
     * @param boxHeight source box height in bitmap pixels
     * @param sourceWordHeights heights of the original words inside the box (may be empty when
     *   the block came from a path without word geometry)
     * @param sourceWordLefts left edges of the original words, bitmap coordinates
     * @param sourceWordRights right edges of the original words, bitmap coordinates
     * @param boxLeft left edge of the box, bitmap coordinates
     * @param fontScale user preference multiplier (1.0 = match the source text)
     */
    fun plan(
        boxWidth: Int,
        boxHeight: Int,
        boxLeft: Int = 0,
        sourceWordHeights: List<Int> = emptyList(),
        sourceWordLefts: List<Int> = emptyList(),
        sourceWordRights: List<Int> = emptyList(),
        fontScale: Float = 1f,
    ): TranslationLayoutPlan {
        // Padding scales with the source text so it looks the same on small and big screens,
        // but stays inside a couple of pixels for tiny boxes.
        val referenceHeight = sourceWordHeights.filter { it > 0 }.sorted().let { heights ->
            when {
                heights.isEmpty() -> boxHeight
                else -> heights[heights.size / 2]
            }
        }
        val padY = (referenceHeight * 0.10f).roundToInt().coerceIn(1, 10)
        val padX = (padY * 1.5f).roundToInt().coerceIn(1, 16)
        val contentWidth = (boxWidth - 2 * padX).coerceAtLeast(0)
        val contentHeight = (boxHeight - 2 * padY).coerceAtLeast(0)

        // Preferred size: the height of the original text. A font's cap height is roughly 0.72 of
        // its point size, but OCR boxes are tight around the glyphs, so the measured word height
        // is already close to the visual size and only needs a small correction.
        val measured = sourceWordHeights.filter { it > 0 }.map { it * 1.05f }
        val preferredFromSource = measured.sorted().let { sizes ->
            if (sizes.isEmpty()) null else sizes[sizes.size / 2]
        }
        val preferredFromBox = boxHeight * 0.8f
        val rawPreferred = (preferredFromSource ?: preferredFromBox) * fontScale
        val preferred = rawPreferred.roundToInt().coerceIn(MIN_FONT_PX, MAX_FONT_PX)

        return TranslationLayoutPlan(
            contentWidth = contentWidth,
            contentHeight = contentHeight,
            contentInsetX = padX,
            contentInsetY = padY,
            preferredFontPx = preferred,
            minFontPx = MIN_FONT_PX,
            maxFontPx = maxOf(preferred, MIN_FONT_PX),
            alignment = inferAlignment(boxLeft, boxWidth, sourceWordLefts, sourceWordRights),
            lineSpacingMultiplier = LINE_SPACING_MULTIPLIER,
            backgroundPadding = (referenceHeight * 0.12f).roundToInt().coerceIn(1, 12),
            cornerRadius = (referenceHeight * 0.18f).roundToInt().coerceIn(0, 16),
        )
    }

    /**
     * Infers the original alignment from where the words sit inside their box.
     *
     * OCR boxes are usually their own bounding box, so a left-aligned paragraph leaves the right
     * side ragged/inset; a centred line leaves equal insets on both sides. When word geometry is
     * missing we fall back to centre, matching the old behaviour only in the unknown case.
     */
    fun inferAlignment(
        boxLeft: Int,
        boxWidth: Int,
        wordLefts: List<Int>,
        wordRights: List<Int>,
    ): TranslationTextAlignment {
        val lefts = wordLefts.filter { it >= 0 }
        val rights = wordRights.filter { it >= 0 }
        if (boxWidth <= 0 || lefts.isEmpty() || rights.isEmpty() || lefts.size != rights.size) {
            return TranslationTextAlignment.CENTER
        }
        val leftInset = (lefts.min() - boxLeft).coerceAtLeast(0)
        val rightInset = ((boxLeft + boxWidth) - rights.max()).coerceAtLeast(0)
        val tolerance = maxOf(2, (boxWidth * 0.06f).roundToInt())
        return when {
            kotlin.math.abs(leftInset - rightInset) <= tolerance -> TranslationTextAlignment.CENTER
            leftInset < rightInset -> TranslationTextAlignment.START
            else -> TranslationTextAlignment.END
        }
    }
}
