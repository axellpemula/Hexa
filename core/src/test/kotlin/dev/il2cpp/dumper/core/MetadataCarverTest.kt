package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.MetadataCarver
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class MetadataCarverTest {
    private fun noise(size: Int, seed: Int =0x12345678): ByteArray {
        var s = seed
        return ByteArray(size) {
            s = (s *1103515245 +12345) and 0x7fffffff
            (s ushr 16).toByte()
        }
    }

    private fun stream(bytes: ByteArray) = { ByteArrayInputStream(bytes) }

    @Test
    fun findsEmbeddedMetadataInNoise() {
        val meta = SyntheticMetadata.build()
        val prefix = noise(1_000_003)
        val dump = prefix + meta + noise(50_000, seed =77)
        val hits = MetadataCarver.scan(stream(dump), totalSize = dump.size.toLong())
        assertEquals("one hit expected, got $hits",1, hits.size)
        val hit = hits[0]
        assertEquals(prefix.size.toLong(), hit.offset)
        assertEquals(meta.size, hit.size)
        assertEquals(29, hit.version)

        val out = ByteArrayOutputStream()
        MetadataCarver.carveTo(stream(dump), hit, out)
        assertArrayEquals(meta, out.toByteArray())
    }

    @Test
    fun findsMagicStraddlingChunkBoundary() {
        val meta = SyntheticMetadata.build()
        val chunk =4096
        val at = chunk -2 // magic starts2 bytes before the first chunk ends
        val dump = noise(at, seed =42) + meta + noise(10_000, seed =9)
        val hits = MetadataCarver.scan(stream(dump), totalSize = dump.size.toLong(), chunkSize = chunk)
        assertTrue("expected a hit at $at, got $hits", hits.any { it.offset == at.toLong() })
    }

    @Test
    fun carvesEmbeddedV39Metadata() {
        val meta = SyntheticMetadata.buildV39()
        val at = 1_000_003
        val dump = noise(at + meta.size +17, seed =5)
        System.arraycopy(meta, 0, dump, at, meta.size)
        val hits = MetadataCarver.scan({ ByteArrayInputStream(dump) }, totalSize = dump.size.toLong())
        assertEquals(1, hits.size)
        val hit = hits[0]
        assertEquals(at.toLong(), hit.offset)
        assertEquals(39, hit.version)
        val out = ByteArrayOutputStream()
        MetadataCarver.carveTo({ ByteArrayInputStream(dump) }, hit, out)
        assertArrayEquals(meta, out.toByteArray())
    }

    @Test
    fun rejectsMagicWithUnreadableHeader() {
        // Right magic and version, but the image section points far past the file.
        val dump = noise(1024, seed =5).also {
            it[0] =0xAF.toByte(); it[1] =0x1B; it[2] =0xB1.toByte(); it[3] =0xFA.toByte()
            val bb = java.nio.ByteBuffer.wrap(it).order(java.nio.ByteOrder.LITTLE_ENDIAN)
            bb.putInt(4,29)
            bb.putInt(168,0x7F000000) // imagesOffset: far past EOF (pair at byte168)
        }
        val hits = MetadataCarver.scan(stream(dump), totalSize = dump.size.toLong())
        assertTrue("garbage must not validate, got $hits", hits.isEmpty())
    }

    @Test
    fun rejectsTruncatedMetadata() {
        val meta = SyntheticMetadata.build()
        val cut = meta.copyOf(meta.size -8) // string heap runs past EOF
        val hits = MetadataCarver.scan(stream(cut), totalSize = cut.size.toLong())
        assertTrue("truncated image must not validate, got $hits", hits.isEmpty())
    }

    @Test
    fun noMagicMeansNoHits() {
        val dump = noise(200_000, seed =3)
        val hits = MetadataCarver.scan(stream(dump), totalSize = dump.size.toLong())
        assertTrue(hits.isEmpty())
    }
}
