package com.mcclabs.gimmer.data

internal data class ExerciseDefinition(
    val id: String,
    val name: String,
    val turkishName: String,
    val muscleGroup: String,
    val isCompound: Boolean = false,
    val isBarbell: Boolean = false,
) {
    val defaultReps: String get() = if (isCompound) "8-12" else "10-15"

    fun toExercise(targetSets: Int = 3, targetReps: String = defaultReps) =
        Exercise(id, name, targetSets, targetReps, muscleGroup, isCompound, isBarbell, turkishName)
}

/**
 * Every exercise Gimmer knows by ID. Exercises that the default program no longer uses stay here,
 * so older logs, backups and imported routines keep their names and muscle groups.
 */
internal object ExerciseLibrary {
    const val CHEST = "Göğüs"
    const val BACK = "Sırt"
    const val SHOULDERS = "Omuz"
    const val BICEPS = "Ön Kol"
    const val TRICEPS = "Arka Kol"
    const val LEGS = "Bacak"
    const val ABS = "Karın"
    const val OTHER = "Diğer"

    val muscleGroups = listOf(CHEST, BACK, SHOULDERS, BICEPS, TRICEPS, LEGS, ABS, OTHER)

    val definitions = listOf(
        // Chest
        compound("machine_chest_press", "Machine Chest Press", "Makinede göğüs itişi", CHEST),
        compound("incline_db_press", "Incline DB Press", "Eğimli sehpada dambılla göğüs itişi", CHEST),
        compound("incline_smith_press", "Incline Smith Press", "Eğimli kızaklı barda göğüs itişi", CHEST),
        compound("barbell_bench_press", "Barbell Bench Press", "Düz sehpada barla göğüs itişi", CHEST, barbell = true),
        compound("db_bench_press", "DB Bench Press", "Düz sehpada dambılla göğüs itişi", CHEST),
        compound("assisted_dip", "Assisted Dip", "Destekli paralel bar iniş-çıkışı", CHEST),
        compound("push_up", "Push-up", "Şınav", CHEST),
        isolation("high_to_low_cable_fly", "High-to-Low Cable Fly", "Yukarıdan aşağı kablolu göğüs açışı", CHEST),
        isolation("low_to_high_cable_fly", "Low-to-High Cable Fly", "Aşağıdan yukarı kablolu göğüs açışı", CHEST),
        isolation("cable_fly", "Cable Fly", "Kablolu göğüs açışı", CHEST),
        isolation("pec_deck", "Pec Deck", "Makinede göğüs açışı", CHEST),
        // Back
        compound("lat_pulldown", "Lat Pulldown", "Üst makarada sırt çekişi", BACK),
        compound("close_grip_lat_pulldown", "Close-Grip Lat Pulldown", "Dar tutuşla üst makara çekişi", BACK),
        compound("assisted_pull_up", "Assisted Pull-up", "Destekli barfiks", BACK),
        compound("pull_up", "Pull-up", "Barfiks", BACK),
        compound("chin_up", "Chin-up", "Ters tutuşla barfiks", BACK),
        compound("seated_cable_row", "Seated Cable Row", "Oturarak kablolu sırt çekişi", BACK),
        compound("single_arm_cable_row", "Single-Arm Cable Row", "Tek kolla kablolu sırt çekişi", BACK),
        compound("chest_supported_row", "Chest-Supported Row", "Göğüs destekli sırt çekişi", BACK),
        compound("machine_row", "Machine Row", "Makinede sırt çekişi", BACK),
        compound("one_arm_db_row", "One-Arm DB Row", "Tek kolla dambıl çekişi", BACK),
        compound("barbell_row", "Barbell Row", "Barla eğilerek sırt çekişi", BACK, barbell = true),
        isolation("straight_arm_pulldown", "Straight-Arm Pulldown", "Düz kolla üst makara çekişi", BACK),
        isolation("db_shrug", "DB Shrug", "Dambılla omuz silkme", BACK),
        // Shoulders
        compound("seated_db_shoulder_press", "Seated DB Shoulder Press", "Oturarak dambılla omuz itişi", SHOULDERS),
        compound("machine_shoulder_press", "Machine Shoulder Press", "Makinede omuz itişi", SHOULDERS),
        compound("arnold_press", "Arnold Press", "Arnold omuz itişi", SHOULDERS),
        compound("overhead_press", "Barbell Overhead Press", "Ayakta barla omuz itişi", SHOULDERS, barbell = true),
        isolation("db_lateral_raise", "DB Lateral Raise", "Dambılla yana omuz açışı", SHOULDERS),
        isolation("cable_lateral_raise", "Cable Lateral Raise", "Kablolu yana omuz açışı", SHOULDERS),
        isolation("face_pull", "Face Pull", "Yüze doğru halat çekişi", SHOULDERS),
        isolation("reverse_pec_deck", "Reverse Pec Deck", "Makinede ters omuz açışı", SHOULDERS),
        isolation("rear_delt_fly", "Rear Delt Fly", "Dambılla arka omuz açışı", SHOULDERS),
        // Biceps and forearms
        isolation("incline_db_curl", "Incline DB Curl", "Eğimli sehpada dambılla kol bükme", BICEPS),
        isolation("hammer_curl", "Hammer Curl", "Çekiç tutuşla kol bükme", BICEPS),
        isolation("ez_preacher_curl", "EZ Preacher Curl", "Dirsek destekli kıvrımlı barla kol bükme", BICEPS),
        isolation("reverse_grip_ez_curl", "Reverse-Grip EZ Curl", "Kıvrımlı barla ters tutuşta kol bükme", BICEPS),
        isolation("wrist_curl_reverse", "Wrist Curl + Reverse", "Bilek bükme ve ters bilek bükme", BICEPS),
        isolation("barbell_curl", "Barbell Curl", "Barla kol bükme", BICEPS),
        isolation("cable_curl", "Cable Curl", "Kablolu kol bükme", BICEPS),
        isolation("bayesian_curl", "Bayesian Cable Curl", "Arkadan kablolu kol bükme", BICEPS),
        // Triceps
        isolation("overhead_cable_triceps_ext", "Overhead Cable Triceps Ext", "Baş üstü kablolu arka kol açışı", TRICEPS),
        isolation("rope_triceps_pushdown", "Rope Triceps Pushdown", "Halatla arka kol itişi", TRICEPS),
        isolation("overhead_db_extension", "Overhead DB Extension", "Baş üstü dambılla arka kol açışı", TRICEPS),
        isolation("skull_crusher", "EZ Skull Crusher", "Yatarak kıvrımlı barla arka kol açışı", TRICEPS),
        compound("close_grip_bench_press", "Close-Grip Bench Press", "Dar tutuşla barla göğüs itişi", TRICEPS,
            barbell = true),
        // Legs and glutes
        compound("hack_squat", "Hack Squat", "Kızaklı çömelme", LEGS),
        compound("leg_press", "Leg Press", "Makinede bacak itişi", LEGS),
        compound("back_squat", "Back Squat", "Barla çömelme", LEGS, barbell = true),
        compound("goblet_squat", "Goblet Squat", "Göğüste dambılla çömelme", LEGS),
        compound("bulgarian_split_squat", "Bulgarian Split Squat", "Bulgar tek bacak çömelmesi", LEGS),
        compound("walking_lunge", "Walking Lunge", "Yürüyerek hamle", LEGS),
        compound("romanian_deadlift", "Romanian Deadlift", "Rumen yerden çekişi", LEGS, barbell = true),
        compound("deadlift", "Deadlift", "Yerden barla kaldırış", LEGS, barbell = true),
        compound("hip_thrust", "Hip Thrust", "Barla kalça itişi", LEGS, barbell = true),
        isolation("leg_extension", "Leg Extension", "Makinede diz açışı", LEGS),
        isolation("seated_leg_curl", "Seated Leg Curl", "Oturarak diz bükme", LEGS),
        isolation("lying_leg_curl", "Lying Leg Curl", "Yatarak diz bükme", LEGS),
        isolation("hip_adduction", "Hip Adduction", "İç bacak kapama", LEGS),
        isolation("hip_abduction", "Hip Abduction", "Dış bacak açışı", LEGS),
        isolation("standing_calf_raise", "Standing Calf Raise", "Ayakta topuk kaldırma", LEGS),
        isolation("seated_calf_raise", "Seated Calf Raise", "Oturarak topuk kaldırma", LEGS),
        // Abs
        isolation("cable_crunch", "Cable Crunch", "Kablolu mekik", ABS),
        isolation("reverse_crunch", "Reverse Crunch", "Ters mekik", ABS),
        isolation("hanging_knee_raise", "Hanging Knee Raise", "Asılı diz çekme", ABS),
        isolation("ab_wheel", "Ab Wheel", "Karın tekerleği", ABS),
        isolation("pallof_press", "Pallof Press", "Kablolu dönmeye direnç itişi", ABS),
        isolation("side_plank", "Side Plank", "Yan karın duruşu", ABS),
    )

    val byId: Map<String, ExerciseDefinition> = definitions.associateBy { it.id }

    private fun compound(id: String, name: String, turkishName: String, group: String, barbell: Boolean = false) =
        ExerciseDefinition(id, name, turkishName, group, isCompound = true, isBarbell = barbell)

    private fun isolation(id: String, name: String, turkishName: String, group: String) =
        ExerciseDefinition(id, name, turkishName, group)
}

object ExerciseMetadata {
    fun isCompound(id: String): Boolean = ExerciseLibrary.byId[id]?.isCompound ?: false
    fun isBarbell(id: String): Boolean = ExerciseLibrary.byId[id]?.isBarbell ?: false
    fun turkishName(id: String): String? = ExerciseLibrary.byId[id]?.turkishName
    fun muscleGroup(id: String): String = ExerciseLibrary.byId[id]?.muscleGroup ?: ExerciseLibrary.OTHER
}
