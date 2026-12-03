package com.karthik.unicorn

// check:allow width height down moveBy moveTo up viewConfiguration eventPeriodMillis

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.ComposeTimeoutException
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.SemanticsNodeInteraction
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasAnyAncestor
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasContentDescription
import androidx.compose.ui.test.hasSetTextAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isDialog
import androidx.compose.ui.test.isPopup
import androidx.compose.ui.test.isRoot
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import androidx.compose.ui.test.printToString
import org.junit.Rule
import java.io.File

/**
 * Shared set-up and helpers for the screen tests. Tests tap and wait like a person: every lookup waits for the
 * node to be on screen (folder listings and viewers load on background threads), and picks the copy that is
 * actually displayed (the navigation drawer keeps its items composed off screen while it is closed).
 */
abstract class ScreenTestBase {
    companion object {
        const val LOG_TAG = "UnicornScreenTest"
    }

    @get:Rule(order = 0)
    val files = UiTestFiles()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    protected val shortWait = 10_000L
    protected val longWait = 60_000L

    // ---------------------------------------------------------------- finding

    /**
     * True when the node is really on screen: placed, with its centre inside the display, not inside the closed
     * navigation drawer (whose items stay composed while it is shut), and passing assertIsDisplayed.
     */
    private fun onScreen(node: SemanticsNode): Boolean {
        if (!node.layoutInfo.isPlaced) return false
        val b: Rect = node.boundsInWindow
        if (b.width <= 0f || b.height <= 0f) return false
        val dm = files.ctx.resources.displayMetrics
        val cx = b.center.x
        val cy = b.center.y
        if (cx < 0f || cy < 0f || cx > dm.widthPixels.toFloat() || cy > dm.heightPixels.toFloat()) return false
        return !inClosedDrawer(node)
    }

    /** The drawer pane carries a pane title and gets a Dismiss action only while it is open. */
    private fun inClosedDrawer(node: SemanticsNode): Boolean {
        var p: SemanticsNode? = node
        while (p != null) {
            val c = p.config
            if (SemanticsProperties.PaneTitle in c && SemanticsProperties.IsDialog !in c) {
                val title: String = c[SemanticsProperties.PaneTitle]
                if (title.contains("Navigation", ignoreCase = true) && SemanticsActions.Dismiss !in c) return true
            }
            p = p.parent
        }
        return false
    }

    /** The last exception fetching nodes threw (an exception from the app is rethrown there), for reports. */
    private var lastFetchError: Throwable? = null

    /** Index (in onAllNodes(m)) of the first match that is on screen, or -1. */
    protected fun visibleIndex(m: SemanticsMatcher): Int {
        val all = rule.onAllNodes(m)
        val nodes: List<SemanticsNode> = try { all.fetchSemanticsNodes() } catch (t: Throwable) { lastFetchError = t; emptyList() }
        for (i in nodes.indices) {
            val ok = try { onScreen(nodes[i]) } catch (t: Throwable) { false }
            if (!ok) continue
            val shown = try {
                all[i].assertIsDisplayed()
                true
            } catch (t: Throwable) {
                false
            }
            if (shown) return i
        }
        return -1
    }

    protected fun isShown(m: SemanticsMatcher): Boolean = visibleIndex(m) >= 0

    protected fun exists(m: SemanticsMatcher): Boolean =
        try { rule.onAllNodes(m).fetchSemanticsNodes().isNotEmpty() } catch (t: Throwable) { false }

    protected fun waitShown(m: SemanticsMatcher, timeoutMs: Long = shortWait) {
        waitOrExplain("on screen: " + m.description, timeoutMs, m) { isShown(m) }
    }

    protected fun waitGone(m: SemanticsMatcher, timeoutMs: Long = shortWait) {
        waitOrExplain("gone from screen: " + m.description, timeoutMs, m) { !isShown(m) }
    }

    protected fun waitExists(m: SemanticsMatcher, timeoutMs: Long = shortWait) {
        waitOrExplain("in the semantics tree: " + m.description, timeoutMs, m) { exists(m) }
    }

    /** Waits until something on disk (or anywhere) is true; the compose clock keeps running meanwhile. */
    protected fun waitFor(what: String, timeoutMs: Long = shortWait, condition: () -> Boolean) {
        waitOrExplain(what, timeoutMs, null) { try { condition() } catch (t: Throwable) { false } }
    }

    /** The displayed node matching m (waits for it). */
    protected fun shown(m: SemanticsMatcher, timeoutMs: Long = shortWait): SemanticsNodeInteraction {
        waitShown(m, timeoutMs)
        val i = visibleIndex(m)
        return rule.onAllNodes(m)[if (i >= 0) i else 0]
    }

    // ---------------------------------------------------------------- failure reports

