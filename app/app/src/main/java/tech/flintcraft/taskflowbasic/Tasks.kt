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
 *  - [day]: for a task in Tomorrow, the day it becomes a Today task.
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
) {
    /** The first day this task was on the Today page. A task ticked from Soon or Later has only the day it was ticked. */
    val startDay: String?
        get() = if (list == TaskList.TODAY.key || list == TaskList.TOMORROW.key) {
            day ?: Instant.ofEpochMilli(createdAt).atZone(ZoneId.systemDefault())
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

    /** The list this task shows in on [today]: a Tomorrow task whose day has come shows in Today. */
    fun shownIn(today: String): TaskList =
        if (list == TaskList.TOMORROW.key && day != null && day <= today) TaskList.TODAY
        else TaskList.entries.firstOrNull { it.key == list } ?: TaskList.TODAY

    /** True once the task was ticked on a day before [today]. */
    fun inHistory(today: String): Boolean = done && doneDay != null && doneDay < today
}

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
        )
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

    fun add(title: String, list: TaskList, order: Double? = null) {
        val now = System.currentTimeMillis()
        tasks.add(
            mapOf(
                "order" to (order ?: now.toDouble()),
                "title" to title,
                "list" to list.key,
                "day" to dayFor(list),
                "done" to false,
                "doneDay" to null,
                "createdAt" to now,
            )
        )
    }

    /** Ticks or unticks [task]. [day] is the day it counts as done on: a past day when ticked on that day's page. */
    fun setDone(task: Task, done: Boolean, day: String = currentDay().toString()) {
        tasks.document(task.id).update(mapOf("done" to done, "doneDay" to if (done) day else null))
    }

    /**
     * Moves [task] to [list], between the two tasks it was dropped between. With neither given
     * (moved from the edit box, or dropped on an empty list) it lands at the bottom.
     */
    fun move(task: Task, list: TaskList, above: Task? = null, below: Task? = null) {
        val order = orderBetween(above, below) ?: System.currentTimeMillis().toDouble()
        val today = currentDay()
        val first = task.startDay
        val carriedOver = !task.done && task.endDay == null && list != TaskList.TODAY &&
            task.shownIn(today.toString()) == TaskList.TODAY && first != null && first < today.toString()
        if (carriedOver) {
            // It sat undone on Today on earlier days. Those days keep showing it; a fresh task
            // carries on in the new list.
            tasks.document(task.id).update("endDay", today.minusDays(1).toString())
            add(task.title, list, order)
        } else {
            tasks.document(task.id).update(mapOf("list" to list.key, "day" to dayFor(list), "order" to order))
        }
    }

    /** Places [task] between the two tasks it was dropped between; either may be missing at an end. */
    fun reorder(task: Task, above: Task?, below: Task?) {
        val order = orderBetween(above, below) ?: return
        tasks.document(task.id).update("order", order)
    }

    private fun orderBetween(above: Task?, below: Task?): Double? = when {
        above != null && below != null -> (above.order + below.order) / 2
        above != null -> above.order + 1000.0
        below != null -> below.order - 1000.0
        else -> null
    }

    fun rename(task: Task, title: String) {
        tasks.document(task.id).update("title", title)
    }

    fun delete(task: Task) {
        tasks.document(task.id).delete()
    }

    /** The first day a task put in [list] is on the Today page; Soon and Later have none yet. */
    private fun dayFor(list: TaskList): String? = when (list) {
        TaskList.TODAY -> currentDay().toString()
        TaskList.TOMORROW -> currentDay().plusDays(1).toString()
        else -> null
    }
}
