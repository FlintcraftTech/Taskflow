package tech.flintcraft.taskflowbasic

import com.google.firebase.firestore.CollectionReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Query
import com.google.firebase.firestore.SetOptions
import com.google.firebase.firestore.ktx.firestore
import com.google.firebase.ktx.Firebase
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId

/** The four lists, in the order their tabs appear. `key` is what is stored in Firestore. */
enum class TaskList(val key: String, val label: String) {
    TODAY("today", "Today"),
    TOMORROW("tomorrow", "Tomorrow"),
    SOON("soon", "Soon"),
    LATER("later", "Later"),
}

/**
 * One task, as stored at users/{uid}/tasks/{id}.
 *
 * Nothing is moved when the day turns over. Instead two dates are stored and the lists are worked
 * out from them each time they are shown:
 *  - [day]: the day the user plans to do it, if it has one. The task shows in the list that day
 *    falls in (see [listForDay]), so it comes closer by itself, and once the day has come it is
 *    the first day the task is on the Today page. Tasks in Soon and Later may have none.
 *  - [doneDay]: the day it was ticked. A task ticked on an earlier day shows in History.
 * This way the phone and the MCP server can never disagree about whether the day has turned over.
 */
data class Task(
    val id: String,
    val title: String,
    val list: String,
    val day: String?,
    val done: Boolean,
    val doneDay: String?,
    val createdAt: Long,
    /** Where the task sits in its list: lower is higher up. Dragging a task changes only this. */
    val order: Double,
    /**
     * Set when an unfinished task that had already sat on Today for a day or more is moved off
     * Today: the last day it was on. This entry then stays behind as the record of the days it
     * was not done, and a fresh task carries on in the other list.
     */
    val endDay: String? = null,
    /**
     * For a subtask, the id of the task it sits under. A subtask is a task like any other, with
     * its own tick and the day it was ticked, but it is shown under its parent and goes wherever
     * the parent goes. Only one level: a subtask has no subtasks of its own.
     */
    val parent: String? = null,
    /**
     * The id of the project this task belongs to, if any. It is kept wherever the task sits, but
     * only the Later page shows it, as the section the task is under.
     */
    val project: String? = null,
) {
    /** True for a stand-in row that is a project's heading on the Later page, not a real task. */
    val isHeading: Boolean get() = id.startsWith(HEADING)

    /** For a heading row: the id of its project, or null for the Unsorted heading. */
    val headingProject: String? get() = id.removePrefix(HEADING).ifEmpty { null }

    /** True for the heading of one day's section on the Soon page, or of its "No day" section. */
    val isDayHeading: Boolean get() = id.startsWith(DAY_HEADING)

    /** For a day's heading row: the day, or null for the "No day" heading. */
    val headingDay: String? get() = id.removePrefix(DAY_HEADING).ifEmpty { null }

    /**
     * The first day this task was on the Today page: its day, once that has come. A task ticked
     * from Soon or Later with no day has only the day it was ticked.
     */
    val startDay: String?
        get() = day ?: if (list == TaskList.TODAY.key || list == TaskList.TOMORROW.key) {
            Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault())
                .toLocalDateTime().minusMinutes(dayStartMinutes.toLong()).toLocalDate().toString()
        } else doneDay

    /**
     * True if this task was on the page for [date]. An unfinished task is on every day from its
     * first to [today]: that is how it carries over, with nothing copied. Ticking it on any of
     * those days ends the run there, so it leaves the days after.
     */
    fun onDay(date: String, today: String): Boolean {
        if (done && doneDay == date) return true
        val first = startDay ?: return false
        val last = endDay ?: (if (done) doneDay else null) ?: today
        return date in first..last
    }

    /**
     * The list this task shows in on [today]. With a day, that is the list the day falls in, so a
     * task moves from Later to Soon to Tomorrow to Today by itself. With none, it is the list it
     * was put in.
     */
    fun shownIn(today: String): TaskList =
        if (day != null) listForDay(day, today)
        else TaskList.entries.firstOrNull { it.key == list } ?: TaskList.TODAY

    /** True once the task was ticked on a day before [today]. */
    fun inHistory(today: String): Boolean = done && doneDay != null && doneDay < today
}

