package com.ashell

import com.ashell.adb.AdbInputText
import com.ashell.data.ShellShortcut
import com.ashell.data.ShellShortcutCodec
import com.ashell.data.ShortcutKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class AdbRemoteShortcutTest {
    @Test
    fun escapesInputTextForAdbShell() {
        assertEquals("input text 'hello%sworld'", AdbInputText.command("hello world"))
        assertEquals("input text '100%%'", AdbInputText.command("100%"))
        assertEquals("input text 'it'\\''s'", AdbInputText.command("it's"))
        assertEquals("input text 'a%sb'", AdbInputText.command("a\nb"))
        assertNull(AdbInputText.command("  \n "))
    }

    @Test
    fun roundTripsRemoteShortcutAndLegacyCommands() {
        val remote = ShellShortcut(
            id = "sc-remote",
            name = "电视遥控",
            sessionId = "adb-1",
            command = "",
            kind = ShortcutKind.AdbRemote
        )
        val command = ShellShortcut(
            id = "sc-cmd",
            name = "重启",
            sessionId = "ssh-1",
            command = "uptime"
        )
        val decoded = ShellShortcutCodec.decodeAll(ShellShortcutCodec.encodeAll(listOf(remote, command)))
        assertEquals(2, decoded.size)
        assertEquals(ShortcutKind.AdbRemote, decoded.first { it.id == remote.id }.kind)
        assertEquals("", decoded.first { it.id == remote.id }.command)
        assertEquals(ShortcutKind.Command, decoded.first { it.id == command.id }.kind)

        val legacy = """[{"id":"old","name":"旧指令","sessionId":"ssh-1","command":"uname -a"}]"""
        val legacyDecoded = ShellShortcutCodec.decodeAll(legacy)
        assertEquals(1, legacyDecoded.size)
        assertEquals(ShortcutKind.Command, legacyDecoded.single().kind)
    }
}
