package com.ekarthikp.glassclause.core

/**
 * The four dioramas. Each is a facade seen from a fixed perch across open ground: x runs right, y runs down,
 * both in metres. Geometry here is the single source for navigation, bullets, shadows and drawing.
 */
object Levels {
    private const val T = SolidKind.TERRAIN
    private const val W = SolidKind.WALL
    private const val S = SolidKind.SLAB
    private const val F = SolidKind.FRONT
    private const val R = SolidKind.ROOF

    object Look {
        const val GUARD = 0
        const val BIELSKI = 1
        const val LINDQVIST = 2
        const val TAKAHASHI = 3
        const val AUDITOR = 4
        const val MERC = 5
        const val CLAIRE = 6
        const val SNIPER = 7
    }

    fun build(cfg: MissionConfig): Level = when {
        cfg.mode == Mode.ARCADE -> villa(true)
        cfg.act == 2 -> chalet()
        cfg.act == 3 -> harbour()
        cfg.act == 4 -> observatory()
        else -> villa(false)
    }

    private fun st(floor: Int, x: Float, pose: Pose, dur: Float, clue: Boolean = false, front: Boolean = false) =
        Stop(floor, x, pose, dur, clue, front)

    // ------------------------------------------------------------------ Act I
    private fun villa(arcade: Boolean): Level {
        val l = Level(1, "Villa Aurelia", "Montenegro coast", 96f, 54f, 212f, Backdrop.COAST)
        val cream = rgb(246, 234, 210); val creamDark = rgb(228, 212, 184); val white = rgb(240, 238, 232)
        val rock = rgb(172, 152, 130)
        l.poly(T, Mat.ROCK, rgb(150, 136, 114), 0f, 0f, 31.5f, 5f, 30.2f, 11f, 32.6f, 15.2f, 37.5f, 15.2f, 54f, 0f, 54f)
        l.poly(T, Mat.ROCK, rock, 0f, 13f, 40.3f, 84.6f, 40.3f, 86.4f, 43f, 88f, 48.2f, 90.6f, 54f, 13f, 54f)
        val f0 = l.floor(14f, 84f, 40f, false, Mat.MARBLE)
        val f1 = l.floor(40f, 66f, 35.2f, false, Mat.MARBLE)
        val f2 = l.floor(38f, 62f, 30.6f, false, Mat.CONCRETE)
        val i0 = l.floor(28.6f, 61.4f, 40f, true, Mat.WOOD)
        val i1 = l.floor(40.6f, 61.4f, 35.2f, true, Mat.WOOD)

        l.rect(W, Mat.STUCCO, cream, 28f, 35.2f, 62f, 40f)
        l.rect(W, Mat.STUCCO, cream, 38f, 30.6f, 62f, 35.2f)
        l.rect(W, Mat.STUCCO, creamDark, 15f, 36.3f, 26f, 40f)
        l.rect(W, Mat.CONCRETE, rgb(190, 188, 182), 72f, 37.1f, 79f, 40f, 0f, true)
        l.rect(S, Mat.MARBLE, rgb(240, 236, 228), 13.6f, 40f, 84.4f, 40.32f, 0.6f)
        l.rect(S, Mat.CONCRETE, white, 39.5f, 35.2f, 66.5f, 35.58f, 2.6f)
        l.rect(S, Mat.CONCRETE, white, 37.5f, 30.6f, 62.5f, 30.95f, 1.2f)
        l.rect(S, Mat.CONCRETE, white, 27.5f, 35.2f, 38f, 35.5f, 0.9f)
        l.rect(S, Mat.ROOF, rgb(214, 124, 88), 14.5f, 35.85f, 26.5f, 36.35f, 0.9f)
        l.rect(S, Mat.CONCRETE, rgb(176, 174, 170), 71.6f, 36.85f, 79.4f, 37.12f, 0.7f)
        l.rect(F, Mat.STUCCO, cream, 38f, 29.75f, 62f, 30.6f, 0.3f)

        l.pane(29.6f, 36.1f, 34.4f, 39.8f)
        l.pane(44f, 36.3f, 60f, 39.8f)
        l.pane(42f, 31.5f, 60f, 35.2f)
        l.zone(ZoneKind.POOL, 44f, 40.02f, 64f, 41.75f)
        l.zone(ZoneKind.RAVINE, 84.4f, 40f, 96f, 54f)
        l.zone(ZoneKind.HEDGE, 78.6f, 38.9f, 83.6f, 40.1f)

        l.portal(f0, 36f, i0, 36f, 1.2f)
        l.portal(i0, 58f, i1, 58f, 3f)
        l.portal(i1, 52f, f1, 52f, 1.2f)
        l.portal(i1, 42.5f, f2, 42.5f, 3f)
        l.exit(f0, 16.2f)

        l.rail(f1, 40.2f, 53f)
        l.rail(f1, 53f, 65.8f)
        val hz = l.hazard(f0, 64.6f, 70.6f, Haz.ELECTRIC)
        l.switch(PK.FUSE_BOX, 73f, 38.2f, hz)
        l.lure(PK.CAR, 19.4f, 38.5f, 24.4f, 40f, f0, 25.3f, true)
        l.load(0, 31.4f, 36.5f, 33.8f, 37.5f, f0, 32.4f, 33.2f, 32.8f, 36.5f)
        l.decor(PK.HOIST, 35f, 33.2f, 6.4f, 0.3f)

        l.decor(PK.COLUMN, 40.3f, 40f, 0.5f, 4.42f)
        l.decor(PK.COLUMN, 53f, 40f, 0.5f, 4.42f)
        l.decor(PK.COLUMN, 65.7f, 40f, 0.5f, 4.42f)
        l.decor(PK.PERGOLA, 50f, 30.6f, 14f, 2.9f)
        l.decor(PK.DOOR, 36f, 40f, 1.5f, 2.5f)
        l.decor(PK.DOOR, 20.5f, 40f, 6.4f, 2.9f, 1)
        l.decor(PK.LAMP, 28.8f, 37.2f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 61.3f, 37.2f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 38.8f, 32.6f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 61.3f, 32.6f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 25.2f, 37.6f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 71.4f, 38.1f, 0.4f, 0.5f)
        l.decor(PK.BRAZIER, 43.75f, 40f, 0.9f, 0.9f)
        l.decor(PK.TABLE, 38.7f, 40f, 1.6f, 1f)
        l.decor(PK.UMBRELLA, 51.2f, 40f, 3.4f, 2.9f)
        l.decor(PK.LOUNGER, 49f, 40f, 2f, 0.6f)
        l.decor(PK.LOUNGER, 54.2f, 40f, 2f, 0.6f)
        l.decor(PK.WINDSOCK, 60.6f, 29.75f, 0.2f, 3f)
        l.decor(PK.TREE, 3f, l.terrainTop(3f) + 0.3f, 2.2f, 8.6f, 0)
        l.decor(PK.TREE, 7.4f, l.terrainTop(7.4f) + 0.3f, 2.5f, 9.6f, 0)
        l.decor(PK.TREE, 11.4f, l.terrainTop(11.4f) + 0.3f, 2f, 7.4f, 0)
        l.decor(PK.TREE, 68.6f, 40f, 2.3f, 9.2f, 0)
        l.decor(PK.TREE, 86.8f, 43.6f, 5.4f, 5.2f, 1)
        l.decor(PK.HEDGE, 81.1f, 40.05f, 5f, 1.15f, 0, true)
        l.decor(PK.TREE, 12.2f, 40.2f, 6f, 6.2f, 1, true)

        l.startX = 52f; l.startY = 35.5f
        l.breachFloor = f0; l.breachX = 36f
        if (arcade) return l

        l.npc(
            "Tomasz Bielski", Role.TARGET, Look.BIELSKI,
            st(f1, 47f, Pose.LEAN, 13f, false, true),
            st(f0, 42.85f, Pose.BURN, 9f, true),
            st(f0, 46.4f, Pose.TREMBLE, 5f, false, true),
            st(f0, 67.5f, Pose.PHONE, 11f),
            st(f0, 37.6f, Pose.DRINK, 8f)
        )
        l.npc("Driveway guard", Role.GUARD, Look.GUARD, st(f0, 32.6f, Pose.SMOKE, 9f), st(f0, 18f, Pose.IDLE, 6f), st(f0, 27f, Pose.IDLE, 4f))
        l.npc("Balcony guard", Role.GUARD, Look.GUARD, st(f1, 62f, Pose.IDLE, 8f), st(f1, 57.5f, Pose.LEAN, 7f, false, true), st(f1, 43f, Pose.IDLE, 5f))
        l.npc("Courtyard guard", Role.GUARD, Look.GUARD, st(f0, 75f, Pose.IDLE, 6f), st(f0, 69f, Pose.IDLE, 4f), st(f0, 81f, Pose.IDLE, 7f))
        l.npc("Roof guard", Role.GUARD, Look.GUARD, st(f2, 41f, Pose.IDLE, 6f), st(f2, 58f, Pose.IDLE, 6f))
        l.npc("House guard", Role.GUARD, Look.GUARD, st(i0, 32f, Pose.IDLE, 7f), st(i0, 52f, Pose.IDLE, 7f))
        return l
    }

