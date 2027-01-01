package com.ashell

import com.ashell.data.CommandLineAccumulator
import com.ashell.data.HistoryEntry
import com.ashell.data.HistoryMerge
import com.ashell.data.IncomingHistory
import com.ashell.sftp.HistoryTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionHistoryTest {
    @Test
    fun accumulatesSingleAndMultiLineCommands() {
        val buffer = StringBuilder()
        val first = CommandLineAccumulator.feed(buffer, "echo hello\r")
        assertEquals(listOf("echo hello"), first)
        assertEquals("", buffer.toString())

        val pasted = CommandLineAccumulator.feed(
            buffer,
            "cat <<'EOF'\r\nline one\r\nline two\r\nEOF\r"
        )
        assertEquals(listOf("cat <<'EOF'\nline one\nline two\nEOF"), pasted)
        assertEquals("", buffer.toString())

        val ctrlC = CommandLineAccumulator.feed(buffer, "half typed\u0003")
        assertTrue(ctrlC.isEmpty())
        assertEquals("", buffer.toString())

        val backspace = CommandLineAccumulator.feed(buffer, "ab\u007fc\r")
        assertEquals(listOf("ac"), backspace)
    }

    @Test
    fun ignoresEscapeSequences() {
        val buffer = StringBuilder()
        val result = CommandLineAccumulator.feed(buffer, "\u001B[A\u001B[1;5Cpwd\r")
        assertEquals(listOf("pwd"), result)
    }

    @Test
    fun normalizesMultiLineCommandForPty() {
        assertEquals(
            "cat <<EOF\ra\ra\rEOF\r",
            CommandLineAccumulator.normalizeForTerminal("cat <<EOF\na\na\nEOF")
        )
        assertEquals(
            "echo hi\r",
            CommandLineAccumulator.normalizeForTerminal("echo hi\r")
        )
    }

    @Test
    fun mergesWithDedupeAndTimeline() {
        val existing = listOf(
            HistoryEntry(ts = 100L, cmd = "echo one", source = "exec", count = 1),
            HistoryEntry(ts = 200L, cmd = "echo two", source = "remote", count = 2)
        )
        val merged = HistoryMerge.merge(
            existing,
            listOf(
                IncomingHistory("echo one", ts = 450L, source = "remote"),
                IncomingHistory("echo three\nwith newline", ts = 500L, source = "exec")
            ),
            now = 500L
        )
        assertEquals(3, merged.size)
        assertEquals("echo three\nwith newline", merged[0].cmd)
        assertEquals("echo one", merged[1].cmd)
        assertEquals(2, merged[1].count)
        assertEquals(450L, merged[1].ts)
        assertEquals("remote", merged[1].source)
        assertEquals("echo two", merged[2].cmd)
        assertEquals(200L, merged[2].ts)
    }

    @Test
    fun parsesZshExtendedHistoryWithRealExecutionTime() {
        val raw = ": 1700000000:0;ls -la\n: 1700000100:5;echo hi\n"
        val items = HistoryTools.parseHistoryFile(raw, fileMtimeMs = 1800000000000L)
        assertEquals(2, items.size)
        assertEquals("ls -la", items[0].cmd)
        assertEquals(1700000000000L, items[0].ts)
        assertEquals("echo hi", items[1].cmd)
        assertEquals(1700000100000L, items[1].ts)
    }

    @Test
    fun parsesBashTimestampMarkersAndFallsBackToFileMtime() {
        val raw = "#1700000200\necho first\n#1700000300\ncat <<'EOF'\nbody\nEOF\nplain_cmd\n"
        val items = HistoryTools.parseHistoryFile(raw, fileMtimeMs = 1700000900000L)
        assertEquals(3, items.size)
        assertEquals("echo first", items[0].cmd)
        assertEquals(1700000200000L, items[0].ts)
        assertEquals("cat <<'EOF'\nbody\nEOF", items[1].cmd)
        assertEquals(1700000300000L, items[1].ts)
        assertEquals("plain_cmd", items[2].cmd)
        assertEquals(1700000900000L, items[2].ts)
    }

    @Test
    fun keepsOriginalTimestampWhenRemoteEntryHasNoTime() {
        val existing = listOf(HistoryEntry(ts = 1700000000000L, cmd = "echo one", source = "remote", count = 1))
        val merged = HistoryMerge.merge(
            existing,
            listOf(IncomingHistory("echo one", ts = null, source = "remote")),
            now = 1900000000000L
        )
        assertEquals(1700000000000L, merged.single().ts)
        assertEquals(2, merged.single().count)
    }
}
