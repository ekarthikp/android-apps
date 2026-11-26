import com.karthik.unicorn.CheckedAction
import com.karthik.unicorn.ClaudeJson
import com.karthik.unicorn.ClaudeJsonException
import com.karthik.unicorn.ClaudePlan
import com.karthik.unicorn.ClaudePlanDoc
import com.karthik.unicorn.PlanOp
import kotlin.system.exitProcess

private var failures = 0

private fun check(what: String, cond: Boolean) {
    if (!cond) { println("FAILED: $what"); failures++ }
}

private fun eq(what: String, actual: Any?, expected: Any?) {
    if (actual != expected) { println("FAILED: $what: expected <$expected> but was <$actual>"); failures++ }
}

private fun throwsJson(text: String): Boolean = try { ClaudeJson.parse(text); false } catch (e: ClaudeJsonException) { true }

private fun planOf(actionsJson: String, root: String = "/storage/emulated/0/Download"): ClaudePlanDoc {
    val r = ClaudePlan.parse("{\"unicorn_plan\":1,\"root\":${ClaudeJson.quote(root)},\"summary\":\"s\",\"actions\":[$actionsJson]}")
    val p = r.plan
    if (p == null) { println("FAILED: plan did not parse: ${r.error} for $actionsJson"); failures++; exitProcess(1) }
    return p
}

private fun checked(actionsJson: String, folders: Set<String> = emptySet()): List<CheckedAction> =
    ClaudePlan.validate(planOf(actionsJson)) { it in folders }

private fun rejectedFor(actionJson: String): String? {
    val c = checked(actionJson)
    return if (c.size == 1 && !c[0].ok) c[0].reason else null
}

