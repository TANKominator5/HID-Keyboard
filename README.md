# KeyStream HID Keyboard

Type text from an Android device into a paired computer using Bluetooth HID.

## Connecting to a PC

1. Open KeyStream and turn Bluetooth on if asked. **Keep the app open while pairing**:
   Windows only creates a keyboard for a phone that offers one at that moment.
2. On the PC, open Bluetooth settings, add this phone, and accept on both devices.
   The app connects a few seconds later and shows **Paired & Ready**.

After that, KeyStream reconnects to the last PC when it is opened or when the phone's
Bluetooth comes back on. If the PC's Bluetooth was restarted, tap **Reconnect to PC**.

If the PC does not accept the keyboard, the pairing is out of date: one side forgot it,
or it was made while KeyStream was closed. Remove the phone in the PC's Bluetooth
settings, then use **Connect to PC → Re-pair**, or unpair on both sides and start again.

Typing starts about half a second after START because the Bluetooth link has to wake up
first; keys sent earlier can be lost.

## Typing modes

- **Text mode** retains optional letter jitter and word pauses. Jitter applies
  only to letters. Word pauses happen at most once per horizontal whitespace run
  between alphanumeric words, never on indentation, newlines, or trailing spaces.
  Pause frequency defaults to 25% of eligible boundaries and can be changed.
- **Code mode** disables letter jitter but supports the same optional word pauses
  and frequency control as Text mode. Pauses never trigger on leading whitespace.
  Source spaces and tabs are preserved by default. CRLF and CR line endings become
  one Enter per line. Each Enter is preceded by Esc (closes autocomplete popups so
  Enter is not taken as "accept suggestion") and followed by
  Shift+Home, Space, Shift+Home, Backspace, which removes whatever indentation the
  IDE auto-inserted before the source indentation is typed. These are Windows/Linux
  shortcuts; do not use Code mode in Vim or Jupyter, where Esc changes mode.
- **Fast indentation** (Code mode) sends leading spaces/tabs with a maximum of
  10 ms per key-down and key-up phase, or the selected delay if faster. Other
  characters use the normal speed. Turn this off or lower typing speed if the host
  drops keystrokes.
- **Use tabs for indentation** (Code mode, opt-in) converts leading whitespace to
  the fewest tabs plus leftover spaces at the selected tab width (2, 4, or 8
  columns; default 4). Mixed spaces/tabs are measured using tab stops, and inline
  spaces/tabs are untouched. This reduces keystrokes while preserving visual
  alignment **only when the target editor uses the same tab width**. It changes
  whitespace bytes: leave it off for tab-sensitive formats (such as YAML),
  space-only codebases, or whitespace-sensitive multiline strings. The app does
  not parse the language to decide where tabs are safe.

### Pause and resume

**PAUSE** stops after the current character with every key released, and **RESUME**
continues with the next one. Typing resumes wherever the PC's cursor is by then, so put
it back where it was if you clicked elsewhere. In Code mode a pause waits until the
Enter and auto-indent sequence is complete. Settings stay locked until typing finishes
or is stopped.

### Set up the receiving editor

Bluetooth HID cannot read the editor's text, cursor, indentation, or settings.
For reliable code output:

1. Auto-indent can stay on (Code mode replaces it). Disable automatic
   bracket/quote closing and format-on-type. For example, in VS Code set
   `editor.autoClosingBrackets` and `editor.autoClosingQuotes` to `never`,
   and `editor.formatOnType` to `false`. Disable completion acceptance on Tab if
   it changes the typed text.
2. Start at the beginning of an empty line with no selection. Source indentation
   includes the first line; existing document indentation is not accounted for.
3. Match the host keyboard layout to US QWERTY (the current HID keymap). Characters
   absent from that keymap are not supported. Match tab settings to the source;
   the editor may expand literal Tab keystrokes to spaces.
4. In Notepad or another plain text editor, disable auto-indent if available;
   otherwise no editor-specific indentation setup is needed.

Editor-specific profiles are not implemented. Code mode removes auto-indent after
Enter only; other editor-generated text (closing brackets, formatting) depends on
the above setup.

## Verification

Use JDK 17 with the current Gradle/Kotlin tooling. Flutter can select the JDK
bundled with Android Studio instead of `JAVA_HOME`; newer Studio installations
may bundle incompatible JDK 25. Check the selected Java path with
`flutter doctor -v`. If needed, run `flutter config --jdk-dir="<JDK 17 path>"`
and restart your IDE's run session. This setting applies to all Flutter projects
for your user, not just this repository.

Run Flutter bridge/UI tests with `flutter test`, and native timing/typing tests
from `android` with `./gradlew :app:testDebugUnitTest` (`gradlew.bat` on Windows).

For a real Bluetooth check, type nested code with blank lines, dedents, tabs,
mixed whitespace, and CRLF input into both Notepad and a configured code editor.
Compare the output to the source (allowing normalized line endings). Repeat with
fast indentation on/off, and check Stop during indentation and word pauses. With
tab conversion enabled, compare visual columns using matching tab widths instead
of exact whitespace bytes. Host timing and formatting behavior require real-device
verification.

## Getting Started

This project is a starting point for a Flutter application.

A few resources to get you started if this is your first Flutter project:

- [Lab: Write your first Flutter app](https://docs.flutter.dev/get-started/codelab)
- [Cookbook: Useful Flutter samples](https://docs.flutter.dev/cookbook)

For help getting started with Flutter development, view the
[online documentation](https://docs.flutter.dev/), which offers tutorials,
samples, guidance on mobile development, and a full API reference.
