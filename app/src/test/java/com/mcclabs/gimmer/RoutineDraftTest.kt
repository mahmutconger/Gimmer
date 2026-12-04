package com.mcclabs.gimmer

import com.mcclabs.gimmer.data.DayHistoryRename
import com.mcclabs.gimmer.data.ExerciseHistoryMove
import com.mcclabs.gimmer.data.ExercisePair
import com.mcclabs.gimmer.data.RoutineCodec
import com.mcclabs.gimmer.data.RoutineDraft
import com.mcclabs.gimmer.data.RoutineProblem
import com.mcclabs.gimmer.data.WorkoutCatalog
import org.junit.Assert.*
import org.junit.Test

class RoutineDraftTest {
    private val draft = RoutineDraft(WorkoutCatalog.days)
    private val monday = WorkoutCatalog.days.first()
    private fun library(id: String) = WorkoutCatalog.exercisesById.getValue(id)

    @Test fun unchangedDraftHasNoChangesOrProblems() {
        assertFalse(draft.hasChanges)
        assertEquals(emptyList<RoutineProblem>(), draft.problems())
        assertEquals(WorkoutCatalog.days, draft.normalized())
        assertTrue(draft.historyChanges().exercises.isEmpty() && draft.historyChanges().days.isEmpty())
    }

    @Test fun addingAndRemovingExercisesKeepsPairsValid() {
        val added = draft.addExercise(monday.id, library("hammer_curl"))
        assertEquals("hammer_curl", added.day(monday.id)!!.exercises.last().id)
        assertEquals(added.days, added.addExercise(monday.id, library("hammer_curl")).days)

        val removed = added.removeExercise(monday.id, "lat_pulldown")
        val day = removed.day(monday.id)!!
        assertFalse(day.exercises.any { it.id == "lat_pulldown" })
        assertFalse(day.pairs.any { it.firstId == "machine_chest_press" })
        assertEquals(removed.normalized(), RoutineCodec.decode(RoutineCodec.encode(removed.normalized())))
    }

    @Test fun pairsMoveAsOneBlockAndCanBeToggled() {
        val moved = draft.moveExercise(monday.id, "lat_pulldown", 1)
        assertEquals(listOf("incline_db_press", "seated_cable_row", "machine_chest_press", "lat_pulldown"),
            moved.day(monday.id)!!.exercises.take(4).map { it.id })
        assertEquals(draft.days, draft.moveExercise(monday.id, "machine_chest_press", -1).days)

        val split = draft.togglePair(monday.id, "machine_chest_press")
        assertFalse(split.day(monday.id)!!.pairs.any { it.firstId == "machine_chest_press" })
        val rejoined = split.togglePair(monday.id, "machine_chest_press")
        assertTrue(ExercisePair("machine_chest_press", "lat_pulldown") in rejoined.day(monday.id)!!.pairs)
        // The last exercise has no unpaired neighbour, so it cannot start a pair.
        assertEquals(draft.days, draft.togglePair(monday.id, "overhead_cable_triceps_ext").days)
    }

    @Test fun replacingKeepsSlotTargetsAndPairAndOffersHistoryOnlyForSavedExercises() {
        val replaced = draft.replaceExercise(monday.id, "lat_pulldown", library("close_grip_lat_pulldown"))
        val day = replaced.day(monday.id)!!
        val swapped = day.exercises[1]
        assertEquals("close_grip_lat_pulldown", swapped.id)
        assertEquals(3 to "8-12", swapped.targetSets to swapped.targetReps)
        assertTrue(ExercisePair("machine_chest_press", "close_grip_lat_pulldown") in day.pairs)
        assertEquals(listOf(ExerciseHistoryMove("Pazartesi", library("lat_pulldown").copy(targetReps = "8-12"), swapped)),
            replaced.historyChanges().exercises)

        // Replacing twice still points the original exercise's history at the final choice.
        val twice = replaced.replaceExercise(monday.id, "close_grip_lat_pulldown", library("pull_up"))
        assertEquals(listOf("lat_pulldown" to "pull_up"), twice.historyChanges().exercises.map { it.from.id to it.to.id })
        // Going back to the original exercise leaves nothing to move.
        val back = twice.replaceExercise(monday.id, "pull_up", library("lat_pulldown"))
        assertTrue(back.historyChanges().exercises.isEmpty())
        // A newly added exercise has no saved history, so replacing it offers nothing.
        val fresh = draft.addExercise(monday.id, library("hammer_curl")).replaceExercise(monday.id, "hammer_curl", library("cable_curl"))
        assertTrue(fresh.historyChanges().exercises.isEmpty())
    }

