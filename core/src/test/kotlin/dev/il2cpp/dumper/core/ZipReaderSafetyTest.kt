package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.SeekableSource
import dev.il2cpp.dumper.core.extra.ZipEntryInfo
import dev.il2cpp.dumper.core.extra.ZipReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ZipReaderSafetyTest {
    private fun zipBytes(): ByteArray {
        val output = ByteArrayOutputStream()
        ZipOutputStream(output).use { zip ->
            zip.putNextEntry(ZipEntry("sample.bin"))
            zip.write(byteArrayOf(1, 2, 3, 4, 5))
            zip.closeEntry()
        }
        return output.toByteArray()
    }

    @Test
    fun extractsEntryWithinDeclaredSize() {
        val archive = Files.createTempFile("zip-safe", ".zip").toFile()
        val output = File(archive.parentFile, "zip-safe-output.bin")
        archive.writeBytes(zipBytes())
        try {
            ZipReader(SeekableSource.of(archive)).use { reader ->
                reader.extract(reader.entry("sample.bin")!!, output)
            }
            assertArrayEquals(byteArrayOf(1, 2, 3, 4, 5), output.readBytes())
        } finally {
            archive.delete()
            output.delete()
        }
    }

    @Test
    fun rejectsEntryOverExtractionLimitBeforeWriting() {
        val archive = Files.createTempFile("zip-limit", ".zip").toFile()
        val output = File(archive.parentFile, "zip-limit-output.bin")
        archive.writeBytes(zipBytes())
        try {
            ZipReader(SeekableSource.of(archive)).use { reader ->
                val entry = reader.entry("sample.bin")!!
                val oversized = ZipEntryInfo(
                    entry.name, entry.method, entry.compressedSize,
                    ZipReader.MAX_EXTRACTED_ENTRY_BYTES + 1,
                    entry.localHeaderOffset, entry.crc,
                )
                try {
                    reader.extract(oversized, output)
                    fail("Expected extraction-size guard to reject the entry")
                } catch (_: IOException) {
                    assertFalse(output.exists())
                }
            }
        } finally {
            archive.delete()
            output.delete()
        }
    }

    @Test
    fun rejectsOutOfBoundsArchiveWindow() {
        val source = object : SeekableSource {
            override val size: Long = 8
            override fun read(position: Long, dst: ByteArray, off: Int, len: Int): Int = -1
        }
        try {
            source.window(4, 8)
            fail("Expected the archive window bounds to be checked")
        } catch (_: IOException) {
            // expected
        }
    }
}
