package com.mcclabs.gimmer.data

import java.util.Locale

/** A way existing logs can follow an edit. Nothing moves unless the user confirms it. */
sealed interface HistoryChange

/** Logs saved for [from] on [dayName] can be relabelled as [to]. */
data class ExerciseHistoryMove(val dayName: String, val from: Exercise, val to: Exercise) : HistoryChange

/** Logs saved under the old day name can follow a renamed day. */
data class DayHistoryRename(val from: String, val to: String) : HistoryChange

data class RoutineHistoryChanges(
    val exercises: List<ExerciseHistoryMove> = emptyList(),
    val days: List<DayHistoryRename> = emptyList(),
) {
    constructor(selected: Collection<HistoryChange>) :
        this(selected.filterIsInstance<ExerciseHistoryMove>(), selected.filterIsInstance<DayHistoryRename>())
}

enum class RoutineProblem { NO_DAYS, TOO_MANY_DAYS, BLANK_DAY_NAME, DUPLICATE_DAY_NAME, EMPTY_DAY, TOO_MANY_EXERCISES,
    DUPLICATE_EXERCISE_NAME, INVALID_TARGET }

/** A recorded swap of an exercise that existed in the saved routine for another one on the same day. */
internal data class ExerciseReplacement(val dayId: String, val fromId: String, val toId: String)

/**
 * Immutable editing state for the routine editor. Every operation returns a new draft, so the screen can keep it in a
 * StateFlow and the logic can be unit tested without Android.
 */
