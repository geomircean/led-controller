@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.layout.ExperimentalLayoutApi::class)

package dev.ledcontroller.ui

import android.text.format.DateFormat
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.ledcontroller.LightsController
import dev.ledcontroller.data.SavedLight
import dev.ledcontroller.data.Schedule
import dev.ledcontroller.protocol.TimerCapacity
import java.time.DayOfWeek
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlinx.coroutines.launch

private val WEEK = listOf(
    DayOfWeek.MONDAY, DayOfWeek.TUESDAY, DayOfWeek.WEDNESDAY, DayOfWeek.THURSDAY,
    DayOfWeek.FRIDAY, DayOfWeek.SATURDAY, DayOfWeek.SUNDAY,
)
private val WEEKDAYS = WEEK.take(5).toSet()
private val WEEKENDS = WEEK.drop(5).toSet()

fun daysSummary(days: Set<DayOfWeek>): String = when (days) {
    WEEK.toSet() -> "Every day"
    WEEKDAYS -> "Weekdays"
    WEEKENDS -> "Weekends"
    else -> WEEK.filter { it in days }.joinToString(", ") { it.getDisplayName(TextStyle.SHORT, Locale.ENGLISH) }
}

@Composable
private fun formatTime(hour: Int, minute: Int): String {
    val is24 = DateFormat.is24HourFormat(LocalContext.current)
    return LocalTime.of(hour, minute).format(DateTimeFormatter.ofPattern(if (is24) "HH:mm" else "h:mm a", Locale.ENGLISH))
}

private fun capacityText(c: TimerCapacity) = when {
    c.maxTotal == 0 -> "it can't hold schedules yet"
    c.maxOn == 1 && c.maxOff == 1 -> "it holds one on time and one off time"
    else -> "it holds up to ${c.maxTotal} times"
}

// --- list -----------------------------------------------------------------------

