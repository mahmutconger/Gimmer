package com.mcclabs.gimmer.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Add
import androidx.compose.material.icons.rounded.KeyboardArrowDown
import androidx.compose.material.icons.rounded.KeyboardArrowUp
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.mcclabs.gimmer.Language
import com.mcclabs.gimmer.R
import com.mcclabs.gimmer.data.DayHistoryRename
import com.mcclabs.gimmer.data.Exercise
import com.mcclabs.gimmer.data.ExerciseHistoryMove
import com.mcclabs.gimmer.data.ExerciseLibrary
import com.mcclabs.gimmer.data.HistoryChange
import com.mcclabs.gimmer.data.RoutineCodec
import com.mcclabs.gimmer.data.RoutineDraft
import com.mcclabs.gimmer.data.RoutineProblem
import com.mcclabs.gimmer.data.WorkoutCatalog
import com.mcclabs.gimmer.data.WorkoutDay
import com.mcclabs.gimmer.data.blocks
import com.mcclabs.gimmer.data.nextPairPartner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch
import java.util.Locale

private val WEEKDAYS = listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma", "Cumartesi", "Pazar")

/** Where the exercise picker puts its result. */
private sealed interface PickerTarget {
    data class Add(val dayId: String) : PickerTarget
    data class Replace(val dayId: String, val exerciseId: String) : PickerTarget
}

