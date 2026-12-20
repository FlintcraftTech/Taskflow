package tech.flintcraft.taskflowbasic

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Surface
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.IntOffset
import kotlin.math.roundToInt
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.Spacer
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowLeft
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.rememberDrawerState
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.google.firebase.auth.FirebaseAuth
import com.google.firebase.auth.FirebaseUser
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.temporal.TemporalAdjusters

/**
 * One page of the left-to-right run the user swipes along:
 * History · this week's earlier days · Yesterday · Today · Tomorrow · Soon · Later.
 */
private sealed interface Page {
    val title: String

    /** Everything from before this week, in one scrolling list with a heading for each day. */
    data object History : Page {
        override val title: String get() = "History"
    }

    /** A past day, showing what was on it: done and not done. */
    data class Past(val day: String, override val title: String) : Page

    /** One of the four lists. */
    data class Slot(val list: TaskList) : Page {
        override val title: String get() = list.label
    }
}

private val pastDayFormat = DateTimeFormatter.ofPattern("EEE d MMM")
private val weekFormat = DateTimeFormatter.ofPattern("d MMM")
private val soonDayFormat = DateTimeFormatter.ofPattern("EEEE d MMM")

@Composable
fun TaskScreen(user: FirebaseUser) {
    val store = remember(user.uid) { TaskStore(user.uid) }

    // When the day starts, from Settings (3am unless changed).
    var dayStart by remember { mutableStateOf(dayStartMinutes) }
    DisposableEffect(store) {
        val registration = store.listenDayStart {
            dayStartMinutes = it
            dayStart = it
        }
        onDispose { registration.remove() }
    }

    // Whether past days also show what was not done on them, from Settings (off unless turned on).
    var showNotDone by remember { mutableStateOf(false) }
    DisposableEffect(store) {
        val registration = store.listenShowNotDone { showNotDone = it }
        onDispose { registration.remove() }
    }

    // Checked every half minute, so the day turns over even while the app stays open, and checked
    // again the moment the "Day starts at" setting changes.
    var today by remember { mutableStateOf(currentDay()) }
    LaunchedEffect(dayStart) {
        while (true) {
            today = currentDay()
            delay(30_000)
        }
    }
    val todayKey = today.toString()
    val yesterdayKey = today.minusDays(1).toString()

    // The day the week starts on, from Settings (Monday unless changed).
    var weekStartDay by remember { mutableStateOf(DayOfWeek.MONDAY) }
    DisposableEffect(store) {
        val registration = store.listenWeekStart { weekStartDay = it }
        onDispose { registration.remove() }
    }

    // The pages left of Today cover the earlier days of this week. Yesterday always has a page,
    // even on the week's first day.
    val weekBegan = today.with(TemporalAdjusters.previousOrSame(weekStartDay))
    val weekStart = minOf(weekBegan, today.minusDays(1))
    val weekStartKey = weekStart.toString()

    // Only what those pages and the four lists need is loaded: everything not yet done, and what was
    // completed since the week began. Older weeks are fetched one at a time, when History shows them.
    var tasks by remember { mutableStateOf(emptyList<Task>()) }
    DisposableEffect(store, weekStartKey) {
        val registration = store.listenCurrent(weekStartKey) { tasks = it }
        onDispose { registration.remove() }
    }

    // What a past day shows: what was completed on it and, if Settings says so, what was not done.
    // A subtask is on a past day only if it was ticked on it: left undone, it is covered by its parent.
    fun tasksOn(day: String, from: List<Task> = tasks) = from.filter {
        if (showNotDone && it.parent == null) it.onDay(day, todayKey) else it.done && it.doneDay == day
    }

    // With unfinished tasks hidden, the first day that counts is the first one something was completed on.
    val firstDay = tasks.mapNotNull { if (showNotDone && it.parent == null) it.startDay else it.doneDay.takeIf { _ -> it.done } }
        .filter { it < todayKey }.minOrNull() ?: yesterdayKey
    // One page for each earlier day of this week, back to the first day with a task on it.
    val pastDays = generateSequence(maxOf(weekStart, LocalDate.parse(firstDay))) { it.plusDays(1) }
        .takeWhile { it < today }.map { it.toString() }.toList()

    // Everything before this week is on the History page, one week at a time. It is there once
    // anything is that old: the earliest day something was completed on, or was left not done.
    var earliestDone by remember { mutableStateOf<String?>(null) }
    DisposableEffect(store) {
        val registration = store.listenEarliestDoneDay { earliestDone = it }
        onDispose { registration.remove() }
    }
    val earliestDay = listOfNotNull(
        earliestDone,
        if (showNotDone) tasks.filter { it.parent == null }.mapNotNull { it.startDay }.minOrNull() else null,
    ).minOrNull()
    val hasHistory = earliestDay != null && earliestDay < weekStartKey

    // The week History is showing: 1 is last week, 2 the week before, and so on.
    var weeksBack by remember { mutableStateOf(1) }
    val historyFrom = weekBegan.minusWeeks(weeksBack.toLong())
    val historyTo = minOf(historyFrom.plusDays(6), weekStart.minusDays(1))
    // Set further down, once the pages exist: a week is only fetched while History is on screen.
    var viewingHistory by remember { mutableStateOf(false) }
    var historyTasks by remember { mutableStateOf(emptyList<Task>()) }
    // The week [historyTasks] holds, so the page can say it is still loading another one.
    var historyLoaded by remember { mutableStateOf<String?>(null) }
    val historyKey = "$historyFrom $showNotDone"
    DisposableEffect(store, viewingHistory, historyKey) {
        if (!viewingHistory) return@DisposableEffect onDispose {}
        // A task not done that week may have been completed in any week after it, so with
        // unfinished tasks shown, everything completed from that week onwards is needed.
        val registration = store.listenDone(historyFrom.toString(), historyTo.toString().takeIf { !showNotDone }) {
            historyTasks = it
            historyLoaded = historyKey
        }
        onDispose { registration.remove() }
    }

    fun dayTitle(day: String) = runCatching { LocalDate.parse(day).format(pastDayFormat) }.getOrDefault(day)
    val historyPool = (historyTasks + tasks).distinctBy { it.id }
    // The week's days, newest first, leaving out days with nothing to show.
    val historyDays = generateSequence(historyTo) { it.minusDays(1) }.takeWhile { it >= historyFrom }
        .map { Triple(it.toString(), dayTitle(it.toString()), tasksOn(it.toString(), historyPool)) }
        .filter { it.third.isNotEmpty() }.toList()
    val historyTitle = "${historyFrom.format(weekFormat)} to ${historyTo.format(weekFormat)}"
        .let { if (weeksBack == 1) "Last week, $it" else it }

    val pages: List<Page> = listOfNotNull(Page.History.takeIf { hasHistory }) +
        pastDays.map { day -> Page.Past(day, if (day == yesterdayKey) "Yesterday" else dayTitle(day)) } +
        TaskList.entries.map { Page.Slot(it) }
    val todayIndex = pages.indexOfFirst { it is Page.Slot }

    // Subtasks, gathered under the id of the task each sits under.
    val subtasks = tasks.filter { it.parent != null }.groupBy { it.parent!! }
    // The subtasks shown under a task: those still to do and those ticked today. One ticked on an
    // earlier day is on that day's page instead, like any other completed task.
    fun subtasksOf(task: Task) = subtasks[task.id].orEmpty().filter { !it.inHistory(todayKey) }
    // The ticked subtasks of a finished task, shown indented under it where it was finished. Looked
    // for among everything loaded, including the week History is showing.
    fun doneSubtasksOf(task: Task) = (tasks + historyTasks).distinctBy { it.id }.filter { it.parent == task.id && it.done }
    // For a subtask shown away from its parent (on a past day, or in Completed): the parent's wording.
    val titles = historyPool.associate { it.id to it.title }
    fun parentTitle(task: Task): String? = task.parent?.let { titles[it] }

    // Ticks or unticks a task. Ticking the last subtask still to do ticks its task too, on the
    // same day; unticking a subtask of a ticked task unticks the task, so the subtask has a row again.
    fun tick(task: Task, done: Boolean, day: String = todayKey) {
        store.setDone(task, done, day)
        val parent = historyPool.firstOrNull { it.id == task.parent } ?: return
        // A parent with an end day is only the record of past days; its work carried on elsewhere.
        if (parent.endDay != null) return
        if (done) {
            val others = historyPool.filter { it.parent == parent.id && it.id != task.id }
            if (!parent.done && others.all { it.done }) store.setDone(parent, true, day)
        } else if (parent.done) {
            store.setDone(parent, false)
        }
    }

    // The user's projects, in their order. Only the Later page shows them.
    var projects by remember { mutableStateOf(emptyList<Project>()) }
    DisposableEffect(store) {
        val registration = store.listenProjects { projects = it }
        onDispose { registration.remove() }
    }
    val projectIds = projects.map { it.id }.toSet()

    var adding by remember { mutableStateOf<TaskList?>(null) }
    // The project a new task is being added to, when the + on a project's heading was pressed.
    var addingTo by remember { mutableStateOf<Project?>(null) }
    // The day a new task is being added to, when the + on a day's heading in Soon was pressed.
    var addingDay by remember { mutableStateOf<String?>(null) }
    var newProject by remember { mutableStateOf(false) }
    var editingProject by remember { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<String?>(null) }
    // The subtask that was tapped to open the edit box, if it was opened that way.
    var editingFocus by remember { mutableStateOf<String?>(null) }
    // Whether the search view is open over the lists.
    var searching by remember { mutableStateOf(false) }
    // The task being dragged right now, if any.
    var held by remember { mutableStateOf<HeldTask?>(null) }
    // Where the middle of each task's row sits on the screen, top to bottom.
    val middles = remember { mutableStateMapOf<String, Float>() }
    // The sidebar, opened from the menu key in the top-left corner.
    val drawerState = rememberDrawerState(DrawerValue.Closed)

    var showSettings by remember { mutableStateOf(false) }
    if (showSettings) {
        SettingsScreen(
            dayStart = dayStart,
            onDayStart = { store.setDayStart(it) },
            showNotDone = showNotDone,
            onShowNotDone = { store.setShowNotDone(it) },
            weekStart = weekStartDay,
            onWeekStart = { store.setWeekStart(it) },
            onBack = { showSettings = false },
        )
        return
    }
    fun openIn(list: TaskList) =
        tasks.filter { it.parent == null && !it.done && it.endDay == null && it.shownIn(todayKey) == list }
    // The rows of a list, top to bottom. Once there are projects, Later is split into a section
    // for each, in the user's order, then Unsorted for tasks with no project. Each section starts
    // with a heading row, which is not a task.
    // Soon is split into a section for each of its five days, then "No day" for tasks with none.
    // On Later, tasks with a day come first in their section, soonest first.
    fun rowsIn(list: TaskList): List<Task> {
        val open = openIn(list)
        if (list == TaskList.SOON) {
            return soonDays(today).flatMap { date ->
                val day = date.toString()
                listOf(dayHeadingRow(day, date.format(soonDayFormat))) + open.filter { it.day == day }
            } + dayHeadingRow(null, "No day") + open.filter { it.day == null }
        }
        if (list != TaskList.LATER) return open
        val dated = open.sortedWith(compareBy<Task> { it.day == null }.thenBy { it.day ?: "" })
        if (projects.isEmpty()) return dated
        return projects.flatMap { project -> listOf(headingRow(project)) + dated.filter { it.project == project.id } } +
            headingRow(null) + dated.filter { it.project !in projectIds }
    }
    // The day of the section a task lands in when dropped under [above] on Soon.
    fun dayUnder(above: Task?): String? = when {
        above == null -> soonDays(today).first().toString()
        above.isDayHeading -> above.headingDay
        else -> above.day
    }
    // The project of the section a task lands in when dropped under [above] on Later.
    fun sectionUnder(above: Task?): String? = when {
        above == null -> projects.firstOrNull()?.id
        above.isHeading -> above.headingProject
        else -> above.project?.takeIf { it in projectIds }
    }
    // The tasks with a row of their own on one of the four lists: their subtasks show under them.
    val openIds = tasks.filter { it.parent == null && !it.done && it.endDay == null }.map { it.id }.toSet()
    // How many of these rows sit above the finger: the place a dropped task goes in at.
    fun landingIndex(rows: List<Task>, fingerY: Float?): Int =
        if (fingerY == null) rows.size else rows.count { (middles[it.id] ?: Float.MAX_VALUE) < fingerY }

    // Rebuilt, opening on Today again, whenever the set of past days changes (in practice at 3am).
    key(pastDays, hasHistory) {
        val pagerState = rememberPagerState(initialPage = todayIndex) { pages.size }
        val scope = rememberCoroutineScope()
        val page = pages[pagerState.currentPage.coerceIn(0, pages.lastIndex)]
        val onHistory = page is Page.History
        LaunchedEffect(onHistory) { viewingHistory = onHistory }
        fun goTo(index: Int) = scope.launch { pagerState.animateScrollToPage(index) }

        // Back returns to Today from any other page; from Today it leaves the app.
        BackHandler(enabled = pagerState.currentPage != todayIndex) { goTo(todayIndex) }
        // With the sidebar open, Back closes it first.
        BackHandler(enabled = drawerState.isOpen) { scope.launch { drawerState.close() } }

        ModalNavigationDrawer(
            drawerState = drawerState,
            // Only the menu key opens it, so a sideways swipe still turns the page. Once open, it
            // can be swiped or tapped away.
            gesturesEnabled = drawerState.isOpen,
            drawerContent = {
                Sidebar(
                    user = user,
                    // The sidebar slides shut first, so it is closed when Settings is left again.
                    onSettings = {
                        scope.launch {
                            drawerState.close()
                            showSettings = true
                        }
                    },
                )
            },
        ) {
        Scaffold(
            topBar = {
                if (!searching) Header(
                    onMenu = { scope.launch { drawerState.open() } },
                    onSearch = { searching = true },
                    title = page.title,
                    hasPrevious = pagerState.currentPage > 0,
                    hasNext = pagerState.currentPage < pages.lastIndex,
                    onPrevious = { goTo(pagerState.currentPage - 1) },
                    onNext = { goTo(pagerState.currentPage + 1) },
                )
            },
            floatingActionButton = {
                if (page is Page.Slot && !searching) {
                    FloatingActionButton(onClick = { addingTo = null; addingDay = null; adding = page.list }) {
                        Text("+", style = MaterialTheme.typography.headlineMedium)
                    }
                }
            },
        ) { padding ->
          var areaOrigin by remember { mutableStateOf(Offset.Zero) }
          var areaWidth by remember { mutableStateOf(0) }
          val edge = with(LocalDensity.current) { 56.dp.toPx() }

          // While a task is held near the left or right edge, the page turns under it, and turns
          // again if it is kept there. It never turns onto a past day: only done tasks live there.
          val holding = held != null
          LaunchedEffect(holding) {
              while (holding) {
                  delay(50)
                  val x = (held ?: break).finger.x - areaOrigin.x
                  val target = when {
                      x < edge -> pagerState.currentPage - 1
                      x > areaWidth - edge -> pagerState.currentPage + 1
                      else -> null
                  }
                  if (target != null && target in todayIndex..pages.lastIndex) {
                      pagerState.animateScrollToPage(target)
                      // A pause on each page, long enough to let go there before it turns again.
                      delay(900)
                  }
              }
          }

          Box(
              Modifier.padding(padding).fillMaxSize().onGloballyPositioned {
                  areaOrigin = it.positionInWindow()
                  areaWidth = it.size.width
              }
          ) {
            HorizontalPager(
                state = pagerState,
                // Pages up to three away stay alive, so a task carried from Today to Later (or
                // back) keeps hold of the finger the whole way.
                beyondViewportPageCount = 3,
                modifier = Modifier.fillMaxSize(),
            ) { index ->
                when (val shown = pages[index]) {
                    is Page.History -> HistoryPage(
                        title = historyTitle,
                        days = historyDays,
                        loading = historyLoaded != historyKey,
                        showNotDone = showNotDone,
                        // There is an earlier week while anything is older than the one shown.
                        onEarlier = if (earliestDay != null && earliestDay < historyFrom.toString()) {
                            { weeksBack += 1 }
                        } else null,
                        onLater = if (weeksBack > 1) {
                            { weeksBack -= 1 }
                        } else null,
                        parentTitle = ::parentTitle,
                        doneSubtasksOf = ::doneSubtasksOf,
                        // Ticked here, a task counts as done on that day and leaves the days after.
                        onTick = { task, day, done -> tick(task, done, day) },
                    )
                    is Page.Past -> PastDayPage(
                        tasks = tasksOn(shown.day),
                        day = shown.day,
                        showNotDone = showNotDone,
                        isYesterday = shown.day == yesterdayKey,
                        parentTitle = ::parentTitle,
                        doneSubtasksOf = ::doneSubtasksOf,
                        // Ticked here, a task counts as done on this day and leaves the days after.
                        onTick = { task, done -> tick(task, done, shown.day) },
                    )
                    is Page.Slot -> SlotPage(
                        list = shown.list,
                        open = rowsIn(shown.list),
                        middles = middles,
                        // Only the page a task has been carried onto shows where it would land.
                        insertAt = held?.takeIf { it.originPage != index && pagerState.currentPage == index }
                            ?.let { landingIndex(rowsIn(shown.list), it.finger.y) },
                        heading = { row ->
                            if (row.isDayHeading) {
                                // A day's heading on Soon: its + adds a task straight onto that day.
                                ProjectHeading(
                                    name = row.title,
                                    onClick = null,
                                    onAdd = { addingTo = null; addingDay = row.headingDay; adding = TaskList.SOON },
                                )
                            } else {
                                val project = projects.firstOrNull { it.id == row.headingProject }
                                ProjectHeading(
                                    name = row.title,
                                    onClick = project?.let { { editingProject = it.id } },
                                    onAdd = project?.let { { addingDay = null; addingTo = it; adding = TaskList.LATER } },
                                )
                            }
                        },
                        // On Later, a task with a day has the day in small print above it.
                        note = { task -> task.day?.takeIf { shown.list == TaskList.LATER }?.let(::dayTitle) },
                        footer = {
                            if (shown.list == TaskList.LATER) {
                                TextButton(onClick = { newProject = true }, modifier = Modifier.padding(horizontal = 4.dp)) {
                                    Text("New project")
                                }
                            }
                        },
                        // Everything ticked today, from any list, gathers in one tray on Today.
                        // A subtask ticked today stays under its parent while the parent is still to do.
                        completed = if (shown.list == TaskList.TODAY) {
                            tasks.filter { it.done && !it.inHistory(todayKey) && it.parent !in openIds }
                        } else emptyList(),
                        subtasksOf = ::subtasksOf,
                        doneSubtasksOf = ::doneSubtasksOf,
                        parentTitle = ::parentTitle,
                        onTick = { task, done -> tick(task, done) },
                        // Tapping a subtask opens its parent's box, with the cursor on the subtask's line.
                        onClick = {
                            val under = it.parent?.takeIf { parent -> parent in openIds }
                            editing = under ?: it.id
                            editingFocus = it.id.takeIf { under != null }
                        },
                        rearranging = held == null || pagerState.currentPage == index,
                        onPickUp = { task, finger, grip, width ->
                            held = HeldTask(task, index, finger, grip, width)
                        },
                        onDrag = { amount -> held = held?.let { it.copy(finger = it.finger + amount) } },
                        onDrop = { task, above, below, moved ->
                            // Let go on another list: the task moves there. Let go on its own
                            // list: it stays where it was put down.
                            val landed = pages.getOrNull(pagerState.targetPage)
                            if (landed is Page.Slot && landed.list != shown.list) {
                                // It lands between the two rows the finger was between.
                                val rows = rowsIn(landed.list)
                                val at = landingIndex(rows, held?.finger?.y)
                                val over = rows.getOrNull(at - 1)
                                // Dropped on Later, it joins the project whose section it lands in.
                                val project = if (landed.list == TaskList.LATER && projects.isNotEmpty()) sectionUnder(over) else task.project
                                if (landed.list == TaskList.SOON) {
                                    // Dropped on Soon, it gets the day whose section it lands in.
                                    store.move(
                                        task, landed.list, over, rows.getOrNull(at), subtasks[task.id].orEmpty(),
                                        project = project, day = dayUnder(over),
                                    )
                                } else {
                                    store.move(task, landed.list, over, rows.getOrNull(at), subtasks[task.id].orEmpty(), project = project)
                                }
                            } else if (moved) {
                                if (shown.list == TaskList.LATER && projects.isNotEmpty()) {
                                    store.place(task, sectionUnder(above), above, below)
                                } else if (shown.list == TaskList.SOON) {
                                    store.placeOnDay(task, dayUnder(above), above, below)
                                } else store.reorder(task, above, below)
                            }
                            held = null
                        },
                        onCancel = { held = null },
                    )
                }
            }

            // The held task, drawn under the finger above every page.
            held?.let { h ->
                Surface(
                    shadowElevation = 8.dp,
                    tonalElevation = 3.dp,
                    shape = MaterialTheme.shapes.small,
                    modifier = Modifier
                        .offset {
                            IntOffset(
                                (h.finger.x - h.grip.x - areaOrigin.x).roundToInt(),
                                (h.finger.y - h.grip.y - areaOrigin.y).roundToInt(),
                            )
                        }
                        .width(with(LocalDensity.current) { h.rowWidth.toDp() }),
                ) {
                    Column {
                        TaskRow(h.task, completed = false, onTick = {}, onClick = null)
                        subtasksOf(h.task).forEach { sub ->
                            TaskRow(sub, completed = sub.done, onTick = {}, onClick = null, indent = true)
                        }
                    }
                }
            }

            if (searching) {
                SearchScreen(
                    tasks = tasks,
                    projects = projects,
                    today = today,
                    // Same as tapping a task in a list: a subtask opens its parent's box on its line.
                    onOpen = {
                        val under = it.parent?.takeIf { parent -> parent in openIds }
                        editing = under ?: it.id
                        editingFocus = it.id.takeIf { under != null }
                    },
                    onClose = { searching = false },
                )
            }
          }
        }
        }
    }

    adding?.let { list ->
        val into = addingTo
        val onDay = addingDay
        if (onDay != null) {
            AddDialog(
                heading = "New task for ${runCatching { LocalDate.parse(onDay).format(soonDayFormat) }.getOrDefault(onDay)}",
                onAdd = { store.add(it, list, day = onDay) },
                onClose = { adding = null },
            )
        } else {
            AddDialog(
                heading = "New task for ${into?.name ?: list.label}",
                onAdd = { store.add(it, list, project = into?.id) },
                onClose = { adding = null },
            )
        }
    }
    if (newProject) {
        AddDialog(heading = "New project", onAdd = { store.addProject(it) }, onClose = { newProject = false })
    }
    projects.firstOrNull { it.id == editingProject }?.let { project ->
        val at = projects.indexOf(project)
        key(project.id) {
            ProjectDialog(
                project = project,
                onRename = { store.renameProject(project, it) },
                onUp = projects.getOrNull(at - 1)?.let { other -> { store.swapProjects(project, other) } },
                onDown = projects.getOrNull(at + 1)?.let { other -> { store.swapProjects(project, other) } },
                onDelete = { store.deleteProject(project, tasks.filter { it.project == project.id }) },
                onClose = { editingProject = null },
            )
        }
    }
    tasks.firstOrNull { it.id == editing }?.let { task ->
        key(task.id) {
            EditDialog(
                task = task,
                subtasks = subtasksOf(task),
                // Only a task still to do, with a row of its own, can be given subtasks.
                canHaveSubtasks = task.id in openIds,
                focusId = editingFocus,
                today = todayKey,
                weekStart = weekStartDay,
                // Only a task still to do, with a row of its own, can be given a day.
                onDay = if (task.id in openIds) {
                    { day -> store.setDay(task, day, subtasks[task.id].orEmpty()) }
                } else null,
                onSave = { title, done, lines, removed ->
                    if (title != task.title) store.rename(task, title)
                    store.saveSubtasks(task, subtasksOf(task), lines, removed)
                    if (done != task.done) store.setDone(task, done)
                },
                onDelete = { store.delete(task, subtasks[task.id].orEmpty()) },
                onClose = { editing = null },
            )
        }
    }
}

