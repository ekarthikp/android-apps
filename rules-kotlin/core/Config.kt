package com.ekarthikp.glassclause.core

/**
 * Tuning data. Everything a designer would want to balance lives here as plain data objects
 * (the equivalent of the design doc's ScriptableObjects); no gameplay class hardcodes these numbers.
 */
class RifleConfig(
    val id: Int,
    val name: String,
    val tagline: String,
    val blurb: String,
    val mags: FloatArray,          // scope magnification stops
    val magSize: Int,
    val reserve: Int,
    val boltCycle: Float,          // seconds between shots
    val reloadTime: Float,
    val adsTime: Float,            // zoom blend time (about 20 frames for a heavy rifle)
    val breathStamina: Float,      // seconds of Hold Breath
    val swayMul: Float,
    val recoilPitch: Float,        // mrad
    val recoilYaw: Float,          // mrad, symmetric
    val muzzleVelocity: Float,     // m/s
    val dragK: Float,              // quadratic drag coefficient (1/m)
    val zeroDist: Float,           // m
    val loudness: Float,           // multiplies how far impacts and glass are heard
    val pierce: Boolean            // goes through glass and thin walls
)

object Rifles {
    val ADJUSTER = RifleConfig(
        0, "The Adjuster", "Standard calibration instrument",
        "Balanced bolt-action. Nothing to learn but the wind.",
        floatArrayOf(1f, 2.5f, 5f, 8f), 5, 15, 1.25f, 2.4f, 0.33f, 4.5f, 1f, 4.5f, 0.9f, 820f, 0.00055f, 200f, 1f, false
    )
    val SUBSONIC = RifleConfig(
        1, "The Subsonic", "Quieter shots tailored for glass shatters",
        "Impacts and breaking glass carry less than half as far. The round is slow: lead moving marks and hold high.",
        floatArrayOf(1f, 2.5f, 5f, 8f), 5, 15, 1.15f, 2.2f, 0.30f, 4.5f, 1f, 3f, 0.6f, 325f, 0.00022f, 200f, 0.45f, false
    )
    val BAROMETER = RifleConfig(
        2, "The Barometer", "Extended Hold Breath for storm gusts",
        "Twice the lungs and a third less sway. Built for the moment the wind drops.",
        floatArrayOf(1f, 3f, 6f, 10f), 5, 15, 1.3f, 2.4f, 0.36f, 9.5f, 0.65f, 4.5f, 0.9f, 850f, 0.0005f, 200f, 1f, false
    )
    val LOOPHOLE = RifleConfig(
        3, "The Loophole", "Wall-piercing rounds for obscured sightlines",
        "Goes through glass and thin walls in one shot. Loud, heavy, four rounds, slow bolt.",
        floatArrayOf(1f, 2.5f, 5f, 8f, 12f), 4, 12, 1.6f, 2.8f, 0.42f, 4f, 1.1f, 7f, 1.4f, 910f, 0.00045f, 200f, 1.5f, true
    )
    val all = arrayOf(ADJUSTER, SUBSONIC, BAROMETER, LOOPHOLE)
    fun byId(id: Int): RifleConfig = all[clampI(id, 0, all.size - 1)]
}

/** Touch pipeline constants: dead zone first, response curve second, sensitivity last. */
class TouchAimConfig(
    val deadzoneDp: Float = 1f,
    val fireDeadzoneDp: Float = 5f,
    val accelStartDps: Float = 150f,   // strictly 1:1 below this thumb speed
    val accelMaxDps: Float = 900f,
    val accelMaxGain: Float = 1.8f,
    val oneEuroFcMin: Float = 4f,
    val oneEuroBeta: Float = 0.05f,
    val gyroDeadzone: Float = 0.012f,  // rad/s
    val gyroLowPassHz: Float = 18f
)

/** Player-facing options, saved between sessions. */
class Settings {
    var sens = 1f
    var gyro = false
    var gyroSens = 1f
    var gyroInvX = false
    var gyroInvY = false
    var haptics = true
    var sound = true
    var hint = true          // ballistic impact pip
    var killcam = 1          // 0 off, 1 normal, 2 always
    var blur = true          // pan motion blur (Android 12+)
    var quality = 3          // 0 low, 1 medium, 2 high, 3 auto
    var lefty = false
    var grain = true
}

