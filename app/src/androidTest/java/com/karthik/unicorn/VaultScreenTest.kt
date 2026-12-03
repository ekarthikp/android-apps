package com.karthik.unicorn

import androidx.compose.ui.test.hasScrollToNodeAction
import androidx.compose.ui.test.isEnabled
import androidx.compose.ui.test.onFirst
import androidx.compose.ui.test.performScrollToNode
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith

/** The vault: create a PIN on the PIN pad, lock, unlock, and a wrong PIN shows an error. */
@RunWith(AndroidJUnit4::class)
class VaultScreenTest : ScreenTestBase() {
    /** Creating and opening the vault derive a key from the PIN (600,000 PBKDF2 rounds, slow on purpose). */
    private val keyWait = 120_000L

    @Test
    fun vaultSetUpLockUnlockAndWrongPin() {
        // UiTestFiles moved any existing vault aside, so this is a first-time set-up.
        waitShown(text("Internal storage"), longWait)
        rule.onAllNodes(hasScrollToNodeAction()).onFirst().performScrollToNode(clickableText("Vault"))
        tapText("Vault")

        waitShown(text("Create a PIN"), longWait)
        enterPin("1357")
        waitShown(text("Enter the PIN again"))
        enterPin("1357")
        waitShown(text("The vault is empty"), keyWait)
        assertTrue(Vault.isUnlocked)

        tapText("Lock")
        waitShown(text("Vault is locked"))
        enterPin("1357")
        waitShown(text("The vault is empty"), keyWait)

        tapText("Lock")
        waitShown(text("Vault is locked"))
        enterPin("2468")
        waitShown(text("Wrong PIN"), keyWait)
        waitShown(text("Vault is locked"))
        assertTrue("a wrong PIN must not open the vault", !Vault.isUnlocked)
    }

    private fun enterPin(pin: String) {
        // The pad is in a scrolling column: on a short screen the bottom row needs a scroll.
        for (d in pin) tapScrolling(clickableText(d.toString()))
        tapScrolling(button("OK") and isEnabled())
    }
}