/** The panel that slides in from the left: who is signed in, Settings, and the way to sign out. */
@Composable
private fun Sidebar(user: FirebaseUser, onSettings: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    ModalDrawerSheet(modifier = Modifier.width(300.dp)) {
        Text(
            text = "Taskflow",
            style = MaterialTheme.typography.headlineSmall,
            fontFamily = TitleFont,
            modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 24.dp),
        )
        user.email?.let {
            Text(
                text = it,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 28.dp, end = 28.dp, top = 4.dp),
            )
        }
        HorizontalDivider(Modifier.padding(vertical = 16.dp))
        NavigationDrawerItem(
            label = { Text("Settings") },
            selected = false,
            onClick = onSettings,
            modifier = Modifier.padding(horizontal = 12.dp),
        )
        NavigationDrawerItem(
            label = { Text("Sign out") },
            selected = false,
            onClick = {
                FirebaseAuth.getInstance().signOut()
                scope.launch {
                    runCatching {
                        CredentialManager.create(context).clearCredentialState(ClearCredentialStateRequest())
                    }
                }
            },
            modifier = Modifier.padding(horizontal = 12.dp),
        )
    }
}

/** The page name in the middle with an arrow each side, and the menu key in the top-left corner. */
@Composable
private fun Header(
    onMenu: () -> Unit,
    onSearch: () -> Unit,
    title: String,
    hasPrevious: Boolean,
    hasNext: Boolean,
    onPrevious: () -> Unit,
    onNext: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.size(48.dp).clickable(onClick = onMenu), contentAlignment = Alignment.Center) {
            Text("☰", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
        }
        Row(
            modifier = Modifier.weight(1f),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Chevron(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Previous page", hasPrevious, onPrevious)
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
            Chevron(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Next page", hasNext, onNext)
        }
        // The magnifier opens search; it also balances the menu key so the title stays centred.
        Box(Modifier.size(48.dp).clickable(onClick = onSearch), contentAlignment = Alignment.Center) {
            SearchIcon()
        }
    }
}

@Composable
private fun Chevron(icon: ImageVector, description: String, visible: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier.size(48.dp).then(if (visible) Modifier.clickable(onClick = onClick) else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        if (visible) Icon(icon, contentDescription = description, tint = MaterialTheme.colorScheme.primary)
    }
}

/** One of the four lists: its open tasks, and on Today the tray of everything completed today. */
@Composable
private fun SlotPage(
    list: TaskList,
    open: List<Task>,
    completed: List<Task>,
    subtasksOf: (Task) -> List<Task>,
    doneSubtasksOf: (Task) -> List<Task>,
    parentTitle: (Task) -> String?,
    onTick: (Task, Boolean) -> Unit,
    onClick: (Task) -> Unit,
    rearranging: Boolean,
    middles: MutableMap<String, Float>,
    insertAt: Int?,
    onPickUp: (Task, Offset, Offset, Int) -> Unit,
    onDrag: (Offset) -> Unit,
    onDrop: (Task, Task?, Task?, Boolean) -> Unit,
    onCancel: () -> Unit,
    // Draws a project's heading row, on Later.
    heading: @Composable (Task) -> Unit = {},
    // Drawn under the tasks: on Later, the way to add a project.
    footer: @Composable () -> Unit = {},
    // Small print shown above a task's wording, if any: on Later, its day.
    note: (Task) -> String? = { null },
) {
    // Later is never just a message, because the way to add a project sits on it.
    if (open.isEmpty() && completed.isEmpty() && list != TaskList.LATER) {
        Quiet(
            when (list) {
                TaskList.TODAY -> "Nothing on today."
                TaskList.TOMORROW -> "Nothing lined up for tomorrow."
                TaskList.SOON -> "Nothing parked for soon."
                TaskList.LATER -> "Nothing parked for later."
            }
        )
        return
    }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (open.isEmpty() && completed.isEmpty()) {
            Text(
                text = "Nothing parked for later.",
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        DraggableTasks(open, rearranging, middles, insertAt, onPickUp, onDrag, onDrop, onCancel, fixed = { it.isHeading }) { task ->
            if (task.isHeading) {
                heading(task)
            } else {
                TaskRow(task, completed = false, onTick = { onTick(task, it) }, onClick = { onClick(task) }, under = note(task))
                // Its subtasks sit under it, set in from the left, and are carried along when it is dragged.
                subtasksOf(task).forEach { sub ->
                    key(sub.id) {
                        TaskRow(sub, completed = sub.done, onTick = { onTick(sub, it) }, onClick = { onClick(sub) }, indent = true)
                    }
                }
            }
            HorizontalDivider()
        }
        footer()
        if (completed.isNotEmpty()) {
            Text(
                text = "Completed",
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            )
            // A finished task shows once with its ticked subtasks under it; they have no row of their own.
            val trayIds = completed.map { it.id }.toSet()
            completed.filter { it.parent !in trayIds }.forEach { task ->
                key("done-${task.id}") {
                    TaskRow(task, completed = true, onTick = { onTick(task, it) }, onClick = { onClick(task) }, under = parentTitle(task))
                    if (task.id in trayIds) {
                        doneSubtasksOf(task).forEach { sub ->
                            key("done-${sub.id}") {
                                TaskRow(sub, completed = true, onTick = { onTick(sub, it) }, onClick = { onClick(sub) }, indent = true)
                            }
                        }
                    }
                    HorizontalDivider()
                }
            }
        }
        // Room so the last row is never hidden under the + button.
        Box(Modifier.size(88.dp))
    }
}

/**
 * Everything that was on one past day: what was left undone on top, what was completed below.
 * Ticking a task here marks it done on this day; unticking puts it back as not done.
 */
@Composable
private fun PastDayPage(
    tasks: List<Task>,
    day: String,
    showNotDone: Boolean,
    isYesterday: Boolean,
    parentTitle: (Task) -> String?,
    doneSubtasksOf: (Task) -> List<Task>,
    onTick: (Task, Boolean) -> Unit,
) {
    if (tasks.isEmpty()) {
        Quiet(
            when {
                !showNotDone -> if (isYesterday) "Nothing was completed yesterday." else "Nothing was completed on this day."
                isYesterday -> "Nothing was on yesterday."
                else -> "Nothing was on this day."
            }
        )
        return
    }
    val (completed, notDone) = tasks.partition { it.done && it.doneDay == day }
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        if (notDone.isNotEmpty()) TrayLabel("Not done")
        notDone.forEach { task ->
            key(task.id) {
                TaskRow(task, completed = false, onTick = { onTick(task, true) }, onClick = null)
                HorizontalDivider()
            }
        }
        if (completed.isNotEmpty()) TrayLabel("Completed")
        // A task finished on this day shows once with its ticked subtasks under it; they have no row of their own.
        val finishedIds = completed.map { it.id }.toSet()
        completed.filter { it.parent !in finishedIds }.forEach { task ->
            key(task.id) {
                TaskRow(task, completed = true, onTick = { onTick(task, false) }, onClick = null, under = parentTitle(task))
                if (task.id in finishedIds) {
                    doneSubtasksOf(task).forEach { sub ->
                        key(sub.id) {
                            TaskRow(sub, completed = true, onTick = { onTick(sub, false) }, onClick = null, indent = true)
                        }
                    }
                }
                HorizontalDivider()
            }
        }
    }
}

/**
 * One week from before this one: its days newest first, each a heading and then what was on it.
 * The two keys at the top step to the week before or after; one is missing when there is no such week.
 */
@Composable
private fun HistoryPage(
    title: String,
    days: List<Triple<String, String, List<Task>>>,
    loading: Boolean,
    showNotDone: Boolean,
    onEarlier: (() -> Unit)?,
    onLater: (() -> Unit)?,
    parentTitle: (Task) -> String?,
    doneSubtasksOf: (Task) -> List<Task>,
    onTick: (Task, String, Boolean) -> Unit,
) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, top = 12.dp),
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            ArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowLeft, "Earlier week", onEarlier != null) { onEarlier?.invoke() }
            ArrowButton(Icons.AutoMirrored.Filled.KeyboardArrowRight, "Later week", onLater != null) { onLater?.invoke() }
        }
        HorizontalDivider()
        if (loading || days.isEmpty()) {
            Text(
                text = when {
                    loading -> "Loading this week."
                    showNotDone -> "Nothing was on this week."
                    else -> "Nothing was completed this week."
                },
                style = MaterialTheme.typography.bodyLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
            return@Column
        }
        days.forEach { (day, title, onIt) ->
            key(day) {
                TrayLabel(title)
                // Within a day, what was not done comes first, as on a past day's own page.
                // A task finished that day shows once with its ticked subtasks under it; they have no row of their own.
                val finishedIds = onIt.filter { it.done && it.doneDay == day }.map { it.id }.toSet()
                onIt.filter { it.parent !in finishedIds }.sortedBy { it.done && it.doneDay == day }.forEach { task ->
                    val completed = task.done && task.doneDay == day
                    key(task.id) {
                        TaskRow(
                            task, completed = completed, onTick = { onTick(task, day, !completed) }, onClick = null,
                            under = parentTitle(task),
                        )
                        if (task.id in finishedIds) {
                            doneSubtasksOf(task).forEach { sub ->
                                key(sub.id) {
                                    TaskRow(sub, completed = true, onTick = { onTick(sub, day, false) }, onClick = null, indent = true)
                                }
                            }
                        }
                        HorizontalDivider()
                    }
                }
            }
        }
    }
}

