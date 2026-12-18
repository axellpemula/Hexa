package dev.il2cpp.dumper.core.outputs.dummydll

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Builds a small assembly through [CliBuilder] and reads it back with a minimal
 * in-test ECMA-335 reader — the same parse path dnSpy performs — to pin down the
 * PE/CLI container, table rows, list columns and signature bytes.
 *
 * Layouts were cross-checked against a Cecil-written reference DLL that opens
 * in dnSpy (removed with dotnet-engine; see git history).
 */
class DummyDllWriterTest {

    private fun buildSample(): ByteArray {
        val b = CliBuilder()
        b.assembly(
            hashAlg = 0x8004, major = 1, minor = 2, build = 3, revision = 4,
            flags = 0, name = "Test", culture = "",
        )
        b.module("Test.dll")
        b.typeDef(0, "<Module>", "")

        val asmRef = b.assemblyRef(4, 0, 0, 0, ByteArray(0), "Other", "")
        val baseRef = b.typeRef((asmRef shl 2) or 2, "Base", "Other")

        val widget = b.typeDef(0x00100001, "Widget", "Demo")
        widget.extends = (baseRef shl 2) or 1
        widget.fieldList = b.fieldCount() + 1
        b.field(0x06, "name", byteArrayOf(0x06, 0x0E)) // instance string field

        widget.methodList = b.methodCount() + 1
        val run = b.method(
            implFlags = 0, flags = 0x0016, name = "Run",
            signature = byteArrayOf(0x20, 0x01, 0x01, 0x0E), // instance void(string)
            body = byteArrayOf(0x06, 0x2A, 0x00, 0x00),
        )
        run.paramList = b.paramCount() + 1
        b.param(0, 0, "")
        b.param(0, 1, "arg")

        val inner = b.typeDef(0x00100001, "Inner", "Demo")
        inner.fieldList = b.fieldCount() + 1   // empty range -> one past the last field
        inner.methodList = b.methodCount() + 1 // empty range -> one past the last method
        b.nestedClass(3, 2)

        // phase2: interface, property + accessor, constant, generic param,
        // custom attribute and an external ctor member ref
        b.interfaceImpl(2, (baseRef shl 2) or 1)
        b.propertyMap(2, 1)
        b.property(0x06, "Value", byteArrayOf(0x20, 0x00, 0x08))
        b.methodSemantics(0x0001, 1, (1 shl 2) or 1)
        b.constant(0x08, (1 shl 2) or 0, byteArrayOf(42, 0, 0, 0))
        b.genericParameter(0, 0, (2 shl 1) or 0, "T")
        b.genericParameterConstraint(1, (baseRef shl 2) or 1)
        b.customAttribute((2 shl 5) or 3, (1 shl 3) or 2, byteArrayOf(0x01, 0x00, 0x00, 0x00))
        b.memberRef("Ctor", (baseRef shl 3) or 1, byteArrayOf(0x20, 0x00, 0x01))

        return b.finish("Test.dll")
    }

    // ------------------------------------------------------------------ reader

    private class Reader(val d: ByteArray) {
        fun u16(o: Int): Int = (d[o].toInt() and 0xFF) or ((d[o + 1].toInt() and 0xFF) shl 8)
        fun u32(o: Int): Int = u16(o) or (u16(o + 2) shl 16)

        val peOff = u32(0x3C)
        val machine = u16(peOff + 4)
        val optOff = peOff + 24
        val magic = u16(optOff)
        val subsystem = u16(optOff + 0x44)
        val numRva = u32(optOff + 0x5C)
        val cliDirRva = u32(optOff + 0x60 + 14 * 8)
        val cliDirSize = u32(optOff + 0x60 + 14 * 8 + 4)
        private val nsec = u16(peOff + 6)
        private val soh = u16(peOff + 20)
        private val secOff = optOff + soh

