/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.lunaris.markup.ui

import android.graphics.RectF
import android.view.View
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.padding
import androidx.compose.ui.Alignment
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.doOnPreDraw
import org.lunaris.markup.LocalScreenshotEntry
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.systemGestureExclusion
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathFillType
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.drawIntoCanvas
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.toSize
import kotlin.math.abs
import org.lunaris.markup.EditorState
import org.lunaris.markup.R
import org.lunaris.markup.model.Document
import org.lunaris.markup.model.Label
import org.lunaris.markup.model.Tool
import org.lunaris.markup.model.mapRect
import org.lunaris.markup.render.ElementRenderer

private val ImageCorner = 16.dp
private val FrameCorner = 12.dp
private val Scrim = Color.Black.copy(alpha = 0.45f)

@Composable
fun EditorCanvas(
    editor: EditorState,
    onAddLabel: (Offset) -> Unit,
    onEditLabel: (Label) -> Unit,
    modifier: Modifier = Modifier,
) {
    val entry = LocalScreenshotEntry.current
    if (entry != null) {
        // SystemUI supplies a View shared element. Match the resting canvas fit, then
        // hand the same decoded image to Compose once the window transition finishes.
        val image = editor.image
        Box(modifier.padding(ViewportPadding), contentAlignment = Alignment.Center) {
            AndroidView(
                modifier = Modifier.aspectRatio(image.width.toFloat() / image.height),
                factory = { context ->
                    object : View(context) {
                        init {
                            transitionName = "screenshot_preview_image"
                            doOnPreDraw { entry.startPostponedEnterTransition() }
                        }

                        override fun onDraw(canvas: android.graphics.Canvas) {
                            val checkpoint = canvas.save()
                            val radius = ImageCorner.value * resources.displayMetrics.density
                            canvas.clipPath(android.graphics.Path().apply {
                                addRoundRect(0f, 0f, width.toFloat(), height.toFloat(),
                                    radius, radius, android.graphics.Path.Direction.CW)
                            })
                            canvas.scale(width.toFloat() / image.width, height.toFloat() / image.height)
                            image.draw(canvas)
                            canvas.restoreToCount(checkpoint)
                        }
                    }
                },
            )
        }
        return
    }
    val view = LocalView.current
    val viewport = rememberViewportState()
    val renderer =
        remember(editor) {
            ElementRenderer(editor.image.cells, editor.image.width, editor.image.height)
        }
    val addLabel by rememberUpdatedState(onAddLabel)
    val editLabel by rememberUpdatedState(onEditLabel)
    val gestures =
        remember(editor, viewport) {
            CanvasGestures(
                editor = editor,
                viewport = viewport,
                onAddLabel = { addLabel(it) },
                onEditLabel = { editLabel(it) },
                onGrab = { view.grab() },
            )
        }
    val rotation = rememberRotationOffset(editor, viewport)
    val description = stringResource(R.string.canvas_description)
    val liveCompositing =
        if (editor.image.hasAlpha) CompositingStrategy.Offscreen else CompositingStrategy.Auto

    Box(
        modifier
            .systemGestureExclusion()
            .onSizeChanged { viewport.size = it.toSize() }
            .semantics { contentDescription = description }
            .pointerInput(gestures) { gestures.detect(this) }
            // A draw transform, not graphicsLayer: when the editor replaces the loading screen,
            // a layer here keeps showing its first, empty recording and the canvas stays blank
            // until something resizes or re-transforms it.
            .drawWithContent {
                val turn = rotation.value
                val fit = viewport.turningScale(editor.content, abs(turn) / 90f)
                withTransform({
                    rotate(turn)
                    scale(fit)
                }) {
                    this@drawWithContent.drawContent()
                }
            }
    ) {
        Canvas(
            Modifier.fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            val content = editor.content
            drawOnImage(content, viewport) { canvas ->
                editor.image.draw(canvas)
                content.elements.forEach { renderer.draw(canvas, it) }
            }
        }
        Canvas(Modifier.fillMaxSize().graphicsLayer(compositingStrategy = liveCompositing)) {
            gestures.liveStroke?.let { stroke ->
                drawOnImage(editor.content, viewport) { renderer.draw(it, stroke) }
            }
        }
        CropFrame(editor, viewport, gestures)
        ToolFeedback(editor, viewport, gestures)
    }
}

