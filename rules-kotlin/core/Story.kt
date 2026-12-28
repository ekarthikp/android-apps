package com.ekarthikp.glassclause.core

/** Narrative text for The Glass Clause. Nadia never speaks; Claire gets two lines per briefing. */
object Story {
    class Dossier(
        val policy: String, val insured: String, val alias: String, val place: String,
        val coverage: String, val exclusion: String,
        val claire: Array<String>, val notes: Array<String>
    )

    const val PREMISE =
        "You are Nadia Kovács, The Adjuster: a forensic calculation agent framed for a coastal dam collapse " +
            "engineered by Vespera Re. Your old mentor Claire Moreau points you at four untouchable figures. " +
            "One rule: every death must read as an uncontested accident."

    fun actNumeral(act: Int): String = when (act) { 1 -> "I"; 2 -> "II"; 3 -> "III"; else -> "IV" }

    fun dossier(act: Int): Dossier = when (act) {
        1 -> Dossier(
            "POLICY #VR-0041", "Tomasz Bielski", "The Actuary", "Villa Aurelia, Montenegro",
            "Sovereign Catastrophe Bond (Structural Failure / Natural Causes)",
            "Confirmed ballistic trauma voids disbursement.",
            arrayOf(
                "He's raising champagne over a pool paid for by drowned people, Nadia.",
                "No blood on the marble. Let the balcony keep its reputation."
            ),
            arrayOf(
                "He leans on the glass rail above the infinity pool. Glass shatters.",
                "The fuse box on the generator shed makes the wet patio live for five seconds.",
                "A car alarm pulls the nearest guard off his post."
            )
        )
        2 -> Dossier(
            "POLICY #VR-0042", "Dr. Hannah Lindqvist", "The Calculation Agent", "The Hydro-Chalet, Graubünden",
            "Parametric Avalanche & Pressure Vessel Rider (Natural Causes)",
            "Confirmed ballistic trauma voids disbursement.",
            arrayOf(
                "Lindqvist signed the calculation that turned a dam into a payout.",
                "Ice on the eaves, steam in the pipes. Let the Alps do the work."
            ),
            arrayOf(
                "Snow shelves hang over the entrance and the glass deck. Shoot the lip.",
                "The red valve vents the steam line across the deck.",
                "The backup generator and the car alarm each pull guards away. Both at once clears them all."
            )
        )
        3 -> Dossier(
            "POLICY #VR-0043", "Kenji Takahashi", "The Trigger", "Harbour Exchange",
            "Marine Cargo & Port Liability (Dropped Load / Electrical Fault)",
            "Confirmed ballistic trauma voids disbursement.",
            arrayOf(
                "Takahashi pressed the button on the dam. He never stands still for long.",
                "Three blasts on the ship's horn musters the whole quay under the gantry. You know what hangs there."
            ),
            arrayOf(
                "Three hits on the horn inside fourteen seconds: everyone gathers under the crane.",
                "The cable above the hanging container is the shot.",
                "The crane's power cabinet makes the puddle by the lobby live."
            )
        )
        else -> Dossier(
            "POLICY #VR-0044", "The Replacement Auditor", "Bait", "The Azores Observatory",
            "Windstorm (Named Hurricane)",
            "None stated. The storm signs for everything.",
            arrayOf(
                "Last clause. He opens the books at first light.",
                "No accident needed tonight, Nadia. One round and the escrow settles."
            ),
            arrayOf(
                "You are inside the eye. Wind and gusts are the worst you have shot in.",
                "Watch for scope glint. Not all of it is yours.",
                "The anemometer mast only gives in a gust."
            )
        )
    }

    fun clueText(act: Int): String = when (act) {
        1 -> "[Bielski trembles at the water, then burns seismic calibration sheets. Claire said he kept no records.]"
        2 -> "[She is arguing with her own guard, clutching a raw-data drive. Lindqvist is trying to defect.]"
        3 -> "[On his speakerphone, bleeding into your earpiece: Claire's voice.]"
        else -> "[A second glint, opposite tower, scoped on you. You were the final discrepancy.]"
    }

    fun clueTitle(act: Int): String = when (act) {
        1 -> "The calibration sheets"
        2 -> "The raw-data drive"
        3 -> "The speakerphone"
        else -> "The second glint"
    }

    fun failTitle(reason: Int): String = when (reason) {
        Fail.VOID -> "CLAIM VOID"
        Fail.EVACUATED -> "INSURED EVACUATED"
        Fail.EXPIRED -> "WINDOW CLOSED"
        Fail.NO_ROUNDS -> "OUT OF ROUNDS"
        Fail.MARKED -> "FINAL DISCREPANCY"
        Fail.BREACHED -> "EVIDENCE ROOM BREACHED"
        else -> "CONTRACT ABANDONED"
    }

    fun failBody(reason: Int): String = when (reason) {
        Fail.VOID -> "Confirmed ballistic trauma on the insured. The escrow freezes and the victims get nothing."
        Fail.EVACUATED -> "The compound locked down and the insured left by road. The policy stays in force."
        Fail.EXPIRED -> "The audit window closed with the policy still in force."
        Fail.NO_ROUNDS -> "Nothing left to chamber. The insured finishes the evening."
        Fail.MARKED -> "The rifle in the opposite tower found your glint first."
        Fail.BREACHED -> "Three cleanup crews reached the evidence room. The records burn."
        else -> "You broke down the rifle and left the perch."
    }

    fun causeName(cause: Int, hidden: Boolean): String = when (cause) {
        Cause.FALL -> if (hidden) "Structural failure, body not recovered" else "Structural failure"
        Cause.ELECTRIC -> "Electrical fault"
        Cause.CRUSH -> if (hidden) "Falling load, body under the debris" else "Falling load"
        Cause.STEAM -> "Pressure release"
        Cause.COLLAPSE -> "Storm damage"
        else -> "Ballistic trauma"
    }

    const val ENDING_A_TITLE = "ENDING A — THE PAYOUT"
    const val ENDING_A =
        "The auditor never opens the books. Escrow settles at first light and Claire's chair is yours by noon. " +
            "In the opposite tower, a second scope lowers. For now."
    const val ENDING_B_TITLE = "ENDING B — FORCE MAJEURE"
    const val ENDING_B =
        "The auditor walks. The mast comes down in a gust the weather feed records live, and the dome Claire built " +
            "to rig the readings is the last thing she sees. Vespera Re's fourth stakeholder dies of natural causes. " +
            "The victims are paid in full."
    const val MERCY =
        "Lindqvist's coat goes over the rail and into the ravine. The feed logs a fall. " +
            "She leaves by the service road with the raw-data drive."

    val HOW_TO = arrayOf(
        "Drag anywhere to aim. Slow drags are exact; fast swipes cover ground.",
        "Pinch, or use + and −, to change magnification.",
        "Hold BREATH to still the scope and slow time. It runs out.",
        "Press FIRE, keep sliding to fine-tune, release to shoot.",
        "The small chevron shows where wind and drop will put the round.",
        "A bullet in the insured voids the claim. Shoot the glass, the fuse box, the chain."
    )
}