fun main() {
    // ---------------------------------------------------------------- JSON reader
    val v = ClaudeJson.parse("""{"a": "x\"y\\z\n\t\u00e9\u20AC", "b": [1, -2.5, 3e2, true, false, null], "c": {"d": {"e": []}}}""")
    check("object", v is Map<*, *>)
    val m = v as Map<*, *>
    eq("escapes", m["a"], "x\"y\\z\n\t\u00e9\u20AC")
    eq("array", m["b"], listOf(1L, -2.5, 300.0, true, false, null))
    eq("nesting", ((m["c"] as Map<*, *>)["d"] as Map<*, *>)["e"], emptyList<Any?>())
    eq("trailing commas", ClaudeJson.parse("""{"a": [1, 2,], "b": 3,}"""), mapOf("a" to listOf(1L, 2L), "b" to 3L))
    eq("slash escape", ClaudeJson.parse("\"a\\/b\""), "a/b")
    eq("surrogate pair", ClaudeJson.parse("\"\\ud83d\\ude00\""), "\uD83D\uDE00")
    eq("whitespace", ClaudeJson.parse("  \n [ ]  "), emptyList<Any?>())
    check("bad: unclosed object", throwsJson("{\"a\": 1"))
    check("bad: missing colon", throwsJson("{\"a\" 1}"))
    check("bad: garbage after", throwsJson("{} x"))
    check("bad: bare word", throwsJson("{\"a\": yes}"))
    check("bad: single quotes", throwsJson("{'a': 1}"))
    check("bad: bad escape", throwsJson("\"\\q\""))
    check("bad: short unicode", throwsJson("\"\\u12\""))
    check("bad: empty", throwsJson(""))
    check("bad: lone minus", throwsJson("-"))
    check("bad: double comma", throwsJson("[1,,2]"))
    check("deep nesting refused, no crash", throwsJson("[".repeat(5000) + "]".repeat(5000)))
    eq("parsePrefix end", ClaudeJson.parsePrefix("xx {\"a\":1} tail", 3).second, 10)
    // writer round trip
    val obj = linkedMapOf("k" to "line\nquote\"", "n" to 5L, "l" to listOf(true, null, 1.5))
    eq("write round trip", ClaudeJson.parse(ClaudeJson.write(obj)), obj)

    // ---------------------------------------------------------------- extraction
    val messy = """
        Sure! Here's a plan to tidy your downloads.

        I grouped things by type. Let me know what you think.

        “```unicorn-plan
        {
          "unicorn_plan": 1,
          "root": "/storage/emulated/0/Download",
          "summary": "Group by type",
          "actions": [
            {"op": "mkdir", "path": "PDFs"},
            {"op": "move", "from": "a.pdf", "to": "PDFs/"},
          ],
          "questions": ["Keep the APKs?",],
        }
        ```”

        Hope this helps!
    """.trimIndent()
    val p1 = ClaudePlan.parse(messy)
    check("messy reply parses: ${p1.error}", p1.plan != null)
    eq("messy summary", p1.plan?.summary, "Group by type")
    eq("messy action count", p1.plan?.actions?.size, 2)
    eq("messy questions", p1.plan?.questions, listOf("Keep the APKs?"))
    eq("messy move source from 'from'", p1.plan?.actions?.get(1)?.path, "a.pdf")

    val otherBlockFirst = "Example:\n```json\n{\"x\": 1}\n```\nPlan:\n```\n{\"unicorn_plan\": 1, \"root\": \"/r\", \"actions\": []}\n```\n"
    eq("any fenced block with unicorn_plan", ClaudePlan.parse(otherBlockFirst).plan?.root, "/r")
    val bare = "Here you go: {\"unicorn_plan\": 1, \"root\": \"/r2\", \"actions\": [{\"op\": \"trash\", \"path\": \"x\"}]} thanks"
    eq("bare text plan", ClaudePlan.parse(bare).plan?.root, "/r2")
    val smart = "```unicorn-plan\n{\u201Cunicorn_plan\u201D: 1, \u201Croot\u201D: \u201C/r3\u201D, \u201Cactions\u201D: []}\n```"
    eq("smart quotes inside", ClaudePlan.parse(smart).plan?.root, "/r3")
    val unclosed = "Plan:\n```unicorn-plan\n{\"unicorn_plan\": 1, \"root\": \"/r4\", \"actions\": []}\n"
    eq("unclosed fence", ClaudePlan.parse(unclosed).plan?.root, "/r4")
    val oneLine = "```unicorn-plan {\"unicorn_plan\":1,\"root\":\"/r5\",\"actions\":[]}```"
    eq("one line block", ClaudePlan.parse(oneLine).plan?.root, "/r5")
    check("no plan in plain chat", ClaudePlan.parse("Hello, how can I help?").plan == null)
    check("no plan: error text", ClaudePlan.parse("Hello").error != null)
    check("json without key is not a plan", ClaudePlan.parse("```json\n{\"a\": 1}\n```").plan == null)
    check("looksLikePlan", ClaudePlan.looksLikePlan(messy) && !ClaudePlan.looksLikePlan("just text {with braces}"))
    check("newer version refused", ClaudePlan.parse("{\"unicorn_plan\": 2, \"root\": \"/r\", \"actions\": []}").plan == null)
    check("actions not a list refused", ClaudePlan.parse("{\"unicorn_plan\": 1, \"root\": \"/r\", \"actions\": 5}").plan == null)
    // The example in our own instructions must be readable and fully valid.
    val instr = ClaudePlan.instructions("/storage/emulated/0/Download", "sort by type", true)
    val ex = ClaudePlan.parse(instr).plan
    check("instructions example parses", ex != null)
    if (ex != null) {
        eq("instructions example root", ex.root, "/storage/emulated/0/Download")
        val exc = ClaudePlan.validate(ex)
        check("instructions example all ok: ${exc.filter { !it.ok }.map { it.reason }}", exc.all { it.ok } && exc.size == 5)
    }
    check("instructions carry the rules", instr.contains("unicorn-plan") && instr.contains("Never invent files") && instr.contains("questions") && instr.contains("sort by type"))

    // ---------------------------------------------------------------- path safety
    check("../x rejected", rejectedFor("""{"op":"trash","path":"../x"}""") != null)
    check("/etc rejected", rejectedFor("""{"op":"trash","path":"/etc"}""") != null)
    check("a/../../b rejected", rejectedFor("""{"op":"trash","path":"a/../../b"}""") != null)
    check("a/../b rejected too", rejectedFor("""{"op":"trash","path":"a/../b"}""") != null)
    check("Android/data/x rejected", rejectedFor("""{"op":"trash","path":"Android/data/x"}""") != null)
    check("android lower case rejected", rejectedFor("""{"op":"move","from":"android/obb","to":"x/"}""") != null)
    check("recycle bin rejected", rejectedFor("""{"op":"move","from":".UnicornTrash/1_a","to":"a"}""") != null)
    check("windows path rejected", rejectedFor("""{"op":"trash","path":"C:\\x"}""") != null)
    check("home path rejected", rejectedFor("""{"op":"trash","path":"~/x"}""") != null)
    check("root itself rejected", rejectedFor("""{"op":"trash","path":"./"}""") != null)
    check("move to ../ rejected", rejectedFor("""{"op":"move","from":"a.txt","to":"../"}""") != null)
    check("move to absolute rejected", rejectedFor("""{"op":"move","from":"a.txt","to":"/sdcard/x/"}""") != null)
    check("move into Android rejected", rejectedFor("""{"op":"move","from":"a.txt","to":"Android/media/"}""") != null)
    check("rename with slash rejected", rejectedFor("""{"op":"rename","path":"a.txt","name":"b/c.txt"}""") != null)
    check("rename empty rejected", rejectedFor("""{"op":"rename","path":"a.txt","name":"  "}""") != null)
    check("rename to .. rejected", rejectedFor("""{"op":"rename","path":"a.txt","name":".."}""") != null)
    check("unknown op rejected", rejectedFor("""{"op":"chmod","path":"a.txt"}""") != null)
    check("missing op rejected", rejectedFor("""{"path":"a.txt"}""") != null)
    check("bad tag rejected", rejectedFor("""{"op":"tag","path":"a.txt","tag":"pink"}""") != null)
    check("move into itself rejected", rejectedFor("""{"op":"move","from":"A","to":"A/B/"}""") != null)
    check("move onto itself rejected", rejectedFor("""{"op":"move","from":"A/x.txt","to":"A/"}""") != null)
    eq("normalise", ClaudePlan.normalise("./a//b/./c/").first, "a/b/c")
    eq("abs", ClaudePlan.abs("/storage/emulated/0/", "a/b"), "/storage/emulated/0/a/b")
    check("root problems", ClaudePlan.rootProblem("relative") != null && ClaudePlan.rootProblem("/a/../b") != null &&
        ClaudePlan.rootProblem("/storage/emulated/0/Android/data") != null && ClaudePlan.rootProblem("/storage/emulated/0") == null)

    // ---------------------------------------------------------------- move destinations
    val dst = checked(
        """{"op":"mkdir","path":"Docs"},{"op":"move","from":"a.pdf","to":"Docs"},{"op":"move","from":"b.pdf","to":"Old/b-renamed.pdf"},{"op":"move","from":"c.pdf","to":"Existing"},{"op":"move","from":"d.pdf","to":"New/"}""",
        folders = setOf("Existing"),
    )
    val byId = dst.associateBy { it.id }
    eq("move into new folder", byId[1]?.dest, "Docs/a.pdf")
    eq("move to new path", byId[2]?.dest, "Old/b-renamed.pdf")
    eq("move into existing folder", byId[3]?.dest, "Existing/c.pdf")
    eq("trailing slash means folder", byId[4]?.dest, "New/d.pdf")
    eq("rename dest", checked("""{"op":"rename","path":"x/a.txt","name":"b.txt"}""")[0].dest, "x/b.txt")
    eq("tag case-insensitive", checked("""{"op":"tag","path":"a","tag":"Blue"}""")[0].tag, 4)
    eq("tag blue", checked("""{"op":"tag","path":"a","tag":"blue"}""")[0].tag, 4)
    eq("tag none", checked("""{"op":"tag","path":"a","tag":"none"}""")[0].tag, -1)
    check("tag none ok", checked("""{"op":"tag","path":"a","tag":"none"}""")[0].ok)

    // ---------------------------------------------------------------- duplicates
    val dup = checked("""{"op":"move","from":"a.txt","to":"x/"},{"op":"move","from":"b/a.txt","to":"x/"}""", setOf("x"))
    eq("duplicate destination: first ok", dup.count { it.ok }, 1)
    check("duplicate destination flagged", dup.any { !it.ok && it.reason!!.contains("x/a.txt") })
    val twice = checked("""{"op":"move","from":"a.txt","to":"x/"},{"op":"rename","path":"a.txt","name":"b.txt"}""")
    eq("same item twice: second rejected", twice.count { !it.ok }, 1)
    val mk2 = checked("""{"op":"mkdir","path":"A"},{"op":"mkdir","path":"A/"}""")
    eq("mkdir twice", mk2.count { !it.ok }, 1)
    val trMoved = checked("""{"op":"move","from":"a.txt","to":"x/"},{"op":"trash","path":"a.txt"}""")
    check("trash of moved item rejected", trMoved.first { it.op == PlanOp.TRASH }.ok.not())

    // ---------------------------------------------------------------- ordering
    val ord = checked(
        """{"op":"trash","path":"junk.tmp"},{"op":"tag","path":"a","tag":"red"},{"op":"move","from":"a","to":"B/"},{"op":"mkdir","path":"B/C"},{"op":"mkdir","path":"B"}"""
    )
    eq("ops order", ord.map { it.op }, listOf(PlanOp.MKDIR, PlanOp.MKDIR, PlanOp.MOVE, PlanOp.TAG, PlanOp.TRASH))
    eq("mkdir parents first", ord.take(2).map { it.path }, listOf("B", "B/C"))
    // chain a->b, b->c must run b->c first
    val chain = checked("""{"op":"rename","path":"a","name":"b"},{"op":"rename","path":"b","name":"c"}""")
    check("chain all ok", chain.all { it.ok })
    eq("chain order", chain.map { it.path }, listOf("b", "a"))
    val chain3 = checked("""{"op":"rename","path":"a","name":"b"},{"op":"rename","path":"b","name":"c"},{"op":"rename","path":"c","name":"d"}""")
    eq("chain of three", chain3.map { it.path }, listOf("c", "b", "a"))
    // item inside a folder moves before the folder itself
    val nested = checked("""{"op":"move","from":"A","to":"Z/"},{"op":"move","from":"A/f.txt","to":"Y/"}""", setOf("Z", "Y"))
    eq("inner first", nested.map { it.path }, listOf("A/f.txt", "A"))
    // landing inside a folder that then moves
    val landing = checked("""{"op":"move","from":"A","to":"Z/"},{"op":"move","from":"x.txt","to":"A/"}""", setOf("Z", "A"))
    eq("land then move folder", landing.map { it.path }, listOf("x.txt", "A"))
    // independent moves keep their written order
    val indep = checked("""{"op":"move","from":"c","to":"Q/"},{"op":"move","from":"a","to":"Q/"},{"op":"move","from":"b","to":"Q/"}""", setOf("Q"))
    eq("stable order", indep.map { it.path }, listOf("c", "a", "b"))

    // ---------------------------------------------------------------- cycles
    val cyc = checked("""{"op":"rename","path":"a","name":"b"},{"op":"rename","path":"b","name":"a"},{"op":"rename","path":"z","name":"y"}""")
    eq("cycle: both rejected", cyc.count { !it.ok }, 2)
    check("cycle reason", cyc.filter { !it.ok }.all { it.reason!!.contains("circle") })
    check("non-cycle survives", cyc.first { it.path == "z" }.ok)
    val cyc3 = checked("""{"op":"move","from":"x/a","to":"y/a"},{"op":"move","from":"y/a","to":"z/a"},{"op":"move","from":"z/a","to":"x/a"}""")
    eq("three-way cycle rejected", cyc3.count { !it.ok }, 3)

    // ---------------------------------------------------------------- cap
    val many = (0 until 2005).joinToString(",") { """{"op":"tag","path":"f$it","tag":"red"}""" }
    val capped = ClaudePlan.validate(planOf(many))
    eq("cap: total kept", capped.size, 2005)
    eq("cap: ok count", capped.count { it.ok }, ClaudePlan.MAX_ACTIONS)
    eq("cap: rejected", capped.count { !it.ok }, 5)
    check("cap reason", capped.filter { !it.ok }.all { it.reason!!.contains("2,000") })

    // ---------------------------------------------------------------- map line
    eq("map line", ClaudePlan.mapLine('F', "a/b c.jpg", "1.2 MB", "2024-01-02", true), "F | 1.2 MB | 2024-01-02 | a/b c.jpg")
    eq("map line plain", ClaudePlan.mapLine('D', "a/", "", "", false), "D | a/")

    if (failures > 0) {
        println("$failures check(s) failed")
        exitProcess(1)
    }
    println("CLAUDE PLAN OK")
}
