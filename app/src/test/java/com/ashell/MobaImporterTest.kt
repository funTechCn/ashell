package com.ashell

import com.ashell.data.ImportException
import com.ashell.data.MobaImporter
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.nio.charset.Charset

class MobaImporterTest {
    private val master = "ashell-master"

    private fun sshLine(
        host: String,
        port: Int = 22,
        user: String = "",
        jumpHost: String = "",
        keyPath: String = ""
    ): String {
        val parts = MutableList(24) { "" }
        parts[0] = "#109#0"
        parts[1] = host
        parts[2] = port.toString()
        parts[3] = user
        parts[5] = "-1"
        parts[6] = "-1"
        parts[8] = jumpHost
        parts[9] = "22"
        parts[10] = if (jumpHost.isNotEmpty()) "jumpuser" else ""
        parts[11] = "0"
        parts[12] = "0"
        parts[13] = "0"
        parts[14] = keyPath
        parts[15] = keyPath
        parts[16] = "-1"
        parts[17] = "0"
        parts[18] = "0"
        parts[19] = "0"
        return parts.joinToString("%")
    }

    private fun sampleIni(): String = buildString {
        appendLine("[Misc]")
        appendLine("[Credentials]")
        appendLine("ops=alice:EbbB7xLOJnqPEP0=")
        appendLine("[Passwords]")
        appendLine("ssh22:alice@host1.example=Ewv7D0VRmJpddHHcpA==")
        appendLine("ssh22:bob@host3.example=EJH/tEw/fKRi")
        appendLine("[Bookmarks]")
        appendLine("SubRep=")
        appendLine("root-direct=${sshLine("host1.example", 22, "alice")}")
        appendLine("no-user=${sshLine("host3.example", 22, "")}")
        appendLine("rdp=#98#1%host4.example")
        appendLine("broken=#109#0%onlyhost.example")
        appendLine("[Bookmarks_1]")
        appendLine("SubRep=正式环境\\核心")
        appendLine(
            "cred-session=${
                sshLine(
                    "host2.example",
                    2222,
                    "[ops]",
                    "jump.example",
                    "_MyDocuments_\\id_rsa"
                )
            }"
        )
        appendLine("[Bookmarks_2]")
        appendLine("SubRep=empty")
    }

    @Test
    fun importsGroupsAliasesCredentialsAndPasswordsFromGbkIni() {
        val result = MobaImporter.import(
            bytes = sampleIni().toByteArray(Charset.forName("GB18030")),
            masterPassword = master,
            sourceName = "MobaXterm.ini",
            now = 1234L
        )
        val vault = result.vault

        assertEquals(4, vault.sessions.size)
        assertEquals(1, vault.skippedNonSshCount)
        assertEquals(2, vault.groupCount)
        assertEquals(3, vault.importedWithPasswordCount)
        assertEquals(3, vault.decryptedPasswordCount)
        assertEquals("master", vault.importMode)
        assertEquals(1234L, vault.importedAt)
        assertTrue(vault.importWarnings.any { it.contains("已跳过 1 个非 SSH") })

        val direct = vault.sessions.first { it.name == "root-direct" }
        assertEquals("host1.example", direct.host)
        assertEquals(22, direct.port)
        assertEquals("alice", direct.username)
        assertEquals("AliceDirect22", direct.password)
        assertTrue(direct.groupPath.isEmpty())
        assertTrue(direct.isUsable)

        val inferred = vault.sessions.first { it.name == "no-user" }
        assertEquals("bob", inferred.username)
        assertEquals("BobPass22", inferred.password)
        assertTrue(inferred.warnings.any { it.contains("推断") })

        val broken = vault.sessions.first { it.name == "broken" }
        assertEquals("onlyhost.example", broken.host)
        assertEquals(22, broken.port)
        assertTrue(broken.username.isEmpty())
        assertNull(broken.password)
        assertTrue(broken.warnings.any { it.contains("缺少用户名") })
        assertTrue(broken.warnings.any { it.contains("未找到已保存密码") })
        assertFalse(broken.isUsable)

        val credential = vault.sessions.first { it.name == "cred-session" }
        assertEquals(listOf("正式环境", "核心"), credential.groupPath)
        assertEquals("alice", credential.username)
        assertEquals("CredPass!23", credential.password)
        assertEquals("jump.example", credential.jumpHost)
        assertTrue(credential.usesKey)
        assertTrue(credential.warnings.any { it.contains("跳板机") })
        assertTrue(credential.warnings.any { it.contains("密钥") })
    }

    @Test
    fun requiresMasterPasswordWhenCiphertextIsMasterMode() {
        try {
            MobaImporter.import(sampleIni().toByteArray(Charsets.UTF_8), "", "MobaXterm.ini")
            fail("Expected ImportException")
        } catch (e: ImportException) {
            assertTrue(e.message.orEmpty().contains("主密码"))
        }
    }

    @Test
    fun reportsWrongMasterPassword() {
        try {
            MobaImporter.import(sampleIni().toByteArray(Charsets.UTF_8), "wrong", "MobaXterm.ini")
            fail("Expected ImportException")
        } catch (e: ImportException) {
            assertTrue(e.message.orEmpty().contains("主密码不正确"))
        }
    }

    @Test
    fun acceptsMasterPasswordWithAccidentalTrailingWhitespace() {
        val result = MobaImporter.import(
            sampleIni().toByteArray(Charsets.UTF_8),
            "$master ",
            "MobaXterm.ini"
        )
        assertEquals("master", result.vault.importMode)
        assertEquals(3, result.vault.importedWithPasswordCount)
        val direct = result.vault.sessions.first { it.name == "root-direct" }
        assertEquals("AliceDirect22", direct.password)
        val inferred = result.vault.sessions.first { it.name == "no-user" }
        assertEquals("BobPass22", inferred.password)
    }

    @Test
    fun rejectsImportWithoutMasterPassword() {
        val ini = buildString {
            appendLine("[Misc]")
            appendLine("SessionP=26286582343906")
            appendLine("[Credentials]")
            appendLine("legacy-user=bob:W2eqKkeefedjlUqI7UPOk+XZ7W23jGCh3u9h4GnInPiNGwB5ejAtS6YMof62XD2")
            appendLine("[Bookmarks]")
            appendLine("SubRep=")
            appendLine("legacy=${sshLine("legacy.example", 22, "[legacy-user]")}")
        }
        try {
            MobaImporter.import(ini.toByteArray(Charsets.UTF_8), null, "old.ini")
            fail("Import without master password must be rejected")
        } catch (e: ImportException) {
            assertTrue(e.message!!.contains("主密码"))
        }
    }

    @Test
    fun rejectsLegacySessionPFormatEvenWithMasterPassword() {
        val ini = buildString {
            appendLine("[Misc]")
            appendLine("SessionP=26286582343906")
            appendLine("[Credentials]")
            appendLine("legacy-user=bob:W2eqKkeefedjlUqI7UPOk+XZ7W23jGCh3u9h4GnInPiNGwB5ejAtS6YMof62XD2")
            appendLine("[Bookmarks]")
            appendLine("SubRep=")
            appendLine("legacy=${sshLine("legacy.example", 22, "[legacy-user]")}")
        }
        try {
            MobaImporter.import(ini.toByteArray(Charsets.UTF_8), "any-master", "old.ini")
            fail("Legacy SessionP format must not be decrypted")
        } catch (e: ImportException) {
            assertTrue(e.message!!.contains("主密码不正确"))
        }
    }
}