    /**
     * rule.waitUntil, but a timeout fails with an AssertionError that says what was awaited, lists every node
     * matching the matcher (with bounds and why it does not count as on screen) and dumps the merged and the
     * unmerged semantics trees, so a CI log shows exactly what was on screen. The report also goes to logcat.
     */
    protected fun waitOrExplain(what: String, timeoutMs: Long, m: SemanticsMatcher?, condition: () -> Boolean) {
        var lastError: Throwable? = null
        lastFetchError = null
        try {
            rule.waitUntil(timeoutMs) {
                try { condition() } catch (t: Throwable) { lastError = t; false }
            }
        } catch (e: ComposeTimeoutException) {
            val report = StringBuilder()
            report.append("Timed out after ").append(timeoutMs).append(" ms waiting for ").append(what).append('\n')
            val le = lastError ?: lastFetchError
            if (le != null) report.append("Last error while checking (often an exception thrown in the app):\n")
                .append(Log.getStackTraceString(le)).append('\n')
            if (m != null) report.append(describeMatches(m))
            report.append(screenDump())
            report.append(threadDump())
            val text = report.toString()
            logLong(text)
            throw AssertionError(text, e)
        }
    }

    private fun describeMatches(m: SemanticsMatcher): String {
        val sb = StringBuilder()
        val nodes: List<SemanticsNode> = try { rule.onAllNodes(m).fetchSemanticsNodes() } catch (t: Throwable) { emptyList() }
        sb.append("Nodes matching it: ").append(nodes.size).append('\n')
        for (n in nodes) {
            val b = try { n.boundsInWindow.toString() } catch (t: Throwable) { "?" }
            val placed = try { n.layoutInfo.isPlaced } catch (t: Throwable) { false }
            val drawer = try { inClosedDrawer(n) } catch (t: Throwable) { false }
            val on = try { onScreen(n) } catch (t: Throwable) { false }
            sb.append("  id=").append(n.id).append(" boundsInWindow=").append(b).append(" placed=").append(placed)
                .append(" inClosedDrawer=").append(drawer).append(" onScreen=").append(on).append('\n')
        }
        return sb.toString()
    }

    private fun screenDump(): String {
        val sb = StringBuilder()
        sb.append("---- merged semantics tree ----\n")
        sb.append(try { rule.onAllNodes(isRoot()).printToString(maxDepth = 25) } catch (t: Throwable) { "(could not print: $t)" })
        sb.append("\n---- unmerged semantics tree ----\n")
        sb.append(try { rule.onAllNodes(isRoot(), useUnmergedTree = true).printToString(maxDepth = 25) } catch (t: Throwable) { "(could not print: $t)" })
        sb.append('\n')
        return sb.toString()
    }

    /** logcat cuts long lines: log the report in pieces. */
    /**
     * Stacks of the main thread and of every thread that is running app code or is blocked, so a screen stuck
     * on a spinner shows which thread is waiting and on what.
     */
    private fun threadDump(): String {
        val sb = StringBuilder("---- threads ----\n")
        val all: Map<Thread, Array<StackTraceElement>> = try { Thread.getAllStackTraces() } catch (t: Throwable) { emptyMap() }
        for ((th, st) in all) {
            val app = st.any { it.className.startsWith("com.karthik.unicorn") && !it.className.contains("ScreenTest") && !it.className.contains("UiTestFiles") }
            val main = th.name == "main"
            val blocked = th.state == Thread.State.BLOCKED
            if (!main && !app && !blocked) continue
            sb.append('"').append(th.name).append("\" ").append(th.state).append('\n')
            for (f in st.take(25)) sb.append("    at ").append(f).append('\n')
        }
        return sb.toString()
    }

    /**
     * True when this device's clipboard gives back what was put on it. Headless CI emulators sometimes return
     * nothing (the host clipboard bridge), so a clipboard check is only meaningful when this passes.
     */
    protected fun clipboardWorks(): Boolean {
        val cm = files.ctx.getSystemService(android.content.Context.CLIPBOARD_SERVICE) as android.content.ClipboardManager
        val probe = "unicorn-probe-" + System.nanoTime()
        val back: String = try {
            rule.runOnUiThread {
                cm.setPrimaryClip(android.content.ClipData.newPlainText("probe", probe))
                cm.primaryClip?.getItemAt(0)?.text?.toString() ?: ""
            }
        } catch (t: Throwable) { "" }
        val ok = back == probe
        Log.w(LOG_TAG, "clipboard round trip: " + (if (ok) "works" else "returned nothing"))
        return ok
    }

    private fun logLong(text: String) {
        var i = 0
        while (i < text.length) {
            val end = minOf(text.length, i + 3000)
            Log.e(LOG_TAG, text.substring(i, end))
            i = end
        }
    }

    protected fun text(t: String): SemanticsMatcher = hasText(t)

    protected fun textPart(t: String): SemanticsMatcher = hasText(t, substring = true)

    protected fun clickableText(t: String): SemanticsMatcher = hasText(t) and hasClickAction()

    protected fun button(contentDescription: String): SemanticsMatcher = hasContentDescription(contentDescription) and hasClickAction()

    protected fun inDialog(m: SemanticsMatcher): SemanticsMatcher = m and hasAnyAncestor(isDialog())

