package com.dm1sh.CircleToSearch

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import com.dm1sh.CircleToSearch.ui.components.TextNode
import com.dm1sh.CircleToSearch.ui.components.Word
import kotlin.math.ceil
import kotlin.math.floor
import android.graphics.Rect
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

internal data class RenderedScreenTranslation(
    val bitmap: Bitmap,
    val renderedBlockCount: Int,
    val unfittedBlockCount: Int,
    val textNodes: List<TextNode>,
)

/**
 * Renders translated text back onto a copy of the screenshot.
 *
 * Placement rules (see [TranslationLayoutPlanner] for the numbers):
 *  - the font starts at the size of the original text and is only ever shrunk to fit;
 *  - the text keeps the alignment of the original block instead of being centred;
 *  - lines start at the top of the box (plus padding) rather than being vertically centred;
 *  - the erased background is padded around the glyphs and may be rounded;
 *  - a block that cannot fit at the minimum legible size is left untouched and counted in
 *    [RenderedScreenTranslation.unfittedBlockCount] instead of silently disappearing.
 */
internal suspend fun renderScreenTranslations(
    screenshot: Bitmap,
    translatedBlocks: List<TranslatedBlockData>,
    originalBlocks: List<TextBlockData> = emptyList(),
    fontScale: Float = 1f,
): RenderedScreenTranslation {
    val coroutineContext = currentCoroutineContext()
    coroutineContext.ensureActive()
    val resultBitmap = copyMutableBitmap(screenshot)
    try {
        val canvas = Canvas(resultBitmap)
        val backgroundPaint = Paint().apply { style = Paint.Style.FILL }
        var renderedCount = 0
        val replacements = mutableMapOf<Int, List<TextNode>>()
        val additionalNodes = mutableListOf<TextNode>()

        for (block in translatedBlocks) {
            coroutineContext.ensureActive()
            val sourceWords = block.sourceIndex
                .takeIf { it in originalBlocks.indices }
                ?.let { originalBlocks[it].sourceNode?.words }
                .orEmpty()
            val plan = TranslationLayoutPlanner.plan(
                boxWidth = block.boundingBox.width(),
                boxHeight = block.boundingBox.height(),
                boxLeft = block.boundingBox.left,
                sourceWordHeights = sourceWords.map { it.bounds.height().toInt() },
                sourceWordLefts = sourceWords.map { it.bounds.left.toInt() },
                sourceWordRights = sourceWords.map { it.bounds.right.toInt() },
                fontScale = fontScale,
            )
            if (!plan.isRenderable) continue
            val layout = createTranslationLayout(block.translatedText, block.boundingBox, plan)
                ?: continue
            val dominantBgColor = getDominantEdgeColor(screenshot, block.boundingBox)
            backgroundPaint.color = dominantBgColor
            backgroundPaint.alpha = ERASED_BACKGROUND_ALPHA

            drawErasedBackground(canvas, block.boundingBox, plan, backgroundPaint)

            layout.paint.color = getContrastColor(dominantBgColor)
            val offsetX = block.boundingBox.left + plan.contentInsetX
            val offsetY = block.boundingBox.top + plan.contentInsetY
            canvas.save()
            try {
                canvas.translate(offsetX.toFloat(), offsetY.toFloat())
                layout.draw(canvas)
            } finally {
                canvas.restore()
            }
            val nodes = translationLayoutNodes(layout, offsetX, offsetY)
            if (block.sourceIndex in originalBlocks.indices) replacements[block.sourceIndex] = nodes
            else additionalNodes += nodes
            renderedCount++
        }
        val nodes = originalBlocks.flatMapIndexed { index, block ->
            replacements[index] ?: listOf(block.sourceNode ?: TextNode(
                "original-$index", block.text, Rect(block.boundingBox),
                listOf(Word(block.text, 0, 0, block.text.length, RectF(block.boundingBox))),
            ))
        } + additionalNodes
        return RenderedScreenTranslation(resultBitmap, renderedCount, translatedBlocks.size - renderedCount, nodes)
    } catch (error: Throwable) {
        resultBitmap.takeUnless { it.isRecycled }?.recycle()
        throw error
    }
}

