package tech.flintcraft.taskflowbasic

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isShiftPressed
import androidx.compose.ui.input.key.key as pressedKey
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.compose.ui.zIndex

/**
 * Tapping a task opens this. The task and its subtasks are plain lines of text, each typed into
 * directly, with a tick box and, for a subtask, a dotted handle to drag it up or down by.
 *
 * Shift+Enter on a keyboard, or the action key on the phone's own keyboard, starts a new subtask
 * under the line being typed in. Plain Enter saves. A subtask line left empty is dropped, which
 * is also how one is deleted. Nothing is saved until Save (or Enter); Cancel leaves all as it was.
 */
@Composable
fun EditDialog(
    task: Task,
    subtasks: List<Task>,
    // False for a task that cannot have subtasks: a subtask opened on its own, or a task already done.
    canHaveSubtasks: Boolean,
    // The subtask whose line the cursor starts on, when the box was opened by tapping a subtask.
    focusId: String?,
    // The wording, the tick, the subtask lines top to bottom, and the ids of subtasks taken out.
    onSave: (title: String, done: Boolean, lines: List<SubtaskLine>, removed: List<String>) -> Unit,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    var title by remember { mutableStateOf(task.title) }
    var done by remember { mutableStateOf(task.done) }
    val lines = remember {
        mutableStateListOf<SubtaskLine>().apply {
            if (canHaveSubtasks) addAll(subtasks.map { SubtaskLine(it.id, it.id, it.title, it.done) })
        }
    }
    val firstIds = remember { lines.mapNotNull { it.id } }
    var made by remember { mutableIntStateOf(0) }
    // The line the cursor should jump to; the number makes a repeat jump to the same line count.
    var focus by remember { mutableStateOf(focusId to 0) }
    fun focusOn(key: String) { focus = key to focus.second + 1 }

    // The subtask being dragged by its handle, and how far the finger is from where it now sits.
    var heldKey by remember { mutableStateOf<String?>(null) }
    var travel by remember { mutableFloatStateOf(0f) }
    val heights = remember { mutableStateMapOf<String, Int>() }

    fun save() {
        val kept = lines.filter { it.text.isNotBlank() }.map { it.copy(text = it.text.trim()) }
        onSave(title.trim().ifEmpty { task.title }, done, kept, firstIds.filter { id -> kept.none { it.id == id } })
        onClose()
    }

    /** Starts an empty subtask under the line with [key]; with no key, at the top. */
    fun newLineAfter(key: String?) {
        if (!canHaveSubtasks) return save()
        made += 1
        val line = SubtaskLine("new-$made", null, "", false)
        lines.add(if (key == null) 0 else lines.indexOfFirst { it.key == key } + 1, line)
        focusOn(line.key)
    }

    fun change(key: String, how: (SubtaskLine) -> SubtaskLine) {
        val at = lines.indexOfFirst { it.key == key }
        if (at >= 0) lines[at] = how(lines[at])
    }

    AlertDialog(
        onDismissRequest = onClose,
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                EditLine(
                    text = title,
                    done = done,
                    focus = focus.takeIf { it.first == TITLE_KEY },
                    onText = { title = it },
                    onDone = { done = it },
                    onNewLine = { newLineAfter(null) },
                    onSubmit = { save() },
                    onBackspaceWhenEmpty = null,
                    handle = null,
                )
                lines.forEach { line ->
                    val lineKey = line.key
                    key(lineKey) {
                        EditLine(
                            text = line.text,
                            done = line.done,
                            focus = focus.takeIf { it.first == lineKey || it.first == line.id },
                            onText = { new -> change(lineKey) { it.copy(text = new) } },
                            onDone = { ticked ->
                                change(lineKey) { it.copy(done = ticked) }
                                // Ticking the last subtask still to do ticks the task; unticking one unticks it.
                                val written = lines.filter { it.text.isNotBlank() }
                                if (!ticked) done = false
                                else if (written.isNotEmpty() && written.all { it.done }) done = true
                            },
                            onNewLine = { newLineAfter(lineKey) },
                            onSubmit = { save() },
                            // Backspace on an empty subtask line takes the line away and steps up one.
                            onBackspaceWhenEmpty = {
                                val at = lines.indexOfFirst { it.key == lineKey }
                                if (at >= 0) {
                                    lines.removeAt(at)
                                    focusOn(lines.getOrNull(at - 1)?.key ?: TITLE_KEY)
                                }
                            },
                            handle = Modifier.pointerInput(lineKey) {
                                detectDragGestures(
                                    onDragStart = { heldKey = lineKey; travel = 0f },
                                    onDrag = { moved, amount ->
                                        moved.consume()
                                        val keys = lines.map { it.key }
                                        val (order, left) = rearrange(keys, lineKey, travel + amount.y, heights)
                                        if (order != keys) {
                                            val byKey = lines.associateBy { it.key }
                                            val sorted = order.mapNotNull { byKey[it] }
                                            lines.clear()
                                            lines.addAll(sorted)
                                        }
                                        travel = left
                                    },
                                    onDragEnd = { heldKey = null; travel = 0f },
                                    onDragCancel = { heldKey = null; travel = 0f },
                                )
                            },
                            modifier = Modifier
                                .onGloballyPositioned { heights[lineKey] = it.size.height }
                                .zIndex(if (heldKey == lineKey) 1f else 0f)
                                .graphicsLayer { translationY = if (heldKey == lineKey) travel else 0f }
                                .padding(start = 8.dp),
                        )
                    }
                }
                TextButton(onClick = { onDelete(); onClose() }) {
                    Text(if (task.parent != null) "Delete subtask" else "Delete task", color = MaterialTheme.colorScheme.error)
                }
            }
        },
        confirmButton = { TextButton(onClick = { save() }) { Text("Save") } },
        dismissButton = { TextButton(onClick = onClose) { Text("Cancel") } },
    )
}

