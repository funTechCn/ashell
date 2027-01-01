package com.ashell

import com.ashell.data.ForwardType
import com.ashell.data.MobaImporter
import com.ashell.data.MobaPortForwardParser
import com.ashell.data.PortForward
import com.ashell.data.PortForwardCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PortForwardTest {
    private fun sshLine(host: String, port: Int, user: String): String {
        val parts = MutableList(24) { "" }
        parts[0] = "#109#0"
        parts[1] = host
        parts[2] = port.toString()
        parts[3] = user
        parts[5] = "-1"
        parts[6] = "-1"
        parts[9] = "22"
        parts[11] = "0"
        parts[12] = "0"
        parts[13] = "0"
        parts[16] = "-1"
        parts[17] = "0"
        parts[18] = "0"
        parts[19] = "0"
        return parts.joinToString("%")
    }

    @Test
    fun parsesLocalRemoteAndDynamicMobaEntries() {
        val local = MobaPortForwardParser.parse(
            "0002.pre_postgresql",
            "Local;[root_pre]@120.78.67.136:20001;10.10.20.57:5432;5433;0;No SSH key selected;0.0.0.0;No proxy selected;0"
        )
        assertNotNull(local)
        assertEquals("pre_postgresql", local!!.name)
        assertEquals(ForwardType.Local, local.type)
        assertEquals("[root_pre]", local.serverUsername)
        assertEquals("120.78.67.136", local.serverHost)
        assertEquals(20001, local.serverPort)
        assertEquals("127.0.0.1", local.bindHost)
        assertEquals(5433, local.bindPort)
        assertEquals("10.10.20.57", local.targetHost)
        assertEquals(5432, local.targetPort)

        val remote = MobaPortForwardParser.parse(
            "0000.nas_local_cdp",
            "Remote;root@192.0.2.101:22;127.0.0.1:18792;18792;0;No SSH key selected;0.0.0.0;No proxy selected;0"
        )!!
        assertEquals(ForwardType.Remote, remote.type)
        assertEquals("127.0.0.1", remote.bindHost)
        assertEquals(18792, remote.bindPort)
        assertEquals("127.0.0.1", remote.targetHost)
        assertEquals(18792, remote.targetPort)

        val dynamic = MobaPortForwardParser.parse(
            "0001.e36_tunnel",
            "Dynamic;epld@10.10.10.36:22;-:0;8002;0;No SSH key selected;0.0.0.0;No proxy selected;0"
        )!!
        assertEquals(ForwardType.Dynamic, dynamic.type)
        assertEquals("127.0.0.1", dynamic.bindHost)
        assertEquals(8002, dynamic.bindPort)
        assertEquals("", dynamic.targetHost)
        assertEquals(0, dynamic.targetPort)

        assertNull(MobaPortForwardParser.parse("0002.bad", "Local;root@host;bad;0;0;0;0;0;0"))
        assertNull(MobaPortForwardParser.parse("0003.unknown", "Something;root@host:22;x:1;2;0;0;0;0;0"))
    }

    @Test
    fun importsMobaPortForwardingAndAttachesToMatchingSessions() {
        val ini = buildString {
            appendLine("[Bookmarks]")
            appendLine("SubRep=")
            appendLine("web=${sshLine("10.0.0.5", 22, "root")}")
            appendLine("db=${sshLine("10.0.0.6", 2222, "ops")}")
            appendLine("[PortForwarding]")
            appendLine("0000.local_db=Local;root@10.0.0.5:22;10.0.0.99:5432;5433;0;No SSH key selected;0.0.0.0;No proxy selected;0")
            appendLine("0001.dyn=Dynamic;ops@10.0.0.6:2222;-:0;1080;0;No SSH key selected;0.0.0.0;No proxy selected;0")
            appendLine("0002.remote=Remote;root@10.0.0.5:22;127.0.0.1:9000;9001;0;No SSH key selected;0.0.0.0;No proxy selected;0")
            appendLine("0003.orphan=Local;root@192.0.2.9:22;127.0.0.1:3306;13306;0;No SSH key selected;0.0.0.0;No proxy selected;0")
        }
        val result = MobaImporter.import(ini.toByteArray(Charsets.UTF_8), "master", "MobaXterm.ini")
        val web = result.vault.mobaSessions.first { it.name == "web" }
        val db = result.vault.mobaSessions.first { it.name == "db" }
        val webRules = result.portForwards[web.id].orEmpty()
        val dbRules = result.portForwards[db.id].orEmpty()
        assertEquals(2, webRules.size)
        assertEquals(1, dbRules.size)
        assertEquals(3, result.portForwards.values.sumOf { it.size })
        assertTrue(webRules.all { it.source == "moba" })
        val local = webRules.first { it.type == ForwardType.Local }
        assertEquals("127.0.0.1", local.bindHost)
        assertEquals(5433, local.bindPort)
        assertEquals("10.0.0.99", local.targetHost)
        assertEquals(5432, local.targetPort)
        assertEquals("local_db", local.name)
        val dyn = dbRules.single()
        assertEquals(ForwardType.Dynamic, dyn.type)
        assertEquals(1080, dyn.bindPort)
        val remote = webRules.first { it.type == ForwardType.Remote }
        assertEquals(9000, remote.bindPort)
        assertEquals(9001, remote.targetPort)
        assertTrue(result.vault.importWarnings.any { it.contains("找不到对应 SSH 会话") })
        assertTrue(result.summary.contains("端口转发"))
    }

    @Test
    fun codecRoundTripsRulesAndDropsInvalidOnes() {
        val rules = listOf(
            PortForward("a", "本地", ForwardType.Local, "127.0.0.1", 5433, "10.0.0.99", 5432, true, "moba"),
            PortForward("b", "SOCKS", ForwardType.Dynamic, "127.0.0.1", 1080, "", 0, false, "manual"),
            PortForward("bad", "坏规则", ForwardType.Local, "127.0.0.1", 0, "x", 0)
        )
        val decoded = PortForwardCodec.decodeAll(PortForwardCodec.encodeAll(mapOf("session-1" to rules)))
        val restored = decoded["session-1"].orEmpty()
        assertEquals(2, restored.size)
        assertEquals(rules[0], restored[0])
        assertEquals(rules[1], restored[1])
        assertTrue(restored.none { it.id == "bad" })
    }
}
