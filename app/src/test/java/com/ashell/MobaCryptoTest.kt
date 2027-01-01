package com.ashell

import com.ashell.data.MobaCrypto
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MobaCryptoTest {
    @Test
    fun decryptsMasterPasswordVectorFromReferenceProject() {
        assertEquals(
            "HyperSine",
            MobaCrypto.decryptMaster("0XROpGmLAYVx", "12345678")
        )
    }

    @Test
    fun decryptsSecondMasterVector() {
        assertEquals(
            "P@ssw0rd-2026",
            MobaCrypto.decryptMaster("AjWwHc8H8UsY7XOq/Q==", "ashell-master")
        )
    }

    @Test
    fun rejectsWrongMasterPassword() {
        assertNull(MobaCrypto.decryptMaster("0XROpGmLAYVx", "wrong"))
        assertNull(MobaCrypto.decryptMaster("not-base64***", "12345678"))
    }

}
