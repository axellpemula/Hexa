package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.MetadataDoctor
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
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
            s = (s * 1103515245 + 12345) and 0x7fffffff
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
        val res = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertTrue("expected Found, got $res", res is MetadataDoctor.SoKeySearch.Found)
        val rec = (res as MetadataDoctor.SoKeySearch.Found).recovery
        assertArrayEquals(meta, rec.bytes)
        assertEquals(29, rec.version)
        assertTrue(rec.method.contains("libil2cpp.so"))
    }

    @Test
    fun shortPeriodKeyAlsoFoundInSo() {
        val meta = SyntheticMetadata.build()
        val key = byteArrayOf(0x11, 0x22, 0x33, 0x44, 0x55, 0x66, 0x77.toByte(), 0x08)
        val ct = xorRepeat(meta, key)
        val so = noise(500, seed =33) + key + noise(500, seed =34)
        val res = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertTrue("expected Found, got $res", res is MetadataDoctor.SoKeySearch.Found)
        assertArrayEquals(meta, (res as MetadataDoctor.SoKeySearch.Found).recovery.bytes)
    }

    @Test
    fun soWithoutKeyReportsNotFoundWithPrefixReason() {
        val meta = SyntheticMetadata.build()
        val key = ByteArray(48) { i -> (i *7 +13).toByte() }
        val ct = xorRepeat(meta, key)
        val so = noise(50_000, seed =99)
        val res = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertTrue("expected NotFound, got $res", res is MetadataDoctor.SoKeySearch.NotFound)
        val reason = (res as MetadataDoctor.SoKeySearch.NotFound).reason
        assertTrue("reason should point at the missing prefix: $reason", reason.contains("prefix", ignoreCase = true))
    }

    @Test
    fun alreadyValidFileIsNotTouched() {
        val meta = SyntheticMetadata.build()
        val res = MetadataDoctor.recoverWithSoKey(meta, { ByteArrayInputStream(ByteArray(0)) })
        assertTrue("expected NotFound for a clean file, got $res", res is MetadataDoctor.SoKeySearch.NotFound)
    }

    @Test
    fun unsupportedVersionIsFoundAndReported() {
        // A real key on metadata v33 (newer than the supported16..31): the search must
        // locate the key and say "found, but unsupported" instead of "no key found".
        val key = ByteArray(48) { i -> (i *3 +5).toByte() }
        val plain = ByteArray(0x200) { i -> (i *13 +7).toByte() }
        plain[0] = 0xAF.toByte(); plain[1] = 0x1B; plain[2] = 0xB1.toByte(); plain[3] = 0xFA.toByte()
        plain[4] = 33; plain[5] = 0; plain[6] = 0; plain[7] = 0
        val ct = xorRepeat(plain, key)
        val so = noise(600, seed =77) + key + noise(600, seed =78)
        val res = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertTrue("expected UnsupportedVersion, got $res", res is MetadataDoctor.SoKeySearch.UnsupportedVersion)
        assertEquals(33, (res as MetadataDoctor.SoKeySearch.UnsupportedVersion).version)
    }

    @Test
    fun v39MetadataIsRecoveredLikeAnySupportedVersion() {
        val meta = SyntheticMetadata.buildV39()
        val key = ByteArray(48) { i -> (i *7 +13).toByte() }
        val ct = xorRepeat(meta, key)
        val so = noise(2_000, seed =11) + key + noise(2_000, seed =12)
        val res = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertTrue("expected Found, got $res", res is MetadataDoctor.SoKeySearch.Found)
        val rec = (res as MetadataDoctor.SoKeySearch.Found).recovery
        assertArrayEquals(meta, rec.bytes)
        assertEquals(39, rec.version)
    }

    @Test
    fun prefixFoundButKeystreamNotPlainReportsReason() {
        // The .so contains only the8-byte prefix, not the continuing keystream: the sweep
        // must fail cleanly and say the prefix was found but no period reproduced the file.
        val meta = SyntheticMetadata.build()
        val key = ByteArray(16) { i -> (i *11 +3).toByte() }
        val ct = xorRepeat(meta, key)
        val so = noise(400, seed =7) + key.copyOf(8) + noise(400, seed =8)
        val res = MetadataDoctor.recoverWithSoKey(ct, { ByteArrayInputStream(so) })
        assertTrue("expected NotFound, got $res", res is MetadataDoctor.SoKeySearch.NotFound)
        val reason = (res as MetadataDoctor.SoKeySearch.NotFound).reason
        assertTrue("reason should say the prefix was found: $reason", reason.contains("prefix", ignoreCase = true))
        assertTrue("reason should mention the period sweep failed: $reason", reason.contains("repeating key", ignoreCase = true))
    }
}
