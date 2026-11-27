package com.ekarthikp.pocketagent

import android.accessibilityservice.AccessibilityService
import android.accessibilityservice.GestureDescription
import android.graphics.Path
import android.graphics.Rect
import android.os.Bundle
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo

/** Something on screen that can be tapped or typed into. */
class ScreenElement(
    val node: AccessibilityNodeInfo,
    val labels: List<String>,
    val kind: String,
    val viewId: String,
    val editable: Boolean,
    val password: Boolean,
    private val focused: Boolean,
    private val checkState: String,
) {
    val isImage: Boolean get() = kind == "Image"

    /** One line for the model, like: Button "Send"  or  TextField "Message" (type here). */
    fun line(): String {
        val sb = StringBuilder(kind)
        if (labels.isNotEmpty()) {
            val shown = labels.joinToString(" | ") { if (it.length > 50) it.substring(0, 50) + "..." else it }
            sb.append(" \"").append(shown.replace('\n', ' ')).append('"')
        } else if (viewId.isNotEmpty() && !password) {
            sb.append(" id=").append(viewId)
        } else if (!password) {
            sb.append(" (no label)")
        }
        if (editable && !password) sb.append(if (focused) " (type here, focused)" else " (type here)")
        if (checkState.isNotEmpty()) sb.append(" (").append(checkState).append(')')
        return sb.toString()
    }
}

/** What was on screen at one moment: the tappable elements, numbered, and the plain text. */
class ScreenSnapshot(
    val packageName: String,
    val elements: List<ScreenElement>,
    val texts: List<String>,
    private val truncated: Boolean,
) {
    fun render(): String {
        val sb = StringBuilder()
        sb.append("App on screen: ").append(packageName.ifEmpty { "unknown" }).append('\n')
        if (elements.isEmpty()) {
            sb.append("Nothing here can be tapped.\n")
        } else {
            sb.append("You can tap or type in these (use the number):\n")
            for ((i, e) in elements.withIndex()) {
                sb.append('[').append(i).append("] ").append(e.line()).append('\n')
            }
            if (truncated) sb.append("(more below, scroll down to see it)\n")
        }
        if (texts.isNotEmpty()) {
            sb.append("Plain text on screen (cannot be tapped):\n")
            for (t in texts) {
                sb.append("- ").append(if (t.length > 80) t.substring(0, 80) + "..." else t).append('\n')
            }
        }
        return sb.toString().trim()
    }

    /** A short list of what can be tapped, for error messages. */
    fun choices(): String {
        if (elements.isEmpty()) return "nothing on this screen"
        return elements.withIndex().take(14).joinToString("; ") { (i, e) -> "[$i] ${e.line()}" }
    }
}

/**
 * Lets the assistant see and operate other apps. Android only starts this after the user turns
 * it on in Settings > Accessibility. It does nothing by itself; it only acts when the assistant
 * calls it during a task.
 */
class ControlService : AccessibilityService() {

    private class Draft(val node: AccessibilityNodeInfo) {
        val labels = ArrayList<String>()
    }

    private var last: ScreenSnapshot? = null