@Composable
fun SchedulesScreen(controller: LightsController, onBack: () -> Unit, onEdit: (String?) -> Unit) {
    val schedules by controller.schedules.collectAsStateWithLifecycle()
    val lights by controller.lights.collectAsStateWithLifecycle()
    val synced by controller.syncedTimers.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    val scope = rememberCoroutineScope()

    fun deleteWithUndo(id: String) {
        val index = controller.schedules.value.indexOfFirst { it.id == id }
        if (index < 0) return // One swipe can report twice.
        val deleted = controller.schedules.value[index]
        controller.deleteSchedule(id)
        scope.launch {
            snackbar.currentSnackbarData?.dismiss()
            val result = snackbar.showSnackbar("Schedule deleted", actionLabel = "Undo", duration = SnackbarDuration.Long)
            if (result == SnackbarResult.ActionPerformed) controller.restoreSchedule(deleted, index)
        }
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            TopAppBar(
                title = { Text("Schedules") },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
            )
        },
        floatingActionButton = {
            if (lights.isNotEmpty()) {
                ExtendedFloatingActionButton(
                    onClick = { onEdit(null) },
                    icon = { Icon(Icons.Default.Add, null) },
                    text = { Text("Add schedule") },
                )
            }
        },
    ) { padding ->
        LazyColumn(
            contentPadding = PaddingValues(
                start = 16.dp,
                end = 16.dp,
                top = padding.calculateTopPadding() + 8.dp,
                bottom = padding.calculateBottomPadding() + 96.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (lights.isEmpty()) {
                item { Notice("Add a light first, then schedule it.") }
            } else if (schedules.isEmpty()) {
                item {
                    Text(
                        "No schedules yet. Each light stores its own timers, so a schedule runs even when your phone is away.",
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            items(schedules, key = { it.id }) { schedule ->
                SwipeToDelete(
                    onDelete = { deleteWithUndo(schedule.id) },
                    // It's already swiped away, so only the other cards need to move.
                    modifier = Modifier.animateItem(fadeOutSpec = null),
                ) {
                    ScheduleCard(
                        schedule = schedule,
                        lights = lights,
                        status = { address -> targetStatus(controller, schedules, synced, schedule, address) },
                        onClick = { onEdit(schedule.id) },
                        onEnabled = { controller.setScheduleEnabled(schedule.id, it) },
                    )
                }
            }
            if (schedules.isNotEmpty()) {
                item {
                    Text(
                        "Lights keep time only while they have power. After a power cut, open the app near them once so they get the right time again.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
            }
        }
    }
}

/** Swipe left past 40% to delete. Only left, because a right swipe from the edge is Android's back. */
@Composable
private fun SwipeToDelete(onDelete: () -> Unit, modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    val state = rememberSwipeToDismissBoxState(
        confirmValueChange = { value ->
            if (value == SwipeToDismissBoxValue.EndToStart) onDelete()
            // Never stay swiped: this state is kept per schedule, so after an
            // undo the card would come back off screen.
            value == SwipeToDismissBoxValue.Settled
        },
        positionalThreshold = { width -> width * 0.4f },
    )
    SwipeToDismissBox(
        state = state,
        enableDismissFromStartToEnd = false,
        modifier = modifier,
        backgroundContent = {
            if (state.dismissDirection == SwipeToDismissBoxValue.EndToStart) {
                Box(
                    Modifier
                        .fillMaxSize()
                        .background(MaterialTheme.colorScheme.errorContainer, CardDefaults.shape)
                        .padding(horizontal = 24.dp),
                    contentAlignment = Alignment.CenterEnd,
                ) {
                    Icon(Icons.Default.Delete, "Delete schedule", tint = MaterialTheme.colorScheme.onErrorContainer)
                }
            }
        },
    ) { content() }
}

private enum class TargetStatus { SAVED, WAITING, DOES_NOT_FIT }

private fun targetStatus(
    controller: LightsController,
    schedules: List<Schedule>,
    synced: Map<String, String>,
    schedule: Schedule,
    address: String,
): TargetStatus {
    val plan = controller.timerPlan(address, schedules)
    return when {
        schedule.id in plan.overflow -> TargetStatus.DOES_NOT_FIT
        synced[address] == plan.key -> TargetStatus.SAVED
        else -> TargetStatus.WAITING
    }
}

@Composable
private fun ScheduleCard(
    schedule: Schedule,
    lights: List<SavedLight>,
    status: (String) -> TargetStatus,
    onClick: () -> Unit,
    onEnabled: (Boolean) -> Unit,
) {
    val dim = if (schedule.enabled) Color.Unspecified else MaterialTheme.colorScheme.onSurfaceVariant
    Card(
        onClick = onClick,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(Modifier.padding(16.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        formatTime(schedule.hour, schedule.minute),
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Medium,
                        color = dim,
                    )
                    Text(
                        "${if (schedule.turnOn) "Turn on" else "Turn off"} · ${daysSummary(schedule.days)}",
                        color = if (schedule.enabled) MaterialTheme.colorScheme.onSurface else dim,
                    )
                }
                Switch(checked = schedule.enabled, onCheckedChange = onEnabled)
            }
            Spacer(Modifier.height(8.dp))
            val targets = schedule.targets.mapNotNull { a -> lights.firstOrNull { it.address == a } }
            if (targets.isEmpty()) {
                Text("No lights chosen", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error)
            }
            targets.forEach { light ->
                val (text, color) = when {
                    !schedule.enabled -> "off" to MaterialTheme.colorScheme.onSurfaceVariant
                    else -> when (status(light.address)) {
                        TargetStatus.SAVED -> "saved on the light" to StatusColors.ready
                        TargetStatus.WAITING -> "waiting to reach the light" to StatusColors.connecting
                        TargetStatus.DOES_NOT_FIT ->
                            "doesn't fit: ${light.driver?.let { capacityText(it.timerCapacity) } ?: "no room"}" to
                                MaterialTheme.colorScheme.error
                    }
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 2.dp)) {
                    Box(Modifier.size(8.dp).background(color, CircleShape))
                    Spacer(Modifier.width(8.dp))
                    Text("${light.name} · $text", style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

// --- editor ---------------------------------------------------------------------

// Edits survive rotation and a light/dark switch, which rebuild the screen.
private val DaysSaver = listSaver<Set<DayOfWeek>, Int>(
    save = { days -> days.map { it.value } },
    restore = { values -> values.map { DayOfWeek.of(it) }.toSet() },
)
private val TargetsSaver = listSaver<Set<String>, String>(save = { it.toList() }, restore = { it.toSet() })

@Composable
fun ScheduleEditScreen(controller: LightsController, scheduleId: String?, onBack: () -> Unit) {
    val lights by controller.lights.collectAsStateWithLifecycle()
    val schedules by controller.schedules.collectAsStateWithLifecycle()
    val original = remember(scheduleId) {
        schedules.firstOrNull { it.id == scheduleId } ?: Schedule(targets = lights.map { it.address })
    }
    val isNew = schedules.none { it.id == original.id }
    var turnOn by rememberSaveable { mutableStateOf(original.turnOn) }
    var days by rememberSaveable(stateSaver = DaysSaver) { mutableStateOf(original.days) }
    var targets by rememberSaveable(stateSaver = TargetsSaver) { mutableStateOf(original.targets.toSet()) }
    var deleting by remember { mutableStateOf(false) }
    var leaving by remember { mutableStateOf(false) }
    val time = rememberTimePickerState(
        initialHour = original.hour,
        initialMinute = original.minute,
        is24Hour = DateFormat.is24HourFormat(LocalContext.current),
    )

    val draft = original.copy(
        enabled = if (isNew) true else original.enabled,
        turnOn = turnOn,
        hour = time.hour,
        minute = time.minute,
        days = days,
        targets = lights.map { it.address }.filter { it in targets },
    )
    val withDraft = if (isNew) schedules + draft else schedules.map { if (it.id == draft.id) draft else it }
    val canSave = days.isNotEmpty() && targets.isNotEmpty()
    val changed = targets != original.targets.toSet() || draft.copy(targets = original.targets) != original
    val save = {
        controller.saveSchedule(draft)
        onBack()
    }
    // Going back used to drop edits without a word, which looked like the light
    // had ignored the schedule.
    val leave = { if (changed) leaving = true else onBack() }
    BackHandler(enabled = changed) { leaving = true }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(if (isNew) "New schedule" else "Edit schedule") },
                navigationIcon = {
                    IconButton(onClick = leave) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    if (!isNew) {
                        IconButton(onClick = { deleting = true }) { Icon(Icons.Default.Delete, "Delete schedule") }
                    }
                    Button(
                        enabled = canSave,
                        onClick = save,
                        modifier = Modifier.padding(start = 4.dp, end = 12.dp),
                    ) { Text("Save") }
                },
            )
        },
    ) { padding ->
        Column(
            Modifier.padding(padding).fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = turnOn, onClick = { turnOn = true }, label = { Text("Turn on") })
                FilterChip(selected = !turnOn, onClick = { turnOn = false }, label = { Text("Turn off") })
            }

            Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { TimePicker(state = time) }

            SectionLabel("Days")
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                WEEK.forEach { day ->
                    DayToggle(
                        label = day.getDisplayName(TextStyle.NARROW, Locale.ENGLISH),
                        description = day.getDisplayName(TextStyle.FULL, Locale.ENGLISH),
                        selected = day in days,
                        onClick = { days = if (day in days) days - day else days + day },
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(selected = days == WEEK.toSet(), onClick = { days = WEEK.toSet() }, label = { Text("Every day") })
                FilterChip(selected = days == WEEKDAYS, onClick = { days = WEEKDAYS }, label = { Text("Weekdays") })
                FilterChip(selected = days == WEEKENDS, onClick = { days = WEEKENDS }, label = { Text("Weekends") })
            }
            if (days.isEmpty()) {
                Text("Pick at least one day.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
            }

            SectionLabel("Lights")
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                lights.forEach { light ->
                    FilterChip(
                        selected = light.address in targets,
                        onClick = { targets = if (light.address in targets) targets - light.address else targets + light.address },
                        label = { Text(light.name) },
                    )
                }
            }
            // Warn now, not after saving, when a light has no free slot.
            lights.filter { it.address in targets }.forEach { light ->
                val plan = controller.timerPlan(light.address, withDraft)
                if (draft.id in plan.overflow) {
                    val cap = light.driver?.timerCapacity
                    Text(
                        if (cap?.maxTotal == 0) {
                            "${light.name} can't hold schedules yet, so this one won't run there."
                        } else {
                            "${light.name} is full: ${cap?.let(::capacityText) ?: "no room"}. " +
                                "Turn off or change another schedule for it, or this one won't run there."
                        },
                        color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            Spacer(Modifier.height(24.dp))
        }
    }

    if (leaving) {
        AlertDialog(
            onDismissRequest = { leaving = false },
            title = { Text("Save your changes?") },
            text = {
                Text(
                    if (canSave) "This schedule has changes that aren't saved yet."
                    else "This schedule needs at least one day and one light before it can be saved.",
                )
            },
            confirmButton = {
                TextButton(enabled = canSave, onClick = {
                    leaving = false
                    save()
                }) { Text("Save") }
            },
            dismissButton = {
                TextButton(onClick = {
                    leaving = false
                    onBack()
                }) { Text("Discard") }
            },
        )
    }

    if (deleting) {
        AlertDialog(
            onDismissRequest = { deleting = false },
            title = { Text("Delete this schedule?") },
            text = { Text("Its timers are removed from the lights the next time the app reaches them.") },
            confirmButton = {
                TextButton(onClick = {
                    deleting = false
                    controller.deleteSchedule(original.id)
                    onBack()
                }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { deleting = false }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun SectionLabel(text: String) {
    Text(text, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun DayToggle(label: String, description: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Box(
        Modifier
            .size(40.dp)
            .clip(CircleShape)
            .then(
                if (selected) Modifier.background(colors.primary, CircleShape)
                else Modifier.border(1.dp, colors.outline, CircleShape),
            )
            .clickable(onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (selected) colors.onPrimary else colors.onSurface, fontWeight = FontWeight.Medium)
    }
}
