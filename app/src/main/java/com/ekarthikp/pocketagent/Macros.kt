package com.ekarthikp.pocketagent

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/**
 * Fixed step-by-step routines for common jobs in other apps. A small model is much better at
 * choosing one well-named action than at planning six taps, so the taps are done here in code.
 */
object Macros {

    private suspend fun <T> onMain(block: () -> T): T = withContext(Dispatchers.Main) { block() }

    private fun norm(s: String): String = s.lowercase().replace(Regex("\\s+"), " ").trim()

    private fun isSearch(e: ScreenElement): Boolean {
        if (e.password) return false
        if (e.labels.any { it.lowercase().contains("search") }) return true
        return e.viewId.lowercase().contains("search")
    }

    private fun looksLikeAvatar(e: ScreenElement): Boolean =
        e.isImage || e.labels.all { l ->
            val x = l.lowercase()
            x.endsWith("picture") || x.endsWith("photo") || x.contains("profile")
        }

    /** The row or button for this person: an exact name match first, and not their picture. */
    private fun findContact(snap: ScreenSnapshot, wanted: String): ScreenElement? {
        val candidates = snap.elements.filter { !it.editable && it.labels.isNotEmpty() }
        val exact = candidates.filter { e -> e.labels.any { norm(it) == wanted } }
        val partial = candidates.filter { e -> e.labels.any { norm(it).contains(wanted) } }
        return exact.firstOrNull { !looksLikeAvatar(it) }
            ?: partial.firstOrNull { !looksLikeAvatar(it) }
            ?: exact.firstOrNull()
            ?: partial.firstOrNull()
    }

    /** The box a chat message is typed into (not a search box). */
    private fun messageField(snap: ScreenSnapshot): ScreenElement? {
        val fields = snap.elements.filter { it.editable && !it.password && !isSearch(it) }
        return fields.firstOrNull { f ->
            f.labels.any { l ->
                val x = l.lowercase()
                x.contains("message") || x.contains("type")
            }
        } ?: fields.lastOrNull()
    }

    private fun shows(snap: ScreenSnapshot, message: String): Boolean {
        val wanted = norm(message)
        if (wanted.isEmpty()) return false
        if (snap.texts.any { norm(it).contains(wanted) }) return true
        return snap.elements.any { e -> !e.editable && e.labels.any { norm(it).contains(wanted) } }
    }

    /**
     * Sends a chat message: opens the app, finds the person, types the text, presses Send and
     * checks the result. Returns a plain sentence saying exactly how far it got.
     */
    suspend fun sendMessage(
        ownPackage: String,
        app: String,
        contact: String,
        message: String,
        openApp: (String) -> String,
    ): String {
        if (contact.isBlank()) return "The contact name is missing. Ask the user who to message."
        if (message.isBlank()) return "The message text is missing. Ask the user what to say."
        val service = ControlService.instance
            ?: return "${Tools.CONTROL_OFF} Stop and tell the user to turn on Control other apps in the Settings tab of Pocket Agent, then ask again."
        val appName = app.ifBlank { "WhatsApp" }

        val opened = openApp(appName)
        if (!opened.startsWith("Opened")) return "$opened Nothing was sent."

        // Wait for the other app to be on screen.
        var snap: ScreenSnapshot? = null
        for (i in 0 until 12) {
            delay(500)
            snap = onMain { service.snapshot() }
            if (snap != null && snap.packageName != ownPackage && snap.elements.isNotEmpty()) break
        }
        var screen = snap
        if (screen == null || screen.packageName == ownPackage) {
            return "$appName did not come to the screen. Nothing was sent."
        }
        onMain { service.blockedReason() }?.let { return "$it Nothing was sent." }
        val appPackage = screen.packageName
        val wanted = norm(contact)

        // 1. Find the person: on the current screen, through search, or one screen back.
        var target: ScreenElement? = null
        var searched = false
        for (attempt in 0 until 3) {
            val current = screen ?: break
            target = findContact(current, wanted)
            if (target != null) break
            val search = current.elements.firstOrNull { isSearch(it) }
            if (search != null && !searched) {
                searched = true
                if (search.editable) {
                    onMain { service.setText(search, contact) }
                } else {
                    onMain { service.click(search) }
                    delay(900)
                    val after = onMain { service.snapshot() }
                    val box = after?.elements?.firstOrNull { it.editable && !it.password }
                    if (box != null) onMain { service.setText(box, contact) }
                }
                delay(1600)
                screen = onMain { service.snapshot() }
            } else if (!searched) {
                // No search here, so this is probably a screen deeper in the app. Step back once.
                onMain { service.pressBack() }
                delay(1000)
                screen = onMain { service.snapshot() }
                if (screen?.packageName != appPackage) break
            } else {
                break
            }
        }
        if (target == null) {
            val now = onMain { service.readScreen() }
            return "Could not find a chat or contact called \"$contact\" in $appName. Nothing was sent. Ask the user for the exact name.\nScreen now:\n$now"
        }

        // 2. Open the chat.
        val person: ScreenElement = target
        onMain { service.click(person) }
        delay(1400)
        screen = onMain { service.snapshot() }
        var field = screen?.let { messageField(it) }
        if (field == null && screen != null) {
            // Some apps show a contact card first, with a Message button on it.
            val messageButton = screen.elements.firstOrNull { e ->
                !e.editable && e.labels.any { norm(it).startsWith("message") }
            }
            if (messageButton != null) {
                onMain { service.click(messageButton) }
                delay(1400)
                screen = onMain { service.snapshot() }
                field = screen?.let { messageField(it) }
            }
        }
        if (field == null) {
            val now = onMain { service.readScreen() }
            return "Found \"$contact\" in $appName but could not find the box to type a message in. Nothing was sent.\nScreen now:\n$now"
        }
        onMain { service.blockedReason() }?.let { return "$it Nothing was sent." }

        // 3. Type the message.
        val messageBox: ScreenElement = field
        val typed = onMain { service.setText(messageBox, message) }
        if (!typed) {
            return "Opened the chat with \"$contact\" but could not type into the message box. Nothing was sent."
        }
        delay(800)
        screen = onMain { service.snapshot() }

        // 4. Press Send.
        val send = screen?.elements?.firstOrNull { ControlService.isSendButton(it) }
        if (send == null) {
            val now = onMain { service.readScreen() }
            return "The message is typed in the chat with \"$contact\" but no Send button was found, so it is NOT sent.\nScreen now:\n$now"
        }
        onMain { service.click(send) }
        delay(1500)

        // 5. Check what happened.
        val after = onMain { service.snapshot() }
        val boxAfter = after?.let { messageField(it) }
        val stillInBox = boxAfter != null && norm(onMain { service.textOf(boxAfter) }).contains(norm(message))
        val visible = after != null && shows(after, message)
        return when {
            !stillInBox && visible ->
                "Sent. The message to \"$contact\" now shows in the $appName chat: \"$message\". Do not send it again."
            !stillInBox ->
                "Send was pressed and the message box is now empty, so the message to \"$contact\" was most likely sent, but it could not be seen in the chat to confirm. Do not send it again; tell the user to check."
            else ->
                "Send was pressed but the message is still in the message box, so it may NOT have been sent. Tell the user to check $appName."
        }
    }
}