    // ---------------------------------------------------------------- acting

    protected fun tap(m: SemanticsMatcher, timeoutMs: Long = shortWait) {
        val node = shown(m, timeoutMs)
        Log.i(LOG_TAG, "tap " + m.description)
        node.performClick()
        rule.waitForIdle()
    }

    protected fun tapText(t: String, timeoutMs: Long = shortWait) = tap(clickableText(t), timeoutMs)

    protected fun tapButton(contentDescription: String, timeoutMs: Long = shortWait) = tap(button(contentDescription), timeoutMs)

    /** A button inside an AlertDialog (the screen behind may show the same word). */
    protected fun tapDialogButton(t: String, timeoutMs: Long = shortWait) = tap(inDialog(clickableText(t)), timeoutMs)

    /** An item inside the open navigation drawer (its pane carries a pane title). */
    protected fun drawerItem(t: String): SemanticsMatcher =
        clickableText(t) and hasAnyAncestor(SemanticsMatcher.keyIsDefined(SemanticsProperties.PaneTitle))

    /** Scrolls the open drawer to the item (the drawer list is taller than the screen) and waits for it. */
    protected fun showDrawerItem(t: String) {
        waitExists(drawerItem(t))
        rule.onAllNodes(drawerItem(t)).onFirst().performScrollTo()
        waitShown(drawerItem(t))
    }

    /** Opens the drawer item: scrolls to it and taps it. */
    protected fun tapDrawerItem(t: String) {
        showDrawerItem(t)
        tap(drawerItem(t))
    }

    /** An item of an open dropdown menu; long menus scroll on small screens. */
    protected fun tapMenuItem(t: String) = tapScrolling(clickableText(t) and hasAnyAncestor(isPopup()))

    /** A unique node that may sit below the fold of a scrolling column (scrolled into view first). */
    protected fun tapScrolling(m: SemanticsMatcher) {
        waitExists(m)
        val node = rule.onAllNodes(m).onFirst()
        try { node.performScrollTo() } catch (e: Throwable) { }
        Log.i(LOG_TAG, "tap (scrolled into view) " + m.description)
        node.performClick()
        rule.waitForIdle()
    }

    protected fun longPress(m: SemanticsMatcher) {
        val node = shown(m)
        Log.i(LOG_TAG, "long-press " + m.description)
        node.performTouchInput { longClick() }
        rule.waitForIdle()
    }

    /** System back, as the back gesture would send it. */
    protected fun pressBack() {
        Log.i(LOG_TAG, "back")
        val activity = rule.activity // read off the main thread: the getter goes through ActivityScenario
        rule.runOnUiThread { activity.onBackPressedDispatcher.onBackPressed() }
        rule.waitForIdle()
    }

    /**
     * The 1.1 crash gesture: finger down on a line, hold for a long-press, then drag down across several lines
     * and on past the bottom edge in small steps (so a scrolling list would keep scrolling), then lift.
     */
    protected fun longPressAndDragPastBottom(node: SemanticsNodeInteraction) {
        node.performTouchInput {
            val start = Offset(width * 0.5f, height * 0.2f)
            down(start)
            val holdSteps = ((viewConfiguration.longPressTimeoutMillis + 300L) / eventPeriodMillis + 1L).toInt()
            repeat(holdSteps) { moveBy(Offset(0f, 0f)) }
            var y = start.y
            val end = height + 300f
            while (y < end) {
                y += 24f
                moveTo(Offset(start.x, y))
            }
            repeat(40) { moveBy(Offset(0f, 2f)) }
            up()
        }
        rule.waitForIdle()
    }

    // ---------------------------------------------------------------- app flows

    /** From the home screen: open Internal storage, then "Go to path" to `path`. Waits for the folder to load. */
    protected fun openBrowserAt(path: String) {
        // "Browse" on the Internal storage card: the drawer has an "Internal storage" item too, "Browse" is home-only.
        waitShown(text("Internal storage"), longWait)
        tap(clickableText("Browse"))
        waitShown(button("More options"))
        goToPath(path)
    }

    /** In the browser: overflow menu > Go to path, type the path, Go. */
    protected fun goToPath(path: String) {
        tapButton("More options")
        tapMenuItem("Go to path")
        shown(inDialog(hasSetTextAction())).performTextReplacement(path)
        tapDialogButton("Go")
        waitGone(inDialog(hasSetTextAction()))
        waitShown(text(File(path).name))
        rule.waitForIdle()
    }

    /** A row of the folder list (its merged node carries the file name). */
    protected fun row(name: String): SemanticsMatcher = clickableText(name)

    protected fun waitRow(name: String, timeoutMs: Long = shortWait) = waitShown(row(name), timeoutMs)

    protected fun selectByLongPress(name: String) {
        longPress(row(name))
        waitShown(text("1 selected"))
    }

    protected fun backToBrowser() {
        pressBack()
        waitShown(button("More options"))
    }
}