@Composable
private fun TrayLabel(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.labelLarge,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
    )
}

@Composable
private fun TaskRow(
    task: Task,
    completed: Boolean,
    onTick: (Boolean) -> Unit,
    onClick: (() -> Unit)?,
    // A subtask under its parent is set in from the left.
    indent: Boolean = false,
    // A subtask shown away from its parent has the parent's wording in small print above it.
    under: String? = null,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(start = if (indent) 40.dp else 4.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked = completed, onCheckedChange = onTick)
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            if (under != null) {
                Text(
                    text = under,
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Text(
                text = task.title,
                style = MaterialTheme.typography.bodyLarge,
                fontFamily = TaskFont,
                fontSize = TaskFontSize,
                textDecoration = if (completed) TextDecoration.LineThrough else null,
                color = if (completed) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.onSurface,
            )
        }
    }
}

/**
 * The heading of a project's section on Later. Tapping the name opens the project; the + adds a
 * task straight into it. The Unsorted heading has neither.
 */
@Composable
private fun ProjectHeading(name: String, onClick: (() -> Unit)?, onAdd: (() -> Unit)?) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(start = 16.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = name,
            style = MaterialTheme.typography.titleMedium,
            color = if (onClick != null) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.weight(1f)
                .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
                .padding(vertical = 14.dp),
        )
        if (onAdd != null) {
            Box(Modifier.size(48.dp).clickable(onClick = onAdd), contentAlignment = Alignment.Center) {
                Text("+", style = MaterialTheme.typography.headlineSmall, color = MaterialTheme.colorScheme.primary)
            }
        }
    }
}