private const val HEADING = "heading:"
private const val DAY_HEADING = HEADING + "day:"

/** How many days Soon shows, starting from the day after tomorrow. */
const val SOON_DAYS = 5

/** The days Soon shows on [today]: the five after tomorrow. */
fun soonDays(today: LocalDate): List<LocalDate> = (2..SOON_DAYS + 1).map { today.plusDays(it.toLong()) }

/**
 * The list a task planned for [day] shows in on [today]: Today once the day has come, Tomorrow
 * the day before, Soon for the five days after tomorrow, and Later beyond that.
 */
fun listForDay(day: String, today: String): TaskList {
    if (day <= today) return TaskList.TODAY
    val from = runCatching { LocalDate.parse(today) }.getOrNull() ?: return TaskList.LATER
    return when {
        day == from.plusDays(1).toString() -> TaskList.TOMORROW
        day <= from.plusDays(SOON_DAYS + 1L).toString() -> TaskList.SOON
        else -> TaskList.LATER
    }
}

/** The row that stands for one day's heading on the Soon page; with no day, the "No day" heading. */
fun dayHeadingRow(day: String?, title: String) = Task(
    id = DAY_HEADING + (day ?: ""),
    title = title,
    list = TaskList.SOON.key,
    day = null,
    done = false,
    doneDay = null,
    createdAt = 0L,
    order = 0.0,
)

/**
 * One of the user's projects, as stored at users/{uid}/projects/{id}. A project is only a name;
 * [order] is where it sits among the others, lower is higher up.
 */
data class Project(val id: String, val name: String, val order: Double)

/** The row that stands for [project]'s heading on the Later page; with no project, the Unsorted heading. */
fun headingRow(project: Project?) = Task(
    id = HEADING + (project?.id ?: ""),
    title = project?.name ?: "Unsorted",
    list = TaskList.LATER.key,
    day = null,
    done = false,
    doneDay = null,
    createdAt = 0L,
    order = 0.0,
)

/**
 * One subtask line in the edit box. [key] tells the lines apart while they are being edited;
 * [id] is the saved subtask it stands for, or null for one typed in just now.
 */
data class SubtaskLine(val key: String, val id: String?, val text: String, val done: Boolean)

/** The day starts at 3am unless Settings says otherwise, to fit late shifts: at 2am it is still "yesterday". */
const val DEFAULT_DAY_START = 3 * 60

/**
 * When the day starts, in minutes after midnight. Kept in step with the "Day starts at" setting
 * saved in the account (see [TaskStore.listenDayStart]).
 */
@Volatile
var dayStartMinutes = DEFAULT_DAY_START

fun currentDay(): LocalDate = LocalDateTime.now().minusMinutes(dayStartMinutes.toLong()).toLocalDate()

/** Reads and writes one signed-in person's tasks. Firestore keeps them on the phone when offline. */
class TaskStore(uid: String) {
    private val tasks: CollectionReference =
        Firebase.firestore.collection("users").document(uid).collection("tasks")

    /** The person's settings, at users/{uid}/settings/app, where the MCP server can read them too. */
    private val settings = Firebase.firestore.collection("users").document(uid).collection("settings").document("app")

    /** Calls [onChange] with when the day starts (minutes after midnight), now and after every change. */
    fun listenDayStart(onChange: (Int) -> Unit): ListenerRegistration =
        settings.addSnapshotListener { snapshot, _ ->
            if (snapshot == null) return@addSnapshotListener
            val minutes = snapshot.getLong("dayStartMinutes") ?: DEFAULT_DAY_START.toLong()
            onChange(minutes.toInt().coerceIn(0, 24 * 60 - 1))
        }

    fun setDayStart(minutes: Int) {
        settings.set(mapOf("dayStartMinutes" to minutes), SetOptions.merge())
    }

