package tech.flintcraft.taskflowbasic

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale

private val clockFormat = DateTimeFormatter.ofPattern("h:mm a")

/**
 * The Settings page, opened from the sidebar. [dayStart] is when the day starts, in minutes after
 * midnight; picking a new time calls [onDayStart], and it takes effect straight away.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(
    dayStart: Int,
    onDayStart: (Int) -> Unit,
    showNotDone: Boolean,
    onShowNotDone: (Boolean) -> Unit,
    weekStart: DayOfWeek,
    onWeekStart: (DayOfWeek) -> Unit,
    onBack: () -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    var pickingWeekStart by remember { mutableStateOf(false) }
    BackHandler(onBack = onBack)

    Scaffold(
        topBar = {
            Row(
                modifier = Modifier.fillMaxWidth().statusBarsPadding().padding(vertical = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.size(48.dp).clickable(onClick = onBack), contentAlignment = Alignment.Center) {
                    Icon(
                        Icons.AutoMirrored.Filled.ArrowBack,
                        contentDescription = "Back",
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
                Text("Settings", style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(start = 8.dp))
            }
        },
    ) { padding ->
        Column(Modifier.padding(padding).fillMaxSize()) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { picking = true }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Day starts at", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "Before this time, it still counts as the day before.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = LocalTime.of(dayStart / 60, dayStart % 60).format(clockFormat),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().clickable { pickingWeekStart = true }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Week starts on", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "The earlier days of this week each get a page. Older days are in History, a week at a time.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Text(
                    text = dayName(weekStart),
                    style = MaterialTheme.typography.titleMedium,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            HorizontalDivider()
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onShowNotDone(!showNotDone) }.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f).padding(end = 16.dp)) {
                    Text("Show unfinished tasks on past days", style = MaterialTheme.typography.bodyLarge)
                    Text(
                        "When off, past days show only what you completed. Unfinished tasks always carry over to Today.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Switch(checked = showNotDone, onCheckedChange = onShowNotDone)
            }
            HorizontalDivider()
        }
    }

    if (picking) {
        val clock = rememberTimePickerState(initialHour = dayStart / 60, initialMinute = dayStart % 60, is24Hour = false)
        AlertDialog(
            onDismissRequest = { picking = false },
            title = { Text("Day starts at") },
            text = { TimePicker(state = clock) },
            confirmButton = {
                TextButton(onClick = {
                    onDayStart(clock.hour * 60 + clock.minute)
                    picking = false
                }) { Text("Save") }
            },
            dismissButton = { TextButton(onClick = { picking = false }) { Text("Cancel") } },
        )
    }

    if (pickingWeekStart) {
        AlertDialog(
            onDismissRequest = { pickingWeekStart = false },
            title = { Text("Week starts on") },
            text = {
                Column {
                    // Tapping a day saves it and closes the list.
                    DayOfWeek.entries.forEach { day ->
                        Row(
                            modifier = Modifier.fillMaxWidth().clickable {
                                onWeekStart(day)
                                pickingWeekStart = false
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = day == weekStart, onClick = null, modifier = Modifier.padding(12.dp))
                            Text(dayName(day), style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton(onClick = { pickingWeekStart = false }) { Text("Cancel") } },
        )
    }
}

private fun dayName(day: DayOfWeek): String = day.getDisplayName(TextStyle.FULL, Locale.getDefault())
