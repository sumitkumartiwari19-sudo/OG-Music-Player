package com.skt.music.redesign

import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.layout.Placeable
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlin.math.max

@Composable
fun SimpleFlowRow(
    modifier: Modifier = Modifier,
    horizontalSpacing: Dp = 8.dp,
    verticalSpacing: Dp = 8.dp,
    content: @Composable () -> Unit
) {
    Layout(
        content = content,
        modifier = modifier
    ) { measurables, constraints ->
        val hSpacePx = horizontalSpacing.roundToPx()
        val vSpacePx = verticalSpacing.roundToPx()
        val maxWidth = constraints.maxWidth
        val childConstraints = constraints.copy(minWidth = 0, minHeight = 0)

        val rows = mutableListOf<List<Placeable>>()
        val rowHeights = mutableListOf<Int>()
        var currentRow = mutableListOf<Placeable>()
        var currentWidth = 0
        var currentHeight = 0

        for (measurable in measurables) {
            val placeable = measurable.measure(childConstraints)
            val neededWidth = if (currentRow.isEmpty()) placeable.width else currentWidth + hSpacePx + placeable.width
            if (currentRow.isNotEmpty() && constraints.hasBoundedWidth && neededWidth > maxWidth) {
                rows.add(currentRow)
                rowHeights.add(currentHeight)
                currentRow = mutableListOf(placeable)
                currentWidth = placeable.width
                currentHeight = placeable.height
            } else {
                currentRow.add(placeable)
                currentWidth = neededWidth
                currentHeight = max(currentHeight, placeable.height)
            }
        }
        if (currentRow.isNotEmpty()) {
            rows.add(currentRow)
            rowHeights.add(currentHeight)
        }

        val totalWidth = if (constraints.hasFixedWidth) {
            constraints.maxWidth
        } else {
            val widestRow = rows.maxOfOrNull { row ->
                row.sumOf { it.width } + (row.size - 1).coerceAtLeast(0) * hSpacePx
            } ?: 0
            widestRow.coerceIn(constraints.minWidth, constraints.maxWidth)
        }
        val rawHeight = rowHeights.sum() + (rows.size - 1).coerceAtLeast(0) * vSpacePx
        val totalHeight = rawHeight.coerceIn(constraints.minHeight, constraints.maxHeight)

        layout(totalWidth, totalHeight) {
            var y = 0
            rows.forEachIndexed { index, row ->
                var x = 0
                for (placeable in row) {
                    placeable.placeRelative(x, y)
                    x += placeable.width + hSpacePx
                }
                y += rowHeights[index] + vSpacePx
            }
        }
    }
}
