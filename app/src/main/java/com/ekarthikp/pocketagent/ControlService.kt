package com.ekarthikp.pocketagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/**
 * Lets the assistant see and operate other apps. Android only starts this after the user turns
 * it on in Settings > Accessibility. It does nothing by itself; it only acts when the assistant
 * calls it during a task.
 */
class ControlService : AccessibilityService() {

    private class Element(val node: AccessibilityNodeInfo, val label: String, val line: String)

    private var lastElements: List<Element> = emptyList()

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        super.onDestroy()
    }

    override fun onAccessibilityEvent(event: AccessibilityEvent?) {
        // Nothing to do: the screen is only read when the assistant asks.
    }

    override fun onInterrupt() {
    }

    // ---- Reading the screen ----

    fun currentPackage(): String = try {
        rootInActiveWindow?.packageName?.toString() ?: ""
    } catch (_: Exception) {
        ""
    }

    /** A numbered list of what is on screen, short enough for a small model to read. */
    fun readScreen(): String {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return "The screen cannot be read right now."
        val elements = ArrayList<Element>()
        walk(root, null, elements, 0)
        lastElements = elements
        val sb = StringBuilder()
        sb.append("App on screen: ").append(root.packageName ?: "unknown").append('\n')
        if (elements.isEmpty()) {
            sb.append("(no readable elements)")
        } else {
            for ((i, e) in elements.withIndex()) {
                sb.append('[').append(i).append("] ").append(e.line).append('\n')
            }
            if (elements.size >= MAX_ELEMENTS) sb.append("(more below, scroll down to see it)")
        }
        return sb.toString().trim()
    }

    private fun walk(
        node: AccessibilityNodeInfo?,
        clickableAncestor: AccessibilityNodeInfo?,
        out: MutableList<Element>,
        depth: Int,
    ): Boolean {
        if (node == null || depth > 45 || out.size >= MAX_ELEMENTS) return false
        if (!node.isVisibleToUser) return false
        val clickable = if (node.isClickable) node else clickableAncestor
        val ownLabel = labelOf(node)
        var labelled = false
        if (ownLabel != null || node.isEditable) {
            val target = if (node.isEditable) node else (clickable ?: node)
            out.add(Element(target, ownLabel ?: "", describe(node, ownLabel, clickable != null)))
            labelled = true
        }
        var childLabelled = false
        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            }
            if (walk(child, clickable, out, depth + 1)) childLabelled = true
        }
        if (!labelled && !childLabelled && node.isClickable && out.size < MAX_ELEMENTS) {
            out.add(Element(node, "", describe(node, null, true)))
            labelled = true
        }
        return labelled || childLabelled
    }

    private fun labelOf(node: AccessibilityNodeInfo): String? {
        if (node.isPassword) return null
        val text = node.text?.toString()?.trim()
        if (!text.isNullOrEmpty()) return text
        val desc = node.contentDescription?.toString()?.trim()
        if (!desc.isNullOrEmpty()) return desc
        val hint = node.hintText?.toString()?.trim()
        if (!hint.isNullOrEmpty()) return hint
        return null
    }

    private fun describe(node: AccessibilityNodeInfo, label: String?, clickable: Boolean): String {
        val type = node.className?.toString()?.substringAfterLast('.') ?: "View"
        val sb = StringBuilder()
        sb.append(
            when {
                node.isPassword -> "PasswordField"
                node.isEditable -> "TextField"
                else -> type
            }
        )
        if (label != null) {
            val short = if (label.length > 60) label.substring(0, 60) + "..." else label
            sb.append(" \"").append(short.replace('\n', ' ')).append('"')
        } else if (!node.isPassword) {
            val id = node.viewIdResourceName?.substringAfterLast('/')
            if (!id.isNullOrEmpty()) sb.append(" id=").append(id)
        }
        if (node.isEditable && !node.isPassword) sb.append(" (can type)")
        else if (clickable) sb.append(" (can tap)")
        if (node.isCheckable) sb.append(if (node.isChecked) " (on)" else " (off)")
        if (node.isSelected) sb.append(" (selected)")
        return sb.toString()
    }

    /** Number of the first element on the last-read screen with one of these labels, or -1. */
    fun indexOfLabel(labels: List<String>): Int {
        for ((i, e) in lastElements.withIndex()) {
            val label = e.label.trim().lowercase()
            if (labels.any { label == it }) return i
        }
        return -1
    }

    // ---- Acting on the screen ----

    private fun blockedReason(): String? {
        val pkg = currentPackage()
        if (pkg == packageName) return "Pocket Agent is on screen. Open the other app first with open_app."
        if (BLOCKED_PACKAGES.any { pkg == it }) {
            return "This is a system permission or install screen. The assistant is not allowed to act here; the user must do it."
        }
        return null
    }

    private fun find(target: String): Element? {
        val t = target.trim().trim('[', ']', '"', '\'')
        if (t.isEmpty()) return null
        val index = t.toIntOrNull()
        if (index != null) return lastElements.getOrNull(index)
        // By visible text: refresh first so the match is against what is on screen now.
        readScreen()
        val lower = t.lowercase()
        return lastElements.firstOrNull { it.label.lowercase() == lower }
            ?: lastElements.firstOrNull { it.label.lowercase().contains(lower) }
    }

    fun tap(target: String): String {
        blockedReason()?.let { return it }
        val element = find(target)
            ?: return "Nothing on screen matches \"$target\". Call read_screen and use a number from the list."
        var node: AccessibilityNodeInfo? = element.node
        try {
            node?.refresh()
        } catch (_: Exception) {
        }
        // Try a real click on the element or the nearest clickable parent.
        var hops = 0
        while (node != null && hops < 6) {
            if (node.isClickable) {
                val ok = try {
                    node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
                } catch (_: Exception) {
                    false
                }
                if (ok) return "Tapped ${element.line}."
                break
            }
            node = try {
                node.parent
            } catch (_: Exception) {
                null
            }
            hops++
        }
        // Fall back to a touch at the element's position.
        val rect = Rect()
        element.node.getBoundsInScreen(rect)
        if (rect.isEmpty) return "Could not tap ${element.line}."
        return if (gestureTap(rect.exactCenterX(), rect.exactCenterY())) "Tapped ${element.line}." else "Could not tap ${element.line}."
    }

    private fun gestureTap(x: Float, y: Float): Boolean {
        return try {
            val path = Path()
            path.moveTo(x, y)
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 60))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
    }

    fun typeText(text: String, target: String?): String {
        blockedReason()?.let { return it }
        var node: AccessibilityNodeInfo? = null
        if (!target.isNullOrBlank()) {
            node = find(target)?.node
            if (node != null && !node.isEditable) node = null
        }
        if (node == null) {
            node = try {
                findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (_: Exception) {
                null
            }
            if (node != null && !node.isEditable) node = null
        }
        if (node == null) {
            readScreen()
            node = lastElements.firstOrNull { it.node.isEditable }?.node
        }
        if (node == null) return "There is no text field on screen. Tap the field or the search icon first."
        if (node.isPassword) return "That is a password field. The assistant never types passwords; the user must do it."
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        val ok = try {
            node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Exception) {
            false
        }
        return if (ok) "Typed the text." else "Could not type into that field."
    }

    fun scroll(direction: String): String {
        blockedReason()?.let { return it }
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return "The screen cannot be read right now."
        val down = !direction.lowercase().startsWith("u")
        val scrollable = findScrollable(root, 0)
        if (scrollable != null) {
            val action = if (down) AccessibilityNodeInfo.ACTION_SCROLL_FORWARD else AccessibilityNodeInfo.ACTION_SCROLL_BACKWARD
            val ok = try {
                scrollable.performAction(action)
            } catch (_: Exception) {
                false
            }
            if (ok) return "Scrolled ${if (down) "down" else "up"}."
        }
        // Fall back to a swipe.
        val metrics = resources.displayMetrics
        val x = metrics.widthPixels / 2f
        val from = if (down) metrics.heightPixels * 0.72f else metrics.heightPixels * 0.32f
        val to = if (down) metrics.heightPixels * 0.32f else metrics.heightPixels * 0.72f
        val ok = try {
            val path = Path()
            path.moveTo(x, from)
            path.lineTo(x, to)
            val gesture = GestureDescription.Builder()
                .addStroke(GestureDescription.StrokeDescription(path, 0, 300))
                .build()
            dispatchGesture(gesture, null, null)
        } catch (_: Exception) {
            false
        }
        return if (ok) "Scrolled ${if (down) "down" else "up"}." else "Could not scroll."
    }

    private fun findScrollable(node: AccessibilityNodeInfo?, depth: Int): AccessibilityNodeInfo? {
        if (node == null || depth > 45) return null
        if (node.isScrollable && node.isVisibleToUser) return node
        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            }
            val found = findScrollable(child, depth + 1)
            if (found != null) return found
        }
        return null
    }

    fun pressKey(key: String): String {
        when (key.trim().lowercase()) {
            "back" -> return if (performGlobalAction(GLOBAL_ACTION_BACK)) "Pressed back." else "Could not press back."
            "home" -> return if (performGlobalAction(GLOBAL_ACTION_HOME)) "Went to the home screen." else "Could not go home."
            "recents" -> return if (performGlobalAction(GLOBAL_ACTION_RECENTS)) "Opened recent apps." else "Could not open recent apps."
            "enter", "search", "go", "done" -> {
                blockedReason()?.let { return it }
                val node = try {
                    findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
                } catch (_: Exception) {
                    null
                } ?: return "No text field is focused. Tap the field first."
                val ok = try {
                    node.performAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_IME_ENTER.id)
                } catch (_: Exception) {
                    false
                }
                return if (ok) "Pressed enter." else "This field does not accept enter. Tap the search or send button instead."
            }
            else -> return "Unknown key. Use back, home, recents or enter."
        }
    }

    companion object {
        private const val MAX_ELEMENTS = 45

        private val BLOCKED_PACKAGES = setOf(
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.samsung.android.permissioncontroller",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
        )

        @Volatile
        var instance: ControlService? = null
            private set

        val isOn: Boolean get() = instance != null
    }
}
