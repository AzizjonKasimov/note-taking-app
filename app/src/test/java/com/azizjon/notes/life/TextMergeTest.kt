package com.azizjon.notes.life

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class TextMergeTest {

    @Test
    fun changesToDifferentLinesAreCombined() {
        val base = "one\ntwo\nthree\nfour\n"
        val phone = "one\ntwo (phone)\nthree\nfour\n"
        val pc = "one\ntwo\nthree\nfour (pc)\n"
        val result = TextMerge.merge(base, phone, pc)
        assertFalse(result.conflicted)
        assertEquals("one\ntwo (phone)\nthree\nfour (pc)\n", result.text)
    }

    @Test
    fun theSameLineChangedOnBothSidesKeepsBoth() {
        val result = TextMerge.merge("a\nb\nc\n", "a\nB phone\nc\n", "a\nB pc\nc\n")
        assertTrue(result.conflicted)
        assertEquals("a\n<<<<<<< phone\nB phone\n=======\nB pc\n>>>>>>> PC\nc\n", result.text)
        assertTrue(TextMerge.hasConflict(result.text))
    }

    @Test
    fun aClashCanBeSettledForEitherSideOrBoth() {
        val text = TextMerge.merge("a\nb\nc\n", "a\nB phone\nc\n", "a\nB pc\nc\n").text
        assertEquals("a\nB phone\nc\n", TextMerge.resolve(text, TextMerge.Keep.PHONE))
        assertEquals("a\nB pc\nc\n", TextMerge.resolve(text, TextMerge.Keep.PC))
        assertEquals("a\nB phone\nB pc\nc\n", TextMerge.resolve(text, TextMerge.Keep.BOTH))
        assertEquals(null, TextMerge.resolve("<<<<<<< phone\n<<<<<<< phone\n", TextMerge.Keep.PC))
    }

    @Test
    fun aNoteThatOnlyNamesTheMarkersHoldsNoClash() {
        val rules = "# Rules\n\n- If the list holds lines between `<<<<<<< phone` and `>>>>>>> PC`, both changed\n  the same lines.\n\n"
        assertFalse(TextMerge.hasConflict(rules))
        // A clash in that same note still counts, and settling it leaves the sentence alone.
        val clash = TextMerge.merge(rules + "old\n", rules + "phone's\n", rules + "pc's\n").text
        assertTrue(TextMerge.hasConflict(clash))
        assertEquals(rules + "phone's\n", TextMerge.resolve(clash, TextMerge.Keep.PHONE))
    }

    @Test
    fun aClashIsFoundHoweverItsLinesEnd() {
        assertTrue(TextMerge.hasConflict(TextMerge.merge("a\nb", "a\nB phone", "a\nB pc").text))
        val windows = TextMerge.merge("a\r\nb\r\n", "a\r\nB phone\r\n", "a\r\nB pc\r\n").text
        assertTrue(TextMerge.hasConflict(windows))
        assertEquals("a\r\nB phone\r\n", TextMerge.resolve(windows, TextMerge.Keep.PHONE))
        // An editor on the PC can give every line such an ending, the markers' lines too.
        val saved = TextMerge.merge("a\nb\nc\n", "a\nB phone\nc\n", "a\nB pc\nc\n").text.replace("\n", "\r\n")
        assertTrue(TextMerge.hasConflict(saved))
        assertEquals("a\r\nB pc\r\nc\r\n", TextMerge.resolve(saved, TextMerge.Keep.PC))
    }

    @Test
    fun bothCreatingTheSameFileKeepsBoth() {
        val result = TextMerge.merge(null, "phone's\n", "pc's\n")
        assertTrue(result.conflicted)
        assertTrue(result.text.contains("phone's") && result.text.contains("pc's"))
    }

    @Test
    fun identicalEditsAreNotAConflict() {
        val result = TextMerge.merge("a\n", "a\nb\n", "a\nb\n")
        assertFalse(result.conflicted)
        assertEquals("a\nb\n", result.text)
    }

    @Test
    fun theSameLinesAddedOnBothSidesAmongOtherChangesAreNotAClash() {
        // The phone's morning upkeep and an agent on the PC can both add an event's checklist steps.
        val base = "# List\n\n### A\n- [ ] one\n\n### B\nchecklist: b\n\n### C\n- [ ] three\n"
        val steps = "### B\nchecklist: b\nsteps: added 2026-11-25\n- [ ] 2026-11-27 two\n- [ ] 2026-11-28 two more\n"
        val phone = base.replace("- [ ] one", "- [x] one").replace("### B\nchecklist: b\n", steps)
        val pc = base.replace("- [ ] three", "- [-] three").replace("### B\nchecklist: b\n", steps)
        val result = TextMerge.merge(base, phone, pc)
        assertFalse(result.text, result.conflicted)
        assertEquals(base.replace("- [ ] one", "- [x] one").replace("- [ ] three", "- [-] three").replace("### B\nchecklist: b\n", steps), result.text)
    }

    @Test
    fun aMissingLastNewlineSurvives() {
        val result = TextMerge.merge("a\nx\nb", "a phone\nx\nb", "a\nx\nb pc")
        assertFalse(result.conflicted)
        assertEquals("a phone\nx\nb pc", result.text)
    }

    @Test
    fun editsToNeighbouringLinesClashAsInGit() {
        // git, and so the PC, treats changes with no unchanged line between them as one clash.
        assertTrue(TextMerge.merge("a\nb\n", "a phone\nb\n", "a\nb pc\n").conflicted)
    }
}