object Rider {
    const val NO_FLESH = 1
    const val CONCEALED = 2
    const val SINGLE = 4
    const val HIGH_WIND = 8
    const val NO_HINT = 16
    val all = intArrayOf(NO_FLESH, CONCEALED, SINGLE, HIGH_WIND, NO_HINT)
    fun name(r: Int): String = when (r) {
        NO_FLESH -> "No Direct Flesh Hits"
        CONCEALED -> "Body Concealed"
        SINGLE -> "Single Chambered Round"
        HIGH_WIND -> "High Wind"
        else -> "Iron Calibration"
    }
    fun desc(r: Int): String = when (r) {
        NO_FLESH -> "No round may touch a body, guard or insured."
        CONCEALED -> "The insured's body must end up out of sight: water, ravine or rubble."
        SINGLE -> "One round in the chamber. Reload after every shot, six rounds total."
        HIGH_WIND -> "Wind and gusts are doubled."
        else -> "No ballistic impact pip. Read the mil-dots."
    }
    fun mult(r: Int): Float = when (r) {
        NO_FLESH -> 1.25f
        CONCEALED -> 1.25f
        SINGLE -> 1.5f
        HIGH_WIND -> 1.3f
        else -> 1.2f
    }
}

enum class Weather { CLEAR, RAIN, SNOW, STORM }

/** Lighting and weather for one diorama variant. Colours are baked into the sky, lightmap and relief textures. */
class Atmos(
    val name: String,
    val skyTop: Int, val skyMid: Int, val skyHor: Int,
    val sunX: Float, val sunY: Float, val sunColor: Int, val sunSize: Float,   // sunSize 0 hides the disc
    val lightX: Float, val lightY: Float,          // direction light travels across the facade (y is down)
    val lightColor: Int, val ambient: Int, val shadowLen: Float,
    val fogColor: Int, val fog: Float,
    val weather: Weather, val wet: Float,
    val wind: Float, val gust: Float,
    val night: Float, val lightning: Boolean,
    val rays: Float, val vision: Float,
    val clouds: Float,                             // cloud cover 0..1
    val gradeHi: Int, val gradeLo: Int             // split-tone colours for the film grade
)