@Composable
internal fun RoutineEditorScreen(viewModel: WorkoutViewModel, bottomSpace: Dp, onClose: () -> Unit) {
    LaunchedEffect(viewModel) { viewModel.startRoutineEdit() }
    val state by viewModel.routineDraft.collectAsStateWithLifecycle()
    val saving by viewModel.savingRoutine.collectAsStateWithLifecycle()
    val draft = state
    if (draft == null) {
        LinearProgressIndicator(Modifier.fillMaxWidth())
        return
    }
    val scope = rememberCoroutineScope()
    var selectedDayId by rememberSaveable { mutableStateOf<String?>(null) }
    val day = draft.day(selectedDayId.orEmpty()) ?: draft.days.firstOrNull()
    var confirmLeave by rememberSaveable { mutableStateOf(false) }
    var confirmRecommended by rememberSaveable { mutableStateOf(false) }
    var confirmDeleteDay by rememberSaveable { mutableStateOf<String?>(null) }
    var editing by remember { mutableStateOf<Pair<String, String>?>(null) }
    var picker by remember { mutableStateOf<PickerTarget?>(null) }
    var historyOptions by remember { mutableStateOf<List<Pair<HistoryChange, Int>>?>(null) }
    var checking by remember { mutableStateOf(false) }
    val problems = remember(draft.days) { draft.problems() }

    fun leave() {
        viewModel.discardRoutineEdit()
        onClose()
    }
    BackHandler(enabled = !saving) { if (draft.hasChanges) confirmLeave = true else leave() }

    LazyColumn(
        contentPadding = PaddingValues(start = 20.dp, top = 16.dp, end = 20.dp, bottom = 24.dp + bottomSpace),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            BackHeader(stringResource(R.string.settings)) { if (draft.hasChanges) confirmLeave = true else leave() }
        }
        item { ScreenHeading(stringResource(R.string.edit_routine), stringResource(R.string.edit_routine_description)) }
        item {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                draft.days.forEach { item ->
                    PillChip(workoutDayName(item.name.ifBlank { "…" }), item.id == day?.id, onClick = { selectedDayId = item.id })
                }
                val newProgram = stringResource(R.string.new_program)
                PillChip("+ " + stringResource(R.string.add_day), false, enabled = draft.days.size < RoutineDraft.MAX_DAYS,
                    onClick = {
                        val used = draft.days.map { it.name.trim() }.toSet()
                        val name = WEEKDAYS.firstOrNull { it !in used } ?: ""
                        var added: String? = null
                        viewModel.editRoutine { current -> current.addDay(name, newProgram).also { added = it.second }.first }
                        selectedDayId = added
                    })
            }
        }
        if (day == null) {
            item { EmptyMessage(stringResource(R.string.no_routine_days), stringResource(R.string.no_routine_days_description)) }
        } else {
            val dayIndex = draft.days.indexOf(day)
            item(key = "day:${day.id}") {
                DayDetails(day, canMoveEarlier = dayIndex > 0, canMoveLater = dayIndex < draft.days.lastIndex,
                    onRename = { name, program -> viewModel.editRoutine { it.renameDay(day.id, name, program) } },
                    onMove = { offset -> viewModel.editRoutine { it.moveDay(day.id, offset) } },
                    onDelete = { confirmDeleteDay = day.id })
            }
            item {
                Row(Modifier.fillMaxWidth().padding(top = 4.dp), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.exercises))
                    Text(pluralStringResource(R.plurals.exercise_count, day.exercises.size, day.exercises.size),
                        style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            val blocks = day.blocks()
            itemsIndexed(day.exercises, key = { _, exercise -> "${day.id}:${exercise.id}" }) { index, exercise ->
                val pairIndex = day.pairs.sortedBy { pair -> day.exercises.indexOfFirst { it.id == pair.firstId } }
                    .indexOfFirst { exercise.id == it.firstId || exercise.id == it.secondId }
                val pair = day.pairs.firstOrNull { exercise.id == it.firstId || exercise.id == it.secondId }
                EditorExerciseRow(
                    exercise = exercise,
                    position = index + 1,
                    pairLabel = pair?.let {
                        stringResource(R.string.paired_exercise, pairIndex + 1, if (it.firstId == exercise.id) 1 else 2)
                    },
                    canMoveUp = blocks.indexOfFirst { block -> block.any { it.id == exercise.id } } > 0,
                    canMoveDown = blocks.indexOfFirst { block -> block.any { it.id == exercise.id } } < blocks.lastIndex,
                    canPair = pair == null && day.nextPairPartner(exercise.id) != null,
                    isPaired = pair != null,
                    onEdit = { editing = day.id to exercise.id },
                    onMove = { offset -> viewModel.editRoutine { it.moveExercise(day.id, exercise.id, offset) } },
                    onReplace = { picker = PickerTarget.Replace(day.id, exercise.id) },
                    onTogglePair = { viewModel.editRoutine { it.togglePair(day.id, exercise.id) } },
                    onRemove = { viewModel.editRoutine { it.removeExercise(day.id, exercise.id) } },
                )
            }
            item {
                OutlinedButton(onClick = { picker = PickerTarget.Add(day.id) },
                    enabled = day.exercises.size < RoutineDraft.MAX_EXERCISES,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Icon(Icons.Rounded.Add, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(Modifier.width(8.dp))
                    Text(stringResource(R.string.add_exercise))
                }
            }
        }
        item {
            Column(Modifier.fillMaxWidth().padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                problems.firstOrNull()?.let {
                    Text(stringResource(it.message()), color = MaterialTheme.colorScheme.error,
                        style = MaterialTheme.typography.bodyMedium)
                }
                Button(
                    onClick = {
                        checking = true
                        scope.launch {
                            try {
                                val options = viewModel.routineHistoryOptions(draft)
                                if (options.isEmpty()) viewModel.saveRoutineDraft(emptyList(), onClose)
                                else historyOptions = options
                            } catch (cancelled: CancellationException) {
                                throw cancelled
                            } catch (_: Exception) {
                                viewModel.saveRoutineDraft(emptyList(), onClose)
                            } finally {
                                checking = false
                            }
                        }
                    },
                    enabled = draft.hasChanges && problems.isEmpty() && !saving && !checking,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(if (saving) stringResource(R.string.saving) else stringResource(R.string.save_routine)) }
                TextButton(onClick = { confirmRecommended = true }, enabled = !saving,
                    modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.load_recommended)) }
            }
        }
    }

    if (confirmLeave) {
        ConfirmDialog(stringResource(R.string.discard_changes_title), stringResource(R.string.discard_changes_description),
            confirm = stringResource(R.string.discard), dismiss = stringResource(R.string.keep_editing),
            onConfirm = { confirmLeave = false; leave() }, onDismiss = { confirmLeave = false })
    }
    if (confirmRecommended) {
        ConfirmDialog(stringResource(R.string.load_recommended_title), stringResource(R.string.load_recommended_description),
            confirm = stringResource(R.string.load), dismiss = stringResource(R.string.cancel),
            onConfirm = {
                confirmRecommended = false
                viewModel.loadRecommendedRoutine()
                selectedDayId = WorkoutCatalog.days.first().id
            }, onDismiss = { confirmRecommended = false })
    }
    confirmDeleteDay?.let { dayId ->
        val target = draft.day(dayId)
        if (target == null) {
            confirmDeleteDay = null
        } else {
            ConfirmDialog(stringResource(R.string.delete_day_title, workoutDayName(target.name)),
                stringResource(R.string.delete_day_description), confirm = stringResource(R.string.delete),
                dismiss = stringResource(R.string.cancel),
                onConfirm = {
                    confirmDeleteDay = null
                    viewModel.editRoutine { it.removeDay(dayId) }
                    selectedDayId = null
                }, onDismiss = { confirmDeleteDay = null })
        }
    }
    editing?.let { (dayId, exerciseId) ->
        val exercise = draft.day(dayId)?.exercises?.firstOrNull { it.id == exerciseId }
        if (exercise == null) editing = null
        else ExerciseEditSheet(exercise, draft, onDismiss = { editing = null }) { sets, reps, details ->
            viewModel.editRoutine { current ->
                val targeted = current.updateTargets(dayId, exerciseId, sets, reps)
                if (details == null) targeted
                else targeted.updateCustomExercise(exerciseId, details.name, details.muscleGroup, details.isCompound,
                    details.isBarbell)
            }
            editing = null
        }
    }
    picker?.let { target ->
        val dayId = when (target) {
            is PickerTarget.Add -> target.dayId
            is PickerTarget.Replace -> target.dayId
        }
        val pickerDay = draft.day(dayId)
        if (pickerDay == null) picker = null
        else ExercisePickerSheet(
            title = stringResource(if (target is PickerTarget.Add) R.string.add_exercise else R.string.replace_exercise),
            day = pickerDay,
            draft = draft,
            onDismiss = { picker = null },
        ) { exercise ->
            viewModel.editRoutine {
                when (target) {
                    is PickerTarget.Add -> it.addExercise(dayId, exercise)
                    is PickerTarget.Replace -> it.replaceExercise(dayId, target.exerciseId, exercise)
                }
            }
            picker = null
        }
    }
    historyOptions?.let { options ->
        HistoryDialog(options, saving, onDismiss = { historyOptions = null }) { selected ->
            viewModel.saveRoutineDraft(selected) {
                historyOptions = null
                onClose()
            }
        }
    }
}

