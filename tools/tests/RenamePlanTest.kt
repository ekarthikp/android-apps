import com.karthik.unicorn.CaseStyle
import com.karthik.unicorn.RenameMode
import com.karthik.unicorn.RenamePlan
import com.karthik.unicorn.RenameRule
import com.karthik.unicorn.RenameSource
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.system.exitProcess

private var failures = 0

private fun check(what: String, cond: Boolean) {
    if (!cond) { println("FAILED: $what"); failures++ }
}

private fun eq(what: String, actual: Any?, expected: Any?) {
    if (actual != expected) { println("FAILED: $what: expected <$expected> but was <$actual>"); failures++ }
}

private fun src(vararg names: String, mod: Long = 0L) = names.map { RenameSource(it, false, mod, "/d", "Holiday") }

private fun newNames(sources: List<RenameSource>, rule: RenameRule, existing: Collection<String> = emptyList()) =
    RenamePlan.plan(sources, rule, existing).map { it.newName }

fun main() {
    // Pattern: counters, padding, start and step, extension kept
    val photos = src("IMG_001.jpg", "IMG_002.JPG", "clip.mp4")
    eq("pattern n", newNames(photos, RenameRule(pattern = "Trip {n}")), listOf("Trip 1.jpg", "Trip 2.JPG", "Trip 3.mp4"))
    eq("pattern n:3 start step", newNames(photos, RenameRule(pattern = "p_{n:3}", start = 5, step = 10)), listOf("p_005.jpg", "p_015.JPG", "p_025.mp4"))
    eq("pattern name", newNames(photos, RenameRule(pattern = "{name}-x")), listOf("IMG_001-x.jpg", "IMG_002-x.JPG", "clip-x.mp4"))
    eq("pattern ext token", newNames(photos, RenameRule(pattern = "{n}.{ext}")), listOf("1.jpg", "2.JPG", "3.mp4"))
    eq("pattern literal ext", newNames(src("a.txt", "b.txt"), RenameRule(pattern = "{name}.bak")), listOf("a.bak", "b.bak"))
    eq("pattern parent", newNames(src("a.txt"), RenameRule(pattern = "{parent} {n:2}")), listOf("Holiday 01.txt"))
    val mod = 1700000000000L
    val day = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(mod))
    eq("pattern date", newNames(src("a.jpg", mod = mod), RenameRule(pattern = "{date}")), listOf("$day.jpg"))
    eq("multi-dot name", newNames(src("report.final.pdf"), RenameRule(pattern = "{name}!")), listOf("report.final!.pdf"))
    val folder = listOf(RenameSource("my.folder", true, 0, "/d"))
    eq("folder has no ext", newNames(folder, RenameRule(pattern = "{name} {n}")), listOf("my.folder 1"))
    check("patternSetsExt literal", RenamePlan.patternSetsExt("x.txt"))
    check("patternSetsExt no", !RenamePlan.patternSetsExt("{name}_{n:3}"))

    // Find and replace
    eq("plain replace", newNames(src("holiday photo.jpg"), RenameRule(RenameMode.REPLACE, find = " ", replace = "_")), listOf("holiday_photo.jpg"))
    eq("replace keeps ext", newNames(src("jpg.jpg"), RenameRule(RenameMode.REPLACE, find = "jpg", replace = "x")), listOf("x.jpg"))
    eq("replace ignore case", newNames(src("ABCabc.txt"), RenameRule(RenameMode.REPLACE, find = "abc", replace = "-", ignoreCase = true)), listOf("--.txt"))
    eq("replace case sensitive", newNames(src("ABCabc.txt"), RenameRule(RenameMode.REPLACE, find = "abc", replace = "-")), listOf("ABC-.txt"))
    eq("regex groups", newNames(src("IMG_20240105.jpg"), RenameRule(RenameMode.REPLACE, find = "IMG_(\\d{4})(\\d{2})(\\d{2})", replace = "$1-$2-$3", regex = true)), listOf("2024-01-05.jpg"))
    eq("replace including ext", newNames(src("a.jpeg"), RenameRule(RenameMode.REPLACE, find = ".jpeg", replace = ".jpg", includeExt = true)), listOf("a.jpg"))
    val bad = RenamePlan.plan(src("a.txt"), RenameRule(RenameMode.REPLACE, find = "(", regex = true), emptyList())
    check("invalid regex flagged", bad[0].problem != null)

    // Change case: base name only
    eq("lower", newNames(src("My File.TXT"), RenameRule(RenameMode.CASE, case = CaseStyle.LOWER)), listOf("my file.TXT"))
    eq("upper", newNames(src("My File.txt"), RenameRule(RenameMode.CASE, case = CaseStyle.UPPER)), listOf("MY FILE.txt"))
    eq("title", newNames(src("the QUICK brown_fox.md"), RenameRule(RenameMode.CASE, case = CaseStyle.TITLE)), listOf("The Quick Brown_Fox.md"))
    eq("sentence", newNames(src("THE quick Fox.md"), RenameRule(RenameMode.CASE, case = CaseStyle.SENTENCE)), listOf("The quick fox.md"))

    // Prefix / suffix: suffix goes before the extension
    eq("affix", newNames(src("song.mp3"), RenameRule(RenameMode.AFFIX, prefix = "01 - ", suffix = " (live)")), listOf("01 - song (live).mp3"))
    eq("affix no ext", newNames(src("README"), RenameRule(RenameMode.AFFIX, suffix = "_old")), listOf("README_old"))

    // Problems
    val dup = RenamePlan.plan(src("a.txt", "b.txt"), RenameRule(pattern = "same"), emptyList())
    check("duplicates flagged", dup.all { it.problem != null })
    val dupCase = RenamePlan.plan(src("a.txt", "b.txt"), RenameRule(RenameMode.CASE, case = CaseStyle.UPPER), emptyList())
    check("distinct names ok", dupCase.all { it.problem == null })
    val clash = RenamePlan.plan(src("a.txt"), RenameRule(pattern = "taken"), listOf("a.txt", "TAKEN.txt", "other"))
    check("clash with existing flagged", clash[0].problem != null)
    val noClashSelf = RenamePlan.plan(src("a.txt"), RenameRule(RenameMode.CASE, case = CaseStyle.UPPER), listOf("a.txt"))
    check("case-only rename of itself is fine", noClashSelf[0].problem == null && noClashSelf[0].changed)
    val empty = RenamePlan.plan(src("abc.txt"), RenameRule(RenameMode.REPLACE, find = "abc.txt", replace = "", includeExt = true), emptyList())
    check("empty name flagged", empty[0].problem != null)
    val slash = RenamePlan.plan(src("a.txt"), RenameRule(RenameMode.AFFIX, prefix = "x/"), emptyList())
    check("slash flagged", slash[0].problem != null)
    val unchanged = RenamePlan.plan(src("a.txt", "b.txt"), RenameRule(pattern = "{name}"), listOf("a.txt", "b.txt"))
    check("unchanged rows not changed", unchanged.none { it.changed } && unchanged.all { it.problem == null })

    // Chains and swaps among the selection
    val chainSrc = src("1.txt", "2.txt")
    val chainRule = RenameRule(pattern = "{n}", start = 2)
    val chain = RenamePlan.plan(chainSrc, chainRule, listOf("1.txt", "2.txt"))
    check("chain is allowed", chain.all { it.problem == null })
    eq("chain order: 2 renamed before 1 takes its name", RenamePlan.applyOrder(chainSrc, chain), listOf(1, 0))
    val swapSrc = src("a.txt", "b.txt")
    val swap = RenamePlan.plan(swapSrc, RenameRule(RenameMode.REPLACE, find = "x", replace = "y"), emptyList())
    check("no-op replace ok", swap.all { it.problem == null && !it.changed })
    val swapped = RenamePlan.plan(listOf(RenameSource("a", false, 0, "/d"), RenameSource("b", false, 0, "/d")),
        RenameRule(RenameMode.REPLACE, find = "^(a|b)$", replace = "", regex = true), emptyList())
    check("names emptied flagged", swapped.all { it.problem != null })
    val realSwap = RenamePlan.plan(listOf(RenameSource("a", false, 0, "/d"), RenameSource("b", false, 0, "/d")),
        RenameRule(RenameMode.CASE, case = CaseStyle.LOWER), listOf("a", "b"))
    check("lower of lower is unchanged", realSwap.none { it.changed })
    val cyc = RenamePlan.plan(
        listOf(RenameSource("x1", false, 0, "/d"), RenameSource("x2", false, 0, "/d")),
        RenameRule(pattern = "x{n}", start = 2, step = -1), listOf("x1", "x2"),
    )
    eq("swap names", cyc.map { it.newName }, listOf("x2", "x1"))
    check("swap flagged", cyc.all { it.problem != null })

    // Different folders do not clash with each other
    val twoDirs = listOf(RenameSource("a.txt", false, 0, "/one"), RenameSource("b.txt", false, 0, "/two"))
    val td = RenamePlan.plan(twoDirs, RenameRule(pattern = "same"), mapOf("/one" to listOf("a.txt"), "/two" to listOf("b.txt")))
    check("same name in different folders ok", td.all { it.problem == null })

    if (failures > 0) {
        println("$failures check(s) failed")
        exitProcess(1)
    }
    println("RENAME PLAN OK")
}
