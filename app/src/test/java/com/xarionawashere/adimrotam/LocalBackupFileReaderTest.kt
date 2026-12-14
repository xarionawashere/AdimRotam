package com.xarionawashere.adimrotam

import java.io.ByteArrayInputStream
import org.junit.Assert.assertEquals
import org.junit.Test

class LocalBackupFileReaderTest {
    @Test
    fun readsUtf8WhenWithinLimit() {
        val actual = LocalBackupFileReader.readUtf8(
            ByteArrayInputStream("adım".toByteArray(Charsets.UTF_8)),
            maxBytes = 8
        )

        assertEquals("adım", actual)
    }

    @Test(expected = IllegalArgumentException::class)
    fun rejectsInputThatExceedsLimit() {
        LocalBackupFileReader.readUtf8(
            ByteArrayInputStream("12345".toByteArray(Charsets.UTF_8)),
            maxBytes = 4
        )
    }

    @Test
    fun acceptsInputAtExactLimit() {
        val actual = LocalBackupFileReader.readUtf8(
            ByteArrayInputStream("1234".toByteArray(Charsets.UTF_8)),
            maxBytes = 4
        )

        assertEquals("1234", actual)
    }
}