@Composable
private fun DayDetails(
    day: WorkoutDay,
    canMoveEarlier: Boolean,
    canMoveLater: Boolean,
    onRename: (String, String) -> Unit,
    onMove: (Int) -> Unit,
    onDelete: () -> Unit,
) {
    Surface(shape = MaterialTheme.shapes.large, color = MaterialTheme.colorScheme.surfaceContainer) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            GimmerField(day.name, { onRename(it, day.programName) }, stringResource(R.string.day_name),
                modifier = Modifier.fillMaxWidth())
            Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                WEEKDAYS.forEach { weekday ->
                    PillChip(workoutDayName(weekday), day.name.trim() == weekday, onClick = { onRename(weekday, day.programName) })
                }
            }
            GimmerField(day.programName, { onRename(day.name, it) }, stringResource(R.string.program_name),
                modifier = Modifier.fillMaxWidth())
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedButton(onClick = { onMove(-1) }, enabled = canMoveEarlier) { Text(stringResource(R.string.move_day_earlier)) }
                OutlinedButton(onClick = { onMove(1) }, enabled = canMoveLater) { Text(stringResource(R.string.move_day_later)) }
            }
            TextButton(onClick = onDelete, colors = ButtonDefaults.textButtonColors(
                contentColor = MaterialTheme.colorScheme.error)) { Text(stringResource(R.string.delete_day)) }
        }
    }
}

@Composable
private fun EditorExerciseRow(
    exercise: Exercise,
    position: Int,
    pairLabel: String?,
    canMoveUp: Boolean,
    canMoveDown: Boolean,
    canPair: Boolean,
    isPaired: Boolean,
    onEdit: () -> Unit,
    onMove: (Int) -> Unit,
    onReplace: () -> Unit,
    onTogglePair: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    var menu by remember { mutableStateOf(false) }
    Surface(
        shape = MaterialTheme.shapes.large,
        color = colors.surfaceContainer,
        modifier = Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onEdit),
    ) {
        Row(Modifier.padding(start = 16.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Text(position.toString().padStart(2, '0'), color = colors.primary, style = MaterialTheme.typography.labelLarge)
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                pairLabel?.let { Text(it, color = colors.primary, style = MaterialTheme.typography.labelSmall) }
                Text(exercise.localizedName(LocalExerciseLanguage.current), style = MaterialTheme.typography.titleSmall,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text("${exerciseGroup(exercise.muscleGroup)} · ${exerciseTarget(exercise)}",
                    style = MaterialTheme.typography.bodySmall, color = colors.onSurfaceVariant)
            }
            IconButton(onClick = { onMove(-1) }, enabled = canMoveUp) {
                Icon(Icons.Rounded.KeyboardArrowUp, contentDescription = stringResource(R.string.move_up))
            }
            IconButton(onClick = { onMove(1) }, enabled = canMoveDown) {
                Icon(Icons.Rounded.KeyboardArrowDown, contentDescription = stringResource(R.string.move_down))
            }
            Box {
                IconButton(onClick = { menu = true }) {
                    Icon(Icons.Rounded.MoreVert, contentDescription = stringResource(R.string.more_actions))
                }
                DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.edit)) }, onClick = { menu = false; onEdit() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.replace_exercise)) },
                        onClick = { menu = false; onReplace() })
                    if (isPaired || canPair) {
                        DropdownMenuItem(
                            text = { Text(stringResource(if (isPaired) R.string.unpair else R.string.pair_with_next)) },
                            onClick = { menu = false; onTogglePair() })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.remove_exercise), color = colors.error) },
                        onClick = { menu = false; onRemove() })
                }
            }
        }
    }
}