@Composable
private fun rememberRotationOffset(
    editor: EditorState,
    viewport: ViewportState,
): Animatable<Float, *> {
    val spec = MaterialTheme.motionScheme.defaultSpatialSpec<Float>()
    val turns = editor.quarterTurns
    val shownTurns = remember { intArrayOf(turns) }
    val offset =
        remember(turns) {
            val change = (turns - shownTurns[0] + 4) % 4
            shownTurns[0] = turns
            Animatable(
                when (change) {
                    1 -> -90f
                    3 -> 90f
                    else -> 0f
                }
            )
        }
    DisposableEffect(turns) {
        viewport.reset()
        onDispose {}
    }
    LaunchedEffect(offset) { offset.animateTo(0f, spec) }
    return offset
}

@Composable
private fun CropFrame(editor: EditorState, viewport: ViewportState, gestures: CanvasGestures) {
    val active = editor.tool == Tool.Crop
    val color = MaterialTheme.colorScheme.primary
    val halo = MaterialTheme.colorScheme.primaryContainer
    val handles by
        animateFloatAsState(
            if (active) 1f else 0f,
            MaterialTheme.motionScheme.fastEffectsSpec(),
            label = "cropHandles",
        )
    val grid by
        animateFloatAsState(
            if (gestures.cropping) 1f else 0f,
            MaterialTheme.motionScheme.defaultEffectsSpec(),
            label = "cropGrid",
        )
    Canvas(Modifier.fillMaxSize().graphicsLayer()) {
        val document = editor.document
        if (viewport.size == Size.Zero || (!document.isCropped && handles == 0f)) return@Canvas
        val toView = viewport.pageToView(document)
        val image = toView.mapRect(document.pageBounds)
        val frame = toView.mapRect(document.pageCrop)
        val corner = CornerRadius(FrameCorner.toPx())
        val visibility = if (document.isCropped) 1f else handles

        val shade =
            Path().apply {
                fillType = PathFillType.EvenOdd
                addRoundRect(RoundRect(image, CornerRadius(ImageCorner.toPx())))
                addRoundRect(RoundRect(frame, corner))
            }
        drawPath(shade, Scrim, alpha = visibility)
        if (grid > 0f) drawThirds(frame, halo.copy(alpha = 0.7f * grid))
        drawRoundRect(
            color = halo,
            topLeft = frame.topLeft,
            size = frame.size,
            cornerRadius = corner,
            style = Stroke(6.dp.toPx()),
            alpha = visibility,
        )
        drawRoundRect(
            color = color,
            topLeft = frame.topLeft,
            size = frame.size,
            cornerRadius = corner,
            style = Stroke(3.dp.toPx()),
            alpha = visibility,
        )
        if (handles > 0f) drawHandles(frame, color, halo, handles)
    }
}

private fun DrawScope.drawThirds(frame: Rect, color: Color) {
    val width = 1.dp.toPx()
    for (i in 1..2) {
        val x = frame.left + frame.width * i / 3f
        val y = frame.top + frame.height * i / 3f
        drawLine(color, Offset(x, frame.top), Offset(x, frame.bottom), width)
        drawLine(color, Offset(frame.left, y), Offset(frame.right, y), width)
    }
}