object Atmospheres {
    val GOLDEN = Atmos(
        "Golden Hour", rgb(46, 78, 128), rgb(206, 150, 118), rgb(255, 208, 146),
        0.15f, 0.70f, rgb(255, 222, 160), 0.045f, 0.80f, 0.60f, rgb(255, 230, 192), rgb(120, 122, 156), 1.6f,
        rgb(255, 204, 164), 0.10f, Weather.CLEAR, 0.12f, 2.2f, 1.2f, 0.18f, false, 0.9f, 1f, 0.35f,
        rgb(255, 190, 120), rgb(40, 80, 110)
    )
    val DUSK = Atmos(
        "Dusk", rgb(20, 26, 58), rgb(112, 68, 104), rgb(238, 132, 92),
        0.11f, 0.86f, rgb(255, 170, 110), 0.045f, 0.90f, 0.42f, rgb(255, 176, 136), rgb(72, 80, 124), 2.4f,
        rgb(200, 120, 120), 0.14f, Weather.CLEAR, 0.12f, 3f, 1.8f, 0.7f, false, 0.6f, 0.85f, 0.45f,
        rgb(255, 150, 110), rgb(30, 50, 100)
    )
    val STORM = Atmos(
        "Storm", rgb(16, 20, 28), rgb(42, 50, 62), rgb(86, 94, 102),
        0.5f, 0.2f, rgb(160, 170, 185), 0f, 0.30f, 0.95f, rgb(150, 160, 176), rgb(70, 80, 96), 0.6f,
        rgb(120, 130, 142), 0.26f, Weather.STORM, 1f, 6f, 5f, 0.85f, true, 0f, 0.7f, 0.95f,
        rgb(170, 190, 200), rgb(20, 40, 60)
    )
    val DAWN = Atmos(
        "Crisp Dawn", rgb(58, 100, 172), rgb(160, 190, 226), rgb(255, 222, 202),
        0.84f, 0.50f, rgb(255, 242, 222), 0.04f, -0.75f, 0.66f, rgb(255, 245, 232), rgb(128, 148, 192), 1.8f,
        rgb(222, 232, 246), 0.08f, Weather.CLEAR, 0f, 3f, 2f, 0.05f, false, 0.8f, 1f, 0.25f,
        rgb(255, 230, 200), rgb(50, 90, 150)
    )
    val WHITEOUT = Atmos(
        "Whiteout Fog", rgb(168, 174, 184), rgb(194, 198, 206), rgb(214, 216, 222),
        0.5f, 0.3f, rgb(230, 232, 236), 0f, 0f, 1f, rgb(206, 210, 220), rgb(150, 156, 172), 0.5f,
        rgb(226, 229, 235), 0.55f, Weather.SNOW, 0.2f, 7f, 4f, 0.2f, false, 0f, 0.5f, 1f,
        rgb(230, 235, 240), rgb(90, 110, 140)
    )
    val NEON = Atmos(
        "Neon Rain", rgb(8, 10, 22), rgb(24, 20, 48), rgb(74, 42, 92),
        0.7f, 0.2f, rgb(160, 170, 220), 0f, 0.2f, 0.98f, rgb(112, 122, 172), rgb(54, 58, 98), 0.5f,
        rgb(64, 42, 92), 0.18f, Weather.RAIN, 1f, 3.5f, 2f, 1f, false, 0.25f, 0.75f, 0.8f,
        rgb(255, 90, 170), rgb(20, 60, 110)
    )
    val EYE = Atmos(
        "Hurricane Eye", rgb(26, 34, 52), rgb(58, 72, 92), rgb(122, 130, 132),
        0.5f, 0.1f, rgb(214, 224, 226), 0f, 0.10f, 0.99f, rgb(190, 200, 206), rgb(64, 74, 94), 0.7f,
        rgb(110, 122, 132), 0.2f, Weather.STORM, 1f, 11f, 9f, 0.7f, true, 0.7f, 0.75f, 0.9f,
        rgb(200, 215, 215), rgb(24, 44, 66)
    )
    val FIRST_LIGHT = Atmos(
        "First Light", rgb(40, 52, 92), rgb(150, 122, 132), rgb(255, 192, 142),
        0.86f, 0.84f, rgb(255, 206, 150), 0.045f, -0.90f, 0.42f, rgb(255, 204, 164), rgb(84, 90, 128), 2.2f,
        rgb(210, 160, 150), 0.14f, Weather.RAIN, 0.9f, 8f, 6f, 0.4f, false, 0.9f, 0.85f, 0.6f,
        rgb(255, 180, 130), rgb(40, 60, 110)
    )
    val BLACKOUT = Atmos(
        "Blackout", rgb(4, 6, 12), rgb(12, 16, 26), rgb(30, 36, 48),
        0.5f, 0.2f, rgb(120, 130, 160), 0f, 0.2f, 0.98f, rgb(74, 84, 114), rgb(28, 32, 48), 0.5f,
        rgb(30, 36, 50), 0.2f, Weather.STORM, 1f, 5f, 4f, 1f, true, 0f, 0.55f, 1f,
        rgb(150, 170, 210), rgb(10, 20, 40)
    )

    fun variants(act: Int): Array<Atmos> = when (act) {
        1 -> arrayOf(GOLDEN, DUSK, STORM)
        2 -> arrayOf(DAWN, WHITEOUT)
        3 -> arrayOf(NEON)
        4 -> arrayOf(EYE, FIRST_LIGHT)
        else -> arrayOf(BLACKOUT)
    }
}

object Mode {
    const val CAMPAIGN = 0
    const val REPLAY = 1
    const val ARCADE = 2
}

class MissionConfig(
    val mode: Int,
    val act: Int,                // 1..4; arcade uses the Act I courtyard
    val atmos: Atmos,
    val seed: Long,
    val riders: Int,
    val rifle: RifleConfig,
    val mercy: Boolean           // Lindqvist was spared in Act II
) {
    fun has(r: Int): Boolean = (riders and r) != 0
}

/** Saved campaign state. Unlocks are deterministic: finish an act, get the next act and its instrument. */
class Progress {
    var actsDone = 0             // bit k set when act k is complete
    val best = IntArray(5)       // best payout per act; index 0 is the arcade high score
    var clues = 0                // bit k set when the act k clue was observed
    var endings = 0              // bit 0 = The Payout, bit 1 = Force Majeure
    var mercy = false
    var total = 0
    var rifle = 0
    var seenHelp = false

    fun done(act: Int): Boolean = (actsDone and (1 shl act)) != 0
    fun unlocked(act: Int): Boolean = act <= 1 || done(act - 1)
    fun rifleUnlocked(id: Int): Boolean = id <= 0 || done(id)
    fun clue(act: Int): Boolean = (clues and (1 shl act)) != 0
}