        fun rva2off(rva: Int): Int {
            for (i in 0 until nsec) {
                val o = secOff + i * 40
                val vsz = u32(o + 8)
                val va = u32(o + 12)
                val rsz = u32(o + 16)
                val ptr = u32(o + 20)
                if (rva >= va && rva < va + maxOf(vsz, rsz)) return ptr + (rva - va)
            }
            error("unmapped rva $rva")
        }

        val cliOff = rva2off(cliDirRva)
        val cliCb = u32(cliOff)
        val cliFlags = u32(cliOff + 16)
        private val mdRva = u32(cliOff + 8)
        val mdSize = u32(cliOff + 12)
        private val mdOff = rva2off(mdRva)
        val bsjb = String(d, mdOff, 4, Charsets.US_ASCII)
        val version: String
        val streams: Map<String, Pair<Int, Int>>
        val heapSizes: Int
        val rowCounts = IntArray(64)
        val rowOffsets = IntArray(64)

        init {
            val verLen = u32(mdOff + 12)
            version = String(d, mdOff + 16, verLen, Charsets.US_ASCII)
            var p = mdOff + 16 + verLen + 2
            val nStreams = u16(p); p += 2
            val map = HashMap<String, Pair<Int, Int>>()
            repeat(nStreams) {
                val off = u32(p)
                val size = u32(p + 4)
                p += 8
                var e = p
                while (d[e].toInt() != 0) e++
                val name = String(d, p, e - p, Charsets.US_ASCII)
                p = mdOff + (((e + 1 - mdOff) + 3) and 3.inv())
                map[name] = (mdOff + off) to size
            }
            streams = map

            val tOff = streams.getValue("#~").first
            heapSizes = d[tOff + 6].toInt() and 0xFF
            val validLo = u32(tOff + 8).toLong() and 0xFFFFFFFFL
            val validHi = u32(tOff + 12).toLong() and 0xFFFFFFFFL
            val valid = validLo or (validHi shl 32)
            var p2 = tOff + 24
            for (i in 0 until 64) {
                if (valid and (1L shl i) != 0L) {
                    rowCounts[i] = u32(p2)
                    p2 += 4
                } else {
                    rowCounts[i] = 0
                }
            }
            // rows begin after ALL row counts, not after each table's own count
            var cur = p2
            for (i in 0 until 64) {
                if (rowCounts[i] > 0) {
                    rowOffsets[i] = cur
                    cur += tableSize(i) * rowCounts[i]
                } else {
                    rowOffsets[i] = -1
                }
            }
        }

        fun rowIx(count: Int): Int = if (count > 0xFFFF) 4 else 2
        fun codedIxTag(bits: Int, vararg counts: Int): Int =
            if (counts.max() >= (1 shl (16 - bits))) 4 else 2
        fun codedIx(vararg counts: Int): Int = codedIxTag(2, *counts)

        private fun tableSize(id: Int): Int {
            val ss = if (heapSizes and 1 != 0) 4 else 2
            val bs = if (heapSizes and 2 != 0) 4 else 2
            return when (id) {
                0 -> 2 + ss + (if (heapSizes and 4 != 0) 4 else 2) + ss + ss
                1 -> codedIx(rowCounts[0], 0, rowCounts[35], rowCounts[1]) + ss + ss
                2 -> 4 + ss + ss + codedIx(rowCounts[1], rowCounts[2], 0) + rowIx(rowCounts[4]) + rowIx(rowCounts[6])
                4 -> 2 + ss + bs
                6 -> 4 + 2 + 2 + ss + bs + rowIx(rowCounts[8])
                8 -> 2 + 2 + ss
                9 -> rowIx(rowCounts[2]) + codedIx(rowCounts[1], rowCounts[2], 0)
                10 -> ss + codedIxTag(3, rowCounts[2], rowCounts[1]) + bs
                11 -> 2 + codedIx(rowCounts[4], rowCounts[8], rowCounts[23]) + bs
                12 -> codedIxTag(
                    5, rowCounts[6], rowCounts[4], rowCounts[1], rowCounts[2], rowCounts[8],
                    rowCounts[10], rowCounts[23], rowCounts[32], rowCounts[35], 1,
                ) + codedIxTag(3, rowCounts[6], rowCounts[10]) + bs
                21 -> rowIx(rowCounts[2]) + rowIx(rowCounts[23])
                23 -> 2 + ss + bs
                24 -> 2 + rowIx(rowCounts[6]) + codedIx(rowCounts[6], rowCounts[23], 0)
                32 -> 4 + 8 + 4 + bs + ss + ss
                35 -> 8 + 4 + bs + ss + ss + bs
                41 -> rowIx(rowCounts[2]) + rowIx(rowCounts[2])
                42 -> 2 + 2 + codedIxTag(1, rowCounts[2], rowCounts[6]) + ss
                44 -> rowIx(rowCounts[42]) + codedIx(rowCounts[1], rowCounts[2], 0)
                else -> error("unexpected table $id")
            }
        }