private data class CustomDetails(val name: String, val muscleGroup: String, val isCompound: Boolean, val isBarbell: Boolean)

@Composable
private fun ExerciseEditSheet(
    exercise: Exercise,
    draft: RoutineDraft,
    onDismiss: () -> Unit,
    onSave: (Int, String, CustomDetails?) -> Unit,
) {
    val custom = exercise.id !in ExerciseLibrary.byId
    var sets by rememberSaveable(exercise.id) { mutableIntStateOf(exercise.targetSets) }
    var reps by rememberSaveable(exercise.id) { mutableStateOf(exercise.targetReps) }
    var name by rememberSaveable(exercise.id) { mutableStateOf(exercise.displayName) }
    var group by rememberSaveable(exercise.id) { mutableStateOf(exercise.muscleGroup) }
    var compound by rememberSaveable(exercise.id) { mutableStateOf(exercise.isCompound) }
    var barbell by rememberSaveable(exercise.id) { mutableStateOf(exercise.isBarbell) }
    val repsValid = RoutineCodec.isValidTarget(reps)
    val nameError = if (!custom) null else customNameError(name, exercise.id, draft)

    GimmerSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(exerciseGroup(group), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.primary)
            Text(if (custom) name.ifBlank { exercise.displayName } else exercise.localizedName(LocalExerciseLanguage.current),
                style = MaterialTheme.typography.headlineSmall)
            if (custom) {
                CustomExerciseFields(name, { name = it }, group, { group = it }, compound, { compound = it }, barbell,
                    { barbell = it }, nameError)
            }
            TargetFields(sets, { sets = it }, reps, { reps = it }, repsValid)
            Button(
                onClick = { onSave(sets, reps, if (custom) CustomDetails(name, group, compound, barbell) else null) },
                enabled = repsValid && nameError == null,
                modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
            ) { Text(stringResource(R.string.save)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.cancel)) }
        }
    }
}

@Composable
private fun TargetFields(sets: Int, onSets: (Int) -> Unit, reps: String, onReps: (String) -> Unit, repsValid: Boolean) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(stringResource(R.string.target_sets), style = MaterialTheme.typography.titleSmall, modifier = Modifier.weight(1f))
        OutlinedButton(onClick = { onSets(sets - 1) }, enabled = sets > 1) { Text("−") }
        Text(sets.toString(), style = MaterialTheme.typography.titleMedium, modifier = Modifier.widthIn(min = 28.dp))
        OutlinedButton(onClick = { onSets(sets + 1) }, enabled = sets < RoutineDraft.MAX_SETS) { Text("+") }
    }
    GimmerField(reps, { if (it.length <= 20) onReps(it) }, stringResource(R.string.target_reps),
        modifier = Modifier.fillMaxWidth(), placeholder = stringResource(R.string.target_reps_hint),
        keyboardOptions = KeyboardOptions(autoCorrectEnabled = false))
    if (!repsValid) Text(stringResource(R.string.target_invalid), color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall)
}

