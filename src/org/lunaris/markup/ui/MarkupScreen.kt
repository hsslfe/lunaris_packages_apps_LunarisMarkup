/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.lunaris.markup.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import org.lunaris.markup.EditorState
import org.lunaris.markup.MarkupViewModel
import org.lunaris.markup.R
import org.lunaris.markup.Stage
import org.lunaris.markup.TextAction

private val CompactHeight = 480.dp
private val SidePaneWidth = 380.dp

private sealed interface TextRequest {
    class Add(val at: Offset) : TextRequest

    class Edit(val id: Long, val text: String) : TextRequest
}

@Composable
fun MarkupScreen(viewModel: MarkupViewModel, onClose: () -> Unit) {
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.surface) {
        when (val stage = viewModel.stage) {
            Stage.Loading -> {
                // Avoid flashing a spinner for a local image decoded within the opening motion.
                var showProgress by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    kotlinx.coroutines.delay(180)
                    showProgress = true
                }
                if (showProgress) Progress(R.string.loading)
            }
            Stage.Failed -> LoadFailure(onClose)
            is Stage.Editing -> Editor(viewModel, stage.editor, onClose)
        }
    }
}

@Composable
private fun Editor(viewModel: MarkupViewModel, editor: EditorState, onClose: () -> Unit) {
    val view = LocalView.current
    val snackbar = remember { SnackbarHostState() }
    var confirmDiscard by rememberSaveable { mutableStateOf(false) }
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    var pickColor by rememberSaveable { mutableStateOf(false) }
    var textRequest by remember { mutableStateOf<TextRequest?>(null) }
    val leave = { if (editor.isModified) confirmDiscard = true else onClose() }

    BackHandler(enabled = editor.isModified && !viewModel.busy) { confirmDiscard = true }

    viewModel.notice?.let { text ->
        LaunchedEffect(text) {
            snackbar.showSnackbar(text)
            viewModel.clearNotice()
        }
    }

    val topBar: @Composable () -> Unit = {
        EditorTopBar(
            editor = editor,
            canDelete = viewModel.canDelete,
            onBack = leave,
            onDelete = { confirmDelete = true },
            onShare = viewModel::share,
            onSave = {
                view.confirm()
                if (editor.isModified) viewModel.save() else onClose()
            },
        )
    }
    val canvas: @Composable (Modifier) -> Unit = { modifier ->
        EditorCanvas(
            editor = editor,
            onAddLabel = { textRequest = TextRequest.Add(it) },
            onEditLabel = { textRequest = TextRequest.Edit(it.id, it.text) },
            modifier = modifier,
        )
    }
    val controls: @Composable (Modifier) -> Unit = { modifier ->
        Column(
            modifier.padding(horizontal = 12.dp, vertical = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            ToolPanel(
                editor = editor,
                onCustomColor = { pickColor = true },
                onAddText = { textRequest = TextRequest.Add(editor.document.crop.center) },
                onEditText = { textRequest = TextRequest.Edit(it.id, it.text) },
                onCopyText = { viewModel.useText(TextAction.Copy) },
                onAutoBlur = { viewModel.useText(TextAction.Blur) },
            )
            ToolBar(editor)
        }
    }

    Box(Modifier.fillMaxSize()) {
        BoxWithConstraints(
            Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)
        ) {
            val sideBySide = maxHeight < CompactHeight && maxWidth > maxHeight
            Column(Modifier.fillMaxSize()) {
                topBar()
                if (sideBySide) {
                    Row(Modifier.fillMaxWidth().weight(1f)) {
                        canvas(Modifier.weight(1f).fillMaxHeight())
                        Box(
                            Modifier.width(SidePaneWidth).fillMaxHeight(),
                            contentAlignment = Alignment.Center,
                        ) {
                            controls(Modifier.verticalScroll(rememberScrollState()))
                        }
                    }
                } else {
                    canvas(Modifier.fillMaxWidth().weight(1f))
                    controls(Modifier.fillMaxWidth())
                }
            }
            SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter))
        }
        AnimatedVisibility(
            visible = viewModel.busy,
            enter = fadeIn(MaterialTheme.motionScheme.defaultEffectsSpec()),
            exit = fadeOut(MaterialTheme.motionScheme.fastEffectsSpec()),
        ) {
            BackHandler {}
            Box(
                Modifier.fillMaxSize()
                    .background(MaterialTheme.colorScheme.scrim.copy(alpha = 0.4f))
                    .pointerInput(Unit) {
                        awaitPointerEventScope {
                            while (true) awaitPointerEvent().changes.forEach { it.consume() }
                        }
                    }
            ) {
                Progress(R.string.working)
            }
        }
    }

    if (confirmDiscard) {
        ConfirmDialog(
            title = R.string.discard_title,
            message = R.string.discard_message,
            confirm = R.string.discard,
            dismiss = R.string.keep_editing,
            onConfirm = onClose,
            onDismiss = { confirmDiscard = false },
        )
    }
    if (confirmDelete) {
        ConfirmDialog(
            title = R.string.delete_title,
            message = R.string.delete_message,
            confirm = R.string.delete,
            dismiss = R.string.cancel,
            onConfirm = {
                confirmDelete = false
                viewModel.delete()
            },
            onDismiss = { confirmDelete = false },
        )
    }
    if (pickColor) {
        ColorDialog(
            initial = editor.colorOf(editor.tool),
            onConfirm = {
                pickColor = false
                editor.pickColor(it)
            },
            onDismiss = { pickColor = false },
        )
    }
    textRequest?.let { request ->
        TextDialog(
            initial = (request as? TextRequest.Edit)?.text.orEmpty(),
            onConfirm = { text ->
                textRequest = null
                when (request) {
                    is TextRequest.Add -> editor.addLabel(text, request.at)
                    is TextRequest.Edit -> editor.editLabel(request.id, text)
                }
            },
            onDismiss = { textRequest = null },
        )
    }
    if (viewModel.pendingTextAction != null) {
        TextModelDialog(
            downloading = viewModel.downloading,
            progress = { viewModel.downloadProgress },
            onDownload = viewModel::downloadTextModel,
            onDismiss = viewModel::cancelTextModel,
        )
    }
    viewModel.copiedText?.let { CopyTextDialog(it, onDismiss = viewModel::closeText) }
}

@Composable
private fun Progress(label: Int) {
    val description = stringResource(label)
    Box(
        Modifier.fillMaxSize().semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        LoadingIndicator(Modifier.size(64.dp))
    }
}

@Composable
private fun LoadFailure(onClose: () -> Unit) {
    Column(
        Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing).padding(32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(24.dp, Alignment.CenterVertically),
    ) {
        Text(
            stringResource(R.string.error_load),
            style = MaterialTheme.typography.headlineSmall,
            textAlign = TextAlign.Center,
        )
        Button(onClose) { Text(stringResource(R.string.close)) }
    }
}