        fun s(i: Int): String {
            if (i == 0) return ""
            val off = streams.getValue("#Strings").first + i
            var e = off
            while (d[e].toInt() != 0) e++
            return String(d, off, e - off, Charsets.UTF_8)
        }

        fun blob(i: Int): ByteArray {
            if (i == 0) return ByteArray(0)
            var p = streams.getValue("#Blob").first + i
            val first = d[p].toInt() and 0xFF
            p++
            val len = when {
                first and 0x80 == 0 -> first
                first and 0xC0 == 0x80 -> ((first and 0x3F) shl 8) or (d[p++].toInt() and 0xFF)
                else -> (((first and 0x1F) shl 24) or ((d[p].toInt() and 0xFF) shl 16) or
                    ((d[p + 1].toInt() and 0xFF) shl 8) or (d[p + 2].toInt() and 0xFF)).also { p += 3 }
            }
            return d.copyOfRange(p, p + len)
        }

        private fun rowBytes(table: Int, rid: Int): ByteArray {
            val size = tableSize(table)
            val start = rowOffsets[table] + (rid - 1) * size
            return d.copyOfRange(start, start + size)
        }

        fun rowU16(table: Int, rid: Int, at: Int): Int {
            val r = rowBytes(table, rid)
            return (r[at].toInt() and 0xFF) or ((r[at + 1].toInt() and 0xFF) shl 8)
        }

        fun rowU32(table: Int, rid: Int, at: Int): Int {
            val r = rowBytes(table, rid)
            return (r[at].toInt() and 0xFF) or ((r[at + 1].toInt() and 0xFF) shl 8) or
                ((r[at + 2].toInt() and 0xFF) shl 16) or ((r[at + 3].toInt() and 0xFF) shl 24)
        }

        /** Heap reference of width [w] at column offset [at]. */
        fun rowRef(table: Int, rid: Int, at: Int, w: Int): Int =
            if (w == 4) rowU32(table, rid, at) else rowU16(table, rid, at)
    }

    private fun ss(r: Reader): Int = if (r.heapSizes and 1 != 0) 4 else 2
    private fun bs(r: Reader): Int = if (r.heapSizes and 2 != 0) 4 else 2

    // ------------------------------------------------------------------ tests

    @Test
    fun peContainerPointsAtCliHeader() {
        val r = Reader(buildSample())
        assertEquals('M'.code, r.d[0].toInt())
        assertEquals('Z'.code, r.d[1].toInt())
        assertEquals(0x14C, r.machine)
        assertEquals(0x10B, r.magic)
        assertEquals(3, r.subsystem) // console, at optional header 0x44
        assertEquals(16, r.numRva)   // at 0x5C — catches header size drift
        assertEquals(0x2000, r.cliDirRva)
        assertEquals(0x48, r.cliDirSize)
        assertEquals(0x48, r.cliCb)
        assertEquals(1, r.cliFlags)  // ILONLY
    }

