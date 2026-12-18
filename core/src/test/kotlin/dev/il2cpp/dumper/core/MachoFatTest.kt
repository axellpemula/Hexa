package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.formats.MachoFat
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.nio.ByteBuffer

/**
 * Synthetic FAT Mach-O fixture: fat_header + two fat_arch entries (big-endian) wrapping
 * a thin32-bit and a thin64-bit slice (little-endian magics), the shape Unity ships for
 * universal arm64+armv7 libraries. Covers parsing, slice extraction and arch choice.
 */
class MachoFatTest {
    private fun fatArchive(only32: Boolean = false): ByteBuffer {
        val slice32 = ByteArray(64) { 0x31 }
        slice32[0] = 0xCE.toByte(); slice32[1] = 0xFA.toByte(); slice32[2] = 0xED.toByte(); slice32[3] = 0xFE.toByte()
        val slice64 = ByteArray(64) { 0x64 }
        slice64[0] = 0xCF.toByte(); slice64[1] = 0xFA.toByte(); slice64[2] = 0xED.toByte(); slice64[3] = 0xFE.toByte()
        val archCount = if (only32) 1 else 2
        val headerSize = 8 + 20 * archCount
        val buf = ByteBuffer.allocate(headerSize + slice32.size + if (only32) 0 else slice64.size) // big-endian default
        buf.putInt(0xCAFEBABE.toInt())
        buf.putInt(archCount)
        // arch0: armv7
        buf.putInt(7)            // cputype ARM
        buf.putInt(9)            // cpusubtype
        buf.putInt(headerSize)   // offset
        buf.putInt(slice32.size) // size
        buf.putInt(2)            // align
        if (!only32) {
            // arch1: arm64
            buf.putInt(0x0100000C)
            buf.putInt(0)
            buf.putInt(headerSize + slice32.size)
            buf.putInt(slice64.size)
            buf.putInt(3)
        }
        buf.put(slice32)
        if (!only32) buf.put(slice64)
        buf.flip()
        return buf
    }

    @Test
    fun parsesFatHeaderAndExtractsSlices() {
        val fat = MachoFat(fatArchive())
        assertEquals(2, fat.fats.size)
        assertEquals(0xFEEDFACEL, fat.fats[0].magic)
        assertEquals(0xFEEDFACFL, fat.fats[1].magic)
        assertEquals(48L, fat.fats[0].offset)
        assertEquals(64L, fat.fats[0].size)
        assertEquals(112L, fat.fats[1].offset)
        assertEquals(64L, fat.fats[1].size)
        val m64 = fat.getMacho(1)
        assertArrayEquals(
            byteArrayOf(0xCF.toByte(), 0xFA.toByte(), 0xED.toByte(), 0xFE.toByte()),
            m64.copyOfRange(0, 4),
        )
        val m32 = fat.getMacho(0)
        assertArrayEquals(
            byteArrayOf(0xCE.toByte(), 0xFA.toByte(), 0xED.toByte(), 0xFE.toByte()),
            m32.copyOfRange(0, 4),
        )
    }

    @Test
    fun defaultChooserPrefers64BitSlice() {
        val fat = MachoFat(fatArchive())
        val index = object : DumpInteraction {}.chooseFatArch(fat.fats)
        assertEquals(1, index)
    }

    @Test
    fun defaultChooserFallsBackTo32Bit() {
        val fat = MachoFat(fatArchive(only32 = true))
        val index = object : DumpInteraction {}.chooseFatArch(fat.fats)
        assertEquals(0, index)
    }
}
