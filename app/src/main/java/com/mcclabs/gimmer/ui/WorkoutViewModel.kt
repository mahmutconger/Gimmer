package com.mcclabs.gimmer.ui

import android.app.Application
import android.net.Uri
import android.os.Build
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import com.mcclabs.gimmer.Language
import com.mcclabs.gimmer.LanguagePreferences
import com.mcclabs.gimmer.R
import com.mcclabs.gimmer.data.*
import com.mcclabs.gimmer.backup.*
import java.time.LocalDate
import java.time.Instant
import java.time.YearMonth
import java.time.ZoneId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal class UiMessage(val id: Int, vararg val arguments: Any)

data class LogFilter(val query: String = "", val day: String = "", val muscle: String = "",
    val includeWarmups: Boolean = false)

internal fun workingSetVolume(logs: List<WorkoutLog>): Double =
    logs.sumOf { if (it.isWarmup) 0.0 else it.weight * it.reps * it.sets }

internal data class ExerciseHistory(
    val logs: List<WorkoutLog>,
    val workingSets: Long,
    val volume: Double,
    val first: WorkoutLog?,
    val last: WorkoutLog?,
    val dailyProgress: List<DailyExerciseProgress>,
)

internal data class DailyExerciseProgress(val date: LocalDate, val weight: Double, val reps: Int)

internal data class DriveRestoreOptions(val files: List<DriveBackupFile>, val deviceFileName: String)

internal fun dailyExerciseProgress(logs: List<WorkoutLog>, zone: ZoneId): List<DailyExerciseProgress> {
    val bestByDay = sortedMapOf<LocalDate, WorkoutLog>()
    for (log in logs) {
        if (log.isWarmup) continue
        val date = Instant.ofEpochMilli(log.dateTimestamp).atZone(zone).toLocalDate()
        val previous = bestByDay[date]
        if (previous == null || log.weight > previous.weight ||
            (log.weight == previous.weight && log.reps > previous.reps)) {
            bestByDay[date] = log
        }
    }
    return bestByDay.map { (date, log) -> DailyExerciseProgress(date, log.weight, log.reps) }
}

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)
class WorkoutViewModel(application: Application, savedState: SavedStateHandle) : AndroidViewModel(application) {
    private val languagePreferences = LanguagePreferences(application)
    private val selectedExerciseLanguage = MutableStateFlow(languagePreferences.exerciseLanguage)
    internal val exerciseLanguage = selectedExerciseLanguage.asStateFlow()

    internal fun setExerciseLanguage(language: Language) {
        languagePreferences.exerciseLanguage = language
        selectedExerciseLanguage.value = language
    }

