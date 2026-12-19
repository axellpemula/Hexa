package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.ApkInspector
import dev.il2cpp.dumper.core.extra.SeekableSource
import dev.il2cpp.dumper.core.extra.ZipReader
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.CRC32
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class ApkInspectorTest {
    private val metadataHead = byteArrayOf(0xAF.toByte(), 0x1B, 0xB1.toByte(), 0xFA.toByte(), 29, 0, 0, 0) + ByteArray(4096) { (it % 7).toByte() }

    private fun zip(entries: List<Triple<String, ByteArray, Boolean>>): ByteArray {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            for ((name, data, stored) in entries) {
                val e = ZipEntry(name)
                if (stored) {
                    e.method = ZipEntry.STORED
                    e.size = data.size.toLong()
                    e.compressedSize = data.size.toLong()
                    e.crc = CRC32().apply { update(data) }.value
                }
                z.putNextEntry(e)
                z.write(data)
                z.closeEntry()
            }
        }
        return bos.toByteArray()
    }

    @Test
    fun findsFilesInsideSplitApkBundle() {
        val lib = ByteArray(10000) { (it * 31).toByte() }
        val base = zip(listOf(
            Triple("AndroidManifest.xml", ByteArray(10), false),
            Triple("assets/bin/Data/Managed/Metadata/global-metadata.dat", metadataHead, false),
            Triple("assets/bin/Data/globalgamemanagers", "xxxx\u0000\u00002022.3.21f1\u0000".toByteArray(), false),
        ))
        val split = zip(listOf(Triple("lib/arm64-v8a/libil2cpp.so", lib, true)))
        val xapk = zip(listOf(
            Triple("manifest.json", "{}".toByteArray(), false),
            Triple("com.example.game.apk", base, true),
            Triple("config.arm64_v8a.apk", split, true),
        ))
        val file = Files.createTempFile("bundle", ".xapk").toFile()
        file.writeBytes(xapk)
        ZipReader(SeekableSource.of(file)).use { zr ->
            val r = ApkInspector.scan(zr)
            assertEquals("2022.3.21f1", r.unityVersion)
            assertEquals(1, r.libs.size)
            assertEquals("arm64-v8a", r.libs[0].abi)
            assertEquals(29, r.bestMetadata()!!.version)
            val out = File(file.parentFile, "extracted.so")
            ApkInspector.extract(zr, r.libs[0].path, out)
            assertArrayEquals(lib, out.readBytes())
            val outMeta = File(file.parentFile, "extracted.dat")
            ApkInspector.extract(zr, r.bestMetadata()!!.path, outMeta)
            assertArrayEquals(metadataHead, outMeta.readBytes())
            out.delete(); outMeta.delete()
        }
        file.delete()
    }

    @Test
    fun findsFilesInsideApksSplitDirectory() {
        val lib = ByteArray(10000) { (it * 17).toByte() }
        val base = zip(listOf(
            Triple("assets/bin/Data/Managed/Metadata/global-metadata.dat", metadataHead, false),
        ))
        val abiSplit = zip(listOf(Triple("lib/arm64-v8a/libil2cpp.so", lib, true)))
        val apks = zip(listOf(
            Triple("splits/base-master.apk", base, true),
            Triple("splits/base-arm64_v8a.apk", abiSplit, true),
        ))
        val file = Files.createTempFile("bundle", ".apks").toFile().apply { writeBytes(apks) }
        val out = Files.createTempDirectory("apks-extract").toFile()
        try {
            ZipReader(SeekableSource.of(file)).use { zr ->
                val scan = ApkInspector.scan(zr)
                assertEquals(1, scan.libs.size)
                assertEquals("arm64-v8a", scan.bestLib(ApkInspector.ABI_ORDER)!!.abi)
                assertEquals(29, scan.bestMetadata()!!.version)
                val extractedLib = File(out, "libil2cpp.so")
                val extractedMetadata = File(out, "global-metadata.dat")
                ApkInspector.extract(zr, scan.bestLib(ApkInspector.ABI_ORDER)!!.path, extractedLib)
                ApkInspector.extract(zr, scan.bestMetadata()!!.path, extractedMetadata)
                assertArrayEquals(lib, extractedLib.readBytes())
                assertArrayEquals(metadataHead, extractedMetadata.readBytes())
            }
        } finally {
            file.delete()
            out.deleteRecursively()
        }
    }

    @Test
    fun findsMetadataInsideObbArchive() {
        val obb = zip(listOf(
            Triple("assets/bin/Data/Managed/Metadata/global-metadata.dat", metadataHead, false),
            Triple("assets/bin/Data/globalgamemanagers", "xxxx\u0000\u00002019.4.40f1\u0000".toByteArray(), false),
        ))
        val file = Files.createTempFile("main", ".obb").toFile()
        file.writeBytes(obb)
        val r = ApkInspector.scan(file)
        assertEquals(29, r.bestMetadata()!!.version)
        assertEquals("2019.4.40f1", r.unityVersion)
        file.delete()
    }

    @Test
    fun findsRenamedMetadataByMagic() {
        val apk = zip(listOf(
            Triple("lib/armeabi-v7a/libil2cpp.so", ByteArray(100), false),
            Triple("assets/bin/Data/Managed/Resources/blob.bytes", metadataHead, false),
        ))
        val file = Files.createTempFile("renamed", ".apk").toFile()
        file.writeBytes(apk)
        val r = ApkInspector.scan(file)
        val m = r.bestMetadata()!!
        assertTrue(m.renamed)
        assertEquals("assets/bin/Data/Managed/Resources/blob.bytes", m.path.name)
        file.delete()
    }

    @Test
    fun mergeCombinesMetadataFromBaseWithLibFromSplit() {
        val base = zip(listOf(
            Triple("AndroidManifest.xml", ByteArray(10), false),
            Triple("assets/bin/Data/Managed/Metadata/global-metadata.dat", metadataHead, false),
            Triple("assets/bin/Data/globalgamemanagers", "xxxx\u0000\u00002022.3.21f1\u0000".toByteArray(), false),
        ))
        val split = zip(listOf(Triple("lib/arm64-v8a/libil2cpp.so", ByteArray(10000) { (it * 31).toByte() }, true)))
        val baseFile = Files.createTempFile("base", ".apk").toFile().apply { writeBytes(base) }
        val splitFile = Files.createTempFile("split", ".apk").toFile().apply { writeBytes(split) }
        try {
            val baseScan = ApkInspector.scan(baseFile)
            // The base APK alone has metadata but no library — the pre-merge failure mode.
            assertNull(baseScan.bestLib(ApkInspector.ABI_ORDER))
            val merged = baseScan.merge(ApkInspector.scan(splitFile))
            assertTrue(merged.isIl2Cpp)
            assertEquals("arm64-v8a", merged.bestLib(ApkInspector.ABI_ORDER)!!.abi)
            assertEquals(29, merged.bestMetadata()!!.version)
            assertEquals("2022.3.21f1", merged.unityVersion)
        } finally {
            baseFile.delete(); splitFile.delete()
        }
    }

    @Test
    fun mergePrefersPreferredAbiAcrossSplits() {
        val base = zip(listOf(
            Triple("lib/armeabi-v7a/libil2cpp.so", ByteArray(5000), false),
            Triple("assets/bin/Data/Managed/Metadata/global-metadata.dat", metadataHead, false),
        ))
        val split = zip(listOf(Triple("lib/arm64-v8a/libil2cpp.so", ByteArray(9000), false)))
        val baseFile = Files.createTempFile("base32", ".apk").toFile().apply { writeBytes(base) }
        val splitFile = Files.createTempFile("split64", ".apk").toFile().apply { writeBytes(split) }
        try {
            val merged = ApkInspector.scan(baseFile).merge(ApkInspector.scan(splitFile))
            assertEquals(2, merged.libs.size)
            assertEquals("arm64-v8a", merged.bestLib(ApkInspector.ABI_ORDER)!!.abi)
            assertEquals(29, merged.bestMetadata()!!.version)
        } finally {
            baseFile.delete(); splitFile.delete()
        }
    }
}