    // ------------------------------------------------------------------ Act II
    private fun chalet(): Level {
        val l = Level(2, "The Hydro-Chalet", "Graubünden Alps", 96f, 54f, 236f, Backdrop.ALPS)
        val snow = rgb(238, 243, 250)
        val wood = rgb(156, 108, 74); val woodDark = rgb(132, 90, 62)
        l.poly(T, Mat.ROCK, rgb(120, 124, 138), 0f, 60f, 42.5f, 66.4f, 42.5f, 67.3f, 45.5f, 68.8f, 54f, 60f, 54f)
        l.poly(T, Mat.SNOW, snow, 0f, 0f, 41.2f, 4f, 42.3f, 65.4f, 42.3f, 66.3f, 44.4f, 66.6f, 54f, 0f, 54f)
        l.poly(T, Mat.ROCK, rgb(112, 118, 134), 0f, 85.6f, 54f, 87.2f, 45f, 90f, 39.6f, 96f, 37.2f, 96f, 54f)
        val f0 = l.floor(6f, 66f, 42.3f, false, Mat.SNOW)
        val f1 = l.floor(44f, 76f, 36.6f, false, Mat.GLASS)
        val i0 = l.floor(26.6f, 61.4f, 42.3f, true, Mat.WOOD)
        val i1 = l.floor(30.6f, 57.4f, 36.6f, true, Mat.WOOD)

        l.rect(W, Mat.WOOD, wood, 26f, 36.6f, 62f, 42.3f)
        l.rect(W, Mat.WOOD, woodDark, 30f, 31.6f, 58f, 36.6f, 0f, true)
        l.poly(W, Mat.WOOD, woodDark, 0f, 30f, 31.7f, 44f, 25.7f, 58f, 31.7f)
        l.poly(R, Mat.SNOW, snow, 1.6f, 24.6f, 32.2f, 44f, 24.4f, 63.4f, 32.2f, 62.6f, 32.95f, 44f, 25.7f, 25.4f, 32.95f)
        l.rect(S, Mat.CONCRETE, rgb(206, 212, 220), 43.6f, 36.6f, 76.4f, 36.95f, 3f)
        l.rect(S, Mat.SNOW, snow, 5.6f, 42.3f, 66.4f, 42.6f, 0.5f)

        l.pane(30f, 38f, 41.6f, 42.1f)
        l.pane(34f, 32.7f, 54f, 36.4f)
        l.zone(ZoneKind.RAVINE, 66.4f, 42.3f, 88f, 54f)

        l.portal(f0, 28f, i0, 28f, 1.2f)
        l.portal(i0, 56f, i1, 56f, 3f)
        l.portal(i1, 48f, f1, 48f, 1.2f)
        l.exit(f0, 7f)

        l.rail(f1, 44.2f, 58f)
        l.rail(f1, 58f, 75.8f)
        l.load(1, 57.6f, 31.9f, 63.6f, 32.95f, f1, 57.6f, 31.9f, 63.6f, 32.95f)
        l.load(1, 24.4f, 31.9f, 30.2f, 32.95f, f0, 24.4f, 31.9f, 30.2f, 32.95f)
        val hz = l.hazard(f1, 51.5f, 57.4f, Haz.STEAM)
        l.switch(PK.STEAM_VALVE, 55.7f, 33.9f, hz)
        l.decor(PK.PIPE, 55.7f, 36.6f, 0.3f, 2.2f)
        l.lure(PK.GENERATOR, 11.6f, 40.9f, 14.6f, 42.3f, f0, 15.4f, true)
        l.lure(PK.CAR, 17.2f, 40.8f, 22.2f, 42.3f, f0, 23.1f, true)

        l.decor(PK.STRUT, 70.8f, 42.3f, 9.4f, 5.35f)
        l.decor(PK.DOOR, 28f, 42.3f, 1.5f, 2.5f)
        l.decor(PK.CHIMNEY, 51f, 28.9f, 1.4f, 3f)
        l.decor(PK.LAMP, 26.7f, 39.2f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 61.3f, 39.2f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 30.8f, 34f, 0.4f, 0.5f)
        l.decor(PK.LAMP, 57.2f, 34.6f, 0.4f, 0.5f)
        l.decor(PK.WINDSOCK, 75.6f, 35.5f, 0.2f, 2.8f)
        l.decor(PK.TREE, 2.2f, 42f, 4.4f, 10f, 2)
        l.decor(PK.TREE, 24f, 42.3f, 3.6f, 8.4f, 2)
        l.decor(PK.TREE, 64.2f, 42.3f, 3.2f, 7.6f, 2)
        l.decor(PK.TREE, 91.5f, l.terrainTop(91.5f) + 0.3f, 4f, 9f, 2)
        l.decor(PK.TREE, 94.6f, l.terrainTop(94.6f) + 0.3f, 3.4f, 7.5f, 2)
        l.decor(PK.TREE, 4.6f, 43.2f, 5.2f, 11.5f, 2, true)

        l.npc(
            "Dr. Hannah Lindqvist", Role.TARGET, Look.LINDQVIST,
            st(f0, 27.2f, Pose.ARGUE, 10f, true),
            st(f1, 54.6f, Pose.PHONE, 9f),
            st(f1, 69.5f, Pose.LEAN, 11f, false, true),
            st(i1, 40f, Pose.IDLE, 6f)
        )
        val escort = l.npc("Close protection", Role.GUARD, Look.GUARD, st(f0, 29f, Pose.IDLE, 5f))
        escort.escort = 0
        l.npc("Deck guard", Role.GUARD, Look.GUARD, st(f0, 38f, Pose.IDLE, 6f), st(f0, 60f, Pose.IDLE, 6f), st(f0, 46f, Pose.SMOKE, 7f))
        l.npc("Road guard", Role.GUARD, Look.GUARD, st(f0, 10f, Pose.IDLE, 7f), st(f0, 24.6f, Pose.IDLE, 6f))
        l.npc("Glass-deck guard", Role.GUARD, Look.GUARD, st(f1, 46.5f, Pose.IDLE, 7f), st(f1, 60.5f, Pose.IDLE, 7f), st(f1, 49.6f, Pose.LEAN, 6f, false, true))
        l.startX = 50f; l.startY = 36.5f
        return l
    }

