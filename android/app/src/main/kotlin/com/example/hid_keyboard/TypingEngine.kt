package com.example.hid_keyboard

import java.util.Random

data class TypingOptions(
    val delayMs: Long = 25,
    val letterJitter: Boolean = false,
    val wordPause: Boolean = false,
    val codeMode: Boolean = false,
    val fastIndentation: Boolean = true,
    val wordPauseChance: Int = 25,
    val useTabsForIndentation: Boolean = false,
    val tabWidth: Int = 4
)

/** Non-character keys used by Code mode to neutralise IDE editing aids. */
enum class ControlKey {
    /** Closes autocomplete popups so Enter inserts a newline. */
    ESCAPE,
    /** Shift+Home: selects back to the line start (smart Home on a blank line). */
    SELECT_TO_LINE_START,
    /** Space typed over a selection to replace it; never part of the source text. */
    SPACE,
    BACKSPACE
}

/** Line-aware timing, independent of Android so transport and timing can be tested. */
class TypingEngine(
    private val keyDown: (Char) -> Boolean,
    private val controlKeyDown: (ControlKey) -> Unit,
    private val keyUp: () -> Unit,
    private val isCancelled: () -> Boolean,
    private val isPaused: () -> Boolean = { false },
    /** Runs after a pause ends, before the next key. */
    private val onResume: () -> Unit = {},
    private val sleep: (Long) -> Unit = { Thread.sleep(it) },
    private val random: Random = Random()
) {
    companion object {
        // A starting transport interval, not a guarantee for every host. Users can
        // disable fast indentation to use their normal speed if keys are dropped.
        private const val INDENT_DELAY_MS = 10L
        private const val CANCEL_CHECK_MS = 10L
        private const val PAUSE_CHECK_MS = 50L
    }

    fun type(source: String, options: TypingOptions) {
        val normalized = source.replace("\r\n", "\n").replace('\r', '\n')
        val text = if (options.codeMode && options.useTabsForIndentation) {
            tabifyIndentation(normalized, options.tabWidth.coerceIn(1, 16))
        } else {
            normalized
        }
        val baseDelay = options.delayMs.coerceIn(5L, 200L)
        val fastDelay = if (options.fastIndentation) minOf(baseDelay, INDENT_DELAY_MS) else baseDelay
        var atLineStart = true
        var tokenHasWord = false

        for ((index, ch) in text.withIndex()) {
            // Only pause here: no key is held, and the multi-key Enter sequence of
            // Code mode is never left half done.
            if (!waitWhilePaused()) return

            val horizontalSpace = ch == ' ' || ch == '\t'
            val indentation = atLineStart && horizontalSpace
            val keyDelay = if (options.codeMode && indentation) fastDelay else baseDelay

            // Close any autocomplete popup so Enter inserts a newline instead of
            // accepting a suggestion. Code mode only: Esc is harmful in Vim.
            if (ch == '\n' && options.codeMode && !press(ControlKey.ESCAPE, fastDelay)) return

            // Release even if cancellation, an interrupted sleep, or transport
            // failure happens while a key is held. Never hold keys for word pauses.
            try {
                if (!keyDown(ch)) continue
                if (!waitFor(keyDelay)) return
            } finally {
                keyUp()
            }

            if (ch == '\n') {
                atLineStart = true
                tokenHasWord = false
            } else if (!horizontalSpace) {
                atLineStart = false
                if (index == 0 || text[index - 1].isWhitespace()) {
                    tokenHasWord = ch.isLetterOrDigit()
                } else if (ch.isLetterOrDigit()) {
                    tokenHasWord = true
                }
            }

            var pause = keyDelay
            if (!options.codeMode && options.letterJitter && ch.isLetter()) {
                pause += 5 + random.nextInt(46)
            }
            // Both modes allow at most one pause per horizontal whitespace run
            // between words; never indentation, blank lines, or trailing spaces.
            val wordBoundary = horizontalSpace && !indentation && tokenHasWord &&
                index + 1 < text.length && text[index + 1].isLetterOrDigit()
            if (options.wordPause && wordBoundary &&
                random.nextInt(100) < options.wordPauseChance.coerceIn(0, 100)) {
                pause += 5 + random.nextInt(396)
            }
            if (!waitFor(pause)) return

            if (ch == '\n' && options.codeMode && !clearAutoIndent(fastDelay)) return
        }
    }

    /**
     * Removes indentation the IDE inserted after Enter, so only the source's own
     * indentation is typed. HID cannot see the line, so the sequence must be safe
     * whether or not the editor auto-indented:
     *  1. Shift+Home selects the auto-indent (or nothing on an empty line).
     *  2. Space replaces the selection, leaving exactly one space on the line.
     *  3. Shift+Home selects that space, so the selection is never empty.
     *  4. Backspace deletes only the selection. A bare Backspace could join the
     *     previous line, and IDE "smart backspace" can unindent unpredictably.
     */
    private fun clearAutoIndent(delay: Long): Boolean =
        press(ControlKey.SELECT_TO_LINE_START, delay) &&
            press(ControlKey.SPACE, delay) &&
            press(ControlKey.SELECT_TO_LINE_START, delay) &&
            press(ControlKey.BACKSPACE, delay)

    /** Holds a control key for [delay], releases it, then waits [delay]. */
    private fun press(key: ControlKey, delay: Long): Boolean {
        if (isCancelled()) return false
        try {
            controlKeyDown(key)
            if (!waitFor(delay)) return false
        } finally {
            keyUp()
        }
        return waitFor(delay)
    }

    /** Preserves visual indentation at the configured tab stops, not whitespace bytes. */
    private fun tabifyIndentation(text: String, tabWidth: Int): String = buildString {
        var index = 0
        var atLineStart = true
        while (index < text.length) {
            if (atLineStart) {
                var column = 0
                while (index < text.length && (text[index] == ' ' || text[index] == '\t')) {
                    column += if (text[index] == '\t') tabWidth - column % tabWidth else 1
                    index++
                }
                repeat(column / tabWidth) { append('\t') }
                repeat(column % tabWidth) { append(' ') }
                atLineStart = false
            }
            if (index < text.length) {
                val ch = text[index++]
                append(ch)
                atLineStart = ch == '\n'
            }
        }
    }

    /** Returns false if typing was cancelled, including during the pause. */
    private fun waitWhilePaused(): Boolean {
        while (isPaused()) {
            while (isPaused()) {
                if (isCancelled()) return false
                sleep(PAUSE_CHECK_MS)
            }
            if (isCancelled()) return false
            onResume() // May take a while, so check for another pause afterwards.
        }
        return !isCancelled()
    }

    private fun waitFor(durationMs: Long): Boolean {
        var remaining = durationMs
        while (remaining > 0) {
            if (isCancelled()) return false
            val interval = minOf(remaining, CANCEL_CHECK_MS)
            sleep(interval)
            remaining -= interval
        }
        return !isCancelled()
    }
}