/** An arrow button in the primary colour; when it cannot be used it is faded and does nothing. */
@Composable
private fun ArrowButton(icon: ImageVector, description: String, enabled: Boolean, onClick: () -> Unit) {
    IconButton(onClick = onClick, enabled = enabled) {
        Icon(
            icon,
            contentDescription = description,
            tint = MaterialTheme.colorScheme.primary.copy(alpha = if (enabled) 1f else 0.38f),
        )
    }
}

/** A project's own box: rename it, move it up or down among the projects, or delete it. */
@Composable
private fun ProjectDialog(
    project: Project,
    onRename: (String) -> Unit,
    onUp: (() -> Unit)?,
    onDown: (() -> Unit)?,
    onDelete: () -> Unit,
    onClose: () -> Unit,
) {
    var text by remember { mutableStateOf(project.name) }
    fun save() {
        val name = text.trim()
        if (name.isNotEmpty() && name != project.name) onRename(name)
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClick = onClose)
                Text("Project")
            }
        },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { save() }),
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    ArrowButton(Icons.Filled.KeyboardArrowUp, "Move project up", onUp != null) { onUp?.invoke() }
                    ArrowButton(Icons.Filled.KeyboardArrowDown, "Move project down", onDown != null) { onDown?.invoke() }
                }
                // Its tasks are kept: they go to Unsorted.
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    TextButton(onClick = { onDelete(); onClose() }, modifier = Modifier.weight(1f)) {
                        Text("Delete project, keep its tasks")
                    }
                    SaveButton(description = "Save", onClick = { save() })
                }
            }
        },
        confirmButton = {},
    )
}