@Composable
private fun CustomExerciseFields(
    name: String, onName: (String) -> Unit,
    group: String, onGroup: (String) -> Unit,
    compound: Boolean, onCompound: (Boolean) -> Unit,
    barbell: Boolean, onBarbell: (Boolean) -> Unit,
    nameError: Int?,
) {
    GimmerField(name, { if (it.length <= 100) onName(it) }, stringResource(R.string.exercise_name),
        modifier = Modifier.fillMaxWidth())
    nameError?.let { Text(stringResource(it), color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall) }
    Text(stringResource(R.string.muscle_group), style = MaterialTheme.typography.titleSmall)
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        ExerciseLibrary.muscleGroups.forEach { option ->
            PillChip(exerciseGroup(option), option == group, onClick = { onGroup(option) })
        }
    }
    SwitchRow(stringResource(R.string.compound_exercise), compound, onCompound)
    SwitchRow(stringResource(R.string.barbell_exercise), barbell, onBarbell)
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(role = Role.Switch) { onChange(!checked) }.heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically) {
        Text(label, style = MaterialTheme.typography.bodyMedium, modifier = Modifier.weight(1f))
        Switch(checked = checked, onCheckedChange = null)
    }
}

@Composable
private fun ExercisePickerSheet(
    title: String,
    day: WorkoutDay,
    draft: RoutineDraft,
    onDismiss: () -> Unit,
    onPick: (Exercise) -> Unit,
) {
    val language = LocalExerciseLanguage.current
    var query by rememberSaveable { mutableStateOf("") }
    var group by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    var name by rememberSaveable { mutableStateOf("") }
    var customGroup by rememberSaveable { mutableStateOf(group.ifEmpty { ExerciseLibrary.CHEST }) }
    var compound by rememberSaveable { mutableStateOf(false) }
    var barbell by rememberSaveable { mutableStateOf(false) }
    var sets by rememberSaveable { mutableIntStateOf(3) }
    var reps by rememberSaveable { mutableStateOf("10-15") }
    val inDay = day.exercises.map { it.id }.toSet()
    val routineCustom = draft.days.flatMap { it.exercises }.filter { it.id !in ExerciseLibrary.byId }.distinctBy { it.id }
    val candidates = remember(query, group, language, routineCustom) {
        val locale = if (language == Language.English) Locale.ENGLISH else Locale.forLanguageTag("tr-TR")
        val needle = query.trim().lowercase(locale)
        (WorkoutCatalog.exercisesById.values + routineCustom)
            .filter { group.isEmpty() || it.muscleGroup == group }
            .filter {
                needle.isEmpty() || it.localizedName(language).lowercase(locale).contains(needle) ||
                    it.displayName.lowercase(locale).contains(needle) || it.name.lowercase(locale).contains(needle)
            }
            .sortedWith(compareBy({ ExerciseLibrary.muscleGroups.indexOf(it.muscleGroup) }, { it.localizedName(language) }))
    }

    GimmerSheet(onDismiss) {
        Column(
            Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp).padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            SectionTitle(title)
            if (creating) {
                val nameError = customNameError(name, null, draft)
                val repsValid = RoutineCodec.isValidTarget(reps)
                CustomExerciseFields(name, { name = it }, customGroup, { customGroup = it }, compound, {
                    compound = it
                    reps = if (it) "8-12" else "10-15"
                }, barbell, { barbell = it }, nameError.takeIf { name.isNotBlank() })
                TargetFields(sets, { sets = it }, reps, { reps = it }, repsValid)
                Button(
                    onClick = {
                        val taken = draft.days.flatMap { it.exercises }.map { it.id }.toSet()
                        onPick(RoutineDraft.customExercise(name, customGroup, compound, barbell, taken, sets, reps.trim()))
                    },
                    enabled = nameError == null && repsValid,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                ) { Text(stringResource(R.string.add_exercise)) }
                TextButton(onClick = { creating = false }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.back))
                }
            } else {
                GimmerField(query, { query = it }, stringResource(R.string.search_exercises), modifier = Modifier.fillMaxWidth(),
                    leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Text, autoCorrectEnabled = false))
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    PillChip(stringResource(R.string.all), group.isEmpty(), onClick = { group = "" })
                    ExerciseLibrary.muscleGroups.dropLast(1).forEach { option ->
                        PillChip(exerciseGroup(option), option == group, onClick = { group = option })
                    }
                }
                OutlinedButton(onClick = {
                    creating = true
                    name = query.trim()
                    if (group.isNotEmpty()) customGroup = group
                }, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.create_custom_exercise))
                }
                if (candidates.isEmpty()) {
                    Text(stringResource(R.string.no_matching_exercises), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                candidates.forEach { exercise ->
                    val present = exercise.id in inDay
                    ListItem(
                        headlineContent = { Text(exercise.localizedName(language)) },
                        supportingContent = {
                            val type = stringResource(if (exercise.id in ExerciseLibrary.byId) {
                                if (exercise.isCompound) R.string.compound_short else R.string.isolation_short
                            } else R.string.custom_exercise)
                            Text(if (present) "${exerciseGroup(exercise.muscleGroup)} · ${stringResource(R.string.already_in_day)}"
                                else "${exerciseGroup(exercise.muscleGroup)} · $type")
                        },
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        modifier = Modifier.clickable(enabled = !present, role = Role.Button) { onPick(exercise) },
                    )
                }
            }
        }
    }
}