/** Erases the source text: padded box, optionally rounded, slightly translucent so the UI blinks through. */
private fun drawErasedBackground(
    canvas: Canvas,
    box: Rect,
    plan: TranslationLayoutPlan,
    paint: Paint,
) {
    val padded = RectF(box)
    padded.inset(-plan.backgroundPadding.toFloat(), -plan.backgroundPadding.toFloat())
    if (plan.cornerRadius > 0) {
        canvas.drawRoundRect(padded, plan.cornerRadius.toFloat(), plan.cornerRadius.toFloat(), paint)
    } else {
        canvas.drawRect(padded, paint)
    }
}

/** Uses the same layout and offsets as drawing, including wrapping, alignment and bidi. */
internal fun translationLayoutNodes(
    layout: StaticLayout,
    offsetX: Int,
    offsetY: Int,
): List<TextNode> {
    val text = layout.text.toString()
    return (0 until layout.lineCount).mapNotNull { line ->
        val start = layout.getLineStart(line)
        val end = layout.getLineEnd(line)
        val lineText = text.substring(start, end).trimEnd()
        val words = Regex("\\S+").findAll(lineText).mapIndexed { index, match ->
            val path = Path()
            layout.getSelectionPath(start + match.range.first, start + match.range.last + 1, path)
            val bounds = RectF()
            path.computeBounds(bounds, true)
            bounds.offset(offsetX.toFloat(), offsetY.toFloat())
            Word(match.value, index, match.range.first, match.range.last + 1, bounds)
        }.toList()
        if (words.isEmpty()) return@mapNotNull null
        val bounds = RectF(words.first().bounds)
        words.drop(1).forEach { bounds.union(it.bounds) }
        TextNode(java.util.UUID.randomUUID().toString(), lineText,
            Rect(floor(bounds.left).toInt(), floor(bounds.top).toInt(),
                ceil(bounds.right).toInt(), ceil(bounds.bottom).toInt()), words)
    }
}

private fun copyMutableBitmap(screenshot: Bitmap): Bitmap {
    return try {
        screenshot.copy(Bitmap.Config.ARGB_8888, true)
            ?: throw IllegalStateException("Failed to create bitmap copy")
    } catch (error: OutOfMemoryError) {
        throw IllegalStateException("Not enough memory to process screenshot", error)
    }
}

/**
 * Colour sampler: finds the dominant background colour around the box by sampling a ring
 * outside the glyphs (so anti-aliased letter edges do not skew the average).
 */
private fun getDominantEdgeColor(bitmap: Bitmap, bounds: Rect): Int {
    val colorCounts = mutableMapOf<Int, Int>()

    // OPTIMIZATION: Expand the box outward (padding) to move from the font to the clean background.
    val padding = 14
    val left = (bounds.left - padding).coerceIn(0, bitmap.width - 1)
    val right = (bounds.right + padding).coerceIn(0, bitmap.width - 1)
    val top = (bounds.top - padding).coerceIn(0, bitmap.height - 1)
    val bottom = (bounds.bottom + padding).coerceIn(0, bitmap.height - 1)

    // Edge case: empty or zero rect
    if (right <= left || bottom <= top) {
        return Color.WHITE
    }

    // Edge case: very narrow/short boundary — pick single point
    if (right == left && bottom == top) {
        return bitmap.getPixel(left, top)
    }

    // Sample the box perimeter. Read each edge in one getPixels call (4 JNI
    // calls per block) instead of ~200 per-pixel getPixel calls; this runs
    // once per text block, so the saving scales with block count.
    val rowWidth = right - left + 1
    val colHeight = bottom - top + 1
    val rowBuffer = IntArray(rowWidth)
    val colBuffer = IntArray(colHeight)

    val xStep = maxOf(2, (right - left) / 50)
    bitmap.getPixels(rowBuffer, 0, rowWidth, left, top, rowWidth, 1)
    for (x in 0 until rowWidth step xStep) {
        val c = rowBuffer[x]
        colorCounts[c] = (colorCounts[c] ?: 0) + 1
    }
    bitmap.getPixels(rowBuffer, 0, rowWidth, left, bottom, rowWidth, 1)
    for (x in 0 until rowWidth step xStep) {
        val c = rowBuffer[x]
        colorCounts[c] = (colorCounts[c] ?: 0) + 1
    }

    val yStep = maxOf(2, (bottom - top) / 50)
    bitmap.getPixels(colBuffer, 0, 1, left, top, 1, colHeight)
    for (y in 0 until colHeight step yStep) {
        val c = colBuffer[y]
        colorCounts[c] = (colorCounts[c] ?: 0) + 1
    }
    bitmap.getPixels(colBuffer, 0, 1, right, top, 1, colHeight)
    for (y in 0 until colHeight step yStep) {
        val c = colBuffer[y]
        colorCounts[c] = (colorCounts[c] ?: 0) + 1
    }

    return colorCounts.maxByOrNull { it.value }?.key ?: Color.WHITE
}

