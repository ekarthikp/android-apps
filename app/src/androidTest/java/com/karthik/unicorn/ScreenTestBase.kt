package com.karthik.unicorn

// check:allow width height down moveBy moveTo up viewConfiguration eventPeriodMillis

import androidx.compose.ui.geometry.Offset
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
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.longClick
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextReplacement
import androidx.compose.ui.test.performTouchInput
import org.junit.Rule
import java.io.File

/**
 * Shared set-up and helpers for the screen tests. Tests tap and wait like a person: every lookup waits for the
 * node to be on screen (folder listings and viewers load on background threads), and picks the copy that is
 * actually displayed (the navigation drawer keeps its items composed off screen while it is closed).
 */
abstract class ScreenTestBase {
    @get:Rule(order = 0)
    val files = UiTestFiles()

    @get:Rule(order = 1)
    val rule = createAndroidComposeRule<MainActivity>()

    protected val shortWait = 10_000L
    protected val longWait = 60_000L

    // ---------------------------------------------------------------- finding

    /** Index (in onAllNodes(m)) of the first match that is displayed, or -1. */
    protected fun visibleIndex(m: SemanticsMatcher): Int {
        val all = rule.onAllNodes(m)
        val n = try { all.fetchSemanticsNodes().size } catch (t: Throwable) { 0 }
        for (i in 0 until n) {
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
        rule.waitUntil(timeoutMs) { isShown(m) }
    }

    protected fun waitGone(m: SemanticsMatcher, timeoutMs: Long = shortWait) {
        rule.waitUntil(timeoutMs) { !isShown(m) }
    }

    /** Waits until something on disk (or anywhere) is true; the compose clock keeps running meanwhile. */
    protected fun waitFor(timeoutMs: Long = shortWait, condition: () -> Boolean) {
        rule.waitUntil(timeoutMs) { try { condition() } catch (t: Throwable) { false } }
    }

    /** The displayed node matching m (waits for it). */
    protected fun shown(m: SemanticsMatcher, timeoutMs: Long = shortWait): SemanticsNodeInteraction {
        waitShown(m, timeoutMs)
        val i = visibleIndex(m)
        return rule.onAllNodes(m)[if (i >= 0) i else 0]
    }

    protected fun text(t: String): SemanticsMatcher = hasText(t)

    protected fun textPart(t: String): SemanticsMatcher = hasText(t, substring = true)

    protected fun clickableText(t: String): SemanticsMatcher = hasText(t) and hasClickAction()

    protected fun button(contentDescription: String): SemanticsMatcher = hasContentDescription(contentDescription) and hasClickAction()

    protected fun inDialog(m: SemanticsMatcher): SemanticsMatcher = m and hasAnyAncestor(isDialog())

    // ---------------------------------------------------------------- acting

    protected fun tap(m: SemanticsMatcher, timeoutMs: Long = shortWait) {
        shown(m, timeoutMs).performClick()
        rule.waitForIdle()
    }

    protected fun tapText(t: String, timeoutMs: Long = shortWait) = tap(clickableText(t), timeoutMs)

    protected fun tapButton(contentDescription: String, timeoutMs: Long = shortWait) = tap(button(contentDescription), timeoutMs)

    /** A button inside an AlertDialog (the screen behind may show the same word). */
    protected fun tapDialogButton(t: String, timeoutMs: Long = shortWait) = tap(inDialog(clickableText(t)), timeoutMs)

    /** An item of an open dropdown menu; long menus scroll on small screens. */
    protected fun tapMenuItem(t: String) = tapScrolling(clickableText(t) and hasAnyAncestor(isPopup()))

    /** A unique node that may sit below the fold of a scrolling column (scrolled into view first). */
    protected fun tapScrolling(m: SemanticsMatcher) {
        rule.waitUntil(shortWait) { exists(m) }
        val node = rule.onAllNodes(m).onFirst()
        try { node.performScrollTo() } catch (e: Throwable) { }
        node.performClick()
        rule.waitForIdle()
    }

    protected fun longPress(m: SemanticsMatcher) {
        shown(m).performTouchInput { longClick() }
        rule.waitForIdle()
    }

    /** System back, as the back gesture would send it. */
    protected fun pressBack() {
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
        tap(clickableText("Internal storage"), longWait)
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
