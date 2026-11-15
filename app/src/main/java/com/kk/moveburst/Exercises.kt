package com.kk.moveburst

import kotlin.random.Random

enum class Energy(val label: String, val workSeconds: Int, val restSeconds: Int) {
    LOW("🐢 Low", 45, 15),
    MEDIUM("🙂 Okay", 40, 15),
    HIGH("⚡ Wired", 30, 10);

    companion object {
        fun fromKey(key: String?): Energy = entries.firstOrNull { it.name == key } ?: MEDIUM
    }
}

data class Exercise(
    val emoji: String,
    val name: String,
    val cue: String,
    val energies: Set<Energy>,
)

data class Segment(
    val rest: Boolean,
    val seconds: Int,
    val exercise: Exercise?, // null for rest segments
)

private fun ex(emoji: String, name: String, cue: String, vararg energies: Energy) =
    Exercise(emoji, name, cue, energies.toSet())

/** No-equipment moves. Each cue is one short line: nothing to read mid-workout. */
object ExerciseLibrary {
    val all: List<Exercise> = listOf(
        // Gentle moves for low-energy days
        ex("🙆", "Neck rolls", "Slow circles. Then switch direction.", Energy.LOW),
        ex("🤷", "Shoulder shrugs", "Up to your ears, then drop.", Energy.LOW),
        ex("🌀", "Arm circles", "Small to big. Flip direction halfway.", Energy.LOW, Energy.MEDIUM),
        ex("🪑", "Seated marching", "Sit tall, lift knees one at a time.", Energy.LOW),
        ex("🧱", "Wall push-ups", "Hands on the wall, lean in, push away.", Energy.LOW, Energy.MEDIUM),
        ex("🦶", "Calf raises", "Up on your toes, slowly down.", Energy.LOW, Energy.MEDIUM),
        ex("🌈", "Side stretch", "Reach over your head, lean left and right.", Energy.LOW),
        ex("🐈", "Cat-cow", "On all fours: round your back, then arch.", Energy.LOW),
        ex("☀️", "Sun reaches", "Breathe in, reach up. Breathe out, fold.", Energy.LOW),
        ex("⭕", "Hip circles", "Hands on hips, draw big circles.", Energy.LOW),
        ex("🪑", "Chair squats", "Sit down to the chair, stand back up.", Energy.LOW, Energy.MEDIUM),
        ex("🧘", "Forward fold", "Soft knees, let your arms hang.", Energy.LOW),

        // Classic strength moves
        ex("🏋️", "Squats", "Sit back like there's a chair. Chest up.", Energy.MEDIUM, Energy.HIGH),
        ex("🚶", "Alternating lunges", "Step forward, both knees bend, switch.", Energy.MEDIUM),
        ex("💪", "Push-ups", "Knees down is totally fine.", Energy.MEDIUM, Energy.HIGH),
        ex("🌉", "Glute bridges", "On your back, push hips up, squeeze.", Energy.LOW, Energy.MEDIUM),
        ex("🪵", "Plank", "Forearms down, body straight. Breathe.", Energy.MEDIUM),
        ex("↔️", "Side lunges", "Big step to the side, sit into it.", Energy.MEDIUM),
        ex("🦸", "Superman", "Lie on your belly, lift arms and legs.", Energy.MEDIUM),
        ex("🧱", "Wall sit", "Back on the wall, knees bent. Hold it.", Energy.MEDIUM),
        ex("🐕", "Bird dog", "On all fours, reach opposite arm and leg.", Energy.LOW, Energy.MEDIUM),
        ex("🚲", "Bicycle crunches", "Elbow to opposite knee, keep pedaling.", Energy.MEDIUM, Energy.HIGH),
        ex("🪜", "Step-ups", "Use a stair. Up, up, down, down.", Energy.MEDIUM),
        ex("🥁", "Marching in place", "Lift those knees, swing your arms.", Energy.LOW, Energy.MEDIUM),

        // High energy: burn off the restlessness
        ex("⭐", "Jumping jacks", "Arms up, feet out. Find a rhythm.", Energy.HIGH),
        ex("🔥", "High knees", "Run in place, knees up high.", Energy.HIGH),
        ex("💥", "Burpees", "Down, back, up, jump. Go at your pace.", Energy.HIGH),
        ex("⛰️", "Mountain climbers", "Plank position, drive knees in fast.", Energy.HIGH),
        ex("🚀", "Squat jumps", "Squat down, explode up, land soft.", Energy.HIGH),
        ex("⛸️", "Skater hops", "Leap side to side like a speed skater.", Energy.HIGH),
        ex("🏃", "Butt kicks", "Jog in place, heels to your butt.", Energy.HIGH),
        ex("🥊", "Shadow boxing", "Jab, jab, cross. Stay light on your feet.", Energy.MEDIUM, Energy.HIGH),
        ex("👟", "Fast feet", "Tiny quick steps, like the floor is hot.", Energy.HIGH),
        ex("🌟", "Star jumps", "Jump and spread out into a star.", Energy.HIGH),
        ex("🕺", "Dance break", "Any moves. Nobody's watching.", Energy.LOW, Energy.MEDIUM, Energy.HIGH),
        ex("🤸", "Plank jacks", "Plank position, jump your feet in and out.", Energy.HIGH),
    )

    fun pool(energy: Energy): List<Exercise> = all.filter { energy in it.energies }
}

/** Builds a fresh random workout every time so it never gets boring. */
object WorkoutPlan {
    fun build(minutes: Int, energy: Energy, rng: Random): List<Segment> {
        val work = energy.workSeconds
        val rest = energy.restSeconds
        val total = minutes * 60

        val count = maxOf(1, (total + rest) / (work + rest))
        val used = count * work + (count - 1) * rest
        val extra = maxOf(0, (total - used) / count) // spread leftover time evenly

        val pool = ExerciseLibrary.pool(energy)
        val deck = mutableListOf<Exercise>()
        val out = mutableListOf<Segment>()
        var previous: Exercise? = null

        for (i in 0 until count) {
            if (deck.isEmpty()) {
                val shuffled = pool.shuffled(rng).toMutableList()
                if (previous != null && shuffled.size > 1 && shuffled[0] == previous) {
                    val first = shuffled[0]
                    shuffled[0] = shuffled[shuffled.size - 1]
                    shuffled[shuffled.size - 1] = first
                }
                deck.addAll(shuffled)
            }
            val exercise = deck.removeAt(0)
            out.add(Segment(rest = false, seconds = work + extra, exercise = exercise))
            if (i < count - 1) out.add(Segment(rest = true, seconds = rest, exercise = null))
            previous = exercise
        }
        return out
    }

    /** "Not feeling this one": a different move from the same energy pool. */
    fun swapFor(current: Exercise, energy: Energy, rng: Random): Exercise =
        ExerciseLibrary.pool(energy).filter { it != current }.randomOrNull(rng) ?: current
}
