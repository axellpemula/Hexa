package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.MetadataDoctor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream

class SoKeyRecoveryTest {
    private fun xorRepeat(data: ByteArray, key: ByteArray): ByteArray =
        ByteArray(data.size) { i -> (data[i].toInt() xor key[i % key.size].toInt()).toByte() }

    private fun noise(size: Int, seed: Int): ByteArray {
        var s = seed
        return ByteArray(size) {
            s = (s *1103515245 +12345) and 0x7fffffff
            (s ushr 16).toByte()
        }
    }

    @Test
    fun keyEmbeddedInSoRecoversLongPeriodXor() {
        val meta = SyntheticMetadata.build()
        // Period48 > the free method's cap of32, so the .so route is the only way in.
        val key = ByteArray(48) { i -> (i *7 +13).toByte() }
        val ct = xorRepeat(meta, key)
        assertNull("free recovery must not crack a48B key", MetadataDoctor.attemptRecover(ct))

        val so = noise(2_000, seed =1) + key + noise(2_000, seed =2)
        val rec = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertNotNull("key in .so should be found", rec)
        assertArrayEquals(meta, rec!!.bytes)
        org.junit.Assert.assertEquals(29, rec.version)
        assertTrue(rec.method.contains("libil2cpp.so"))
    }

    @Test
    fun shortPeriodKeyAlsoFoundInSo() {
        val meta = SyntheticMetadata.build()
        val key = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77.toByte(), 0x08)
        val ct = xorRepeat(meta, key)
        val so = noise(500, seed =33) + key + noise(500, seed =34)
        val rec = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertNotNull(rec)
        assertArrayEquals(meta, rec!!.bytes)
    }

    @Test
    fun soWithoutKeyReturnsNull() {
        val meta = SyntheticMetadata.build()
        val key = ByteArray(48) { i -> (i *7 +13).toByte() }
        val ct = xorRepeat(meta, key)
        val so = noise(50_000, seed =99)
        assertNull(MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) }))
    }

    @Test
    fun alreadyValidFileIsNotTouched() {
        val meta = SyntheticMetadata.build()
        assertNull(MetadataDoctor.recoverWithSoKey(meta, { ByteArrayInputStream(ByteArray(0)) }))
    }
}