private const val TITLE_KEY = "title"

/** One line of the edit box: an optional drag handle, a tick box, and the wording, typed straight into. */
@Composable
private fun EditLine(
    text: String,
    done: Boolean,
    // Set when the cursor should jump to this line.
    focus: Pair<String?, Int>?,
    onText: (String) -> Unit,
    onDone: (Boolean) -> Unit,
    onNewLine: () -> Unit,
    onSubmit: () -> Unit,
    onBackspaceWhenEmpty: (() -> Unit)?,
    // The gesture for the dotted handle; with none, the line has no handle.
    handle: Modifier?,
    modifier: Modifier = Modifier,
) {
    val requester = remember { FocusRequester() }
    LaunchedEffect(focus) { if (focus != null) runCatching { requester.requestFocus() } }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        if (handle != null) Handle(handle)
        Checkbox(checked = done, onCheckedChange = onDone)
        BasicTextField(
            value = text,
            onValueChange = { new ->
                // Some keyboards send Enter as a line break: treat it as "new subtask" too.
                if ('\n' in new) {
                    onText(new.replace("\n", ""))
                    onNewLine()
                } else onText(new)
            },
            modifier = Modifier
                .weight(1f)
                .padding(vertical = 8.dp)
                .focusRequester(requester)
                .onPreviewKeyEvent { event ->
                    val down = event.type == KeyEventType.KeyDown
                    when (event.pressedKey) {
                        Key.Enter, Key.NumPadEnter -> {
                            if (down) { if (event.isShiftPressed) onNewLine() else onSubmit() }
                            true
                        }
                        Key.Backspace -> if (text.isEmpty() && onBackspaceWhenEmpty != null) {
                            if (down) onBackspaceWhenEmpty()
                            true
                        } else false
                        else -> false
                    }
                },
            textStyle = MaterialTheme.typography.bodyLarge.copy(
                fontFamily = TaskFont,
                fontSize = TaskFontSize,
                color = if (done) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
                textDecoration = if (done) TextDecoration.LineThrough else null,
            ),
            cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
            keyboardOptions = KeyboardOptions(
                capitalization = KeyboardCapitalization.Sentences,
                imeAction = ImeAction.Next,
            ),
            keyboardActions = KeyboardActions(onNext = { onNewLine() }),
        )
    }
}

/** The six-dot handle a subtask is dragged by. */
@Composable
private fun Handle(gesture: Modifier) {
    val colour = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(gesture.size(width = 28.dp, height = 44.dp)) {
        val radius = 2.dp.toPx()
        val gap = 7.dp.toPx()
        for (column in 0..1) for (row in 0..2) {
            drawCircle(colour, radius, Offset(center.x + (column - 0.5f) * gap, center.y + (row - 1) * gap))
        }
    }
}
