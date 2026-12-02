/*
 * SPDX-License-Identifier: GPL-3.0-or-later
 */

package au.galaxynexus.createmon.designsystem

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.TooltipArea
import androidx.compose.foundation.TooltipPlacement
import androidx.compose.foundation.VerticalScrollbar
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.focusable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.hoverable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsFocusedAsState
import androidx.compose.foundation.interaction.collectIsHoveredAsState
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollbarAdapter
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.ScrollbarStyle
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.pointer.PointerIcon
import androidx.compose.ui.input.pointer.pointerHoverIcon
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.DpOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties

enum class LauncherButtonVariant {
    PRIMARY,
    SECONDARY,
    SUBTLE,
    DANGER,
}

enum class LauncherStatusTone {
    NEUTRAL,
    POSITIVE,
    WARNING,
    ERROR,
}

@Composable
fun LauncherButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    variant: LauncherButtonVariant = LauncherButtonVariant.SECONDARY,
    icon: ImageVector? = null,
    enabled: Boolean = true,
    large: Boolean = false,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val shape = RoundedCornerShape(if (large) 5.dp else 4.dp)
    val minHeight = if (large) 44.dp else 32.dp
    val horizontalPad = if (large) 24.dp else 12.dp

    val containerColor = when {
        !enabled -> when (variant) {
            LauncherButtonVariant.SUBTLE -> Color.Transparent
            else -> colors.surfaceElevated
        }
        variant == LauncherButtonVariant.PRIMARY -> when {
            pressed -> colors.accentPressed
            hovered -> colors.accentHover
            else -> colors.accent
        }
        variant == LauncherButtonVariant.DANGER -> when {
            pressed -> colors.danger
            hovered -> colors.dangerHover
            else -> colors.danger
        }
        variant == LauncherButtonVariant.SUBTLE -> when {
            pressed -> colors.surfacePressed
            hovered -> colors.surfaceHover
            else -> Color.Transparent
        }
        else -> when {
            pressed -> colors.surfacePressed
            hovered -> colors.surfaceHover
            else -> colors.surfaceElevated
        }
    }

    val contentColor = when {
        !enabled -> colors.textMuted
        variant == LauncherButtonVariant.PRIMARY -> colors.onAccent
        variant == LauncherButtonVariant.DANGER -> Color.White
        variant == LauncherButtonVariant.SUBTLE -> if (hovered) colors.textPrimary else colors.textSecondary
        else -> colors.textPrimary
    }

    val borderColor = when {
        focused && enabled -> colors.focusRing
        variant == LauncherButtonVariant.PRIMARY || variant == LauncherButtonVariant.DANGER -> Color.Transparent
        variant == LauncherButtonVariant.SUBTLE -> Color.Transparent
        !enabled -> colors.borderSubtle
        hovered -> colors.border
        else -> colors.border
    }

    val borderWidth = if (focused && enabled) 1.5.dp else if (borderColor == Color.Transparent) 0.dp else 1.dp

    Row(
        modifier = modifier
            .defaultMinSize(minHeight = minHeight)
            .clip(shape)
            .background(containerColor)
            .then(
                if (borderWidth > 0.dp) Modifier.border(borderWidth, borderColor, shape) else Modifier
            )
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .padding(horizontal = horizontalPad, vertical = if (large) 10.dp else 6.dp),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (icon != null) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = contentColor,
                modifier = Modifier.size(if (large) 16.dp else 14.dp),
            )
            Spacer(Modifier.width(8.dp))
        }
        Text(
            text = text,
            style = if (large) MaterialTheme.typography.titleMedium else MaterialTheme.typography.labelMedium,
            fontWeight = if (variant == LauncherButtonVariant.PRIMARY || large) FontWeight.SemiBold else FontWeight.Medium,
            color = contentColor,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun LauncherIconButton(
    icon: ImageVector,
    contentDescription: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    size: Dp = 32.dp,
    tint: Color? = null,
    bordered: Boolean = false,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val pressed by interactionSource.collectIsPressedAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val shape = RoundedCornerShape(4.dp)
    val bg = when {
        !enabled -> Color.Transparent
        pressed -> colors.surfacePressed
        hovered -> colors.surfaceHover
        bordered -> colors.surfaceElevated
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> colors.textMuted
        tint != null -> tint
        hovered -> colors.textPrimary
        else -> colors.textSecondary
    }
    val borderColor = when {
        focused && enabled -> colors.focusRing
        bordered -> colors.border
        else -> Color.Transparent
    }

    LauncherTooltip(text = contentDescription) {
        Box(
            modifier = modifier
                .size(size)
                .clip(shape)
                .background(bg)
                .then(
                    if (borderColor != Color.Transparent) {
                        Modifier.border(if (focused) 1.5.dp else 1.dp, borderColor, shape)
                    } else {
                        Modifier
                    }
                )
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .focusable(enabled = enabled, interactionSource = interactionSource)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.Button,
                    onClick = onClick,
                )
                .semantics { this.contentDescription = contentDescription },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                tint = fg,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LauncherTooltip(
    text: String,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    val colors = CreatemonTheme.colors
    TooltipArea(
        tooltip = {
            Surface(
                color = colors.surfaceElevated,
                shape = RoundedCornerShape(4.dp),
                shadowElevation = 4.dp,
                modifier = Modifier.border(1.dp, colors.border, RoundedCornerShape(4.dp)),
            ) {
                Text(
                    text = text,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textPrimary,
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                )
            }
        },
        delayMillis = 450,
        tooltipPlacement = TooltipPlacement.CursorPoint(offset = DpOffset(0.dp, 16.dp)),
        modifier = modifier,
        content = content,
    )
}

@Composable
fun LauncherCheckbox(
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    contentDescription: String? = null,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val shape = RoundedCornerShape(3.dp)
    val bg = when {
        checked && enabled -> colors.accent
        checked -> colors.surfaceSelected
        hovered && enabled -> colors.surfaceHover
        else -> colors.background
    }
    val borderColor = when {
        focused && enabled -> colors.focusRing
        checked && enabled -> colors.accent
        hovered && enabled -> colors.textSecondary
        else -> colors.border
    }

    Box(
        modifier = modifier
            .size(18.dp)
            .clip(shape)
            .background(bg)
            .border(if (focused) 1.5.dp else 1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .toggleable(
                value = checked,
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Checkbox,
                onValueChange = onCheckedChange,
            )
            .semantics {
                if (contentDescription != null) this.contentDescription = contentDescription
            },
        contentAlignment = Alignment.Center,
    ) {
        if (checked) {
            Icon(
                imageVector = CreatemonIcons.Check,
                contentDescription = null,
                tint = if (enabled) colors.onAccent else colors.textMuted,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
fun LauncherTextField(
    value: String,
    onValueChange: (String) -> Unit,
    modifier: Modifier = Modifier,
    placeholder: String = "",
    enabled: Boolean = true,
    monospace: Boolean = false,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val focused by interactionSource.collectIsFocusedAsState()
    val hovered by interactionSource.collectIsHoveredAsState()
    val shape = RoundedCornerShape(4.dp)

    val borderColor = when {
        focused -> colors.focusRing
        hovered && enabled -> colors.textMuted
        else -> colors.border
    }

    val textStyle: TextStyle = (if (monospace) CreatemonTheme.monoStyle else MaterialTheme.typography.bodyMedium)
        .copy(color = if (enabled) colors.textPrimary else colors.textMuted)

    BasicTextField(
        value = value,
        onValueChange = onValueChange,
        enabled = enabled,
        singleLine = true,
        textStyle = textStyle,
        cursorBrush = SolidColor(colors.accent),
        interactionSource = interactionSource,
        modifier = modifier
            .defaultMinSize(minHeight = 32.dp)
            .clip(shape)
            .background(colors.background)
            .border(1.dp, borderColor, shape)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .padding(horizontal = 10.dp, vertical = 7.dp),
        decorationBox = { innerTextField ->
            Box(contentAlignment = Alignment.CenterStart) {
                if (value.isEmpty() && placeholder.isNotEmpty()) {
                    Text(
                        text = placeholder,
                        style = textStyle,
                        color = colors.textMuted,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                innerTextField()
            }
        },
    )
}

@Composable
fun <T> LauncherDropdown(
    selectedLabel: String,
    options: List<Pair<T, String>>,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    secondaryLabel: String? = null,
    enabled: Boolean = true,
    selectedValue: T? = null,
) {
    val colors = CreatemonTheme.colors
    var expanded by remember { mutableStateOf(false) }
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val shape = RoundedCornerShape(4.dp)

    Box {
        Row(
            modifier = modifier
                .defaultMinSize(minHeight = 32.dp)
                .clip(shape)
                .background(if (hovered && enabled) colors.surfaceHover else colors.surfaceElevated)
                .border(
                    width = if (focused || expanded) 1.5.dp else 1.dp,
                    color = if (focused || expanded) colors.focusRing else colors.border,
                    shape = shape,
                )
                .hoverable(interactionSource = interactionSource, enabled = enabled)
                .focusable(enabled = enabled, interactionSource = interactionSource)
                .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
                .clickable(
                    enabled = enabled,
                    interactionSource = interactionSource,
                    indication = null,
                    role = Role.DropdownList,
                    onClick = { expanded = !expanded },
                )
                .padding(horizontal = 10.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Column(modifier = Modifier.weight(1f, fill = false).padding(end = 8.dp)) {
                Text(
                    text = selectedLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (enabled) colors.textPrimary else colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (!secondaryLabel.isNullOrBlank()) {
                    Text(
                        text = secondaryLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Icon(
                imageVector = CreatemonIcons.ChevronDown,
                contentDescription = null,
                tint = colors.textSecondary,
                modifier = Modifier.size(14.dp),
            )
        }

        LauncherMenu(
            expanded = expanded,
            onDismissRequest = { expanded = false },
        ) {
            options.forEach { (value, label) ->
                val isSelected = if (selectedValue != null) value == selectedValue else label == selectedLabel
                LauncherMenuItem(
                    text = label,
                    selected = isSelected,
                    onClick = {
                        expanded = false
                        onSelect(value)
                    },
                )
            }
        }
    }
}

@Composable
fun LauncherMenu(
    expanded: Boolean,
    onDismissRequest: () -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CreatemonTheme.colors
    DropdownMenu(
        expanded = expanded,
        onDismissRequest = onDismissRequest,
        shape = RoundedCornerShape(5.dp),
        containerColor = colors.surfaceElevated,
        tonalElevation = 0.dp,
        shadowElevation = 8.dp,
        border = BorderStroke(1.dp, colors.border),
        modifier = modifier.widthIn(min = 192.dp),
    ) {
        content()
    }
}

@Composable
fun LauncherMenuItem(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    secondaryText: String? = null,
    selected: Boolean = false,
    destructive: Boolean = false,
    enabled: Boolean = true,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val bg = when {
        (hovered || focused) && enabled -> colors.surfaceHover
        selected -> colors.surfaceSelected
        else -> Color.Transparent
    }
    val fg = when {
        !enabled -> colors.textMuted
        destructive -> colors.danger
        selected -> colors.accent
        else -> colors.textPrimary
    }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .background(bg)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .clickable(
                enabled = enabled,
                interactionSource = interactionSource,
                indication = null,
                onClick = onClick,
            )
            .padding(horizontal = 12.dp, vertical = 7.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Column(modifier = Modifier.weight(1f, fill = false)) {
            Text(
                text = text,
                style = MaterialTheme.typography.bodyMedium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (!secondaryText.isNullOrBlank()) {
                Text(
                    text = secondaryText,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (selected) {
            Spacer(Modifier.width(8.dp))
            Icon(
                imageVector = CreatemonIcons.Check,
                contentDescription = null,
                tint = colors.accent,
                modifier = Modifier.size(13.dp),
            )
        }
    }
}

@Composable
fun LauncherNavigationItem(
    text: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    horizontal: Boolean = true,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()

    val shape = RoundedCornerShape(4.dp)
    val bg = when {
        selected -> colors.surfaceSelected
        hovered -> colors.surfaceHover
        else -> Color.Transparent
    }
    val fg = when {
        selected -> colors.textPrimary
        hovered -> colors.textPrimary
        else -> colors.textSecondary
    }

    Box(
        modifier = modifier
            .clip(shape)
            .background(bg)
            .then(
                if (focused) Modifier.border(1.5.dp, colors.focusRing, shape) else Modifier
            )
            .hoverable(interactionSource = interactionSource)
            .focusable(interactionSource = interactionSource)
            .pointerHoverIcon(PointerIcon.Hand)
            .selectable(
                selected = selected,
                interactionSource = interactionSource,
                indication = null,
                role = Role.Tab,
                onClick = onClick,
            )
            .padding(
                horizontal = if (horizontal) 12.dp else 10.dp,
                vertical = if (horizontal) 6.dp else 7.dp,
            ),
        contentAlignment = if (horizontal) Alignment.Center else Alignment.CenterStart,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (!horizontal) {
                Box(
                    modifier = Modifier
                        .width(2.dp)
                        .height(14.dp)
                        .background(if (selected) colors.accent else Color.Transparent, RoundedCornerShape(1.dp)),
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelMedium,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
fun LauncherProgressBar(
    fraction: Float,
    modifier: Modifier = Modifier,
    accent: Color = CreatemonTheme.colors.accent,
) {
    val colors = CreatemonTheme.colors
    val clamped = fraction.coerceIn(0f, 1f)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(4.dp)
            .clip(RoundedCornerShape(2.dp))
            .background(colors.surfaceElevated),
    ) {
        Box(
            modifier = Modifier
                .fillMaxWidth(clamped)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(accent),
        )
    }
}

@Composable
fun LauncherSettingsRow(
    title: String,
    modifier: Modifier = Modifier,
    description: String? = null,
    showDivider: Boolean = true,
    control: @Composable () -> Unit,
) {
    val colors = CreatemonTheme.colors
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f).padding(end = 20.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.textPrimary,
                )
                if (!description.isNullOrBlank()) {
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = description,
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textSecondary,
                    )
                }
            }
            control()
        }
        if (showDivider) {
            LauncherDivider()
        }
    }
}

@Composable
fun LauncherStatusText(
    text: String,
    tone: LauncherStatusTone = LauncherStatusTone.NEUTRAL,
    showDot: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val colors = CreatemonTheme.colors
    val color = when (tone) {
        LauncherStatusTone.POSITIVE -> colors.accent
        LauncherStatusTone.WARNING -> colors.warning
        LauncherStatusTone.ERROR -> colors.danger
        LauncherStatusTone.NEUTRAL -> colors.textSecondary
    }
    Row(
        modifier = modifier,
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (showDot) {
            Box(
                modifier = Modifier
                    .size(6.dp)
                    .clip(CircleShape)
                    .background(color),
            )
        }
        Text(
            text = text,
            style = MaterialTheme.typography.bodySmall,
            color = color,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun LauncherDialog(
    title: String,
    onDismissRequest: () -> Unit,
    confirmText: String? = null,
    onConfirm: (() -> Unit)? = null,
    confirmVariant: LauncherButtonVariant = LauncherButtonVariant.PRIMARY,
    dismissText: String = "Cancel",
    content: @Composable ColumnScope.() -> Unit,
) {
    val colors = CreatemonTheme.colors
    Dialog(
        onDismissRequest = onDismissRequest,
        properties = DialogProperties(usePlatformDefaultWidth = false),
    ) {
        Surface(
            shape = RoundedCornerShape(6.dp),
            color = colors.surfaceElevated,
            modifier = Modifier
                .widthIn(min = 380.dp, max = 480.dp)
                .border(1.dp, colors.border, RoundedCornerShape(6.dp)),
        ) {
            Column(modifier = Modifier.padding(20.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleLarge,
                    color = colors.textPrimary,
                )
                Spacer(Modifier.height(10.dp))
                content()
                Spacer(Modifier.height(20.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.End,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    LauncherButton(
                        text = dismissText,
                        variant = LauncherButtonVariant.SUBTLE,
                        onClick = onDismissRequest,
                    )
                    if (confirmText != null && onConfirm != null) {
                        Spacer(Modifier.width(8.dp))
                        LauncherButton(
                            text = confirmText,
                            variant = confirmVariant,
                            onClick = onConfirm,
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun LauncherScrollbar(
    scrollState: ScrollState,
    modifier: Modifier = Modifier,
) {
    val colors = CreatemonTheme.colors
    VerticalScrollbar(
        adapter = rememberScrollbarAdapter(scrollState),
        modifier = modifier.padding(vertical = 4.dp, horizontal = 2.dp),
        style = ScrollbarStyle(
            minimalHeight = 28.dp,
            thickness = 6.dp,
            shape = RoundedCornerShape(3.dp),
            hoverDurationMillis = 150,
            unhoverColor = colors.border.copy(alpha = 0.65f),
            hoverColor = colors.textMuted,
        ),
    )
}

@Composable
fun LauncherDivider(modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(1.dp)
            .background(CreatemonTheme.colors.borderSubtle),
    )
}

@Composable
fun LauncherSlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val colors = CreatemonTheme.colors
    val interactionSource = remember { MutableInteractionSource() }
    val hovered by interactionSource.collectIsHoveredAsState()
    val focused by interactionSource.collectIsFocusedAsState()
    val span = (valueRange.endInclusive - valueRange.start).coerceAtLeast(0.0001f)
    val fraction = ((value - valueRange.start) / span).coerceIn(0f, 1f)
    var trackWidthPx by remember { mutableStateOf(1f) }

    fun updateFromX(xPx: Float) {
        val nextFraction = (xPx / trackWidthPx.coerceAtLeast(1f)).coerceIn(0f, 1f)
        onValueChange(valueRange.start + nextFraction * span)
    }

    Box(
        modifier = modifier
            .fillMaxWidth()
            .height(24.dp)
            .hoverable(interactionSource = interactionSource, enabled = enabled)
            .focusable(enabled = enabled, interactionSource = interactionSource)
            .semantics {
                progressBarRangeInfo = ProgressBarRangeInfo(
                    current = value.coerceIn(valueRange.start, valueRange.endInclusive),
                    range = valueRange,
                )
            }
            .then(if (enabled) Modifier.pointerHoverIcon(PointerIcon.Hand) else Modifier)
            .onSizeChanged { size ->
                trackWidthPx = size.width.toFloat().coerceAtLeast(1f)
            }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                detectTapGestures { offset ->
                    updateFromX(offset.x)
                }
            }
            .pointerInput(enabled, valueRange) {
                if (!enabled) return@pointerInput
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    updateFromX(change.position.x)
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        // Inactive track
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(colors.surfaceElevated),
        )
        // Active fill
        Box(
            modifier = Modifier
                .fillMaxWidth(fraction)
                .height(4.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(if (enabled) colors.accent else colors.textMuted),
        )
        // Crisp desktop circular thumb
        BoxWithConstraints(modifier = Modifier.fillMaxWidth()) {
            val thumbSize = if ((hovered || focused) && enabled) 15.dp else 13.dp
            val travel = (maxWidth - thumbSize).coerceAtLeast(0.dp)
            Box(
                modifier = Modifier
                    .padding(start = travel * fraction)
                    .size(thumbSize)
                    .clip(CircleShape)
                    .background(if (enabled) colors.textPrimary else colors.textMuted)
                    .border(
                        width = if (focused && enabled) 2.5.dp else 2.dp,
                        color = if (focused && enabled) colors.focusRing else if (enabled) colors.accent else colors.border,
                        shape = CircleShape,
                    ),
            )
        }
    }
}