    @Test
    fun metadataRootExposesExpectedStreams() {
        val r = Reader(buildSample())
        assertEquals("BSJB", r.bsjb)
        assertTrue("version=${r.version}", r.version.startsWith("v4.0.30319"))
        for (name in listOf("#~", "#Strings", "#US", "#GUID", "#Blob")) {
            assertTrue("missing $name", r.streams.containsKey(name))
        }
        assertEquals(0x07, r.heapSizes)
    }

    @Test
    fun tablesDecodeWithCorrectRowsAndLists() {
        val r = Reader(buildSample())
        assertEquals(1, r.rowCounts[0])   // Module
        assertEquals(1, r.rowCounts[1])   // TypeRef
        assertEquals(3, r.rowCounts[2])   // TypeDef
        assertEquals(1, r.rowCounts[4])   // Field
        assertEquals(1, r.rowCounts[6])   // MethodDef
        assertEquals(2, r.rowCounts[8])   // Param (return + arg)
        assertEquals(1, r.rowCounts[32])  // Assembly
        assertEquals(1, r.rowCounts[35])  // AssemblyRef
        assertEquals(1, r.rowCounts[41])  // NestedClass

        val w = ss(r)
        val tdr = r.codedIx(r.rowCounts[1], r.rowCounts[2], 0)
        // typedef #2 "Widget": flags, name, namespace, extends = (typeref1 << 2) | 1
        assertEquals(0x00100001, r.rowU32(2, 2, 0))
        assertEquals("Widget", r.s(r.rowRef(2, 2, 4, w)))
        assertEquals("Demo", r.s(r.rowRef(2, 2, 4 + w, w)))
        assertEquals(5, r.rowRef(2, 2, 4 + 2 * w, tdr))
        assertEquals(1, r.rowRef(2, 2, 4 + 2 * w + tdr, r.rowIx(r.rowCounts[4])))
        assertEquals(1, r.rowRef(2, 2, 4 + 2 * w + tdr + r.rowIx(r.rowCounts[4]), r.rowIx(r.rowCounts[6])))

        // typedef #3 "Inner" (nested, no members): empty ranges point one past the last row
        assertEquals("Inner", r.s(r.rowRef(2, 3, 4, w)))
        assertEquals(2, r.rowRef(2, 3, 4 + 2 * w + tdr, r.rowIx(r.rowCounts[4])))
        assertEquals(2, r.rowRef(2, 3, 4 + 2 * w + tdr + r.rowIx(r.rowCounts[4]), r.rowIx(r.rowCounts[6])))

        // nested class row: NestedClass = 3, Enclosing = 2
        val nix = r.rowIx(r.rowCounts[2])
        assertEquals(3, r.rowRef(41, 1, 0, nix))
        assertEquals(2, r.rowRef(41, 1, nix, nix))

        // typeref: ResolutionScope = (assemblyRef1 << 2) | 2
        val rs = r.codedIx(r.rowCounts[0], 0, r.rowCounts[35], r.rowCounts[1])
        assertEquals(6, r.rowRef(1, 1, 0, rs))
        assertEquals("Base", r.s(r.rowRef(1, 1, rs, w)))
        assertEquals("Other", r.s(r.rowRef(1, 1, rs + w, w)))
    }

