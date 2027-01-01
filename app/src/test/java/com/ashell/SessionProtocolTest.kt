package com.ashell

import com.ashell.data.SessionProtocol
import com.ashell.data.SshSession
import com.ashell.data.VaultCodec
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionProtocolTest {
    private fun session(protocol: SessionProtocol) = SshSession(
        id = "id-${protocol.name}",
        name = protocol.label,
        host = "192.0.2.10",
        port = 22,
        username = "",
        password = null,
        groupPath = emptyList(),
        protocol = protocol
    )

    @Test
    fun roundTripsAllProtocolsAndDefaultsLegacyToSsh() {
        val sessions = SessionProtocol.values().map { session(it) }
        val json = VaultCodec.encode(com.ashell.data.Vault(localSessions = sessions))
        val decoded = VaultCodec.decode(json)
        assertEquals(sessions, decoded.localSessions)

        val legacy = """{"version":3,"localSessions":[{"id":"a","name":"old","host":"10.0.0.1","port":22,"username":"u","password":"p","groupPath":[],"warnings":[]}]}"""
        assertEquals(SessionProtocol.SSH, VaultCodec.decode(legacy).localSessions.single().protocol)
    }

    @Test
    fun usabilityAndIdentityFollowProtocol() {
        assertTrue(session(SessionProtocol.SSH).let { !it.isUsable && it.identity == "192.0.2.10" })
        assertTrue(session(SessionProtocol.Telnet).isUsable)
        assertTrue(session(SessionProtocol.ADB).isUsable)
        assertTrue(session(SessionProtocol.Local).isUsable)
        assertEquals("telnet://192.0.2.10:22", session(SessionProtocol.Telnet).identity)
        assertEquals("adb://192.0.2.10:22", session(SessionProtocol.ADB).identity)
        assertEquals("安卓本机", session(SessionProtocol.Local).identity)
        assertFalse(session(SessionProtocol.SSH).isUsable)
    }
}