/** An empty page, stated as a plain fact rather than a prompt to do something. */
@Composable
private fun Quiet(message: String) {
    Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
        Text(
            text = message,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
            modifier = Modifier.padding(32.dp),
        )
    }
}

/** Opens with the keyboard up, for typing a new task or subtask. [heading] says where it will go. */
@Composable
private fun AddDialog(heading: String, onAdd: (String) -> Unit, onClose: () -> Unit) {
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    fun submit() {
        val title = text.trim()
        if (title.isNotEmpty()) onAdd(title)
        onClose()
    }
    AlertDialog(
        onDismissRequest = onClose,
        title = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                BackButton(onClick = onClose)
                Text(heading)
            }
        },
        text = {
            Column {
                OutlinedTextField(
                    value = text,
                    onValueChange = { text = it },
                    modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    textStyle = MaterialTheme.typography.bodyLarge.copy(fontFamily = TaskFont, fontSize = TaskFontSize),
                    keyboardOptions = KeyboardOptions(
                        capitalization = KeyboardCapitalization.Sentences,
                        imeAction = ImeAction.Done,
                    ),
                    keyboardActions = KeyboardActions(onDone = { submit() }),
                )
                Row(Modifier.fillMaxWidth()) {
                    Spacer(Modifier.weight(1f))
                    SaveButton(description = "Add task", onClick = { submit() })
                }
            }
        },
        confirmButton = {},
    )
}