    // ------------------------------------------------------------------ Act III
    private fun harbour(): Level {
        val l = Level(3, "Harbour Exchange", "Port & glass penthouse", 96f, 54f, 248f, Backdrop.PORT)
        l.poly(T, Mat.CONCRETE, rgb(118, 122, 132), 0f, 0f, 44.3f, 96f, 44.3f, 96f, 54f, 0f, 54f)
        l.zone(ZoneKind.SEA, 0f, 48.6f, 96f, 54f)
        val f0 = l.floor(2f, 94f, 44f, false, Mat.CONCRETE)
        val f1 = l.floor(20f, 36f, 38.8f, false, Mat.METAL)
        val f2 = l.floor(60f, 70f, 29.5f, false, Mat.CONCRETE)
        val lob = l.floor(64.6f, 89.4f, 44f, true, Mat.MARBLE)
        val off = l.floor(64.6f, 89.4f, 29.5f, true, Mat.WOOD)

        l.rect(W, Mat.CONCRETE, rgb(100, 108, 126), 64f, 14f, 90f, 44f)
        l.rect(S, Mat.CONCRETE, rgb(150, 154, 166), 1.6f, 44f, 94.4f, 44.32f, 0.6f)
        l.rect(S, Mat.CONCRETE, rgb(170, 174, 186), 59.6f, 29.5f, 70.4f, 29.9f, 3f)
        l.rect(S, Mat.CORRUGATED, rgb(186, 76, 60), 20f, 41.4f, 28f, 44f, 2.4f)
        l.rect(S, Mat.CORRUGATED, rgb(58, 118, 160), 28f, 41.4f, 36f, 44f, 2.4f)
        l.rect(S, Mat.CORRUGATED, rgb(220, 176, 66), 20f, 38.8f, 28f, 41.4f, 2.4f)
        l.rect(S, Mat.CORRUGATED, rgb(76, 138, 102), 28f, 38.8f, 36f, 41.4f, 2.4f)
        l.rect(F, Mat.WOOD, rgb(156, 126, 88), 8f, 42.7f, 10.4f, 44f, 0.8f)
        l.rect(F, Mat.WOOD, rgb(140, 112, 80), 12.2f, 43f, 14f, 44f, 0.8f)

        l.pane(66f, 24.3f, 88f, 29.3f)
        l.pane(72f, 40.2f, 88f, 43.8f)

        l.portal(f0, 67f, lob, 67f, 1.2f)
        l.portal(lob, 86.5f, off, 86.5f, 4f)
        l.portal(off, 66.3f, f2, 66.3f, 1.2f)
        l.portal(f0, 37.2f, f1, 35.2f, 3f)
        l.exit(f0, 93f)

        l.rail(f2, 60.2f, 69.8f)
        l.decor(PK.CRANE, 50f, 44f, 32f, 30f)
        l.load(2, 46.4f, 24f, 53.6f, 26.8f, f0, 49.7f, 15.6f, 50.3f, 24f)
        l.musterFloor = f0; l.musterX = 50f
        l.decor(PK.SHIP, 8f, 44.3f, 30f, 16f)
        l.lure(PK.HORN, 10.4f, 28.7f, 11.6f, 29.9f, f0, 0f, false)
        val hz = l.hazard(f0, 58.6f, 63.8f, Haz.ELECTRIC)
        l.switch(PK.FUSE_BOX, 57.4f, 42.3f, hz)
        l.load(3, 64.4f, 37f, 69.6f, 38.5f, f0, 66.8f, 35.6f, 67.2f, 37f)

        l.decor(PK.DOOR, 67f, 44f, 1.6f, 2.6f)
        l.decor(PK.LAMP, 16f, 44f, 0.3f, 5.4f, 1)
        l.decor(PK.LAMP, 40f, 44f, 0.3f, 5.4f, 1)
        l.decor(PK.LAMP, 74f, 44f, 0.3f, 5.4f, 1)
        l.decor(PK.LAMP, 91f, 44f, 0.3f, 5.4f, 1)
        l.decor(PK.SIGN, 77f, 21.6f, 11f, 2.4f, 0)
        l.decor(PK.SIGN, 86.6f, 37.6f, 3.2f, 1.2f, 1)
        l.decor(PK.SIGN, 24f, 37.4f, 4.4f, 1.3f, 2)
        l.decor(PK.ANTENNA, 82f, 14f, 0.3f, 5f)
        l.decor(PK.WINDSOCK, 35f, 14f, 0.2f, 2.6f)
        l.decor(PK.BOLLARD, 5f, 44f, 0.5f, 0.6f, 0, true)
        l.decor(PK.BOLLARD, 42.5f, 44f, 0.5f, 0.6f, 0, true)
        l.decor(PK.BOLLARD, 84f, 44f, 0.5f, 0.6f, 0, true)

        val k = l.npc(
            "Kenji Takahashi", Role.TARGET, Look.TAKAHASHI,
            st(off, 76f, Pose.PHONE, 12f, true),
            st(f2, 65.5f, Pose.LEAN, 6f, false, true),
            st(f0, 61f, Pose.IDLE, 4f),
            st(f0, 50f, Pose.KNEEL, 6f),
            st(f1, 28f, Pose.IDLE, 5f)
        )
        k.scareLimit = 2; k.speedMul = 1.25f
        l.npc("Quay guard", Role.GUARD, Look.GUARD, st(f0, 8f, Pose.IDLE, 6f), st(f0, 17f, Pose.IDLE, 6f))
        l.npc("Stack guard", Role.GUARD, Look.GUARD, st(f1, 23f, Pose.IDLE, 7f), st(f1, 33.5f, Pose.IDLE, 6f))
        l.npc("Gantry guard", Role.GUARD, Look.GUARD, st(f0, 44f, Pose.IDLE, 6f), st(f0, 55.5f, Pose.SMOKE, 7f))
        l.npc("Lobby guard", Role.GUARD, Look.GUARD, st(lob, 74f, Pose.IDLE, 7f), st(lob, 84f, Pose.IDLE, 7f))
        l.npc("Penthouse guard", Role.GUARD, Look.GUARD, st(f2, 62f, Pose.IDLE, 8f), st(f2, 68.4f, Pose.LEAN, 6f, false, true))
        l.npc("Gate guard", Role.GUARD, Look.GUARD, st(f0, 73f, Pose.IDLE, 6f), st(f0, 89f, Pose.IDLE, 6f))
        l.startX = 56f; l.startY = 35f
        return l
    }