    private val repository = WorkoutRepository(application)
    private val drivePreferences = DriveBackupPreferences.get(application)
    private val eventChannel = Channel<UiMessage>(Channel.BUFFERED)
    internal val messages = eventChannel.receiveAsFlow()
    val restTimer = RestTimer(savedState, viewModelScope) {
        runCatching {
            val vibrator = if (Build.VERSION.SDK_INT >= 31)
                application.getSystemService(VibratorManager::class.java).defaultVibrator
            else application.getSystemService(Vibrator::class.java)
            vibrator.vibrate(VibrationEffect.createOneShot(100, VibrationEffect.DEFAULT_AMPLITUDE))
        }
    }
    val days = repository.routine.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val bodyweights = repository.bodyweights.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val filter = MutableStateFlow(LogFilter())
    private val searchQuery = filter.map { it.query.trim() }.distinctUntilChanged()
        .debounce { if (it.isEmpty()) 0L else 180L }
    private val selectedFilters = filter.map { it.copy(query = "") }.distinctUntilChanged()
    val progressSummaries = combine(searchQuery, selectedFilters, days) { query, options, routine ->
            options.copy(query = query) to routine.orEmpty()
        }.flatMapLatest { (options, routine) ->
            val turkishQuery = options.query.lowercase(Language.Turkish.locale)
            val englishQuery = options.query.lowercase(Language.English.locale)
            val matches = (WorkoutCatalog.exercisesById.values + routine.flatMap { it.exercises })
                .filter { exercise ->
                    options.query.isNotEmpty() && (
                        exercise.displayName.lowercase(Language.Turkish.locale).contains(turkishQuery) ||
                            exercise.name.lowercase(Language.English.locale).contains(englishQuery)
                    )
                }
            repository.summaries(options.query, options.day, options.muscle, options.includeWarmups, matches)
        }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(), null)
    val exportedJson = MutableStateFlow("")
    val cloudBusy = MutableStateFlow(false)
    val savingJson = MutableStateFlow(false)
    val restoringJson = MutableStateFlow(false)
    internal val automaticBackup = drivePreferences.automaticBackup
    internal val restoreOptions = MutableStateFlow<DriveRestoreOptions?>(null)
    private var restoreToken: String? = null

    init {
        val settings = automaticBackup.value
        val account = settings.account
        if (account != null) viewModelScope.launch {
            try {
                scheduleDriveBackup(application, settings.interval)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                drivePreferences.report(account, BackupStatus.FAILED)
            }
        }
    }

    fun workoutLogs(exercise: Exercise, day: String, start: Long, end: Long) =
        repository.workoutLogs(exercise, day, start, end)

    suspend fun latestSet(exercise: Exercise) = repository.latestSet(exercise)

    internal fun monthlyActivity(month: YearMonth, zone: ZoneId): Flow<Map<LocalDate, Long>> {
        val start = month.atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        val end = month.plusMonths(1).atDay(1).atStartOfDay(zone).toInstant().toEpochMilli()
        return repository.activity(start, end).map { rows ->
            val dailySets = mutableMapOf<LocalDate, Long>()
            for (row in rows) {
                val date = Instant.ofEpochMilli(row.dateTimestamp).atZone(zone).toLocalDate()
                dailySets[date] = (dailySets[date] ?: 0L) + row.sets
            }
            dailySets
        }.flowOn(Dispatchers.Default)
    }

    internal fun exerciseHistory(name: String, exerciseId: String?) = selectedFilters.flatMapLatest {
        repository.exerciseLogs(name, it.day, it.muscle, it.includeWarmups, exerciseId)
    }.map { logs ->
        ExerciseHistory(
            logs = logs.asReversed(),
            workingSets = logs.sumOf { if (it.isWarmup) 0L else it.sets.toLong() },
            volume = workingSetVolume(logs),
            first = logs.firstOrNull { !it.isWarmup },
            last = logs.lastOrNull { !it.isWarmup },
            dailyProgress = dailyExerciseProgress(logs, ZoneId.systemDefault()),
        )
    }.flowOn(Dispatchers.Default)

    private fun perform(success: Int, block: suspend () -> Unit) = viewModelScope.launch {
        try { block(); eventChannel.send(UiMessage(success)) }
        catch (error: CancellationException) { throw error }
        catch (error: Exception) { eventChannel.send(UiMessage(R.string.operation_failed)) }
    }

    fun saveWorkout(exercise: Exercise, dayName: String, weight: Double, reps: Int, rir: Int,
        isWarmup: Boolean, note: String?, partner: Exercise? = null, firstInPair: Boolean = false,
        onSaved: (Exercise?) -> Unit) = perform(R.string.set_saved) {
        require(rir in 0..4)
        val now = Instant.now()
        val zone = ZoneId.systemDefault()
        val today = now.atZone(zone).toLocalDate()
        val next = partner?.takeUnless { isWarmup }?.takeIf {
            repository.countWorkingSets(it, dayName, today.atStartOfDay(zone).toInstant().toEpochMilli(),
                today.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()) < it.targetSets
        }
        repository.save(WorkoutLog(exerciseName = exercise.name, exerciseId = exercise.id,
            isCompound = exercise.isCompound, muscleGroup = exercise.muscleGroup,
            dayName = dayName, weight = weight, sets = 1, reps = reps, rir = rir, isWarmup = isWarmup,
            note = note?.trim()?.ifBlank { null }, dateTimestamp = now.toEpochMilli()))
        if (!firstInPair || next == null) {
            restTimer.startFor(if (!isWarmup && !firstInPair && partner?.isCompound == true) partner else exercise)
        } else {
            restTimer.cancel()
        }
        onSaved(next)
    }
    fun saveBodyweight(weight: Double, onSaved: () -> Unit) = perform(R.string.body_weight_saved) {
        repository.saveBodyweight(BodyweightLog(LocalDate.now().toString(), weight))
        onSaved()
    }
    fun dailyCondition(date: LocalDate) = repository.dailyCondition(date.toString())

    fun saveSleep(date: LocalDate, minutes: Int) = perform(R.string.night_sleep_saved) {
        repository.saveDailyCondition(DailyCondition(date.toString(), minutes))
    }

    fun replaceRoutine(days: List<WorkoutDay>, onSaved: () -> Unit) = perform(R.string.routine_updated) {
        repository.replaceRoutine(days)
        onSaved()
    }

    /** Unsaved editor state. It lives here so a rotation or a trip to another tab keeps the edits. */
    internal val routineDraft = MutableStateFlow<RoutineDraft?>(null)
    internal val savingRoutine = MutableStateFlow(false)

    internal fun startRoutineEdit() {
        if (routineDraft.value == null) days.value?.let { routineDraft.value = RoutineDraft(it) }
    }

    internal fun editRoutine(transform: (RoutineDraft) -> RoutineDraft) = routineDraft.update { it?.let(transform) }

    internal fun loadRecommendedRoutine() =
        editRoutine { it.copy(days = WorkoutCatalog.days, replacements = emptyList()) }

    internal fun discardRoutineEdit() {
        routineDraft.value = null
    }

    internal suspend fun routineHistoryOptions(draft: RoutineDraft) = repository.historyWithLogs(draft.historyChanges())

    internal fun saveRoutineDraft(selected: Collection<HistoryChange>, onSaved: () -> Unit) {
        val draft = routineDraft.value ?: return
        if (!savingRoutine.compareAndSet(expect = false, update = true)) return
        perform(R.string.routine_updated) {
            repository.replaceRoutine(draft.normalized(), RoutineHistoryChanges(selected))
            routineDraft.value = null
            onSaved()
        }.invokeOnCompletion { savingRoutine.value = false }
    }
    fun updateLog(log: WorkoutLog, onSaved: () -> Unit) = perform(R.string.record_updated) {
        repository.update(log); onSaved()
    }
    fun deleteLog(log: WorkoutLog, onDeleted: () -> Unit) = perform(R.string.record_deleted) {
        repository.delete(log); onDeleted()
    }
    fun prepareExport() = perform(R.string.export_complete) { exportedJson.value = repository.exportAsJson() }

    fun saveJsonDocument(uri: Uri) {
        if (!savingJson.compareAndSet(expect = false, update = true)) return
        perform(R.string.json_saved) { writeTextDocument(uri, repository.exportAsJson()) }
            .invokeOnCompletion { savingJson.value = false }
    }

    internal fun saveRoutineDocument(uri: Uri, days: List<WorkoutDay>) {
        if (!savingJson.compareAndSet(expect = false, update = true)) return
        perform(R.string.routine_file_saved) {
            writeTextDocument(uri, withContext(Dispatchers.Default) { RoutineCodec.encode(days) })
        }.invokeOnCompletion { savingJson.value = false }
    }

    internal fun restoreJsonDocument(uri: Uri) {
        if (!restoringJson.compareAndSet(expect = false, update = true)) return
        viewModelScope.launch {
            try {
                val json = readTextDocument(uri, WorkoutRepository.MAX_BACKUP_BYTES)
                val message = if (json == null) UiMessage(R.string.json_file_too_large)
                    else UiMessage(R.string.restore_count, repository.restore(json))
                eventChannel.send(message)
            } catch (error: CancellationException) { throw error }
            catch (_: Exception) { eventChannel.send(UiMessage(R.string.json_restore_failed)) }
            finally { restoringJson.value = false }
        }
    }

    /** Reads a UTF-8 text document picked by the user, or returns null when it exceeds [maxBytes]. */
    internal suspend fun readTextDocument(uri: Uri, maxBytes: Int): String? = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        val bytes = checkNotNull(resolver.openInputStream(uri)).use { input ->
            val output = java.io.ByteArrayOutputStream()
            val buffer = ByteArray(64 * 1024)
            while (true) {
                val count = input.read(buffer)
                if (count < 0) break
                output.write(buffer, 0, count)
                if (output.size() > maxBytes) return@withContext null
            }
            output.toByteArray()
        }
        String(bytes, Charsets.UTF_8).removePrefix("\uFEFF")
    }

    private suspend fun writeTextDocument(uri: Uri, text: String) = withContext(Dispatchers.IO) {
        val resolver = getApplication<Application>().contentResolver
        checkNotNull(resolver.openOutputStream(uri, "wt")).bufferedWriter(Charsets.UTF_8).use { it.write(text) }
    }

    internal val progressPhotos = repository.progressPhotos
    internal val savingPhoto = MutableStateFlow(false)
    internal suspend fun progressPhotoImage(id: String) = repository.photoImage(id)

    internal fun addProgressPhoto(uri: Uri, date: LocalDate) {
        if (!savingPhoto.compareAndSet(expect = false, update = true)) return
        perform(R.string.photo_saved) { repository.addPhoto(uri, date) }
            .invokeOnCompletion { savingPhoto.value = false }
    }

    internal fun changePhotoDate(id: String, date: LocalDate) =
        perform(R.string.photo_date_updated) { repository.updatePhotoDate(id, date) }

    internal fun removeProgressPhoto(id: String) =
        perform(R.string.photo_deleted) { repository.deletePhoto(id) }

    internal fun enableAutomaticBackup(account: String) = driveAction {
        val interval = automaticBackup.value.interval
        drivePreferences.configure(account, interval, resetStatus = true)
        try {
            scheduleDriveBackup(getApplication(), interval, runSoon = true)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            drivePreferences.report(account, BackupStatus.FAILED)
            throw error
        }
        UiMessage(R.string.backup_enabled)
    }

    internal fun disableAutomaticBackup() = driveAction {
        drivePreferences.configure(null, automaticBackup.value.interval)
        scheduleDriveBackup(getApplication(), null)
        UiMessage(R.string.backup_disabled)
    }

    internal fun setBackupInterval(interval: BackupInterval) = driveAction {
        val previous = automaticBackup.value
        if (previous.account != null) scheduleDriveBackup(getApplication(), interval)
        drivePreferences.configure(previous.account, interval)
        null
    }

    internal fun backupToDrive(token: String, account: String?) = driveAction {
        val result = DriveBackupCoordinator.backup(getApplication(), token)
        if (account != null) drivePreferences.report(account, result.status, result.backupTimestamp)
        when (result) {
            DriveBackupOutcome.Empty -> UiMessage(R.string.backup_empty)
            is DriveBackupOutcome.Saved -> if (result.uploaded) UiMessage(R.string.drive_backup_created)
                else UiMessage(R.string.drive_backup_current)
        }
    }

    internal fun listDriveBackups(token: String) = driveAction {
        val files = DriveBackupClient(token).listBackups()
        if (files.isEmpty()) {
            UiMessage(R.string.drive_backup_missing)
        } else {
            val deviceFileName = drivePreferences.deviceFileName()
            restoreToken = token
            restoreOptions.value = DriveRestoreOptions(files, deviceFileName)
            null
        }
    }

    internal fun dismissRestoreOptions() {
        restoreToken = null
        restoreOptions.value = null
    }

    internal fun restoreDriveBackup(fileId: String) {
        val token = restoreToken ?: return
        val file = restoreOptions.value?.files?.firstOrNull { it.id == fileId } ?: return
        driveAction {
            dismissRestoreOptions()
            val count = DriveBackupCoordinator.restore(getApplication(), token, file)
            UiMessage(R.string.restore_count, count)
        }
    }

    private fun driveAction(block: suspend () -> UiMessage?) {
        if (cloudBusy.value) return
        cloudBusy.value = true
        viewModelScope.launch {
            try {
                block()?.let { eventChannel.send(it) }
            } catch (error: CancellationException) { throw error }
            catch (error: Exception) {
                eventChannel.send(UiMessage(R.string.drive_action_failed))
            } finally { cloudBusy.value = false }
        }
    }
}
