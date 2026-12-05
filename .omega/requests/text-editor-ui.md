# Requests from brief 024 (text editor UI, docs/text-editor-design.md brief B)

Brief B did not touch these files. Please apply them after brief A (TextEngine.kt, Fs.readBytes/writeBytes) has landed.

## 1. app/src/main/AndroidManifest.xml

Paste inside `<application>` (for example after the SaveToActivity `<activity>`). INTERNET stays removed.

```xml
        <!-- "Open with" > Unicorn Text Editor, for text files from any app -->
        <activity
            android:name=".TextEditActivity"
            android:exported="true"
            android:label="Unicorn Text Editor"
            android:icon="@mipmap/ic_launcher"
            android:configChanges="orientation|screenSize|screenLayout|smallestScreenSize|keyboardHidden|keyboard|uiMode"
            android:windowSoftInputMode="adjustResize">
            <!-- content:// and file:// with a text-like MIME type -->
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <action android:name="android.intent.action.EDIT" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:scheme="content" />
                <data android:scheme="file" />
                <data android:mimeType="text/*" />
                <data android:mimeType="application/json" />
                <data android:mimeType="application/xml" />
                <data android:mimeType="application/javascript" />
                <data android:mimeType="application/x-javascript" />
                <data android:mimeType="application/x-sh" />
                <data android:mimeType="application/x-shellscript" />
                <data android:mimeType="application/x-yaml" />
                <data android:mimeType="application/yaml" />
                <data android:mimeType="application/toml" />
                <data android:mimeType="application/sql" />
                <data android:mimeType="application/x-subrip" />
                <data android:mimeType="application/x-wine-extension-ini" />
                <data android:mimeType="application/octet-stream" />
            </intent-filter>
            <!-- legacy file:// intents sent without a MIME type: match by extension (pathPattern's .* stops at the first dot) -->
            <intent-filter>
                <action android:name="android.intent.action.VIEW" />
                <action android:name="android.intent.action.EDIT" />
                <category android:name="android.intent.category.DEFAULT" />
                <data android:scheme="file" android:host="*" />
                <data android:pathPattern=".*\\.txt" />
                <data android:pathPattern=".*\\..*\\.txt" />
                <data android:pathPattern=".*\\..*\\..*\\.txt" />
                <data android:pathPattern=".*\\.log" />
                <data android:pathPattern=".*\\..*\\.log" />
                <data android:pathPattern=".*\\..*\\..*\\.log" />
                <data android:pathPattern=".*\\.md" />
                <data android:pathPattern=".*\\..*\\.md" />
                <data android:pathPattern=".*\\..*\\..*\\.md" />
                <data android:pathPattern=".*\\.ini" />
                <data android:pathPattern=".*\\..*\\.ini" />
                <data android:pathPattern=".*\\..*\\..*\\.ini" />
                <data android:pathPattern=".*\\.conf" />
                <data android:pathPattern=".*\\..*\\.conf" />
                <data android:pathPattern=".*\\..*\\..*\\.conf" />
                <data android:pathPattern=".*\\.cfg" />
                <data android:pathPattern=".*\\..*\\.cfg" />
                <data android:pathPattern=".*\\..*\\..*\\.cfg" />
                <data android:pathPattern=".*\\.properties" />
                <data android:pathPattern=".*\\..*\\.properties" />
                <data android:pathPattern=".*\\..*\\..*\\.properties" />
                <data android:pathPattern=".*\\.yaml" />
                <data android:pathPattern=".*\\..*\\.yaml" />
                <data android:pathPattern=".*\\..*\\..*\\.yaml" />
                <data android:pathPattern=".*\\.yml" />
                <data android:pathPattern=".*\\..*\\.yml" />
                <data android:pathPattern=".*\\..*\\..*\\.yml" />
                <data android:pathPattern=".*\\.toml" />
                <data android:pathPattern=".*\\..*\\.toml" />
                <data android:pathPattern=".*\\..*\\..*\\.toml" />
                <data android:pathPattern=".*\\.json" />
                <data android:pathPattern=".*\\..*\\.json" />
                <data android:pathPattern=".*\\..*\\..*\\.json" />
                <data android:pathPattern=".*\\.xml" />
                <data android:pathPattern=".*\\..*\\.xml" />
                <data android:pathPattern=".*\\..*\\..*\\.xml" />
                <data android:pathPattern=".*\\.csv" />
                <data android:pathPattern=".*\\..*\\.csv" />
                <data android:pathPattern=".*\\..*\\..*\\.csv" />
                <data android:pathPattern=".*\\.srt" />
                <data android:pathPattern=".*\\..*\\.srt" />
                <data android:pathPattern=".*\\..*\\..*\\.srt" />
                <data android:pathPattern=".*\\.sh" />
                <data android:pathPattern=".*\\..*\\.sh" />
                <data android:pathPattern=".*\\..*\\..*\\.sh" />
                <data android:pathPattern=".*\\.env" />
                <data android:pathPattern=".*\\..*\\.env" />
                <data android:pathPattern=".*\\..*\\..*\\.env" />
            </intent-filter>
        </activity>
```