internal data class RoutineDraft(
    val original: List<WorkoutDay>,
    val days: List<WorkoutDay> = original,
    val replacements: List<ExerciseReplacement> = emptyList(),
) {
    val hasChanges: Boolean get() = days != original

    fun day(id: String): WorkoutDay? = days.firstOrNull { it.id == id }

    fun addDay(name: String, programName: String): Pair<RoutineDraft, String> {
        val taken = days.map { it.id }.toSet() + original.map { it.id }
        val id = generateSequence(days.size + 1) { it + 1 }.map { "day_$it" }.first { it !in taken }
        return copy(days = days + WorkoutDay(id, name.trim(), programName.trim(), emptyList())) to id
    }

    fun removeDay(dayId: String) =
        copy(days = days.filterNot { it.id == dayId }, replacements = replacements.filterNot { it.dayId == dayId })

    fun moveDay(dayId: String, offset: Int): RoutineDraft {
        val index = days.indexOfFirst { it.id == dayId }
        val target = index + offset
        if (index < 0 || target !in days.indices) return this
        return copy(days = days.toMutableList().apply { add(target, removeAt(index)) })
    }

    fun renameDay(dayId: String, name: String, programName: String) =
        updateDay(dayId) { it.copy(name = name, programName = programName) }

    fun addExercise(dayId: String, exercise: Exercise) = updateDay(dayId) { day ->
        if (day.exercises.any { it.id == exercise.id }) day else day.copy(exercises = day.exercises + exercise)
    }.withSharedDetails(exercise)

    fun removeExercise(dayId: String, exerciseId: String) = updateDay(dayId) { day ->
        day.copy(exercises = day.exercises.filterNot { it.id == exerciseId },
            pairs = day.pairs.filterNot { exerciseId == it.firstId || exerciseId == it.secondId })
    }.copy(replacements = replacements.filterNot { it.dayId == dayId && it.toId == exerciseId })

    fun updateTargets(dayId: String, exerciseId: String, targetSets: Int, targetReps: String) = updateDay(dayId) { day ->
        day.copy(exercises = day.exercises.map {
            if (it.id == exerciseId) it.copy(targetSets = targetSets, targetReps = targetReps.trim()) else it
        })
    }

    /** Renaming or retyping a custom exercise updates it on every day, because the routine requires consistency. */
    fun updateCustomExercise(exerciseId: String, name: String, muscleGroup: String, isCompound: Boolean,
        isBarbell: Boolean): RoutineDraft {
        if (exerciseId in ExerciseLibrary.byId) return this
        val label = name.trim()
        return copy(days = days.map { day ->
            day.copy(exercises = day.exercises.map {
                if (it.id == exerciseId) it.copy(name = label, displayName = label, muscleGroup = muscleGroup,
                    isCompound = isCompound, isBarbell = isBarbell) else it
            })
        })
    }

    /** Swaps an exercise in place. Its slot, targets and A1/A2 pair stay the same. */
    fun replaceExercise(dayId: String, exerciseId: String, replacement: Exercise): RoutineDraft {
        val day = day(dayId) ?: return this
        val current = day.exercises.firstOrNull { it.id == exerciseId } ?: return this
        if (exerciseId == replacement.id || day.exercises.any { it.id == replacement.id }) return this
        val swapped = replacement.copy(targetSets = current.targetSets, targetReps = current.targetReps)
        val updated = updateDay(dayId) {
            it.copy(
                exercises = it.exercises.map { exercise -> if (exercise.id == exerciseId) swapped else exercise },
                pairs = it.pairs.map { pair ->
                    ExercisePair(if (pair.firstId == exerciseId) swapped.id else pair.firstId,
                        if (pair.secondId == exerciseId) swapped.id else pair.secondId)
                },
            )
        }.withSharedDetails(swapped)

        val existing = replacements.firstOrNull { it.dayId == dayId && it.toId == exerciseId }
        val fromId = existing?.fromId ?: exerciseId.takeIf { id ->
            original.firstOrNull { it.id == dayId }?.exercises?.any { it.id == id } == true
        }
        val others = replacements - listOfNotNull(existing).toSet()
        val next = if (fromId == null || fromId == swapped.id) others
            else others + ExerciseReplacement(dayId, fromId, swapped.id)
        return updated.copy(replacements = next)
    }

    /** Moves the exercise's block (a single exercise or an A1/A2 pair) up or down by one block. */
    fun moveExercise(dayId: String, exerciseId: String, offset: Int) = updateDay(dayId) { day ->
        val blocks = day.blocks()
        val index = blocks.indexOfFirst { block -> block.any { it.id == exerciseId } }
        val target = index + offset
        if (index < 0 || target !in blocks.indices) day
        else day.copy(exercises = blocks.toMutableList().apply { add(target, removeAt(index)) }.flatten())
    }

    /** Pairs an unpaired exercise with the next unpaired one, or splits the pair it belongs to. */
    fun togglePair(dayId: String, exerciseId: String) = updateDay(dayId) { day ->
        val pair = day.pairs.firstOrNull { exerciseId == it.firstId || exerciseId == it.secondId }
        if (pair != null) return@updateDay day.copy(pairs = day.pairs - pair)
        val next = day.nextPairPartner(exerciseId) ?: return@updateDay day
        day.copy(pairs = day.pairs + ExercisePair(exerciseId, next.id))
    }

    fun problems(): List<RoutineProblem> = buildList {
        if (days.isEmpty()) add(RoutineProblem.NO_DAYS)
        if (days.size > MAX_DAYS) add(RoutineProblem.TOO_MANY_DAYS)
        if (days.any { it.name.isBlank() || it.programName.isBlank() }) add(RoutineProblem.BLANK_DAY_NAME)
        if (days.map { it.name.trim().lowercase(TURKISH) }.let { it.size != it.toSet().size }) {
            add(RoutineProblem.DUPLICATE_DAY_NAME)
        }
        if (days.any { it.exercises.isEmpty() }) add(RoutineProblem.EMPTY_DAY)
        if (days.any { it.exercises.size > MAX_EXERCISES }) add(RoutineProblem.TOO_MANY_EXERCISES)
        val namesById = days.flatMap { it.exercises }.groupBy { it.displayName.trim().lowercase(TURKISH) }
            .mapValues { (_, exercises) -> exercises.map { it.id }.toSet() }
        if (namesById.values.any { it.size > 1 }) add(RoutineProblem.DUPLICATE_EXERCISE_NAME)
        if (days.flatMap { it.exercises }.any { it.targetSets !in 1..MAX_SETS || !RoutineCodec.isValidTarget(it.targetReps) }) {
            add(RoutineProblem.INVALID_TARGET)
        }
    }

    /** History that could follow the edits. The repository drops entries with no matching logs before asking. */
    fun historyChanges(): RoutineHistoryChanges {
        val originalDays = original.associateBy { it.id }
        val renames = days.mapNotNull { day ->
            val before = originalDays[day.id] ?: return@mapNotNull null
            DayHistoryRename(before.name, day.name.trim()).takeIf { it.from != it.to }
        }
        val moves = replacements.mapNotNull { replacement ->
            val before = originalDays[replacement.dayId] ?: return@mapNotNull null
            val after = day(replacement.dayId) ?: return@mapNotNull null
            val from = before.exercises.firstOrNull { it.id == replacement.fromId } ?: return@mapNotNull null
            val to = after.exercises.firstOrNull { it.id == replacement.toId } ?: return@mapNotNull null
            if (after.exercises.any { it.id == from.id }) null else ExerciseHistoryMove(before.name, from, to)
        }
        return RoutineHistoryChanges(moves, renames)
    }

    /** Trims labels and orders paired exercises next to each other, as the saved routine expects. */
    fun normalized(): List<WorkoutDay> = days.map { day ->
        day.copy(name = day.name.trim(), programName = day.programName.trim())
            .withPairs(*day.pairs.map { it.firstId to it.secondId }.toTypedArray())
    }

    private fun updateDay(dayId: String, transform: (WorkoutDay) -> WorkoutDay) =
        copy(days = days.map { if (it.id == dayId) transform(it) else it })

    /** An exercise used on several days must share its name and type, so adopt the existing copy's details. */
    private fun withSharedDetails(exercise: Exercise): RoutineDraft {
        val shared = days.flatMap { it.exercises }.firstOrNull { it.id == exercise.id && it != exercise } ?: return this
        if (shared.copy(targetSets = exercise.targetSets, targetReps = exercise.targetReps) == exercise) return this
        return copy(days = days.map { day ->
            day.copy(exercises = day.exercises.map {
                if (it.id == exercise.id) it.copy(name = shared.name, displayName = shared.displayName,
                    muscleGroup = shared.muscleGroup, isCompound = shared.isCompound, isBarbell = shared.isBarbell)
                else it
            })
        })
    }

    companion object {
        const val MAX_DAYS = 7
        const val MAX_EXERCISES = 40
        const val MAX_SETS = 20
        private val TURKISH: Locale = Locale.forLanguageTag("tr-TR")

        fun customExercise(name: String, muscleGroup: String, isCompound: Boolean, isBarbell: Boolean,
            takenIds: Set<String>, targetSets: Int = 3, targetReps: String = if (isCompound) "8-12" else "10-15"):
            Exercise {
            val label = name.trim()
            val base = "custom_" + customSlug(label).ifEmpty { "exercise" }.take(60)
            val id = generateSequence(1) { it + 1 }.map { if (it == 1) base else "${base}_$it" }
                .first { it !in takenIds && it !in ExerciseLibrary.byId }
            return Exercise(id, label, targetSets, targetReps, muscleGroup, isCompound, isBarbell, label)
        }

        /** Custom names must not shadow a built-in exercise, so users pick the built-in one instead. */
        fun nameMatchesLibrary(name: String): Boolean {
            val label = name.trim().lowercase(TURKISH)
            return ExerciseLibrary.definitions.any {
                it.turkishName.lowercase(TURKISH) == label || it.name.lowercase(TURKISH) == label
            }
        }

        private val TRANSLITERATION = mapOf('ç' to 'c', 'ğ' to 'g', 'ı' to 'i', 'ö' to 'o', 'ş' to 's', 'ü' to 'u',
            'â' to 'a', 'î' to 'i', 'û' to 'u')

        private fun customSlug(name: String): String = buildString {
            for (original in name.lowercase(TURKISH)) {
                val char = TRANSLITERATION[original] ?: original
                if (char in 'a'..'z' || char in '0'..'9') append(char)
                else if (isNotEmpty() && last() != '_') append('_')
            }
        }.trim('_')
    }
}

/** Exercises grouped so that an A1/A2 pair moves as one unit. */
internal fun WorkoutDay.blocks(): List<List<Exercise>> {
    val secondByFirst = pairs.associate { it.firstId to it.secondId }
    val seconds = pairs.map { it.secondId }.toSet()
    return exercises.filterNot { it.id in seconds }.map { exercise ->
        listOfNotNull(exercise, secondByFirst[exercise.id]?.let { id -> exercises.firstOrNull { it.id == id } })
    }
}

/** The exercise right after [exerciseId] when both are unpaired, which makes them eligible to become A1/A2. */
internal fun WorkoutDay.nextPairPartner(exerciseId: String): Exercise? {
    val paired = pairs.flatMap { listOf(it.firstId, it.secondId) }.toSet()
    if (exerciseId in paired) return null
    val index = exercises.indexOfFirst { it.id == exerciseId }
    return exercises.getOrNull(index + 1)?.takeIf { index >= 0 && it.id !in paired }
}