private fun DrawScope.drawHandles(frame: Rect, color: Color, halo: Color, alpha: Float) {
    val reach = 12.dp.toPx() * alpha
    val center = frame.center
    val handles =
        listOf(
            Offset(center.x, frame.top) to Offset(reach, 0f),
            Offset(center.x, frame.bottom) to Offset(reach, 0f),
            Offset(frame.left, center.y) to Offset(0f, reach),
            Offset(frame.right, center.y) to Offset(0f, reach),
        )
    listOf(halo to 11.dp.toPx(), color to 7.dp.toPx()).forEach { (tint, width) ->
        handles.forEach { (middle, arm) ->
            drawLine(tint, middle - arm, middle + arm, width, StrokeCap.Round, alpha = alpha)
        }
    }
    listOf(frame.topLeft, frame.topRight, frame.bottomLeft, frame.bottomRight).forEach { corner ->
        val inset = 3.dp.toPx()
        val dot =
            Offset(
                corner.x + if (corner.x < center.x) inset else -inset,
                corner.y + if (corner.y < center.y) inset else -inset,
            )
        drawCircle(halo, 10.dp.toPx() * alpha, dot, alpha = alpha)
        drawCircle(color, 8.dp.toPx() * alpha, dot, alpha = alpha)
    }
}

@Composable
private fun ToolFeedback(editor: EditorState, viewport: ViewportState, gestures: CanvasGestures) {
    val accent = MaterialTheme.colorScheme.primary
    val surface = MaterialTheme.colorScheme.surface
    Canvas(Modifier.fillMaxSize()) {
        if (viewport.size == Size.Zero) return@Canvas
        val document = editor.document
        val scale = viewport.scale(document)
        val label = editor.selectedLabel
        if (label != null) drawSelection(document, viewport, label, accent, surface)

        val brush = editor.brushSize * scale / 2f
        gestures.eraser?.let { drawBrushOutline(it, brush, accent, surface) }
        if (editor.resizing && label == null && editor.tool != Tool.Text) {
            if (editor.tool.usesColor) drawCircle(Color(editor.colorOf(editor.tool)), brush, center)
            drawBrushOutline(center, brush, accent, surface)
        }
    }
}

private fun DrawScope.drawBrushOutline(at: Offset, radius: Float, accent: Color, halo: Color) {
    drawCircle(halo, radius, at, style = Stroke(5.dp.toPx()))
    drawCircle(accent, radius, at, style = Stroke(2.dp.toPx()))
}

private fun DrawScope.drawSelection(
    document: Document,
    viewport: ViewportState,
    label: Label,
    accent: Color,
    halo: Color,
) {
    val scale = viewport.scale(document)
    val position = floatArrayOf(label.x, label.y)
    viewport.imageToView(document).mapPoints(position)
    val margin = 10.dp.toPx()
    val size =
        Size(label.layout.width * scale + margin * 2f, label.layout.height * scale + margin * 2f)
    drawIntoCanvas {
        val canvas = it.nativeCanvas
        val checkpoint = canvas.save()
        canvas.translate(position[0], position[1])
        canvas.rotate(label.rotation + 90f * document.quarterTurns)
        val topLeft = Offset(-size.width / 2f, -size.height / 2f)
        val corner = CornerRadius(FrameCorner.toPx())
        drawRoundRect(halo, topLeft, size, corner, Stroke(4.dp.toPx()))
        drawRoundRect(accent, topLeft, size, corner, Stroke(2.dp.toPx()))
        canvas.restoreToCount(checkpoint)
    }
}

private fun DrawScope.drawOnImage(
    document: Document,
    viewport: ViewportState,
    block: (android.graphics.Canvas) -> Unit,
) {
    if (viewport.size == Size.Zero) return
    val bounds = viewport.pageToView(document).mapRect(document.pageBounds)
    val corner = ImageCorner.toPx()
    val outline =
        android.graphics.Path().apply {
            addRoundRect(
                RectF(bounds.left, bounds.top, bounds.right, bounds.bottom),
                corner,
                corner,
                android.graphics.Path.Direction.CW,
            )
        }
    drawIntoCanvas {
        val canvas = it.nativeCanvas
        val checkpoint = canvas.save()
        canvas.clipPath(outline)
        canvas.concat(viewport.imageToView(document))
        block(canvas)
        canvas.restoreToCount(checkpoint)
    }
}
