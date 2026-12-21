package com.karthik.unicorn

import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private class Credit(val name: String, val by: String, val file: String)

private val Credits = listOf(
    Credit("Atkinson Hyperlegible Next", "Text font, Braille Institute", "font-atkinsonhyperlegiblenext.txt"),
    Credit("Gabarito", "Title font", "font-gabarito.txt"),
    Credit("Nunito", "Rounded font", "font-nunito.txt"),
    Credit("Literata", "Book font", "font-literata.txt"),
    Credit("JetBrains Mono", "Typewriter and code font", "font-jetbrainsmono.txt"),
    Credit("Material Symbols", "Icons, Google", "apache-2.0.txt"),
    Credit("Jetpack Compose and AndroidX", "The Android Open Source Project", "apache-2.0.txt"),
    Credit("Kotlin and coroutines", "JetBrains", "apache-2.0.txt"),
    Credit("Media3", "Music and video playback, Google", "apache-2.0.txt"),
    Credit("LiteRT-LM", "Runs Gemma on the phone, Google", "apache-2.0.txt"),
    Credit("Zip4j", "Zip files", "apache-2.0.txt"),
    Credit("Apache Commons Compress", "7z, tar and more", "commons-compress-notice.txt"),
    Credit("XZ for Java", "xz files", "xz.txt"),
    Credit("junrar", "rar files", "junrar.txt"),
    Credit("Shizuku API", "Access to app data", "shizuku-api.txt"),
)

/** The open-source work inside Unicorn, each with its full licence. */
@Composable
fun LicencesScreen(onBack: () -> Unit) {
    val look = LocalLook.current
    val ctx = LocalContext.current
    var open: Credit? by remember { mutableStateOf<Credit?>(null) }
    Scaffold(containerColor = look.bg, topBar = { UnicornTopBar("Licences", onBack) }) { pad ->
        LazyColumn(Modifier.fillMaxSize().padding(pad)) {
            item(key = "intro") { Text("Unicorn is built with these fonts and libraries. Thank you to the people who made them.", style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 8.dp)) }
            items(Credits, key = { c: Credit -> c.name }) { c: Credit -> SettingRow(c.name, c.by, onClick = { open = c }) }
            item(key = "end") { Spacer(Modifier.navigationBarsPadding().height(24.dp)) }
        }
    }
    val c = open
    if (c != null) USheet({ open = null }, c.name) {
        val text: String by produceState("", c.file) {
            value = withContext(Dispatchers.IO) {
                fun read(f: String) = try { ctx.assets.open("licences/$f").bufferedReader().use { it.readText() } } catch (t: Throwable) { "The licence text is missing from this build." }
                if (c.file.endsWith("-notice.txt")) read(c.file) + "\n\n" + read("apache-2.0.txt") else read(c.file)
            }
        }
        SelectionContainer { Text(text, style = look.small, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp)) }
    }
}