    /**
     * Calls [onChange] with whether past days show the tasks that were not done on them, now and
     * after every change. Off unless turned on: a past day then shows only what was completed.
     */
    fun listenShowNotDone(onChange: (Boolean) -> Unit): ListenerRegistration =
        settings.addSnapshotListener { snapshot, _ ->
            if (snapshot == null) return@addSnapshotListener
            onChange(snapshot.getBoolean("showNotDoneOnPastDays") ?: false)
        }

    fun setShowNotDone(show: Boolean) {
        settings.set(mapOf("showNotDoneOnPastDays" to show), SetOptions.merge())
    }

    /**
     * Calls [onChange] with the day the week starts on, now and after every change. Monday unless
     * changed. Stored as a number: 1 is Monday, through to 7 for Sunday.
     */
    fun listenWeekStart(onChange: (DayOfWeek) -> Unit): ListenerRegistration =
        settings.addSnapshotListener { snapshot, _ ->
            if (snapshot == null) return@addSnapshotListener
            val number = snapshot.getLong("weekStartDay")?.toInt() ?: 1
            onChange(DayOfWeek.of(number.coerceIn(1, 7)))
        }

    fun setWeekStart(day: DayOfWeek) {
        settings.set(mapOf("weekStartDay" to day.value), SetOptions.merge())
    }

    private fun toTask(doc: DocumentSnapshot): Task {
        val createdAt = doc.getLong("createdAt") ?: 0L
        return Task(
            // A task saved before ordering existed sits where its creation time puts it.
            order = doc.getDouble("order") ?: createdAt.toDouble(),
            id = doc.id,
            title = doc.getString("title") ?: "",
            list = doc.getString("list") ?: TaskList.TODAY.key,
            day = doc.getString("day"),
            done = doc.getBoolean("done") ?: false,
            doneDay = doc.getString("doneDay"),
            createdAt = createdAt,
            endDay = doc.getString("endDay"),
            parent = doc.getString("parent"),
            project = doc.getString("project"),
        )
    }

    private val projects: CollectionReference =
        Firebase.firestore.collection("users").document(uid).collection("projects")

    /** Calls [onChange] with the projects in the user's order, now and after every change. */
    fun listenProjects(onChange: (List<Project>) -> Unit): ListenerRegistration =
        projects.addSnapshotListener { snapshot, _ ->
            if (snapshot == null) return@addSnapshotListener
            onChange(
                snapshot.documents
                    .map { Project(it.id, it.getString("name") ?: "", it.getDouble("order") ?: 0.0) }
                    .sortedBy { it.order }
            )
        }

    /** Adds a project at the bottom of the list. */
    fun addProject(name: String) {
        val now = System.currentTimeMillis()
        projects.add(mapOf("name" to name, "order" to now.toDouble(), "createdAt" to now))
    }

    fun renameProject(project: Project, name: String) {
        projects.document(project.id).update("name", name)
    }

    /** Swaps [project] with [other], the project just above or below it. */
    fun swapProjects(project: Project, other: Project) {
        projects.document(project.id).update("order", other.order)
        projects.document(other.id).update("order", project.order)
    }

    /** Deletes [project]. Its tasks, given in [under], are kept and become unsorted. */
    fun deleteProject(project: Project, under: List<Task>) {
        under.forEach { tasks.document(it.id).update("project", null) }
        projects.document(project.id).delete()
    }

    /**
     * Puts [task] in [project]'s section of Later (or Unsorted, with none), between the two tasks
     * it was dropped between. With neither given it lands at the bottom of the section.
     */
    fun place(task: Task, project: String?, above: Task?, below: Task?) {
        val order = orderBetween(above, below) ?: System.currentTimeMillis().toDouble()
        tasks.document(task.id).update(mapOf("project" to project, "order" to order))
    }

    private fun Query.listenTasks(onChange: (List<Task>) -> Unit): ListenerRegistration =
        addSnapshotListener { snapshot, _ ->
            if (snapshot != null) onChange(snapshot.documents.map(::toTask))
        }

