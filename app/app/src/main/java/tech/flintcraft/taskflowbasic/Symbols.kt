package tech.flintcraft.taskflowbasic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp

/** The small back arrow at the top left of a box: it closes the box and keeps nothing. */
@Composable
fun BackButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier.size(48.dp).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Cancel", tint = MaterialTheme.colorScheme.primary)
    }
}

/** The floppy-disk button that saves (or adds); it is drawn, not a tick, so it is not mistaken for ticking a task. */
@Composable
fun SaveButton(description: String, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier
            .size(48.dp)
            .semantics { contentDescription = description }
            .clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        FloppyDisk()
    }
}

/** A floppy disk in outline: the cut corner, the label slot at the top and the shutter at the bottom. */
@Composable
private fun FloppyDisk() {
    val colour = MaterialTheme.colorScheme.primary
    Canvas(Modifier.size(24.dp)) {
        val unit = size.width / 24f
        val line = Stroke(width = 2f * unit, cap = StrokeCap.Round, join = StrokeJoin.Round)
        // The body, with its top right corner cut off.
        val body = Path().apply {
            moveTo(4f * unit, 3f * unit)
            lineTo(17f * unit, 3f * unit)
            lineTo(21f * unit, 7f * unit)
            lineTo(21f * unit, 21f * unit)
            lineTo(4f * unit, 21f * unit)
            close()
        }
        drawPath(body, colour, style = line)
        // The label slot at the top.
        drawRect(colour, Offset(8f * unit, 3f * unit), Size(7f * unit, 5f * unit), style = line)
        // The shutter area at the bottom.
        drawRect(colour, Offset(7f * unit, 13f * unit), Size(10f * unit, 8f * unit), style = line)
    }
}
