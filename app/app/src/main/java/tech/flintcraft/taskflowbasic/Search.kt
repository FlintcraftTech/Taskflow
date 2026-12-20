package tech.flintcraft.taskflowbasic

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import java.time.LocalDate
import java.time.format.DateTimeFormatter

private val searchWeekday = DateTimeFormatter.ofPattern("EEEE")
private val searchDate = DateTimeFormatter.ofPattern("EEE d MMM")

/** A task that matched, with the subtasks of it that matched (or none, if only the task itself did). */
private data class SearchHit(val task: Task, val subtasks: List<Task>)

/** A magnifying glass, drawn by hand because the extended icon set is not part of the app. */
@Composable
fun SearchIcon(modifier: Modifier = Modifier) {
    val color = MaterialTheme.colorScheme.primary
    Canvas(modifier.size(24.dp)) {
        val stroke = 2.dp.toPx()
        val radius = size.minDimension * 0.30f
        val centre = Offset(size.width * 0.42f, size.height * 0.42f)
        drawCircle(color, radius = radius, center = centre, style = Stroke(width = stroke))
        // The handle runs from the rim of the lens to the bottom-right corner.
        val edge = radius * 0.7071f
        drawLine(
            color,
            start = Offset(centre.x + edge, centre.y + edge),
            end = Offset(size.width * 0.88f, size.height * 0.88f),
            strokeWidth = stroke,
            cap = StrokeCap.Round,
        )
    }
}

/**
 * The search view, drawn over the lists. Typing shows the tasks still to do, from all four lists,
 * whose wording contains what was typed. A subtask that matches is shown under its task. Tapping a
 * line calls [onOpen] with the task or subtask tapped; the view stays, so the results are there
 * again once the edit box is closed.
 */
@Composable
fun SearchScreen(
    tasks: List<Task>,
    projects: List<Project>,
    today: LocalDate,
    onOpen: (Task) -> Unit,
    onClose: () -> Unit,
) {
    var query by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    BackHandler(onBack = onClose)

    val todayKey = today.toString()
    val needle = query.trim()
    val hits = if (needle.isEmpty()) emptyList() else {
        fun matches(task: Task) = task.title.contains(needle, ignoreCase = true)
        // Only tasks with a row of their own on a list, and the subtasks under them, still to do.
        val parents = tasks.filter { it.parent == null && !it.done && it.endDay == null }
        val under = tasks.filter { it.parent != null && !it.done }.groupBy { it.parent!! }
        parents.mapNotNull { parent ->
            val subs = under[parent.id].orEmpty().filter(::matches)
            if (matches(parent) || subs.isNotEmpty()) SearchHit(parent, subs) else null
        }
    }

    // Where a task lives, in small print: its list, then the project (Later) or the day.
    fun whereIs(task: Task): String {
        val list = task.shownIn(todayKey)
        val date = task.day?.let { runCatching { LocalDate.parse(it) }.getOrNull() }
        val parts = when (list) {
            TaskList.SOON -> listOfNotNull(list.label, date?.format(searchWeekday))
            TaskList.LATER -> listOfNotNull(
                list.label,
                projects.firstOrNull { it.id == task.project }?.name,
                date?.format(searchDate),
            )
            else -> listOf(list.label)
        }
        return parts.joinToString(" · ")
    }

    Column(Modifier.fillMaxSize().background(MaterialTheme.colorScheme.background).statusBarsPadding()) {
        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).clickable(onClick = onClose), contentAlignment = Alignment.Center) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Close search", tint = MaterialTheme.colorScheme.primary)
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                placeholder = { Text("Search tasks") },
                modifier = Modifier.weight(1f).padding(end = 12.dp).focusRequester(focus),
                textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = TaskFont, fontSize = TaskFontSize),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
            )
        }
        HorizontalDivider()
        when {
            needle.isEmpty() -> Unit
            hits.isEmpty() -> Text(
                text = "No tasks match",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            else -> Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                hits.forEach { hit ->
                    SearchLine(hit.task, small = whereIs(hit.task), indent = false) { onOpen(hit.task) }
                    hit.subtasks.forEach { sub ->
                        SearchLine(sub, small = null, indent = true) { onOpen(sub) }
                    }
                    HorizontalDivider()
                }
            }
        }
    }
}

/** One line of the results: the wording, with where it lives in small print under it. */
@Composable
private fun SearchLine(task: Task, small: String?, indent: Boolean, onClick: () -> Unit) {
    Column(
        Modifier.fillMaxWidth().clickable(onClick = onClick)
            .padding(start = if (indent) 40.dp else 16.dp, end = 16.dp, top = 8.dp, bottom = 8.dp)
    ) {
        Text(
            text = task.title,
            style = MaterialTheme.typography.bodyLarge,
            fontFamily = TaskFont,
            fontSize = TaskFontSize,
            color = MaterialTheme.colorScheme.onSurface,
        )
        if (small != null) {
            Text(
                text = small,
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