Why: `application/octet-stream` is included because Gmail, Telegram and many file managers send .log, .md, .ini,
.conf, .properties and .yaml with that type; a real binary opened that way gets the BINARY banner with "Hex viewer".
`pathPattern` only works for `file://` (provider paths have no extension), needs `host="*"`, and a typeless
`file://` intent can only match a filter without `mimeType`, hence the second filter. `pathSuffix` needs API 31
(minSdk is 26).

No res/ change is needed: the label is a literal and the icon is the launcher icon.

## 2. app/src/main/java/com/karthik/unicorn/MainActivity.kt (one line, in AppRoot)

Replace the `Dest.Text` branch with:

```kotlin
is Dest.Text -> TextEditorScreen(path = d.path, readOnly = d.readOnly, onBack = back, onPreview = { vm.go(Dest.Web(it)) }, onOpenHex = { vm.go(Dest.Hex(it)) })
```

## 3. app/src/main/java/com/karthik/unicorn/ExplorerViewModel.kt

The editor now reads files in protected folders itself (Shizuku/root through `Fs.itemOf` + `Fs.localCopyForViewing`)
and saves them through `Fs.writeBytes`, so it should get the real path, not a peek copy (fixes audit bug 19:
Android/data files were never editable and showed "0 B").

- In `open()`, at the top of the `viewModelScope.launch { ... }` block, **before** the `localCopyForViewing` call, add:

  ```kotlin
  if (item.kind == FileKind.TEXT || item.kind == FileKind.CODE) { go(Dest.Text(item.path, isScratch(item.path))); return@launch }
  ```

- In `openAs(item, mode)`, the same for `mode == "text"`, before the `localCopyForViewing` call:

  ```kotlin
  if (mode == "text") { go(Dest.Text(item.path, isScratch(item.path))); return@launch }
  ```

- In `external()`, the "Open as text" action becomes:

  ```kotlin
  messages.tryEmit(UiMessage("No app can open this file", "Open as text") { go(Dest.Text(path, isScratch(path))) })
  ```

  (Today it passes `readOnly = true` unconditionally.)

`readOnly` now means only "this is our own scratch copy" (cache dirs): the editor shows the COPY banner with
"Save a copy". Files the user cannot write get the NO_WRITE banner from the editor itself.

## Notes

- `TextEditorScreen` keeps contract F (`path, readOnly, onBack, onPreview`) and adds `onOpenHex: ((String) -> Unit)? = null`
  at the end, so MainActivity compiles unchanged until the line above is applied.
- Settings live in their own SharedPreferences `"text_editor"` (`TextEditorPrefs`); Prefs.kt / AppSettings are untouched.
- Drafts go to `filesDir/text-drafts`, content-URI copies to `cacheDir/text-open` (pruned after a day), previews of
  unsaved edits to `cacheDir/text-preview`. Version history stays in `filesDir/versions/<sha1(path)>`.
