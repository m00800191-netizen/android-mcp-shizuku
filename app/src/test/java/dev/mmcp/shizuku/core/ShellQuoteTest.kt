package dev.mmcp.shizuku.core

import org.junit.Assert.assertEquals
import org.junit.Test

class ShellQuoteTest {

    @Test
    fun wrapsPlainValues() {
        assertEquals("'/sdcard/a.txt'", ShellQuote.single("/sdcard/a.txt"))
    }

    @Test
    fun escapesSingleQuotes() {
        assertEquals("'it'\\''s'", ShellQuote.single("it's"))
    }

    @Test
    fun inputTextUsesPercentForSpaces() {
        assertEquals("'hello%sworld'", ShellQuote.inputText("hello world"))
        assertEquals("'it'\\''s%sfine'", ShellQuote.inputText("it's fine"))
    }

    @Test
    fun truncationKeepsShortText() {
        val result = TextLimits.truncate("abc", 10)
        assertEquals("abc", result.text)
        assertEquals(false, result.truncated)
    }

    @Test
    fun truncationCutsLongText() {
        val result = TextLimits.truncate("abcdefghij", 4)
        assertEquals(true, result.truncated)
        assertEquals(10, result.originalBytes)
        assertEquals(true, result.text.startsWith("abcd"))
    }
}
