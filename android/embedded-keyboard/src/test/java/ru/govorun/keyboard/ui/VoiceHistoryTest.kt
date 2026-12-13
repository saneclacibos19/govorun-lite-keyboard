// SPDX-License-Identifier: GPL-3.0-only
package ru.govorun.keyboard.ui

import org.junit.Assert.assertEquals
import org.junit.Test

/** The voice history keeps one entry per dictation, newest first, and forgets what is a week old. */
class VoiceHistoryTest {
    private val now = 1_700_000_000_000L

    private fun entry(text: String, ageMs: Long = 0) = VoiceEntry(text, now - ageMs)
    private fun List<VoiceEntry>.words() = map(VoiceEntry::text)

    @Test
    fun theNewestDictationComesFirst() {
        assertEquals(listOf("b", "a"), nextVoiceEntries(listOf(entry("a")), "b", now).words())
    }

    @Test
    fun theSameWordsMoveUpInsteadOfRepeating() {
        assertEquals(listOf("a", "b"), nextVoiceEntries(listOf(entry("b"), entry("a")), "a", now).words())
    }

    @Test
    fun theRepeatedDictationTakesTheNewMoment() {
        val said = nextVoiceEntries(listOf(entry("a", ageMs = 5_000)), "a", now)
        assertEquals(listOf(entry("a")), said)
    }

    @Test
    fun theOldestEntryFallsOffAtTheCap() {
        val full = (1..MAX_VOICE_ENTRIES).map { entry("entry $it") }
        val next = nextVoiceEntries(full, "fresh", now)
        assertEquals(MAX_VOICE_ENTRIES, next.size)
        assertEquals("fresh", next.first().text)
        assertEquals("entry ${MAX_VOICE_ENTRIES - 1}", next.last().text)
    }

    @Test
    fun aWeekOldDictationIsGone() {
        val entries = listOf(entry("just now"), entry("six days", 6L * 24 * 60 * 60 * 1_000), entry("a week", VOICE_RETENTION_MS))
        assertEquals(listOf("just now", "six days"), liveVoiceEntries(entries, now).words())
    }

    @Test
    fun theOldFormatCountsAsSaidNow() {
        val decoded = decodeVoiceEntries("""["old words","older words"]""", now)
        assertEquals(listOf(entry("old words"), entry("older words")), decoded)
    }

    @Test
    fun theNewFormatKeepsItsMoment() {
        val stored = """[{"text":"said","at":${now - 1_000}}]"""
        assertEquals(listOf(entry("said", ageMs = 1_000)), decodeVoiceEntries(stored, now))
    }

    @Test
    fun whatIsWrittenCanBeReadBack() {
        val entries = listOf(entry("one"), entry("two", ageMs = 5_000))
        assertEquals(entries, decodeVoiceEntries(encodeVoiceEntries(entries), now))
    }

    @Test
    fun theVoiceTabDisappearsWithHistory() {
        assertEquals(KeyboardClipboardPanel.Tab.VOICE, tabOrRecent(KeyboardClipboardPanel.Tab.VOICE, true))
        assertEquals(KeyboardClipboardPanel.Tab.RECENT, tabOrRecent(KeyboardClipboardPanel.Tab.VOICE, false))
        assertEquals(KeyboardClipboardPanel.Tab.TEMPLATES, tabOrRecent(KeyboardClipboardPanel.Tab.TEMPLATES, false))
    }
}
