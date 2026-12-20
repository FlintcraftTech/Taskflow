package tech.flintcraft.taskflowbasic

import androidx.compose.foundation.gestures.detectDragGesturesAfterLongPress
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.unit.dp
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalHapticFeedback

/** A task being held: where the finger is on the screen, and where on the row it took hold. */
data class HeldTask(
    val task: Task,
    val originPage: Int,
    val finger: Offset,
    val grip: Offset,
    val rowWidth: Int,
)

/**
 * A list whose rows are picked up by pressing and holding, then dragged.
 *
 * While the finger moves up and down, the other rows shuffle out of the way; the held row itself is
 * hidden here, because the screen draws a copy of it under the finger that can also cross to
 * another page. Nothing is saved until the finger lifts.
 */
@Composable
fun DraggableTasks(
    tasks: List<Task>,
    // False once the held task has been carried to another page: its old list then stays still.
    rearranging: Boolean,
    // Where each row's middle sits on the screen, kept for the whole app so a task carried in
    // from another page can be dropped between two rows here.
    middles: MutableMap<String, Float>,
    // When a task from another page is hovering over this list: the row it would land before.
    insertAt: Int?,
    onPickUp: (task: Task, finger: Offset, grip: Offset, rowWidth: Int) -> Unit,
    onDrag: (Offset) -> Unit,
    // The rows left above and below the task where it was let go, and whether it changed place.
    onDrop: (task: Task, above: Task?, below: Task?, moved: Boolean) -> Unit,
    onCancel: () -> Unit,
    // Rows that stay put and cannot be picked up, such as a project's heading. Other rows can be dragged past them.
    fixed: (Task) -> Boolean = { false },
    row: @Composable (Task) -> Unit,
) {
    // The order shown while a drag is under way, as task ids. Null means "as saved".
    var liveOrder by remember { mutableStateOf<List<String>?>(null) }
    var heldId by remember { mutableStateOf<String?>(null) }
    var offsetY by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }
    val origins = remember { mutableStateMapOf<String, Offset>() }
    val widths = remember { mutableStateMapOf<String, Int>() }

    val shown: List<Task> = liveOrder?.let { ids ->
        val byId = tasks.associateBy { it.id }
        ids.mapNotNull { byId[it] } + tasks.filter { it.id !in ids }
    } ?: tasks

    // Once the saved list has caught up with a finished drag, the saved order takes over again.
    LaunchedEffect(tasks) { if (heldId == null) liveOrder = null }

    val currentTasks by rememberUpdatedState(tasks)
    val currentShown by rememberUpdatedState(shown)
    val currentRearranging by rememberUpdatedState(rearranging)
    val currentPickUp by rememberUpdatedState(onPickUp)
    val currentDrag by rememberUpdatedState(onDrag)
    val currentDrop by rememberUpdatedState(onDrop)
    val currentCancel by rememberUpdatedState(onCancel)
    val haptics = LocalHapticFeedback.current

    Column {
        shown.forEachIndexed { position, task ->
            val id = task.id
            if (insertAt == position) LandingLine()
            key(id) {
                val pinned = fixed(task)
                Column(
                    modifier = Modifier
                        .onGloballyPositioned {
                            heights[id] = it.size.height
                            widths[id] = it.size.width
                            origins[id] = it.positionInWindow()
                            middles[id] = it.positionInWindow().y + it.size.height / 2f
                        }
                        .alpha(if (heldId == id) 0f else 1f)
                        .pointerInput(id, pinned) {
                            if (pinned) return@pointerInput
                            detectDragGesturesAfterLongPress(
                                onDragStart = { start ->
                                    val held = currentTasks.firstOrNull { it.id == id }
                                        ?: return@detectDragGesturesAfterLongPress
                                    liveOrder = currentTasks.map { it.id }
                                    heldId = id
                                    offsetY = 0f
                                    haptics.performHapticFeedback(HapticFeedbackType.LongPress)
                                    currentPickUp(
                                        held,
                                        (origins[id] ?: Offset.Zero) + start,
                                        start,
                                        widths[id] ?: 0,
                                    )
                                },
                                onDrag = { change, amount ->
                                    change.consume()
                                    if (heldId == id) {
                                        currentDrag(amount)
                                        if (currentRearranging) {
                                            val settled = rearrange(
                                                currentShown.map { it.id }, id, offsetY + amount.y, heights,
                                            )
                                            liveOrder = settled.first
                                            offsetY = settled.second
                                        }
                                    }
                                },
                                onDragEnd = {
                                    if (heldId == id) {
                                        val now = currentShown
                                        val at = now.indexOfFirst { it.id == id }
                                        val was = currentTasks.indexOfFirst { it.id == id }
                                        heldId = null
                                        offsetY = 0f
                                        if (at >= 0) {
                                            currentDrop(now[at], now.getOrNull(at - 1), now.getOrNull(at + 1), at != was)
                                        } else {
                                            currentCancel()
                                        }
                                    }
                                },
                                onDragCancel = {
                                    liveOrder = null
                                    heldId = null
                                    offsetY = 0f
                                    currentCancel()
                                },
                            )
                        },
                ) {
                    row(task)
                }
            }
        }
        if (insertAt != null && insertAt >= shown.size) LandingLine()
    }
}

/** The coloured line showing where a task carried in from another page will land. */
@Composable
private fun LandingLine() {
    Box(Modifier.fillMaxWidth().height(4.dp).background(MaterialTheme.colorScheme.primary))
}

/**
 * Moves the held row past each neighbour once the finger has travelled over half of that
 * neighbour's height. Returns the new order and the travel left over.
 */
internal fun rearrange(
    order: List<String>,
    heldId: String,
    travel: Float,
    heights: Map<String, Int>,
): Pair<List<String>, Float> {
    val working = order.toMutableList()
    var left = travel
    var index = working.indexOf(heldId)
    if (index < 0) return order to travel
    while (true) {
        if (left > 0 && index < working.lastIndex) {
            val next = heights[working[index + 1]] ?: break
            if (left < next / 2f) break
            working.add(index + 1, working.removeAt(index))
            left -= next
            index += 1
        } else if (left < 0 && index > 0) {
            val previous = heights[working[index - 1]] ?: break
            if (-left < previous / 2f) break
            working.add(index - 1, working.removeAt(index))
            left += previous
            index -= 1
        } else break
    }
    return working to left
}