    @Test fun renamingDaysOffersDayHistoryAndValidatesNames() {
        val renamed = draft.renameDay(monday.id, "Pazartesi sabah", "Üst A")
        assertEquals(listOf(DayHistoryRename("Pazartesi", "Pazartesi sabah")), renamed.historyChanges().days)

        val duplicate = draft.renameDay(monday.id, "salı", "Üst A")
        assertTrue(RoutineProblem.DUPLICATE_DAY_NAME in duplicate.problems())
        assertTrue(RoutineProblem.BLANK_DAY_NAME in draft.renameDay(monday.id, " ", "Üst A").problems())
    }

    @Test fun daysCanBeAddedMovedAndRemoved() {
        val (added, id) = draft.addDay("Çarşamba", "Kol")
        assertTrue(RoutineProblem.EMPTY_DAY in added.problems())
        val filled = added.addExercise(id, library("hammer_curl")).moveDay(id, -2)
        assertEquals(listOf("Pazartesi", "Salı", "Çarşamba", "Perşembe", "Cuma"), filled.days.map { it.name })
        assertEquals(emptyList<RoutineProblem>(), filled.problems())
        assertEquals(filled.normalized(), RoutineCodec.decode(RoutineCodec.encode(filled.normalized())))
        assertEquals(WorkoutCatalog.days, filled.removeDay(id).days)
        assertTrue(RoutineProblem.NO_DAYS in draft.copy(days = emptyList()).problems())
    }

    @Test fun customExercisesGetSafeUniqueIdsAndStayConsistentAcrossDays() {
        val first = RoutineDraft.customExercise("Kablolu kalça açışı", "Bacak", isCompound = false, isBarbell = false,
            takenIds = emptySet())
        assertEquals("custom_kablolu_kalca_acisi", first.id)
        val second = RoutineDraft.customExercise("Kablolu kalça açışı!", "Bacak", false, false, setOf(first.id))
        assertEquals("custom_kablolu_kalca_acisi_2", second.id)
        assertTrue(RoutineDraft.nameMatchesLibrary("makinede GÖĞÜS itişi"))
        assertFalse(RoutineDraft.nameMatchesLibrary("Kablolu kalça açışı"))

        val tuesday = WorkoutCatalog.days[1].id
        val edited = draft.addExercise(monday.id, first).addExercise(tuesday, first.copy(targetSets = 2))
            .updateCustomExercise(first.id, "Kablolu dış kalça", "Bacak", isCompound = true, isBarbell = false)
        val copies = edited.days.flatMap { it.exercises }.filter { it.id == first.id }
        assertEquals(2, copies.size)
        assertTrue(copies.all { it.displayName == "Kablolu dış kalça" && it.isCompound })
        assertEquals(listOf(3, 2), copies.map { it.targetSets })
        assertEquals(edited.normalized(), RoutineCodec.decode(RoutineCodec.encode(edited.normalized())))
        // Built-in exercises cannot be renamed.
        assertEquals(draft, draft.updateCustomExercise("lat_pulldown", "X", "Sırt", true, false))
    }

    @Test fun invalidTargetsAreReported() {
        val invalid = draft.updateTargets(monday.id, "lat_pulldown", 3, "12-8")
        assertTrue(RoutineProblem.INVALID_TARGET in invalid.problems())
        assertTrue(RoutineCodec.isValidTarget("30-45 sn"))
        assertFalse(RoutineCodec.isValidTarget("abc"))
    }
}
