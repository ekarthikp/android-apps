package com.karthik.unicorn

/** A ready-made look. Pure data; the finished colours come from ColorEngine. */
class PalettePreset(val id: String, val name: String, val seed: PaletteSeed)

private fun preset(id: String, name: String, accent: Long, second: Long, folder: Long, tint: Long, amount: Int) = PalettePreset(
    id, name,
    PaletteSeed((accent or 0xFF000000).toInt(), (second or 0xFF000000).toInt(), (folder or 0xFF000000).toInt(), (tint or 0xFF000000).toInt(), amount),
)

val PalettePresets: List<PalettePreset> = listOf(
    preset("opal", "Opal", 0x17A398, 0xC583DC, 0xF2A65A, 0x5B4FA8, 72),
    preset("graphite", "Graphite", 0x7C8CA3, 0xA6AFBD, 0x8C99AD, 0x5C6675, 40),
    preset("midnight", "Midnight", 0x5B8DEF, 0x7FD4E8, 0x86AAF5, 0x1F3B87, 95),
    preset("dusk", "Dusk", 0xE85D75, 0x8A6FE0, 0xF59E6B, 0x4B2E83, 90),
    preset("matcha", "Matcha", 0x5E8C3A, 0xC8A24B, 0xB3C776, 0x5D7A3F, 55),
    preset("lavender", "Lavender", 0x8E7CF0, 0xF19CBB, 0xB9A9F7, 0x6D5BD0, 60),
    preset("marigold", "Marigold", 0xD98A00, 0xC9583A, 0xF0B429, 0x7A5C1E, 50),
    preset("reef", "Reef", 0xEF6F5E, 0x2BB3C0, 0x45BDB6, 0x1E6F8A, 65),
    preset("pine", "Pine", 0x2E8B6B, 0xC9A24A, 0xD0A85C, 0x1F5A48, 85),
    preset("rosewood", "Rosewood", 0xC4546A, 0xE0A458, 0xD98E73, 0x7A3B45, 75),
    preset("arctic", "Arctic", 0x2A9FD6, 0x8FB7F0, 0x8CCBE8, 0x4C8FB5, 60),
    preset("espresso", "Espresso", 0xA9744F, 0xD7B98E, 0xC79A6B, 0x6B4A35, 80),
    preset("blueprint", "Blueprint", 0x2F6BFF, 0xFFB000, 0x6C97FF, 0x2348A8, 95),
    preset("bubblegum", "Bubblegum", 0xE84FA0, 0x2CC5C0, 0xFF9CCB, 0xB14C8C, 55),
    preset("cola", "Cherry cola", 0xD7263D, 0xC27A92, 0xE06A6A, 0x6E1730, 95),
    preset("phosphor", "Phosphor", 0x35C46A, 0xA6E05B, 0x5CD68A, 0x2A5C3C, 60),
    preset("citrus", "Citrus", 0x7FA31A, 0xF28C28, 0xF5C243, 0x6C7A1E, 50),
    preset("paper", "Paper", 0x3A3A3A, 0x8A8A8A, 0xA3A3A3, 0x777777, 0),
)

fun presetById(id: String): PalettePreset? = PalettePresets.firstOrNull { it.id == id }