    /**
     * The tasks the everyday pages need, and no older ones: everything not yet done, plus what was
     * completed on or after [since] (the first of this week's day pages). Calls [onChange] now and
     * again after every change, from this phone or anywhere else. Older completed tasks are only
     * fetched when History asks for them, see [listenDone].
     */
    fun listenCurrent(since: String, onChange: (List<Task>) -> Unit): ListenerRegistration {
        var open = emptyList<Task>()
        var done = emptyList<Task>()
        fun publish() = onChange(
            (open + done).distinctBy { it.id }.sortedWith(compareBy<Task> { it.order }.thenBy { it.createdAt })
        )
        val first = tasks.whereEqualTo("done", false).listenTasks { open = it; publish() }
        val second = tasks.whereGreaterThanOrEqualTo("doneDay", since).listenTasks { done = it; publish() }
        return ListenerRegistration { first.remove(); second.remove() }
    }

    /**
     * The tasks completed from [from] to [to], both days included; with no [to], from [from] onwards.
     * This is how History fetches one week at a time.
     */
    fun listenDone(from: String, to: String?, onChange: (List<Task>) -> Unit): ListenerRegistration {
        val query = tasks.whereGreaterThanOrEqualTo("doneDay", from)
        return (if (to != null) query.whereLessThanOrEqualTo("doneDay", to) else query).listenTasks(onChange)
    }

    /** Calls [onChange] with the earliest day anything was completed on, or null if nothing ever was. */
    fun listenEarliestDoneDay(onChange: (String?) -> Unit): ListenerRegistration =
        tasks.whereGreaterThan("doneDay", "").orderBy("doneDay").limit(1)
            .addSnapshotListener { snapshot, _ ->
                if (snapshot != null) onChange(snapshot.documents.firstOrNull()?.getString("doneDay"))
            }

    /** Adds a task and returns the id it was given. With no [day], it gets the day its list stands for, if any. */
    fun add(
        title: String, list: TaskList, order: Double? = null, project: String? = null, day: String? = dayFor(list),
    ): String {
        val now = System.currentTimeMillis()
        val fresh = tasks.document()
        fresh.set(
            mapOf(
                "project" to project,
                "order" to (order ?: now.toDouble()),
                "title" to title,
                "list" to list.key,
                "day" to day,
                "done" to false,
                "doneDay" to null,
                "createdAt" to now,
            )
        )
        return fresh.id
    }

    /**
     * Saves the subtasks under [parent] as the edit box left them: [lines] top to bottom, new ones
     * added, changed ones updated, and those with their ids in [removed] deleted. [before] is the
     * subtasks as they were.
     */
    fun saveSubtasks(parent: Task, before: List<Task>, lines: List<SubtaskLine>, removed: List<String>) {
        val now = System.currentTimeMillis()
        val today = currentDay().toString()
        removed.forEach { tasks.document(it).delete() }
        lines.forEachIndexed { position, line ->
            val order = position.toDouble()
            val old = before.firstOrNull { it.id == line.id }
            if (old == null) {
                tasks.add(
                    mapOf(
                        "order" to order,
                        "title" to line.text,
                        // A subtask is shown wherever its parent is; these two are only a copy from the day it was added.
                        "list" to parent.list,
                        "day" to parent.day,
                        "done" to line.done,
                        "doneDay" to if (line.done) today else null,
                        "createdAt" to now + position,
                        "parent" to parent.id,
                    )
                )
            } else {
                val changes = mutableMapOf<String, Any?>()
                if (old.title != line.text) changes["title"] = line.text
                if (old.order != order) changes["order"] = order
                if (old.done != line.done) {
                    changes["done"] = line.done
                    changes["doneDay"] = if (line.done) today else null
                }
                if (changes.isNotEmpty()) tasks.document(old.id).update(changes)
            }
        }
    }

    /** Ticks or unticks [task]. [day] is the day it counts as done on: a past day when ticked on that day's page. */
    fun setDone(task: Task, done: Boolean, day: String = currentDay().toString()) {
        tasks.document(task.id).update(mapOf("done" to done, "doneDay" to if (done) day else null))
    }

