/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

package org.lunaris.markup

import androidx.compose.runtime.Stable
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import org.lunaris.markup.data.LoadedImage
import org.lunaris.markup.model.Brush
import org.lunaris.markup.model.CropRatio
import org.lunaris.markup.model.Document
import org.lunaris.markup.model.Element
import org.lunaris.markup.model.HiddenText
import org.lunaris.markup.model.Label
import org.lunaris.markup.model.LabelFont
import org.lunaris.markup.model.Shape
import org.lunaris.markup.model.ShapeKind
import org.lunaris.markup.model.Stroke
import org.lunaris.markup.model.StrokeBuilder
import org.lunaris.markup.model.Tool
import org.lunaris.markup.model.centeredCrop
import org.lunaris.markup.model.inverted
import org.lunaris.markup.model.mapPoint
import org.lunaris.markup.text.TextBox

@Stable
class EditorState(val image: LoadedImage) {

    private val original = Document(image.width, image.height)
    private val undoStack = mutableStateListOf<Document>()
    private val redoStack = mutableStateListOf<Document>()
    private val sizes = mutableStateMapOf<Tool, Float>()
    private val colors = mutableStateMapOf<Tool, Int>()
    private var changeBase: Document? = null
    private var nextLabelId = 0L

    var document by mutableStateOf(original)
        private set

    var tool by mutableStateOf(Tool.None)
        private set

    var showColors by mutableStateOf(false)
        private set

    var cropRatio by mutableStateOf(CropRatio.Free)
        private set

    var blurBrush by mutableStateOf(Brush.Mosaic)

    var shapeKind by mutableStateOf(ShapeKind.Arrow)

    var selectedLabelId by mutableStateOf<Long?>(null)

    var resizing by mutableStateOf(false)
        private set

    private var lastFont by mutableStateOf(LabelFont.Modern)

    val content by derivedStateOf { document.copy(crop = original.crop) }

    val quarterTurns by derivedStateOf { document.quarterTurns }

    val isModified by derivedStateOf { document != original }

    val canUndo by derivedStateOf { undoStack.isNotEmpty() }

    val canRedo by derivedStateOf { redoStack.isNotEmpty() }

    val selectedLabel: Label? by derivedStateOf {
        if (tool != Tool.Text) null
        else document.elements.firstNotNullOfOrNull { element ->
            (element as? Label)?.takeIf { it.id == selectedLabelId }
        }
    }

    val hasSelectedLabel by derivedStateOf { selectedLabel != null }

    val font: LabelFont by derivedStateOf { selectedLabel?.font ?: lastFont }

    private val selectedColor: Int? by derivedStateOf { selectedLabel?.color }

    private val selectedSize: Float? by derivedStateOf {
        selectedLabel?.let { Tool.Text.fractionFor(it.size, original.shortSide) }
    }

    val brushSize: Float
        get() = tool.sizeFor(sizeFractionOf(tool), original.shortSide)

    fun sizeFractionOf(tool: Tool): Float =
        selectedSize.takeIf { tool == Tool.Text } ?: sizes[tool] ?: tool.defaultSize

    fun colorOf(tool: Tool): Int =
        selectedColor.takeIf { tool == Tool.Text } ?: colors[tool] ?: tool.defaultColor ?: BLACK

    fun selectTool(next: Tool) {
        endChange()
        tool = next
        showColors = false
        selectedLabelId = null
    }

    fun toggleColors() {
        if (!tool.usesColor) {
            selectTool(Tool.Pen)
            showColors = true
        } else {
            showColors = !showColors
        }
    }

    fun undo() {
        endChange()
        val previous = undoStack.removeLastOrNull() ?: return
        redoStack += document
        document = previous
        cropRatio = CropRatio.Free
    }

    fun redo() {
        endChange()
        val next = redoStack.removeLastOrNull() ?: return
        undoStack += document
        document = next
        cropRatio = CropRatio.Free
    }

    fun beginChange() {
        if (changeBase == null) changeBase = document
    }

    fun endChange() {
        val base = changeBase ?: return
        changeBase = null
        if (base != document) record(base)
    }

    fun cancelChange() {
        changeBase?.let { document = it }
        changeBase = null
    }

