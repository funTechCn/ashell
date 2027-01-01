package com.ashell

import com.ashell.sftp.EditorTextCodec
import com.ashell.sftp.LineEnding
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.Charset

class EditorTextCodecTest {
    @Test
    fun detectsUtf8GbkAndUtf16ByBom() {
        assertEquals("UTF-8", EditorTextCodec.detectEncoding("你好\n".toByteArray(Charsets.UTF_8)))
        val gbk = "中文测试\n".toByteArray(Charset.forName("GBK"))
        assertEquals("GB18030", EditorTextCodec.detectEncoding(gbk))
        assertEquals("中文测试\n", EditorTextCodec.decode(gbk, "GB18030"))

        val bomLe = byteArrayOf(0xFF.toByte(), 0xFE.toByte()) + "A中\n".toByteArray(Charset.forName("UTF-16LE"))
        assertEquals("UTF-16LE", EditorTextCodec.detectEncoding(bomLe))
        assertEquals("A中\n", EditorTextCodec.decode(bomLe, "UTF-16LE"))

        val bomBe = byteArrayOf(0xFE.toByte(), 0xFF.toByte()) + "A中\n".toByteArray(Charset.forName("UTF-16BE"))
        assertEquals("UTF-16BE", EditorTextCodec.detectEncoding(bomBe))
        assertEquals("A中\n", EditorTextCodec.decode(bomBe, "UTF-16BE"))
    }

    @Test
    fun stripsUtf8BomAndNormalizesNewlinesForEditing() {
        val bytes = byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) +
            "a\r\nb\rc\n".toByteArray(Charsets.UTF_8)
        assertEquals("UTF-8", EditorTextCodec.detectEncoding(bytes))
        assertEquals(LineEnding.CRLF, EditorTextCodec.detectLineEnding(String(bytes, Charsets.UTF_8)))
        assertEquals("a\nb\nc\n", EditorTextCodec.decode(bytes, "UTF-8"))
    }

    @Test
    fun encodesWindowsAndLinuxLineEndings() {
        val crlf = EditorTextCodec.encodeForSave("a\nb\n", "UTF-8", LineEnding.CRLF)
        assertArrayEquals("a\r\nb\r\n".toByteArray(Charsets.UTF_8), crlf)
        val lf = EditorTextCodec.encodeForSave("a\r\nb\r\n", "UTF-8", LineEnding.LF)
        assertArrayEquals("a\nb\n".toByteArray(Charsets.UTF_8), lf)
        assertEquals(LineEnding.LF, EditorTextCodec.detectLineEnding("a\nb\n"))
    }

    @Test
    fun convertsBetweenGbkAndUtf8WithoutLosingCharacters() {
        val gbk = "中文测试\r\n第二行\r\n".toByteArray(Charset.forName("GBK"))
        val editing = EditorTextCodec.decode(gbk, "GB18030")
        assertEquals("中文测试\n第二行\n", editing)
        val utf8 = EditorTextCodec.encodeForSave(editing, "UTF-8", LineEnding.CRLF)
        assertEquals("中文测试\r\n第二行\r\n", String(utf8, Charsets.UTF_8))
        assertTrue(utf8[0] != gbk[0])
        val roundTrip = EditorTextCodec.encodeForSave(editing, "GB18030", LineEnding.CRLF)
        assertArrayEquals(gbk, roundTrip)
    }
}