    /** Hears when the user unlocks the phone, so a waiting scheduled message can go out. */
    private val unlockReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context, intent: android.content.Intent?) {
            Scheduler.runDue(applicationContext)
        }
    }
    private var unlockRegistered = false

    override fun onServiceConnected() {
        super.onServiceConnected()
        instance = this
        try {
            androidx.core.content.ContextCompat.registerReceiver(
                this,
                unlockReceiver,
                android.content.IntentFilter(android.content.Intent.ACTION_USER_PRESENT),
                androidx.core.content.ContextCompat.RECEIVER_NOT_EXPORTED,
            )
            unlockRegistered = true
        } catch (_: Exception) {
        }
        // Catch up on anything that came due while the service was not running.
        Scheduler.runDue(applicationContext)
    }

    /** Locks the phone again after this app woke it for a scheduled message. */
    fun lockScreen() {
        try {
            performGlobalAction(GLOBAL_ACTION_LOCK_SCREEN)
        } catch (_: Exception) {
        }
    }

    override fun onUnbind(intent: android.content.Intent?): Boolean {
        if (instance === this) instance = null
        return super.onUnbind(intent)
    }

    override fun onDestroy() {
        if (instance === this) instance = null
        if (unlockRegistered) {
            unlockRegistered = false
            try {
                unregisterReceiver(unlockReceiver)
            } catch (_: Exception) {
            }
        }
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

    /** Reads the screen. Returns null when Android will not let it be read right now. */
    fun snapshot(): ScreenSnapshot? {
        val root = try {
            rootInActiveWindow
        } catch (_: Exception) {
            null
        } ?: return null
        val drafts = ArrayList<Draft>()
        val texts = ArrayList<String>()
        walk(root, null, drafts, texts, 0)
        val elements = drafts.map { d ->
            val n = d.node
            val cls = n.className?.toString()?.substringAfterLast('.') ?: "View"
            val kind = when {
                n.isPassword -> "PasswordField"
                n.isEditable -> "TextField"
                n.isCheckable -> if (cls.contains("Switch")) "Switch" else if (cls.contains("Radio")) "RadioButton" else "CheckBox"
                cls.endsWith("Button") -> "Button"
                cls.contains("Image") -> "Image"
                cls.contains("Tab") -> "Tab"
                else -> "Item"
            }
            val state = if (n.isCheckable) (if (n.isChecked) "on" else "off") else if (n.isSelected) "selected" else ""
            ScreenElement(
                node = n,
                labels = d.labels,
                kind = kind,
                viewId = n.viewIdResourceName?.substringAfterLast('/') ?: "",
                editable = n.isEditable,
                password = n.isPassword,
                focused = n.isFocused,
                checkState = state,
            )
        }
        val snap = ScreenSnapshot(
            packageName = root.packageName?.toString() ?: "",
            elements = elements,
            texts = texts,
            truncated = drafts.size >= MAX_ELEMENTS,
        )
        last = snap
        return snap
    }

    /** A numbered list of what is on screen, short enough for a small model to read. */
    fun readScreen(): String = snapshot()?.render() ?: "The screen cannot be read right now."

    /**
     * Walks the screen tree. Every tappable or typable node becomes one numbered element that
     * carries the text inside it; text that sits in nothing tappable is kept as plain text.
     */
    private fun walk(
        node: AccessibilityNodeInfo?,
        owner: Draft?,
        drafts: MutableList<Draft>,
        texts: MutableList<String>,
        depth: Int,
    ) {
        if (node == null || depth > 45) return
        if (!node.isVisibleToUser) return
        var current = owner
        if ((node.isClickable || node.isEditable) && drafts.size < MAX_ELEMENTS) {
            current = Draft(node)
            drafts.add(current)
        }
        val label = labelOf(node)
        if (label != null) {
            if (current != null && current.labels.size < 4) {
                if (label !in current.labels) current.labels.add(label)
            } else if (texts.size < MAX_TEXTS && label !in texts) {
                texts.add(label)
            }
        }
        for (i in 0 until node.childCount) {
            val child = try {
                node.getChild(i)
            } catch (_: Exception) {
                null
            }
            walk(child, current, drafts, texts, depth + 1)
        }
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

    /** The text currently inside a text field. */
    fun textOf(element: ScreenElement): String = try {
        element.node.refresh()
        element.node.text?.toString() ?: ""
    } catch (_: Exception) {
        ""
    }

    /** Number of the Send button on the last-read screen, or -1. */
    fun sendButtonIndex(): Int {
        val snap = last ?: return -1
        return snap.elements.indexOfFirst { isSendButton(it) }
    }

    // ---- Acting on the screen ----

    fun blockedReason(): String? {
        val pkg = currentPackage()
        if (pkg == packageName) return "Pocket Agent is on screen. Open the other app first with open_app."
        if (BLOCKED_PACKAGES.any { pkg == it }) {
            return "This is a system permission or install screen. The assistant is not allowed to act here; the user must do it."
        }
        return null
    }

    private fun matchByText(snap: ScreenSnapshot?, wanted: String): ScreenElement? {
        if (snap == null) return null
        val lower = wanted.lowercase()
        return snap.elements.firstOrNull { e -> e.labels.any { it.lowercase() == lower } }
            ?: snap.elements.firstOrNull { e -> e.labels.any { it.lowercase().contains(lower) } }
            ?: snap.elements.firstOrNull { e -> e.viewId.isNotEmpty() && e.viewId.lowercase() == lower }
    }

    fun tap(target: String): String {
        blockedReason()?.let { return it }
        val t = target.trim().trim('[', ']', '"', '\'')
        if (t.isEmpty()) return "Say what to tap: a number from the screen list, or the visible text."
        val index = t.toIntOrNull()
        // A number refers to the list the model last saw; text is matched against the screen now.
        val snap = if (index != null) (last ?: snapshot()) else snapshot()
        val element = if (index != null) snap?.elements?.getOrNull(index) else matchByText(snap, t)
        if (element == null) {
            val choices = snap?.choices() ?: "nothing, the screen cannot be read"
            val why = when {
                index != null -> "There is no element number $index on this screen."
                snap != null && snap.texts.any { it.lowercase().contains(t.lowercase()) } ->
                    "\"$t\" is plain text on this screen and cannot be tapped."
                else -> "Nothing on this screen is called \"$t\"."
            }
            return "$why Nothing was tapped. You can tap: $choices"
        }
        return if (click(element)) "Tapped ${element.line()}." else "Could not tap ${element.line()}."
    }

    /** Clicks an element, with a touch at its position as the fallback. */
    fun click(element: ScreenElement): Boolean {
        val node = element.node
        try {
            node.refresh()
        } catch (_: Exception) {
        }
        val clicked = try {
            if (node.isEditable) node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        } catch (_: Exception) {
            false
        }
        if (clicked) return true
        val rect = Rect()
        node.getBoundsInScreen(rect)
        if (rect.isEmpty) return false
        return gestureTap(rect.exactCenterX(), rect.exactCenterY())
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

    /** Replaces the content of a text field. Never touches password fields. */
    fun setText(element: ScreenElement, text: String): Boolean {
        if (!element.editable || element.password) return false
        val args = Bundle()
        args.putCharSequence(AccessibilityNodeInfo.ACTION_ARGUMENT_SET_TEXT_CHARSEQUENCE, text)
        return try {
            element.node.performAction(AccessibilityNodeInfo.ACTION_FOCUS)
            element.node.performAction(AccessibilityNodeInfo.ACTION_SET_TEXT, args)
        } catch (_: Exception) {
            false
        }
    }

    fun typeText(text: String, target: String?): String {
        blockedReason()?.let { return it }
        val snap = snapshot() ?: return "The screen cannot be read right now."
        var field: ScreenElement? = null
        if (!target.isNullOrBlank()) {
            val t = target.trim().trim('[', ']', '"', '\'')
            val index = t.toIntOrNull()
            field = if (index != null) snap.elements.getOrNull(index) else matchByText(snap, t)
            if (field != null && !field.editable) field = null
        }
        if (field == null) {
            val focused = try {
                findFocus(AccessibilityNodeInfo.FOCUS_INPUT)
            } catch (_: Exception) {
                null
            }
            if (focused != null) field = snap.elements.firstOrNull { it.editable && it.node == focused }
        }
        if (field == null) {
            field = snap.elements.firstOrNull { it.editable && !it.password }
                ?: snap.elements.firstOrNull { it.editable }
        }
        if (field == null) return "There is no text field on this screen. Tap the field or the search icon first."
        if (field.password) return "That is a password field. The assistant never types passwords; the user must do it."
        return if (setText(field, text)) "Typed the text." else "Could not type into that field."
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

    fun pressBack(): Boolean = try {
        performGlobalAction(GLOBAL_ACTION_BACK)
    } catch (_: Exception) {
        false
    }

    fun pressKey(key: String): String {
        when (key.trim().lowercase()) {
            "back" -> return if (pressBack()) "Pressed back." else "Could not press back."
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
        private const val MAX_ELEMENTS = 40
        private const val MAX_TEXTS = 25

        private val SEND_LABELS = setOf("send", "send message", "send sms", "send mms")

        private val BLOCKED_PACKAGES = setOf(
            "com.google.android.permissioncontroller",
            "com.android.permissioncontroller",
            "com.samsung.android.permissioncontroller",
            "com.google.android.packageinstaller",
            "com.android.packageinstaller",
            "com.samsung.android.packageinstaller",
        )

        /** True for the button that sends a typed message. */
        fun isSendButton(e: ScreenElement): Boolean {
            if (e.editable) return false
            if (e.labels.any { it.trim().lowercase() in SEND_LABELS }) return true
            val id = e.viewId.lowercase()
            return e.labels.isEmpty() && (id == "send" || id.startsWith("send_") || id.endsWith("_send"))
        }

        @Volatile
        var instance: ControlService? = null
            private set

        val isOn: Boolean get() = instance != null
    }
}