    fun updateChange(transform: (Document) -> Document) {
        if (changeBase != null) document = transform(document)
    }

    fun startStroke(point: Offset): StrokeBuilder {
        val brush =
            when (tool) {
                Tool.Highlighter -> Brush.Highlighter
                Tool.Blur -> blurBrush
                Tool.Eraser -> Brush.Eraser
                else -> Brush.Pen
            }
        return StrokeBuilder(brush, colorOf(tool), brushSize, point.x, point.y)
    }

    fun addStroke(stroke: Stroke) {
        val erasesNothing =
            stroke.brush == Brush.Eraser &&
                document.elements.none { it.isMarkup && stroke.covers(it) }
        if (erasesNothing) return
        commit(document.copy(elements = document.elements + stroke))
    }

    fun shapeBetween(start: Offset, end: Offset): Shape =
        Shape(shapeKind, colorOf(Tool.Shape), brushSize, start.x, start.y, end.x, end.y)

    fun addShape(shape: Shape) = commit(document.copy(elements = document.elements + shape))

    fun hideText(areas: List<TextBox>) {
        val toImage = document.imageToPage().inverted()
        val bars =
            areas.map { area ->
                val box = area.grown(area.height * HIDDEN_MARGIN)
                val start = toImage.mapPoint(box.pointAt(0f))
                val end = toImage.mapPoint(box.pointAt(1f))
                val color = image.averageColor { toImage.mapPoint(area.pointAt(it)) }
                HiddenText(blurBrush, color, box.height, start.x, start.y, end.x, end.y)
            }
        commit(document.copy(elements = document.elements + bars))
    }

    fun resize(fraction: Float) {
        resizing = true
        val label = selectedLabel
        sizes[tool] = fraction
        if (label != null) {
            beginChange()
            val size = Tool.Text.sizeFor(fraction, document.shortSide)
            updateChange { it.replace(label.copy(size = size)) }
        }
    }

    fun finishResize() {
        resizing = false
        endChange()
    }

    fun pickColor(color: Int) {
        colors[tool] = color
        selectedLabel?.let { commit(document.replace(it.copy(color = color))) }
    }

    fun pickFont(font: LabelFont) {
        lastFont = font
        selectedLabel?.let { commit(document.replace(it.copy(font = font))) }
    }

    fun addLabel(text: String, center: Offset) {
        val label =
            Label(
                id = nextLabelId++,
                text = text,
                x = center.x,
                y = center.y,
                size = Tool.Text.sizeFor(sizes[Tool.Text] ?: Tool.Text.defaultSize, document.shortSide),
                rotation = -90f * document.quarterTurns,
                color = colorOf(Tool.Text),
                font = lastFont,
            )
        commit(document.copy(elements = document.elements + label))
        selectedLabelId = label.id
    }

    fun editLabel(id: Long, text: String) {
        val label = document.elements.firstOrNull { it is Label && it.id == id } as? Label ?: return
        commit(document.replace(label.copy(text = text)))
    }

    fun removeSelectedLabel() {
        val label = selectedLabel ?: return
        commit(document.copy(elements = document.elements - label))
        selectedLabelId = null
    }

    fun labelAt(point: Offset, slop: Float): Label? =
        document.elements.lastOrNull { it is Label && it.isTouchedBy(point.x, point.y, slop) }
            as? Label

    fun applyRatio(ratio: CropRatio) {
        cropRatio = ratio
        ratio.value?.let { commit(document.withPageCrop(centeredCrop(document.pageBounds, it))) }
    }

    fun updateCrop(pageCrop: Rect) = updateChange { it.withPageCrop(pageCrop) }

    fun rotate() {
        cropRatio = CropRatio.Free
        commit(document.rotated())
    }

    private val Element.isMarkup: Boolean
        get() = !(this is Stroke && brush == Brush.Eraser)

    private fun commit(next: Document) {
        endChange()
        if (next == document) return
        record(document)
        document = next
    }

    private fun record(previous: Document) {
        undoStack += previous
        redoStack.clear()
    }

    private companion object {
        const val BLACK = 0xFF000000.toInt()
        const val HIDDEN_MARGIN = 0.1f
    }
}
