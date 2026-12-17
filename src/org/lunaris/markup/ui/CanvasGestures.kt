/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.markup.ui

import android.graphics.Matrix
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateRotation
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isUnspecified
import androidx.compose.ui.input.pointer.PointerEvent
import androidx.compose.ui.input.pointer.PointerInputChange
import androidx.compose.ui.input.pointer.PointerInputScope
import androidx.compose.ui.unit.dp
import org.lunaris.markup.EditorState
import org.lunaris.markup.model.Brush
import org.lunaris.markup.model.CropEdges
import org.lunaris.markup.model.Element
import org.lunaris.markup.model.Label
import org.lunaris.markup.model.Stroke
import org.lunaris.markup.model.Tool
import org.lunaris.markup.model.dragCrop
import org.lunaris.markup.model.grabCropEdges
import org.lunaris.markup.model.inverted
import org.lunaris.markup.model.mapPoint
import org.lunaris.markup.model.mapRect

private interface DragGesture {
    fun move(change: PointerInputChange)

    fun finish()

    fun cancel()
}

@Stable
class CanvasGestures(
    private val editor: EditorState,
    private val viewport: ViewportState,
    private val onAddLabel: (Offset) -> Unit,
    private val onEditLabel: (Label) -> Unit,
    private val onGrab: () -> Unit,
) {
    var live by mutableStateOf<Element?>(null)
        private set

    var liveEraser by mutableStateOf<Stroke?>(null)
        private set

    var eraser by mutableStateOf<Offset?>(null)
        private set

    var cropping by mutableStateOf(false)
        private set

    private var touchReach = 0f
    private var touchSlop = 0f

    suspend fun detect(scope: PointerInputScope) =
        with(scope) {
            touchReach = 28.dp.toPx()
            touchSlop = viewConfiguration.touchSlop
            awaitEachGesture {
                val down = awaitFirstDown()
                down.consume()
                var drag: DragGesture? = startDrag(down.position)
                var transforming = false
                var completed = false
                try {
                    while (true) {
                        val event = awaitPointerEvent()
                        val pressed = event.changes.count { it.pressed }
                        if (pressed == 0) break
                        if (pressed > 1 && !transforming) {
                            transforming = true
                            drag?.cancel()
                            drag = null
                            editor.beginChange()
                        }
                        if (transforming) {
                            if (pressed > 1) transform(event)
                        } else {
                            event.changes
                                .firstOrNull { it.id == down.id && it.pressed }
                                ?.let { drag?.move(it) }
                        }
                        event.changes.forEach { it.consume() }
                    }
                    completed = true
                } finally {
                    if (completed) drag?.finish() else drag?.cancel()
                    if (transforming) editor.endChange()
                }
            }
        }

    private fun startDrag(position: Offset): DragGesture? =
        when (editor.tool) {
            Tool.None -> null
            Tool.Crop -> startCrop(position)
            Tool.Text -> LabelGesture(position)
            Tool.Shape -> ShapeGesture(position)
            Tool.Pen,
            Tool.Highlighter,
            Tool.Blur,
            Tool.Eraser -> StrokeGesture(position)
        }

    private fun transform(event: PointerEvent) {
        val centroid = event.calculateCentroid()
        val previous = event.calculateCentroid(useCurrent = false)
        if (centroid.isUnspecified || previous.isUnspecified) return
        val label = editor.selectedLabel
        if (label == null) {
            viewport.transform(editor.document, previous, centroid, event.calculateZoom())
            return
        }
        val move = viewToImage().mapVector(event.calculatePan())
        val limit = editor.document.shortSide
        val resized = (label.size * event.calculateZoom()).coerceIn(limit * 0.02f, limit)
        editor.updateChange {
            it.replace(
                label.copy(
                    x = (label.x + move.x).coerceIn(0f, it.width.toFloat()),
                    y = (label.y + move.y).coerceIn(0f, it.height.toFloat()),
                    size = resized,
                    rotation = label.rotation + event.calculateRotation(),
                )
            )
        }
    }

    private fun viewToImage(): Matrix = viewport.imageToView(editor.document).inverted()

    private inner class StrokeGesture(start: Offset) : DragGesture {
        private val toImage = viewToImage()
        private val builder = editor.startStroke(toImage.mapPoint(start))
        private val erasing = builder.brush == Brush.Eraser

        init {
            if (erasing) eraser = start
            show(builder.build())
        }

        override fun move(change: PointerInputChange) {
            change.historical.forEach { add(it.position) }
            add(change.position)
            if (erasing) eraser = change.position
            show(builder.build())
        }

        override fun finish() {
            val stroke = builder.build()
            clear()
            editor.addStroke(stroke)
        }

        override fun cancel() = clear()

        private fun show(stroke: Stroke) {
            if (erasing) liveEraser = stroke else live = stroke
        }

        private fun clear() {
            live = null
            liveEraser = null
            eraser = null
        }

        private fun add(position: Offset) {
            val point = toImage.mapPoint(position)
            builder.add(point.x, point.y)
        }
    }

    private inner class ShapeGesture(private val start: Offset) : DragGesture {
        private val toImage = viewToImage()
        private var end = start

        override fun move(change: PointerInputChange) {
            end = change.position
            live = shape()
        }

        override fun finish() {
            live = null
            if ((end - start).getDistance() >= touchSlop) editor.addShape(shape())
        }

        override fun cancel() {
            live = null
        }

        private fun shape() =
            editor.shapeBetween(toImage.mapPoint(start), toImage.mapPoint(end))
    }

    private fun startCrop(position: Offset): DragGesture? {
        val document = editor.document
        val frame = viewport.pageToView(document).mapRect(document.pageCrop)
        val edges = grabCropEdges(frame, position, touchReach) ?: return null
        return CropGesture(position, edges, document.pageCrop)
    }

    private inner class CropGesture(
        private val start: Offset,
        private val edges: CropEdges,
        private val initial: Rect,
    ) : DragGesture {
        private val document = editor.document
        private val scale = viewport.scale(document)
        private val minSize = document.shortSide * 0.08f

        init {
            editor.beginChange()
            cropping = true
            onGrab()
        }

        override fun move(change: PointerInputChange) {
            editor.updateCrop(
                dragCrop(
                    start = initial,
                    edges = edges,
                    drag = (change.position - start) / scale,
                    bounds = document.pageBounds,
                    minSize = minSize,
                    ratio = editor.cropRatio.value,
                )
            )
        }

        override fun finish() {
            cropping = false
            editor.endChange()
        }

        override fun cancel() {
            cropping = false
            editor.cancelChange()
        }
    }

    private inner class LabelGesture(private val start: Offset) : DragGesture {
        private val toImage = viewToImage()
        private val origin = toImage.mapPoint(start)
        private val hit = editor.labelAt(origin, touchReach / 2f / viewport.scale(editor.document))
        private val wasSelected = hit != null && hit.id == editor.selectedLabelId
        private var moved = false

        init {
            if (hit != null) editor.selectedLabelId = hit.id
        }

        override fun move(change: PointerInputChange) {
            if (!moved && (change.position - start).getDistance() < touchSlop) return
            if (!moved) editor.beginChange()
            moved = true
            val label = hit ?: return
            val offset = toImage.mapPoint(change.position) - origin
            editor.updateChange {
                it.replace(
                    label.copy(
                        x = (label.x + offset.x).coerceIn(0f, it.width.toFloat()),
                        y = (label.y + offset.y).coerceIn(0f, it.height.toFloat()),
                    )
                )
            }
        }

        override fun finish() {
            editor.endChange()
            when {
                moved -> return
                hit == null && editor.selectedLabelId != null -> editor.selectedLabelId = null
                hit == null -> if (editor.document.contains(origin)) onAddLabel(origin)
                wasSelected -> onEditLabel(hit)
            }
        }

        override fun cancel() = editor.cancelChange()
    }
}

private fun Matrix.mapVector(vector: Offset): Offset {
    val values = floatArrayOf(vector.x, vector.y)
    mapVectors(values)
    return Offset(values[0], values[1])
}
