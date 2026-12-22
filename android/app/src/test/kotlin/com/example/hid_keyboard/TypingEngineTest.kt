package com.example.hid_keyboard

import java.util.Random
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TypingEngineTest {
    private class FixedRandom(private val chanceRoll: Int = 0) : Random() {
        val bounds = mutableListOf<Int>()
        override fun nextInt(bound: Int): Int {
            bounds += bound
            return if (bound == 100) chanceRoll else 0
        }
    }

    private data class Stroke(
        val ch: Char?, val downAt: Long, var upAt: Long = -1, val control: ControlKey? = null
    ) {
        val label get() = ch?.toString() ?: control!!.name
    }

    private class RecordingKeyboard(val random: FixedRandom = FixedRandom()) {
        val strokes = mutableListOf<Stroke>()
        var time = 0L
        var held: Stroke? = null
        var cancelAt = Long.MAX_VALUE
        var pauses = listOf<LongRange>()
        val resumedAt = mutableListOf<Long>()
        var resumeTakes = 0L
        var interruptSleep = false
        var failKeyDown = false
        var keyHeldWhilePaused = false

        fun type(text: String, options: TypingOptions = TypingOptions()) {
            TypingEngine(
                keyDown = { ch ->
                    assertTrue("Previous key must be released", held == null)
                    held = Stroke(ch, time).also { strokes += it }
                    check(!failKeyDown) { "Transport failed" }
                    true
                },
                controlKeyDown = { key ->
                    assertTrue("Previous key must be released", held == null)
                    held = Stroke(null, time, control = key).also { strokes += it }
                },
                keyUp = {
                    held?.upAt = time
                    held = null
                },
                isCancelled = { time >= cancelAt },
                isPaused = {
                    val paused = pauses.any { time in it }
                    if (paused && held != null) keyHeldWhilePaused = true
                    paused
                },
                onResume = { resumedAt += time; time += resumeTakes },
                sleep = {
                    if (interruptSleep) throw InterruptedException("Interrupted")
                    time += it
                },
                random = random
            ).type(text, options)
        }

        /** Source characters only; control keys are excluded. */
        fun output() = strokes.mapNotNull { it.ch }.joinToString("")
        fun events() = strokes.map { it.label }
        fun controls() = strokes.mapNotNull { it.control }
    }

    // Per newline in Code mode: Esc before Enter, then clear the IDE auto-indent.
    private val enter = listOf("ESCAPE", "\n", "SELECT_TO_LINE_START", "SPACE",
        "SELECT_TO_LINE_START", "BACKSPACE")
    private val extraKeysPerLine = enter.size - 1

    @Test fun `code mode closes autocomplete then replaces IDE auto-indent with source indent`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("a\n  b", TypingOptions(codeMode = true))
        assertEquals(listOf("a") + enter + listOf(" ", " ", "b"), keyboard.events())
        assertEquals("a\n  b", keyboard.output())
    }

    @Test fun `code mode clears auto-indent on unindented blank and final lines`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("{\n\n}\n", TypingOptions(codeMode = true))
        assertEquals(listOf("{") + enter + enter + listOf("}") + enter, keyboard.events())
    }

    @Test fun `first line gets no fix-up because no Enter preceded it`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("  a", TypingOptions(codeMode = true))
        assertEquals(listOf(" ", " ", "a"), keyboard.events())
    }

    @Test fun `text mode never sends control keys`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("a\n  b\n")
        assertTrue(keyboard.controls().isEmpty())
    }

    @Test fun `control keys use fast timing and are always released`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("a\nb", TypingOptions(codeMode = true, delayMs = 100))
        val controls = keyboard.strokes.filter { it.control != null }
        assertEquals(extraKeysPerLine, controls.size)
        assertTrue(controls.all { it.upAt - it.downAt == 10L })
        assertEquals(3 * 200L + extraKeysPerLine * 20L, keyboard.time)
        assertTrue(keyboard.held == null)
    }

    @Test fun `control keys use normal speed when fast indentation is off`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("a\nb", TypingOptions(codeMode = true, fastIndentation = false, delayMs = 100))
        assertEquals((3 + extraKeysPerLine) * 200L, keyboard.time)
    }

    @Test fun `cancellation during auto-indent fix releases key and stops typing`() {
        // a: 0-50, ESC: 50-70, Enter: 70-120, SELECT: 120-130 -> cancel mid-hold.
        val keyboard = RecordingKeyboard().apply { cancelAt = 125 }
        keyboard.type("a\nb", TypingOptions(codeMode = true))
        assertEquals(listOf("a", "ESCAPE", "\n", "SELECT_TO_LINE_START"), keyboard.events())
        assertTrue(keyboard.held == null)
    }

    @Test fun `code preserves indentation dedents tabs blank lines and trailing spaces`() {
        val source = "fun main() {\n    if (true) {\n\t  run()  \n    }\n  \n\n}\n    "
        val keyboard = RecordingKeyboard()
        keyboard.type(source, TypingOptions(codeMode = true))
        assertEquals(source, keyboard.output())
        assertTrue(keyboard.strokes.all { it.upAt >= it.downAt })
    }

    @Test fun `CRLF and standalone CR each produce exactly one Enter`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("a\r\n  b\rc\n")
        assertEquals("a\n  b\nc\n", keyboard.output())
    }

    @Test fun `fast indentation accelerates only leading whitespace including first line`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("  a b\n\tc", TypingOptions(codeMode = true, delayMs = 100))
        assertEquals(listOf(10L, 10L, 100L, 100L, 100L, 100L, 10L, 100L),
            keyboard.strokes.filter { it.ch != null }.map { it.upAt - it.downAt })
        assertEquals(1060L + extraKeysPerLine * 20L, keyboard.time)
    }

    @Test fun `fast indentation can be disabled without changing whitespace`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("  a", TypingOptions(codeMode = true, fastIndentation = false, delayMs = 100))
        assertEquals("  a", keyboard.output())
        assertEquals(600L, keyboard.time)
    }

    @Test fun `fast indentation never slows a faster selected speed`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("  a", TypingOptions(codeMode = true, delayMs = 5))
        assertEquals(30L, keyboard.time)
    }

    @Test fun `code mode ignores jitter but allows configured word pauses`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("a b\n  c", TypingOptions(
            codeMode = true, fastIndentation = false,
            letterJitter = true, wordPause = true, wordPauseChance = 100
        ))
        assertEquals((7 + extraKeysPerLine) * 50L + 5, keyboard.time)
        assertEquals(listOf(100, 396), keyboard.random.bounds)
    }

    @Test fun `code pauses skip indentation blank lines and trailing whitespace`() {
        val source = "    val  name = value\n\t  return  name \n    \n"
        val keyboard = RecordingKeyboard()
        keyboard.type(source, TypingOptions(
            codeMode = true, fastIndentation = false,
            wordPause = true, wordPauseChance = 100
        ))
        assertEquals(source, keyboard.output())
        assertEquals((source.length + 3 * extraKeysPerLine) * 50L + 2 * 5L, keyboard.time)
        assertEquals(listOf(100, 396, 100, 396), keyboard.random.bounds)
    }

    @Test fun `tab conversion preserves columns and leaves inline whitespace untouched`() {
        val source = "      first  value\tkeep\r\n  \t second\n\t \tthird\n  \n        "
        val keyboard = RecordingKeyboard()
        keyboard.type(source, TypingOptions(codeMode = true, useTabsForIndentation = true))
        assertEquals("\t  first  value\tkeep\n\t second\n\t\tthird\n  \n\t\t", keyboard.output())
        assertTrue(keyboard.output().length < source.length)
    }

    @Test fun `tab conversion uses the configured width and retains leftover spaces`() {
        val expected = mapOf(2 to "\t\t\t\t\tx", 4 to "\t\t  x", 8 to "\t  x")
        for ((width, output) in expected) {
            val keyboard = RecordingKeyboard()
            keyboard.type("          x", TypingOptions(
                codeMode = true, useTabsForIndentation = true, tabWidth = width
            ))
            assertEquals(output, keyboard.output())
        }
    }

    @Test fun `tab conversion preserves visual width for mixed leading whitespace`() {
        val prefixes = listOf("", " ", "   ", "        ", " \t ", "\t  \t   ", "   \t\t ")
        for (width in listOf(2, 4, 8)) {
            fun columns(prefix: String): Int = prefix.fold(0) { column, ch ->
                column + if (ch == '\t') width - column % width else 1
            }
            for (prefix in prefixes) {
                val keyboard = RecordingKeyboard()
                keyboard.type(prefix + "x", TypingOptions(
                    codeMode = true, useTabsForIndentation = true, tabWidth = width
                ))
                val outputPrefix = keyboard.output().dropLast(1)
                assertEquals(columns(prefix), columns(outputPrefix))
                assertTrue(outputPrefix.length <= prefix.length)
            }
        }
    }

    @Test fun `text mode never converts spaces to tabs`() {
        val source = "    first\n        second"
        val keyboard = RecordingKeyboard()
        keyboard.type(source, TypingOptions(useTabsForIndentation = true))
        assertEquals(source, keyboard.output())
    }

    @Test fun `converted indentation never triggers word pauses`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("        val  name\n    ", TypingOptions(
            codeMode = true, useTabsForIndentation = true, fastIndentation = false,
            wordPause = true, wordPauseChance = 100
        ))
        val expected = "\t\tval  name\n\t"
        assertEquals(expected, keyboard.output())
        assertEquals((expected.length + extraKeysPerLine) * 50L + 5, keyboard.time)
        assertEquals(listOf(100, 396), keyboard.random.bounds)
    }

    @Test fun `invalid tab widths are clamped safely`() {
        val zero = RecordingKeyboard()
        zero.type("    x", TypingOptions(codeMode = true, useTabsForIndentation = true, tabWidth = 0))
        assertEquals("\t\t\t\tx", zero.output())
        val large = RecordingKeyboard()
        large.type("                x", TypingOptions(codeMode = true, useTabsForIndentation = true, tabWidth = 99))
        assertEquals("\tx", large.output())
    }

    @Test fun `empty source with tab conversion sends no keys`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("", TypingOptions(codeMode = true, useTabsForIndentation = true))
        assertTrue(keyboard.strokes.isEmpty())
    }

    @Test fun `text pauses once per whitespace run never indentation newlines or trailing space`() {
        val source = "  hello \t  world\n    next\t item  \n\n"
        val keyboard = RecordingKeyboard()
        keyboard.type(source, TypingOptions(wordPause = true, wordPauseChance = 100))
        assertEquals(source, keyboard.output())
        assertEquals(source.length * 50L + 2 * 5L, keyboard.time)
        assertEquals(listOf(100, 396, 100, 396), keyboard.random.bounds)
        assertTrue("Word pauses must not extend key holds",
            keyboard.strokes.all { it.upAt - it.downAt == 25L })
    }

    @Test fun `punctuation-only tokens do not trigger word pauses`() {
        val keyboard = RecordingKeyboard()
        val source = "--- alpha *** beta \n gamma  "
        keyboard.type(source, TypingOptions(wordPause = true, wordPauseChance = 100))
        assertEquals(source.length * 50L, keyboard.time)
        assertTrue(keyboard.random.bounds.isEmpty())
    }

    @Test fun `pause frequency is applied at word boundaries`() {
        val selected = RecordingKeyboard(FixedRandom(chanceRoll = 24))
        val skipped = RecordingKeyboard(FixedRandom(chanceRoll = 25))
        val options = TypingOptions(wordPause = true, wordPauseChance = 25)
        selected.type("one two", options)
        skipped.type("one two", options)
        assertEquals(355L, selected.time)
        assertEquals(350L, skipped.time)
    }

    @Test fun `disabled pauses do not consume randomness`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("one two\n    three")
        assertTrue(keyboard.random.bounds.isEmpty())
    }

    @Test fun `letter jitter never applies to indentation digits or punctuation`() {
        val keyboard = RecordingKeyboard()
        val source = "  a1 !\n\tb"
        keyboard.type(source, TypingOptions(letterJitter = true))
        assertEquals(source.length * 50L + 2 * 5L, keyboard.time)
        assertEquals(listOf(46, 46), keyboard.random.bounds)
    }

    @Test fun `cancellation while key is held releases it without typing next character`() {
        val keyboard = RecordingKeyboard().apply { cancelAt = 5 }
        keyboard.type("ab", TypingOptions(delayMs = 200))
        assertEquals("a", keyboard.output())
        assertEquals(10L, keyboard.time)
        assertTrue(keyboard.held == null)
        assertEquals(10L, keyboard.strokes.single().upAt)
    }

    @Test fun `cancellation during a word pause is checked within ten milliseconds`() {
        val keyboard = RecordingKeyboard().apply { cancelAt = 18 }
        keyboard.type("a b", TypingOptions(delayMs = 5, wordPause = true, wordPauseChance = 100))
        assertEquals("a ", keyboard.output())
        assertEquals(25L, keyboard.time)
        assertTrue(keyboard.held == null)
    }

    @Test fun `interrupted key hold always releases the key`() {
        val keyboard = RecordingKeyboard().apply { interruptSleep = true }
        var interrupted = false
        try {
            keyboard.type("ab")
        } catch (_: InterruptedException) {
            interrupted = true
        }
        assertTrue(interrupted)
        assertTrue(keyboard.held == null)
        assertEquals("a", keyboard.output())
    }

    @Test fun `transport failure still attempts release`() {
        val keyboard = RecordingKeyboard().apply { failKeyDown = true }
        var failed = false
        try {
            keyboard.type("ab")
        } catch (_: IllegalStateException) {
            failed = true
        }
        assertTrue(failed)
        assertTrue(keyboard.held == null)
        assertEquals("a", keyboard.output())
    }

    @Test fun `pause stops between keys and resume continues with the next character`() {
        val keyboard = RecordingKeyboard()
        // 25 ms down + 25 ms up per character: the pause starts while 'b' is held.
        keyboard.pauses = listOf(60L..999L)
        keyboard.type("abcd")
        assertEquals("abcd", keyboard.output())
        assertEquals(75L, keyboard.strokes[1].upAt)
        assertFalse(keyboard.keyHeldWhilePaused)
        assertEquals(1, keyboard.resumedAt.size)
        assertTrue(keyboard.strokes[2].downAt >= 1000L)
        assertEquals(keyboard.resumedAt.single(), keyboard.strokes[2].downAt)
    }

    @Test fun `pause before the first key sends nothing until resumed`() {
        val keyboard = RecordingKeyboard()
        keyboard.pauses = listOf(0L..499L)
        keyboard.type("ab")
        assertEquals("ab", keyboard.output())
        assertTrue(keyboard.strokes.first().downAt >= 500L)
    }

    @Test fun `pause never splits the code mode enter sequence`() {
        val source = "a\n  b\nc"
        val expected = RecordingKeyboard().apply { type(source, TypingOptions(codeMode = true)) }
        // Whenever the pause begins, everything around it must be typed unchanged.
        for (start in 0L..expected.time step 5) {
            val keyboard = RecordingKeyboard()
            keyboard.pauses = listOf(start..start + 5000)
            keyboard.type(source, TypingOptions(codeMode = true))
            assertEquals(expected.events(), keyboard.events())
            keyboard.strokes.zipWithNext().filter { (a, b) -> b.downAt - a.upAt > 1000 }
                .forEach { (a, b) ->
                    assertTrue("Paused inside Enter sequence: $a → $b",
                        (a.control == null || a.control == ControlKey.BACKSPACE) && a.ch != '\n')
                }
        }
    }

    @Test fun `stopping while paused ends without typing more`() {
        val keyboard = RecordingKeyboard()
        keyboard.pauses = listOf(60L..Long.MAX_VALUE - 1)
        keyboard.cancelAt = 5000
        keyboard.type("abcd")
        assertEquals("ab", keyboard.output())
        assertTrue(keyboard.resumedAt.isEmpty())
        assertTrue(keyboard.time <= 5050)
    }

    @Test fun `pausing again while resuming keeps typing paused`() {
        val keyboard = RecordingKeyboard()
        keyboard.resumeTakes = 500
        keyboard.pauses = listOf(60L..999L, 1200L..2999L)
        keyboard.type("abc")
        assertEquals("abc", keyboard.output())
        assertEquals(2, keyboard.resumedAt.size)
        assertTrue(keyboard.strokes[2].downAt >= 3000L)
    }

    @Test fun `typing without a pause never triggers resume`() {
        val keyboard = RecordingKeyboard()
        keyboard.type("ab cd")
        assertTrue(keyboard.resumedAt.isEmpty())
    }

    @Test fun `cancelled before typing sends no keys`() {
        val keyboard = RecordingKeyboard().apply { cancelAt = 0 }
        keyboard.type("ab")
        assertTrue(keyboard.strokes.isEmpty())
        assertFalse(keyboard.held != null)
    }
}