/**
 * Builds the translation layout for [rect] using [plan].
 *
 * The font size is [TranslationLayoutPlan.preferredFontPx] whenever the text fits and is halved
 * down (never grown) until it does, stopping at [TranslationLayoutPlan.minFontPx]. Returns null
 * when the block cannot hold the text at a legible size.
 */
internal fun createTranslationLayout(
    text: String,
    rect: Rect,
    plan: TranslationLayoutPlan = TranslationLayoutPlanner.plan(rect.width(), rect.height()),
): StaticLayout? {
    if (text.isBlank() || rect.width() <= 0 || rect.height() <= 0) return null
    if (plan.contentWidth <= 0 || plan.contentHeight <= 0) return null

    fun layoutAt(size: Int): StaticLayout {
        // Each layout owns its paint; later sizing probes cannot mutate the chosen layout.
        val paint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { textSize = size.toFloat() }
        return StaticLayout.Builder.obtain(text, 0, text.length, paint, plan.contentWidth)
            .setAlignment(
                when (plan.alignment) {
                    TranslationTextAlignment.START -> Layout.Alignment.ALIGN_NORMAL
                    TranslationTextAlignment.CENTER -> Layout.Alignment.ALIGN_CENTER
                    TranslationTextAlignment.END -> Layout.Alignment.ALIGN_OPPOSITE
                },
            )
            .setLineSpacing(0f, plan.lineSpacingMultiplier)
            .setIncludePad(false)
            .build()
    }

    fun fits(layout: StaticLayout): Boolean =
        layout.height <= plan.contentHeight &&
            (0 until layout.lineCount).all { layout.getLineWidth(it) <= plan.contentWidth }

    val preferred = plan.preferredFontPx.coerceAtLeast(plan.minFontPx)
    layoutAt(preferred).let { if (fits(it)) return it }

    // Shrink from the preferred size. A multiplicative search keeps the number of layout passes
    // small (≈15 for 160px → 8px) and always lands on the largest fitting size.
    var size = preferred
    while (size > plan.minFontPx) {
        size = (size * 0.9f).toInt().coerceAtLeast(plan.minFontPx)
        val layout = layoutAt(size)
        if (fits(layout)) return layout
    }
    return null
}

/**
 * WCAG 2.1 relative luminance + contrast ratio.
 * Returns BLACK or WHITE for guaranteed readable text.
 */
private fun getContrastColor(backgroundColor: Int): Int {
    // WCAG relative luminance
    fun channelLuminance(c: Int): Double {
        val sRGB = c / 255.0
        return if (sRGB <= 0.03928) sRGB / 12.92 else Math.pow((sRGB + 0.055) / 1.055, 2.4)
    }
    val r = Color.red(backgroundColor)
    val g = Color.green(backgroundColor)
    val b = Color.blue(backgroundColor)
    val luminance = 0.2126 * channelLuminance(r) +
                   0.7152 * channelLuminance(g) +
                   0.0722 * channelLuminance(b)

    // WCAG Formula: (L1 + 0.05) / (L2 + 0.05) where L1 is the lighter color
    val contrastWithWhite = 1.05 / (luminance + 0.05)
    val contrastWithBlack = (luminance + 0.05) / 0.05
    return if (contrastWithBlack > contrastWithWhite) Color.BLACK else Color.WHITE
}

/** Background opacity of the erased box: high enough to hide the source glyphs, not fully opaque. */
private const val ERASED_BACKGROUND_ALPHA = 242