@Composable
private fun HistoryDialog(
    options: List<Pair<HistoryChange, Int>>,
    saving: Boolean,
    onDismiss: () -> Unit,
    onConfirm: (List<HistoryChange>) -> Unit,
) {
    // A renamed day almost always means the same workout, while a replaced exercise usually is a different movement.
    val selected = remember(options) {
        mutableStateListOf<HistoryChange>().apply { addAll(options.map { it.first }.filterIsInstance<DayHistoryRename>()) }
    }
    val language = LocalExerciseLanguage.current
    AlertDialog(
        onDismissRequest = { if (!saving) onDismiss() },
        title = { Text(stringResource(R.string.history_title)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(stringResource(R.string.history_description), style = MaterialTheme.typography.bodyMedium)
                if (options.any { it.first is ExerciseHistoryMove }) {
                    Text(stringResource(R.string.history_exercise_hint), style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                options.forEach { (change, count) ->
                    val label = when (change) {
                        is DayHistoryRename -> stringResource(R.string.history_day_label,
                            workoutDayName(change.from), workoutDayName(change.to))
                        is ExerciseHistoryMove -> stringResource(R.string.history_exercise_label,
                            workoutDayName(change.dayName), change.from.localizedName(language), change.to.localizedName(language))
                    }
                    val checked = change in selected
                    Row(Modifier.fillMaxWidth().clickable(role = Role.Checkbox) {
                        if (checked) selected.remove(change) else selected.add(change)
                    }, verticalAlignment = Alignment.CenterVertically) {
                        Checkbox(checked = checked, onCheckedChange = null)
                        Spacer(Modifier.width(8.dp))
                        Column {
                            Text(label, style = MaterialTheme.typography.bodyMedium)
                            Text(pluralStringResource(R.plurals.history_log_count, count, count),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(onClick = { onConfirm(selected.toList()) }, enabled = !saving) {
                Text(if (saving) stringResource(R.string.saving) else stringResource(R.string.save_routine))
            }
        },
        dismissButton = { TextButton(onClick = onDismiss, enabled = !saving) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun ConfirmDialog(
    title: String, text: String, confirm: String, dismiss: String, onConfirm: () -> Unit, onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { Button(onClick = onConfirm) { Text(confirm) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(dismiss) } },
    )
}

@Composable
internal fun exerciseTarget(exercise: Exercise): String {
    val timed = exercise.targetReps.endsWith(" sn")
    return pluralStringResource(
        if (timed) R.plurals.timed_set_target else R.plurals.set_target,
        exercise.targetSets, exercise.targetSets, exercise.targetReps.removeSuffix(" sn"),
    )
}

/** Returns an error for a custom exercise name, or null when it can be used. */
private fun customNameError(name: String, exerciseId: String?, draft: RoutineDraft): Int? {
    val label = name.trim()
    if (label.isEmpty()) return R.string.exercise_name_required
    if (RoutineDraft.nameMatchesLibrary(label)) return R.string.custom_name_taken
    val turkish = Locale.forLanguageTag("tr-TR")
    val clash = draft.days.flatMap { it.exercises }
        .any { it.id != exerciseId && it.displayName.trim().lowercase(turkish) == label.lowercase(turkish) }
    return if (clash) R.string.custom_name_in_use else null
}

private fun RoutineProblem.message(): Int = when (this) {
    RoutineProblem.NO_DAYS -> R.string.problem_no_days
    RoutineProblem.TOO_MANY_DAYS -> R.string.problem_too_many_days
    RoutineProblem.BLANK_DAY_NAME -> R.string.problem_blank_day_name
    RoutineProblem.DUPLICATE_DAY_NAME -> R.string.problem_duplicate_day_name
    RoutineProblem.EMPTY_DAY -> R.string.problem_empty_day
    RoutineProblem.TOO_MANY_EXERCISES -> R.string.problem_too_many_exercises
    RoutineProblem.DUPLICATE_EXERCISE_NAME -> R.string.problem_duplicate_exercise_name
    RoutineProblem.INVALID_TARGET -> R.string.problem_invalid_target
}
