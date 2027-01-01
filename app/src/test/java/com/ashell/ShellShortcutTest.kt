package com.ashell

import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutCodec
import com.ashell.shortcut.ShellExecOutput
import com.ashell.shortcut.ShellShortcutRunner
import com.ashell.shortcut.ShortcutRunResult
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ShellShortcutTest {
    @Test
    fun codecRoundTripsShortcutsAndDropsInvalidEntries() {
        val items = listOf(
            ShellShortcut(
                id = "sc-1", name = "重启 nginx", sessionId = "session-a",
                command = "systemctl restart nginx\nsystemctl is-active nginx",
                createdAt = 1000L, updatedAt = 2000L
            ),
            ShellShortcut(
                id = "sc-2", name = "uptime", sessionId = "session-b",
                command = "uptime", createdAt = 3000L, updatedAt = 3000L
            ),
            ShellShortcut(id = "", name = "bad", sessionId = "s", command = "id"),
            ShellShortcut(id = "sc-3", name = " ", sessionId = "s", command = "id"),
            ShellShortcut(id = "sc-4", name = "x", sessionId = "", command = "id"),
            ShellShortcut(id = "sc-5", name = "x", sessionId = "s", command = "   ")
        )
        val decoded = ShellShortcutCodec.decodeAll(ShellShortcutCodec.encodeAll(items))
        assertEquals(2, decoded.size)
        assertEquals(items[0], decoded[0])
        assertEquals(items[1], decoded[1])
    }

    @Test
    fun cleanOutputRemovesAnsiOscAndNormalizesNewlines() {
        val raw = "\u001B[32mactive\u001B[0m\r\nline2\r\n\u001B]0;window title\u0007tail\n\n".toByteArray()
        assertEquals("active\nline2\ntail", ShellShortcutRunner.cleanOutput(raw))
        assertEquals("", ShellShortcutRunner.cleanOutput(ByteArray(0)))
        assertEquals("a\u0000b".replace("\u0000", ""), ShellShortcutRunner.cleanOutput("a\u0000b".toByteArray()))
    }

    @Test
    fun classifiesExitCodesAndCombinesOutput() {
        val ok = ShellExecOutput(0, "hello\n", "")
        assertTrue(ok.success)
        assertEquals("hello\n", ok.combinedOutput)

        val failed = ShellExecOutput(3, "partial", "boom")
        assertFalse(failed.success)
        assertEquals("partial\nboom", failed.combinedOutput)

        val unknown = ShellExecOutput(null, "", "")
        assertTrue(unknown.success)

        val result = ShortcutRunResult(
            shortcutId = "sc-1", shortcutName = "check", sessionName = "host-a",
            command = "echo ok", exitCode = 0, stdout = "ok\n", stderr = "", error = null, durationMs = 12
        )
        assertTrue(result.success)
        assertEquals("ok", result.output)
        val resultErr = result.copy(exitCode = 2, stderr = "bad", error = "exit 2")
        assertFalse(resultErr.success)
        assertTrue(resultErr.output.contains("bad"))
        assertTrue(resultErr.output.contains("exit 2"))
    }
}
