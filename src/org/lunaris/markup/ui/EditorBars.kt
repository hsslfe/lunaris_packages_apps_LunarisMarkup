/*
 * Copyright (C) 2026 Lunaris AOSP
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(ExperimentalMaterial3ExpressiveApi::class)

package org.lunaris.markup.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.indication
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.FilledTonalIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.IconButtonDefaults
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.ripple
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import org.lunaris.markup.EditorState
import org.lunaris.markup.R
import org.lunaris.markup.model.Tool

@Composable
fun EditorTopBar(
    editor: EditorState,
    canDelete: Boolean,
    onBack: () -> Unit,
    onDelete: () -> Unit,
    onShare: () -> Unit,
    onSave: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        IconButton(onBack, shapes = IconButtonDefaults.shapes()) {
            ActionIcon(R.drawable.ic_back, R.string.action_back)
        }
        if (canDelete) {
            FilledTonalIconButton(onDelete, shapes = IconButtonDefaults.shapes()) {
                ActionIcon(R.drawable.ic_delete, R.string.action_delete)
            }
        }
        Spacer(Modifier.weight(1f))
        IconButton(editor::undo, shapes = IconButtonDefaults.shapes(), enabled = editor.canUndo) {
            ActionIcon(R.drawable.ic_undo, R.string.action_undo)
        }
        IconButton(editor::redo, shapes = IconButtonDefaults.shapes(), enabled = editor.canRedo) {
            ActionIcon(R.drawable.ic_redo, R.string.action_redo)
        }
        Spacer(Modifier.weight(1f))
        IconButton(onShare, shapes = IconButtonDefaults.shapes()) {
            ActionIcon(R.drawable.ic_share, R.string.action_share)
        }
        FilledIconButton(
            onSave,
            shapes = IconButtonDefaults.shapes(),
            modifier = Modifier.size(48.dp),
        ) {
            ActionIcon(R.drawable.ic_check, R.string.action_save)
        }
    }
}

@Composable
fun ToolBar(editor: EditorState, modifier: Modifier = Modifier) {
    val view = LocalView.current
    Surface(
        modifier = modifier.widthIn(max = 520.dp).fillMaxWidth(),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
    ) {
        Row(
            Modifier.padding(horizontal = 6.dp, vertical = 10.dp).selectableGroup(),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Tool.entries.forEach { tool ->
                if (tool == Tool.None) return@forEach
                ToolItem(
                    icon = tool.icon,
                    label = tool.label,
                    selected = editor.tool == tool && !editor.showColors,
                    onClick = {
                        view.tick()
                        editor.selectTool(tool)
                    },
                    modifier = Modifier.weight(1f),
                )
            }
            ToolItem(
                icon = R.drawable.ic_palette,
                label = R.string.tool_color,
                selected = editor.showColors,
                onClick = {
                    view.tick()
                    editor.toggleColors()
                },
                modifier = Modifier.weight(1f),
                badge = if (editor.tool.usesColor) Color(editor.colorOf(editor.tool)) else null,
            )
        }
    }
}

@Composable
private fun ToolItem(
    @DrawableRes icon: Int,
    @StringRes label: Int,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    badge: Color? = null,
) {
    val motion = MaterialTheme.motionScheme
    val colors = MaterialTheme.colorScheme
    val interaction = remember { MutableInteractionSource() }
    val pressed by interaction.collectIsPressedAsState()
    val container by
        animateColorAsState(
            if (selected) colors.primaryContainer else colors.primaryContainer.copy(alpha = 0f),
            motion.fastEffectsSpec(),
            label = "toolContainer",
        )
    val content by
        animateColorAsState(
            if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            motion.fastEffectsSpec(),
            label = "toolContent",
        )
    val corner by
        animateDpAsState(
            if (pressed) 12.dp else 24.dp,
            motion.fastSpatialSpec(),
            label = "toolCorner",
        )
    val scale by
        animateFloatAsState(
            if (selected) 1.12f else 1f,
            motion.fastSpatialSpec(),
            label = "toolScale",
        )
    Box(
        modifier.heightIn(min = 48.dp).selectable(
            selected = selected,
            interactionSource = interaction,
            indication = null,
            role = Role.Tab,
            onClick = onClick,
        ),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier.widthIn(max = 48.dp)
                .fillMaxWidth()
                .aspectRatio(1f)
                .graphicsLayer {
                    scaleX = scale
                    scaleY = scale
                }
                .clip(RoundedCornerShape(corner.coerceAtLeast(0.dp)))
                .background(container)
                .indication(interaction, ripple()),
            contentAlignment = Alignment.Center,
        ) {
            CompositionLocalProvider(LocalContentColor provides content) {
                ActionIcon(icon, label)
            }
            if (badge != null) {
                Box(
                    Modifier.align(Alignment.BottomEnd)
                        .padding(8.dp)
                        .size(12.dp)
                        .background(badge, CircleShape)
                        .border(1.5.dp, colors.surfaceContainerHigh, CircleShape)
                )
            }
        }
    }
}

@Composable
internal fun ActionIcon(@DrawableRes icon: Int, @StringRes label: Int) {
    Icon(painterResource(icon), stringResource(label), Modifier.size(24.dp))
}
