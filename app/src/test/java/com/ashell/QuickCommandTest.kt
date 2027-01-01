package com.ashell

import com.ashell.data.QuickCommand
import com.ashell.data.QuickCommandCodec
import com.ashell.data.TextFileTools
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickCommandTest {
    @Test
    fun codecRoundTripsMultiLineCommands() {
        val items = listOf(
            QuickCommand(
                id = "q1",
                name = "部署",
                command = "cd /opt/app\ndocker compose pull\ndocker compose up -d",
                createdAt = 10L,
                updatedAt = 20L
            ),
            QuickCommand(id = "q2", name = "查端口", command = "ss -lntp | grep 8080")
        )
        val decoded = QuickCommandCodec.decode(QuickCommandCodec.encode(items))
        assertEquals(2, decoded.size)
        assertEquals("q1", decoded[0].id)
        assertEquals("部署", decoded[0].name)
        assertEquals(items[0].command, decoded[0].command)
        assertEquals(10L, decoded[0].createdAt)
        assertEquals(20L, decoded[0].updatedAt)
        assertEquals("ss -lntp | grep 8080", decoded[1].command)
    }

    @Test
    fun previewNormalizesLineEndings() {
        val item = QuickCommand("id", "n", "echo a\r\necho b\r\n")
        assertEquals("echo a\necho b", item.preview)
    }

    @Test
    fun textDecodeRejectsBinaryAndAcceptsUtf8() {
        assertNull(TextFileTools.decode(byteArrayOf(0x00, 0x01, 0x02, 0x03)))
        assertEquals("hello\nworld\n", TextFileTools.decode("hello\nworld\n".toByteArray()))
        assertEquals("中文脚本 echo 你好", TextFileTools.decode("中文脚本 echo 你好".toByteArray()))
        assertNull(TextFileTools.decode(ByteArray(3 * 1024 * 1024)))
        assertEquals("a\nb\nc", TextFileTools.normalizeLineEndings("a\r\nb\rc"))
    }
}