    @Test
    fun fieldMethodAndParamRowsCarrySignatureBytes() {
        val r = Reader(buildSample())
        val w = ss(r)
        val bsz = bs(r)

        // field #1: flags 0x06, name, sig = FIELD string
        assertEquals(0x06, r.rowU16(4, 1, 0))
        assertEquals("name", r.s(r.rowRef(4, 1, 2, w)))
        assertArrayEquals(byteArrayOf(0x06, 0x0E), r.blob(r.rowRef(4, 1, 2 + w, bsz)))

        // method #1: rva, implFlags, flags, name, sig = instance void(string), paramList = 1
        val rva = r.rowU32(6, 1, 0)
        assertTrue("rva=$rva", rva >= 0x2048)
        assertEquals(0, r.rowU16(6, 1, 4))
        assertEquals(0x0016, r.rowU16(6, 1, 6))
        assertEquals("Run", r.s(r.rowRef(6, 1, 8, w)))
        assertArrayEquals(byteArrayOf(0x20, 0x01, 0x01, 0x0E), r.blob(r.rowRef(6, 1, 8 + w, bsz)))
        assertEquals(1, r.rowRef(6, 1, 8 + w + bsz, r.rowIx(r.rowCounts[8])))

        // method body: tiny header (code size 1) + ret, padded to 4
        val bodyOff = r.rva2off(rva)
        assertArrayEquals(byteArrayOf(0x06, 0x2A, 0x00, 0x00), r.d.copyOfRange(bodyOff, bodyOff + 4))

        // params: (seq 0 = return, no name), (seq 1 = "arg")
        assertEquals(0, r.rowU16(8, 1, 2))
        assertEquals("", r.s(r.rowRef(8, 1, 4, w)))
        assertEquals(1, r.rowU16(8, 2, 2))
        assertEquals("arg", r.s(r.rowRef(8, 2, 4, w)))
    }

    @Test
    fun assemblyRowsCarryNameAndVersion() {
        val r = Reader(buildSample())
        val w = ss(r)
        val bsz = bs(r)
        // assembly: hashAlg, version 1.2.3.4, flags, publicKey, name, culture
        assertEquals(0x8004, r.rowU32(32, 1, 0))
        assertEquals(1, r.rowU16(32, 1, 4))
        assertEquals(2, r.rowU16(32, 1, 6))
        assertEquals(3, r.rowU16(32, 1, 8))
        assertEquals(4, r.rowU16(32, 1, 10))
        assertEquals("Test", r.s(r.rowRef(32, 1, 16 + w, w)))
        // assemblyRef: version 4.0.0.0, name "Other", culture ""
        assertEquals(4, r.rowU16(35, 1, 0))
        assertEquals(0, r.rowU16(35, 1, 2))
        assertEquals("Other", r.s(r.rowRef(35, 1, 12 + bsz, w)))
        assertEquals(0, r.rowRef(35, 1, 12 + bsz + w, w))
    }

