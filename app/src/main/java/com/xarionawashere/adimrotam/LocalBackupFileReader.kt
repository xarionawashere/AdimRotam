package com.xarionawashere.adimrotam

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.charset.StandardCharsets

/** Reads a user-selected local backup with a strict byte limit before JSON parsing. */
internal object LocalBackupFileReader {
    const val MAX_BACKUP_BYTES = 50 * 1024 * 1024

    fun readUtf8(input: InputStream, maxBytes: Int = MAX_BACKUP_BYTES): String {
        require(maxBytes > 0) { "Yedek dosyası için geçersiz boyut sınırı." }
        val output = ByteArrayOutputStream(minOf(maxBytes, 16 * 1024))
        val buffer = ByteArray(8 * 1024)
        var total = 0

        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            if (count == 0) continue
            if (total > maxBytes - count) {
                throw IllegalArgumentException(
                    if (maxBytes == MAX_BACKUP_BYTES) "Yedek dosyası 50 MB sınırını aşıyor."
                    else "Yedek dosyası izin verilen boyut sınırını aşıyor."
                )
            }
            output.write(buffer, 0, count)
            total += count
        }

        return String(output.toByteArray(), StandardCharsets.UTF_8)
    }
}
