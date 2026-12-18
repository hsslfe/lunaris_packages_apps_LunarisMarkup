/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.markup.ui

import android.graphics.Matrix
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import org.lunaris.markup.model.Document

@Stable
class ViewportState(private val padding: Float) {

    var size by mutableStateOf(Size.Zero)

    /**
     * Draw code calls this with its own size before reading the viewport. The first frame can
     * draw before the onSizeChanged write is seen, and that write does not reliably trigger a
     * redraw, which left the canvas blank until something else (rotating, zooming, a panel
     * resize) invalidated it.
     */
    fun syncSize(drawSize: Size) {
        if (size != drawSize) size = drawSize
    }

    var zoom by mutableFloatStateOf(1f)
        private set

    var pan by mutableStateOf(Offset.Zero)
        private set

    fun scale(document: Document): Float = fitScale(document) * zoom

    fun pageToView(document: Document): Matrix {
        val scale = scale(document)
        val center = contentCenter()
        return Matrix().apply {
            setScale(scale, scale)
            postTranslate(
                center.x - document.pageWidth * scale / 2f,
                center.y - document.pageHeight * scale / 2f,
            )
        }
    }

    fun imageToView(document: Document): Matrix =
        document.imageToPage().apply { postConcat(pageToView(document)) }

    fun transform(document: Document, previousCentroid: Offset, centroid: Offset, change: Float) {
        val nextZoom = (zoom * change).coerceIn(1f, maxZoom(document))
        val applied = nextZoom / zoom
        val nextCenter = centroid + (contentCenter() - previousCentroid) * applied
        zoom = nextZoom
        pan = limitPan(document, nextCenter - viewCenter())
    }

    fun turningScale(document: Document, remaining: Float): Float {
        if (remaining == 0f || size == Size.Zero) return 1f
        val before = fitScale(document.rotated()) / fitScale(document)
        return 1f + (before - 1f) * remaining
    }

    fun reset() {
        zoom = 1f
        pan = Offset.Zero
    }

    private fun viewCenter() = Offset(size.width / 2f, size.height / 2f)

    private fun contentCenter() = viewCenter() + pan

    private fun fitScale(document: Document): Float {
        val availableWidth = (size.width - 2f * padding).coerceAtLeast(1f)
        val availableHeight = (size.height - 2f * padding).coerceAtLeast(1f)
        return minOf(availableWidth / document.pageWidth, availableHeight / document.pageHeight)
    }

    private fun maxZoom(document: Document): Float {
        val fittedWidth = document.pageWidth * fitScale(document)
        return maxOf(MIN_ZOOM_LIMIT, WIDTH_ZOOM_LIMIT * size.width / fittedWidth)
    }

    private fun limitPan(document: Document, wanted: Offset): Offset {
        val scale = scale(document)
        val x = overflow(document.pageWidth * scale, size.width)
        val y = overflow(document.pageHeight * scale, size.height)
        return Offset(wanted.x.coerceIn(-x, x), wanted.y.coerceIn(-y, y))
    }

    private fun overflow(content: Float, view: Float): Float =
        ((content - view) / 2f + padding).coerceAtLeast(0f)

    private companion object {
        const val MIN_ZOOM_LIMIT = 6f
        const val WIDTH_ZOOM_LIMIT = 3f
    }
}

internal val ViewportPadding = 24.dp

@Composable
fun rememberViewportState(): ViewportState {
    val padding = with(LocalDensity.current) { ViewportPadding.toPx() }
    return remember(padding) { ViewportState(padding) }
}
