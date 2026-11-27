package com.dm1sh.CircleToSearch

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TranslationLayoutPlannerTest {

    @Test
    fun preferredSizeFollowsTheSourceTextNotTheBox() {
        // A single short word in a box that is deliberately much taller than its own text.
        val plan = TranslationLayoutPlanner.plan(
            boxWidth = 600,
            boxHeight = 240,
            sourceWordHeights = listOf(36, 37, 35),
        )
        // Preferred size is derived from the glyph height (~1.05x), not from 80% of 240.
        assertTrue(plan.preferredFontPx in 36..40)
        assertTrue(plan.preferredFontPx < plan.contentHeight)
        assertEquals(TranslationLayoutPlanner.MIN_FONT_PX, plan.minFontPx)
    }

    @Test
    fun missingWordGeometryFallsBackToBoxHeight() {
        val plan = TranslationLayoutPlanner.plan(boxWidth = 400, boxHeight = 50)
        assertEquals(40, plan.preferredFontPx) // 50 * 0.8
        assertTrue(plan.isRenderable)
    }

    @Test
    fun fontScaleIsClampedAndApplied() {
        val normal = TranslationLayoutPlanner.plan(boxWidth = 400, boxHeight = 100, sourceWordHeights = listOf(40))
        val larger = TranslationLayoutPlanner.plan(
            boxWidth = 400, boxHeight = 100, sourceWordHeights = listOf(40), fontScale = 1.5f,
        )
        assertTrue(larger.preferredFontPx > normal.preferredFontPx)
        val huge = TranslationLayoutPlanner.plan(
            boxWidth = 400, boxHeight = 100, sourceWordHeights = listOf(40), fontScale = 100f,
        )
        assertEquals(TranslationLayoutPlanner.MAX_FONT_PX, huge.preferredFontPx)
    }

    @Test
    fun paddingNeverEatsTheWholeBox() {
        val tiny = TranslationLayoutPlanner.plan(boxWidth = 4, boxHeight = 3, sourceWordHeights = listOf(20))
        assertTrue(tiny.contentInsetX >= 0)
        assertTrue(tiny.contentInsetY >= 0)
        assertTrue(tiny.contentWidth >= 0)
        assertTrue(tiny.contentHeight >= 0)
        assertFalse(tiny.isRenderable)
    }

    @Test
    fun alignmentIsInferredFromWordInk() {
        // Left aligned: text hugs the left edge, right side is ragged.
        assertEquals(
            TranslationTextAlignment.START,
            TranslationLayoutPlanner.inferAlignment(
                boxLeft = 100, boxWidth = 400,
                wordLefts = listOf(100, 100, 100), wordRights = listOf(300, 250, 340),
            ),
        )
        // Right aligned: mirrored.
        assertEquals(
            TranslationTextAlignment.END,
            TranslationLayoutPlanner.inferAlignment(
                boxLeft = 100, boxWidth = 400,
                wordLefts = listOf(200, 250, 160), wordRights = listOf(500, 500, 500),
            ),
        )
        // Centred: equal insets.
        assertEquals(
            TranslationTextAlignment.CENTER,
            TranslationLayoutPlanner.inferAlignment(
                boxLeft = 100, boxWidth = 400,
                wordLefts = listOf(150, 160), wordRights = listOf(450, 440),
            ),
        )
        // No geometry: keep the old centre behaviour.
        assertEquals(
            TranslationTextAlignment.CENTER,
            TranslationLayoutPlanner.inferAlignment(0, 100, emptyList(), emptyList()),
        )
    }
}