    @Test
    fun phaseTwoTablesDecode() {
        val r = Reader(buildSample())
        val w = ss(r)
        val bsz = bs(r)
        assertEquals(1, r.rowCounts[9])   // InterfaceImpl
        assertEquals(1, r.rowCounts[10])  // MemberRef
        assertEquals(1, r.rowCounts[11])  // Constant
        assertEquals(1, r.rowCounts[12])  // CustomAttribute
        assertEquals(1, r.rowCounts[21])  // PropertyMap
        assertEquals(1, r.rowCounts[23])  // Property
        assertEquals(1, r.rowCounts[24])  // MethodSemantics
        assertEquals(1, r.rowCounts[42])  // GenericParameter
        assertEquals(1, r.rowCounts[44])  // GenericParameterConstraint

        val nix = r.rowIx(r.rowCounts[2])
        val tdr = r.codedIx(r.rowCounts[1], r.rowCounts[2], 0)

        // InterfaceImpl: class = TypeDef2, interface = TypeRef1 (tag1)
        assertEquals(2, r.rowRef(9, 1, 0, nix))
        assertEquals(5, r.rowRef(9, 1, nix, tdr))

        // MemberRef: name, class = TypeRef1 (tag1,3-bit parent), sig
        val mrp = r.codedIxTag(3, r.rowCounts[2], r.rowCounts[1])
        assertEquals("Ctor", r.s(r.rowRef(10, 1, 0, w)))
        assertEquals(9, r.rowRef(10, 1, w, mrp))
        assertArrayEquals(byteArrayOf(0x20, 0x00, 0x01), r.blob(r.rowRef(10, 1, w + mrp, bsz)))

        // Constant: type I4 + pad, parent = Field1 (tag0), value42
        val hc = r.codedIx(r.rowCounts[4], r.rowCounts[8], r.rowCounts[23])
        assertEquals(0x08, r.rowU16(11, 1, 0)) // type byte + pad byte
        assertEquals(4, r.rowRef(11, 1, 2, hc))
        assertArrayEquals(byteArrayOf(42, 0, 0, 0), r.blob(r.rowRef(11, 1, 2 + hc, bsz)))

        // CustomAttribute: parent = TypeDef2 (tag3,5-bit), type = MethodDef1 (tag2,3-bit)
        val hca = r.codedIxTag(
            5, r.rowCounts[6], r.rowCounts[4], r.rowCounts[1], r.rowCounts[2], r.rowCounts[8],
            r.rowCounts[10], r.rowCounts[23], r.rowCounts[32], r.rowCounts[35], 1,
        )
        val cat = r.codedIxTag(3, r.rowCounts[6], r.rowCounts[10])
        assertEquals((2 shl 5) or 3, r.rowRef(12, 1, 0, hca))
        assertEquals((1 shl 3) or 2, r.rowRef(12, 1, hca, cat))
        assertArrayEquals(byteArrayOf(0x01, 0x00, 0x00, 0x00), r.blob(r.rowRef(12, 1, hca + cat, bsz)))

        // PropertyMap: parent TypeDef2 -> Property1; Property rows
        val pix = r.rowIx(r.rowCounts[23])
        assertEquals(2, r.rowRef(21, 1, 0, nix))
        assertEquals(1, r.rowRef(21, 1, nix, pix))
        assertEquals(0x06, r.rowU16(23, 1, 0))
        assertEquals("Value", r.s(r.rowRef(23, 1, 2, w)))
        assertArrayEquals(byteArrayOf(0x20, 0x00, 0x08), r.blob(r.rowRef(23, 1, 2 + w, bsz)))

        // MethodSemantics: getter on MethodDef1 -> Property1 (tag1)
        val mix = r.rowIx(r.rowCounts[6])
        val hs = r.codedIx(r.rowCounts[6], r.rowCounts[23], 0)
        assertEquals(1, r.rowU16(24, 1, 0))
        assertEquals(1, r.rowRef(24, 1, 2, mix))
        assertEquals(5, r.rowRef(24, 1, 2 + mix, hs))

        // GenericParameter: number0 flags0 owner TypeDef2 (tag0) name T
        val tom = r.codedIxTag(1, r.rowCounts[2], r.rowCounts[6])
        assertEquals(0, r.rowU16(42, 1, 0))
        assertEquals(0, r.rowU16(42, 1, 2))
        assertEquals(4, r.rowRef(42, 1, 4, tom))
        assertEquals("T", r.s(r.rowRef(42, 1, 4 + tom, w)))

        // GenericParameterConstraint: gp1 -> TypeRef1 (tag1)
        val gpix = r.rowIx(r.rowCounts[42])
        assertEquals(1, r.rowRef(44, 1, 0, gpix))
        assertEquals(5, r.rowRef(44, 1, gpix, tdr))
    }

    @Test
    fun compressedIntFollowsEcmaEncoding() {
        assertArrayEquals(byteArrayOf(0x00), compressedInt(0))
        assertArrayEquals(byteArrayOf(0x7F), compressedInt(0x7F))
        assertArrayEquals(byteArrayOf(0x80.toByte(), 0x80.toByte()), compressedInt(0x80))
        assertArrayEquals(byteArrayOf(0xBF.toByte(), 0xFF.toByte()), compressedInt(0x3FFF))
        assertArrayEquals(
            byteArrayOf(0xC0.toByte(), 0x00, 0x40, 0x00),
            compressedInt(0x4000),
        )
    }
}