    // ------------------------------------------------------------------ Act IV
    private fun observatory(): Level {
        val l = Level(4, "The Azores Observatory", "Mid-Atlantic", 96f, 54f, 262f, Backdrop.OCEAN)
        val basalt = rgb(98, 92, 98)
        l.poly(T, Mat.ROCK, basalt, 0f, 0f, 45.4f, 6f, 41.3f, 52f, 41.3f, 52f, 33.3f, 80f, 33.3f, 84f, 37f, 90f, 44f, 96f, 47f, 96f, 54f, 0f, 54f)
        val f0 = l.floor(14f, 51.5f, 41f, false, Mat.CONCRETE)
        val f1 = l.floor(50.5f, 79f, 33f, false, Mat.CONCRETE)
        val tf = l.floor(6.2f, 12.8f, 19.6f, true, Mat.CONCRETE)
        val df = l.floor(55f, 72f, 33f, true, Mat.CONCRETE)
        val hut = l.floor(41f, 44.2f, 41f, true, Mat.DARK)

        l.rect(W, Mat.CONCRETE, rgb(112, 114, 126), 5.5f, 15f, 13.5f, 41.3f)
        l.rect(W, Mat.CONCRETE, rgb(126, 128, 138), 40.6f, 37.8f, 44.6f, 41f)
        l.rect(S, Mat.CONCRETE, rgb(150, 152, 160), 13.6f, 41f, 52f, 41.35f, 0.6f)
        l.rect(S, Mat.CONCRETE, rgb(150, 152, 160), 50f, 33f, 79.6f, 33.35f, 0.8f)
        l.rect(S, Mat.CONCRETE, rgb(134, 136, 146), 5f, 14.6f, 14f, 15.1f, 0.8f)
        l.rect(S, Mat.CONCRETE, rgb(134, 136, 146), 40.3f, 37.55f, 44.9f, 37.85f, 0.6f)
        val slot = l.pane(7.8f, 17.7f, 11.8f, 19.5f)
        slot.broken = true

        l.portal(f0, 50.9f, f1, 51.2f, 2.5f)
        l.portal(f1, 54.2f, df, 56f, 1.5f)
        l.portal(f0, 43.4f, hut, 43f, 1f)

        val dome = l.prop(PK.DOME, 53.5f, 23f, 73.5f, 33f)
        dome.floor = df
        val mast = l.prop(PK.MAST, 76.75f, 16.5f, 77.25f, 33f)
        mast.ax0 = 76.3f; mast.ay0 = 30.3f; mast.ax1 = 77.7f; mast.ay1 = 31.6f
        mast.link = dome.id
        val hz = l.hazard(f0, 33.5f, 39.5f, Haz.ELECTRIC)
        l.switch(PK.FUSE_BOX, 41.5f, 39.2f, hz)

        l.decor(PK.ANTENNA, 9.5f, 14.6f, 0.3f, 4.4f)
        l.decor(PK.WINDSOCK, 72.4f, 33f, 0.2f, 3.2f)
        l.decor(PK.LAMP, 20f, 41f, 0.3f, 4.6f, 1)
        l.decor(PK.LAMP, 47.6f, 41f, 0.3f, 4.6f, 1)
        l.decor(PK.LAMP, 52.2f, 33f, 0.3f, 4.2f, 1)
        l.decor(PK.DOOR, 43.4f, 41f, 1.3f, 2.3f)
        val crate = l.decor(PK.CRATE, 26.4f, 41f, 1.3f, 1f, 0, true)
        crate.solid = true
        l.decor(PK.ANTENNA, 16.6f, 41f, 2.4f, 3.4f, 1)

        l.npc(
            "The Auditor", Role.CIVILIAN, Look.AUDITOR,
            st(f0, 22f, Pose.CLIPBOARD, 8f), st(f0, 36.5f, Pose.CLIPBOARD, 7f), st(f0, 47f, Pose.CLIPBOARD, 8f), st(f0, 29f, Pose.IDLE, 5f)
        )
        l.npc("Terrace guard", Role.GUARD, Look.GUARD, st(f0, 18f, Pose.IDLE, 7f), st(f0, 31f, Pose.IDLE, 6f))
        l.npc("Dome guard", Role.GUARD, Look.GUARD, st(f1, 52.6f, Pose.IDLE, 8f), st(f1, 74.2f, Pose.IDLE, 6f))
        val sn = l.npc("Tower rifle", Role.SNIPER, Look.SNIPER, st(tf, 9.6f, Pose.AIM, 999f))
        sn.static = true
        val cl = l.npc("Claire Moreau", Role.HANDLER, Look.CLAIRE, st(df, 63.5f, Pose.AIM, 999f))
        cl.static = true
        l.startX = 36f; l.startY = 35f
        return l
    }
}