    /**
     * Moves [task] to [list], between the two tasks it was dropped between. With neither given
     * (moved from the edit box, or dropped on an empty list) it lands at the bottom. Its
     * [subtasks] go with it. It keeps its project unless [project] says otherwise. Its day becomes
     * the one its new list stands for (none, for Soon and Later) unless [day] says otherwise.
     */
    fun move(
        task: Task, list: TaskList, above: Task? = null, below: Task? = null, subtasks: List<Task> = emptyList(),
        project: String? = task.project, day: String? = dayFor(list),
    ) {
        val order = orderBetween(above, below) ?: System.currentTimeMillis().toDouble()
        val today = currentDay()
        val first = task.startDay
        val carriedOver = !task.done && task.endDay == null && list != TaskList.TODAY &&
            task.shownIn(today.toString()) == TaskList.TODAY && first != null && first < today.toString()
        if (carriedOver) {
            // It sat undone on Today on earlier days. Those days keep showing it; a fresh task
            // carries on in the new list.
            tasks.document(task.id).update("endDay", today.minusDays(1).toString())
            val fresh = add(task.title, list, order, project, day)
            // The subtasks still to do carry on under the fresh task; ticked ones stay as the record.
            subtasks.filter { !it.done }.forEach { tasks.document(it.id).update("parent", fresh) }
        } else {
            tasks.document(task.id).update(
                mapOf("list" to list.key, "day" to day, "order" to order, "project" to project)
            )
        }
    }

    /**
     * Gives [task] the day the user plans to do it, which puts it at the bottom of the list that
     * day falls in. With no [day], the task stays in the list it is showing in, with no day.
     */
    fun setDay(task: Task, day: String?, subtasks: List<Task> = emptyList()) {
        val today = currentDay().toString()
        val shown = task.shownIn(today)
        if (day == null) {
            tasks.document(task.id).update(mapOf("day" to null, "list" to shown.key))
            return
        }
        val list = listForDay(day, today)
        // Already on Today: its day stays the first day it was there.
        if (list == TaskList.TODAY && shown == TaskList.TODAY) return
        move(task, list, subtasks = subtasks, day = if (list == TaskList.TODAY) today else day)
    }

    /**
     * On Soon, puts [task] in the section for [day] (or "No day", with none), between the two
     * tasks it was dropped between. With neither given it lands at the bottom of the section.
     */
    fun placeOnDay(task: Task, day: String?, above: Task?, below: Task?) {
        val order = orderBetween(above, below) ?: System.currentTimeMillis().toDouble()
        tasks.document(task.id).update(mapOf("day" to day, "list" to TaskList.SOON.key, "order" to order))
    }

    /** Places [task] between the two tasks it was dropped between; either may be missing at an end. */
    fun reorder(task: Task, above: Task?, below: Task?) {
        val order = orderBetween(above, below) ?: return
        tasks.document(task.id).update("order", order)
    }

    private fun orderBetween(over: Task?, under: Task?): Double? {
        // A project's heading is not a task, so it has no place in the order to go by.
        val above = over?.takeIf { !it.isHeading }
        val below = under?.takeIf { !it.isHeading }
        return orderBetween2(above, below)
    }

    private fun orderBetween2(above: Task?, below: Task?): Double? = when {
        above != null && below != null -> (above.order + below.order) / 2
        above != null -> above.order + 1000.0
        below != null -> below.order - 1000.0
        else -> null
    }

    fun rename(task: Task, title: String) {
        tasks.document(task.id).update("title", title)
    }

    /** Deletes [task] and its [subtasks] still to do. Subtasks already ticked stay in the record of their day. */
    fun delete(task: Task, subtasks: List<Task> = emptyList()) {
        tasks.document(task.id).delete()
        subtasks.filter { !it.done }.forEach { tasks.document(it.id).delete() }
    }

    /** The first day a task put in [list] is on the Today page; Soon and Later have none yet. */
    private fun dayFor(list: TaskList): String? = when (list) {
        TaskList.TODAY -> currentDay().toString()
        TaskList.TOMORROW -> currentDay().plusDays(1).toString()
        else -> null
    }
}
