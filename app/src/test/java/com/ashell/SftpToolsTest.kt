package com.ashell

import com.ashell.data.MobaSyncConfig
import com.ashell.data.SshSession
import com.ashell.data.Vault
import com.ashell.data.VaultCodec
import com.ashell.sftp.HistoryTools
import com.ashell.sftp.SftpPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SftpToolsTest {
    @Test
    fun normalizesPosixPaths() {
        assertEquals("/home/user", SftpPaths.normalize("~", "/var", "/home/user"))
        assertEquals("/home/user/docs/a.txt", SftpPaths.normalize("~/docs/a.txt", "/var", "/home/user"))
        assertEquals("/home/user/z", SftpPaths.normalize("docs/../z", "/home/user", "/home/user"))
        assertEquals("/home/user", SftpPaths.normalize("../user", "/home/admin", "/home/user"))
    }

    @Test
    fun normalizesWindowsDrivePaths() {
        assertEquals(
            "D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini",
            SftpPaths.normalize("D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini")
        )
        assertEquals(
            "D:/soft/MobaXterm.ini",
            SftpPaths.normalize("D:/soft\\MobaXterm_Portable_v24.2/../MobaXterm.ini")
        )
        assertEquals(
            "D:/soft/MobaXterm.ini",
            SftpPaths.joinRemote("D:\\soft", "MobaXterm.ini")
        )
        assertEquals("D:/soft", SftpPaths.parent("D:\\soft\\MobaXterm.ini"))
        assertEquals("MobaXterm.ini", SftpPaths.name("D:\\soft\\MobaXterm.ini"))
    }

    @Test
    fun findsMobaConfigCandidates() {
        val candidates = SftpPaths.candidateIniPaths("/home/user", "/home/user")
        assertTrue(candidates.any { it.endsWith("Documents/MobaXterm/MobaXterm.ini") })
        assertTrue(candidates.any { it == "D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini" })
    }

    @Test
    fun cleansBashZshHistoryAndCommands() {
        val raw = listOf(
            "  101  echo hello",
            ": 1700000000:0;ls -la",
            "",
            "-bash: history: command not found",
            "whoami"
        ).joinToString("\n")
        assertEquals("echo hello\nls -la\nwhoami", HistoryTools.cleanHistory(raw))
        assertEquals(
            "echo hello\nls -la\nwhoami\npwd",
            HistoryTools.merge(listOf("echo hello\nls -la", "ls -la\nwhoami\npwd"))
        )
    }

    @Test
    fun keepsBackslashContinuedMultiLineCommandTogether() {
        val raw = "  4  printf \"a \\\n    b\"\n  5  echo next\n"
        val commands = com.ashell.sftp.HistoryTools.cleanHistoryCommands(raw)
        assertEquals(2, commands.size)
        assertEquals("printf \"a \\\nb\"", commands[0])
        assertEquals("echo next", commands[1])
    }

    @Test
    fun vaultCodecRoundTripsSyncConfig() {
        val session = SshSession(
            id = "s1",
            name = "pc",
            host = "10.0.2.2",
            port = 2222,
            username = "ashell",
            password = "secret",
            groupPath = listOf("me")
        )
        val vault = Vault(
            localSessions = listOf(session.copy(id = "local-1", name = "local-pc")),
            mobaSessions = listOf(session),
            sourceName = "MobaXterm.ini",
            syncConfig = MobaSyncConfig(
                sessionId = "s1",
                remotePath = "D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini",
                masterPassword = "master!",
                lastSyncedAt = 100L,
                lastSummary = "已导入",
                sourceSession = session.copy(id = "source-1", name = "sync-source")
            )
        )
        val restored = VaultCodec.decode(VaultCodec.encode(vault))
        assertEquals("s1", restored.syncConfig?.sessionId)
        assertEquals("D:/soft/MobaXterm_Portable_v24.2/MobaXterm.ini", restored.syncConfig?.remotePath)
        assertEquals("master!", restored.syncConfig?.masterPassword)
        assertEquals("secret", restored.mobaSessions.single().password)
        assertEquals("local-pc", restored.localSessions.single().name)
        assertEquals("sync-source", restored.syncConfig?.sourceSession?.name)
        assertEquals("secret", restored.syncConfig?.sourceSession?.password)
    }

    @Test
    fun legacyVaultMigratesSessionsToMobaSection() {
        val legacy = """{"version":2,"sessions":[{"id":"old1","name":"legacy-host","host":"10.0.0.1","port":22,"username":"root","password":"p","groupPath":["a"]}]}"""
        val restored = VaultCodec.decode(legacy)
        assertTrue(restored.localSessions.isEmpty())
        assertEquals("legacy-host", restored.mobaSessions.single().name)
        assertEquals("a", restored.mobaSessions.single().groupLabel)
    }
}
