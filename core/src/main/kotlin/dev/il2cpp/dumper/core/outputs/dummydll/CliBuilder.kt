package dev.il2cpp.dumper.core.outputs.dummydll

/**
 * Minimal ECMA-335 assembly writer — enough to emit .dll files that dnSpy / ILSpy
 * open without complaint: a PE32 container with a #~ metadata root holding the
 * Module, TypeRef, TypeDef, Field, MethodDef, Param, Assembly, AssemblyRef and
 * NestedClass tables plus #Strings / #Blob / #GUID / #US heaps.
 *
 * Row layouts were verified byte-for-byte against the reference file
 * dotnet-engine/Libraries/Il2CppDummyDll.dll (Cecil-written, opens in dnSpy).
 * All heap references are written as 4 bytes (HeapSizes = 0x07); index and coded
 * index widths are resolved from the final row counts at [finish] time.
 */

internal fun compressedInt(value: Int): ByteArray = when {
    value < 0x80 -> byteArrayOf(value.toByte())
    value < 0x4000 -> byteArrayOf(((value shr 8) or 0x80).toByte(), (value and 0xFF).toByte())
    else -> byteArrayOf(
        (((value shr 24) and 0x1F) or 0xC0).toByte(),
        (value shr 16).toByte(),
        (value shr 8).toByte(),
        value.toByte(),
    )
}

internal class ByteBuf {
    private var data = ByteArray(1024)
    var size = 0
        private set

    private fun ensure(extra: Int) {
        if (size + extra <= data.size) return
        var cap = data.size
        while (cap < size + extra) cap *= 2
        data = data.copyOf(cap)
    }

    fun u8(v: Int) {
        ensure(1); data[size++] = v.toByte()
    }

    fun u16(v: Int) {
        ensure(2)
        data[size++] = v.toByte()
        data[size++] = (v shr 8).toByte()
    }

    fun u32(v: Int) {
        ensure(4)
        data[size++] = v.toByte()
        data[size++] = (v shr 8).toByte()
        data[size++] = (v shr 16).toByte()
        data[size++] = (v shr 24).toByte()
    }

    fun u64(v: Long) {
        u32((v and 0xFFFFFFFFL).toInt())
        u32((v ushr 32).toInt())
    }

    fun raw(b: ByteArray) {
        ensure(b.size)
        System.arraycopy(b, 0, data, size, b.size)
        size += b.size
    }

    fun zeros(n: Int) {
        ensure(n)
        java.util.Arrays.fill(data, size, size + n, 0)
        size += n
    }

    fun ascii(s: String) = raw(s.toByteArray(Charsets.US_ASCII))

    fun align(n: Int) {
        while (size % n != 0) u8(0)
    }

    fun toByteArray(): ByteArray = data.copyOf(size)
}

internal class StringHeap {
    private val buf = ByteBuf().apply { u8(0) }
    private val offsets = HashMap<String, Int>()

    fun add(value: String): Int {
        if (value.isEmpty()) return 0
        return offsets.getOrPut(value) {
            val at = buf.size
            buf.raw(value.toByteArray(Charsets.UTF_8))
            buf.u8(0)
            at
        }
    }

    fun toByteArray(): ByteArray = buf.toByteArray()
}

internal class BlobHeap {
    private val buf = ByteBuf().apply { u8(0) }
    private val offsets = HashMap<List<Byte>, Int>()

    fun add(value: ByteArray): Int {
        if (value.isEmpty()) return 0
        return offsets.getOrPut(value.toList()) {
            val at = buf.size
            buf.raw(compressedInt(value.size))
            buf.raw(value)
            at
        }
    }

    fun toByteArray(): ByteArray = buf.toByteArray()
}

internal class GuidHeap {
    private val buf = ByteBuf()

    /** Adds a 16-byte GUID, returning its 1-based heap index. */
    fun add(guid: ByteArray): Int {
        require(guid.size == 16)
        val index = buf.size / 16 + 1
        buf.raw(guid)
        return index
    }

    fun toByteArray(): ByteArray = buf.toByteArray()
}

internal class TypeDefRow(
    val flags: Int,
    val nameIndex: Int,
    val namespaceIndex: Int,
) {
    var extends = 0
    var fieldList = -1
    var methodList = -1
}

internal class MethodDefRow(
    var rva: Int,
    val implFlags: Int,
    val flags: Int,
    val nameIndex: Int,
    val signatureIndex: Int,
    val body: ByteArray,
) {
    var paramList = -1
}

internal class CliBuilder {
    val strings = StringHeap()
    val blob = BlobHeap()
    val guid = GuidHeap()

    private class ModuleRow(val nameIndex: Int, val mvidIndex: Int)
    private class TypeRefRow(val scope: Int, val nameIndex: Int, val namespaceIndex: Int)
    private class FieldRow(val flags: Int, val nameIndex: Int, val signatureIndex: Int)
    private class ParamRow(val flags: Int, val sequence: Int, val nameIndex: Int)
    private class AssemblyRow(
        val hashAlg: Int, val major: Int, val minor: Int, val build: Int, val revision: Int,
        val flags: Int, val nameIndex: Int, val cultureIndex: Int,
    )
    private class AssemblyRefRow(
        val major: Int, val minor: Int, val build: Int, val revision: Int,
        val flags: Int, val tokenIndex: Int, val nameIndex: Int, val cultureIndex: Int,
    )

    private var moduleRow: ModuleRow? = null
    private val typeRefRows = ArrayList<TypeRefRow>()
    private val typeDefRows = ArrayList<TypeDefRow>()
    private val fieldRows = ArrayList<FieldRow>()
    private val methodRows = ArrayList<MethodDefRow>()
    private val paramRows = ArrayList<ParamRow>()
    private val nestedRows = ArrayList<Pair<Int, Int>>()
    private val assemblyRows = ArrayList<AssemblyRow>()
    private val assemblyRefRows = ArrayList<AssemblyRefRow>()

    fun module(name: String): Int {
        moduleRow = ModuleRow(strings.add(name), guid.add(ByteArray(16) { (it + 1).toByte() }))
        return 1
    }

    /** [scope] is an already-encoded ResolutionScope coded index. */
    fun typeRef(scope: Int, name: String, namespace: String): Int {
        typeRefRows.add(TypeRefRow(scope, strings.add(name), strings.add(namespace)))
        return typeRefRows.size
    }

    fun typeDef(flags: Int, name: String, namespace: String): TypeDefRow {
        val row = TypeDefRow(flags, strings.add(name), strings.add(namespace))
        typeDefRows.add(row)
        return row
    }

    fun fieldCount(): Int = fieldRows.size
    fun methodCount(): Int = methodRows.size
    fun paramCount(): Int = paramRows.size

    fun field(flags: Int, name: String, signature: ByteArray): Int {
        fieldRows.add(FieldRow(flags, strings.add(name), blob.add(signature)))
        return fieldRows.size
    }

    fun method(implFlags: Int, flags: Int, name: String, signature: ByteArray, body: ByteArray): MethodDefRow {
        val row = MethodDefRow(0, implFlags, flags, strings.add(name), blob.add(signature), body)
        methodRows.add(row)
        return row
    }

    fun param(flags: Int, sequence: Int, name: String): Int {
        paramRows.add(ParamRow(flags, sequence, strings.add(name)))
        return paramRows.size
    }

    fun nestedClass(nested: Int, enclosing: Int) {
        nestedRows.add(nested to enclosing)
    }

    fun assembly(
        hashAlg: Int, major: Int, minor: Int, build: Int, revision: Int,
        flags: Int, name: String, culture: String,
    ): Int {
        assemblyRows.add(
            AssemblyRow(hashAlg, major, minor, build, revision, flags, strings.add(name), strings.add(culture)),
        )
        return assemblyRows.size
    }

    fun assemblyRef(
        major: Int, minor: Int, build: Int, revision: Int,
        token: ByteArray, name: String, culture: String,
    ): Int {
        assemblyRefRows.add(
            AssemblyRefRow(major, minor, build, revision, 0, blob.add(token), strings.add(name), strings.add(culture)),
        )
        return assemblyRefRows.size
    }

    // ---------------------------------------------------------------- finish

    /** Builds the complete .dll file image. [moduleName] is used when [module] was never called. */
    fun finish(moduleName: String): ByteArray {
        if (moduleRow == null) module(moduleName)

        // List columns of typedefs / methods that never received a member point
        // one past their (empty) range — i.e. at the next row, or one past the table.
        for (row in typeDefRows) {
            if (row.fieldList < 0) row.fieldList = fieldRows.size + 1
            if (row.methodList < 0) row.methodList = methodRows.size + 1
        }
        for (row in methodRows) {
            if (row.paramList < 0) row.paramList = paramRows.size + 1
        }

        val heapSizes = 0x07 // every heap reference is 4 bytes wide
        fun rowIx(count: Int): Int = if (count > 0xFFFF) 4 else 2
        fun codedIx(vararg counts: Int): Int =
            if (counts.maxOrNull()!! >= (1 shl 14)) 4 else 2

        val typeDefIx = rowIx(typeDefRows.size)
        val fieldIx = rowIx(fieldRows.size)
        val methodIx = rowIx(methodRows.size)
        val paramIx = rowIx(paramRows.size)
        val typeDefOrRefIx = codedIx(typeDefRows.size, typeRefRows.size, 0)
        val resolutionScopeIx = codedIx(1, 0, assemblyRefRows.size, typeRefRows.size)

        // Table sizes (bytes per row).
        fun tableSize(id: Int): Int = when (id) {
            0 -> 2 + 4 + 4 + 4 + 4                       // Module
            1 -> resolutionScopeIx + 4 + 4               // TypeRef
            2 -> 4 + 4 + 4 + typeDefOrRefIx + fieldIx + methodIx   // TypeDef
            4 -> 2 + 4 + 4                               // Field
            6 -> 4 + 2 + 2 + 4 + 4 + paramIx             // MethodDef
            8 -> 2 + 2 + 4                               // Param
            32 -> 4 + 8 + 4 + 4 + 4 + 4                  // Assembly
            35 -> 8 + 4 + 4 + 4 + 4 + 4                  // AssemblyRef
            41 -> typeDefIx + typeDefIx                  // NestedClass
            else -> error("unsupported table $id")
        }
        val tableIds = intArrayOf(0, 1, 2, 4, 6, 8, 32, 35, 41)
        val rowCounts = intArrayOf(
            1, typeRefRows.size, typeDefRows.size, fieldRows.size, methodRows.size,
            paramRows.size, assemblyRows.size, assemblyRefRows.size, nestedRows.size,
        )
        // Module / Assembly rows are always present; skip the rest when empty.
        val presentIds = tableIds.filterIndexed { i, _ -> rowCounts[i] > 0 }
        val presentCounts = rowCounts.filter { it > 0 }

        var tablesSize = 24 + 4 * presentIds.size // fixed header + row counts
        for (i in presentIds.indices) tablesSize += tableSize(presentIds[i]) * presentCounts[i]
        val tablesPad = (4 - tablesSize % 4) % 4
        tablesSize += tablesPad

        fun pad4(bytes: ByteArray): ByteArray =
            if (bytes.size % 4 == 0) bytes else bytes + ByteArray(4 - bytes.size % 4)

        val stringsBytes = pad4(strings.toByteArray())
        val blobBytes = pad4(blob.toByteArray())
        val guidBytes = pad4(guid.toByteArray())
        val usBytes = ByteArray(4) // #US: single zero byte + padding

        val streamHeaderLen = 32 + (8 + 4) + (8 + 12) + (8 + 4) + (8 + 8) + (8 + 8)
        val tablesOffset = streamHeaderLen
        val stringsOffset = tablesOffset + tablesSize
        val usOffset = stringsOffset + stringsBytes.size
        val guidOffset = usOffset + usBytes.size
        val blobOffset = guidOffset + guidBytes.size
        val metadataSize = blobOffset + blobBytes.size

        // Method bodies sit after the CLI header + metadata inside .text; their
        // RVAs only depend on sizes, which are already known here.
        var bodyBytes = 0
        for (row in methodRows) {
            row.rva = 0x2000 + 0x48 + metadataSize + bodyBytes
            bodyBytes += (row.body.size + 3) and 3.inv()
        }

        // ---- metadata root + streams + tables ----
        val md = ByteBuf()
        md.ascii("BSJB")
        md.u16(1); md.u16(1); md.u32(0)
        md.u32(12); md.ascii("v4.0.30319\u0000\u0000")
        md.u16(1); md.u16(5)
        fun stream(offset: Int, size: Int, name: String) {
            md.u32(offset); md.u32(size); md.ascii(name); md.u8(0); md.align(4)
        }
        stream(tablesOffset, tablesSize, "#~")
        stream(stringsOffset, stringsBytes.size, "#Strings")
        stream(usOffset, usBytes.size, "#US")
        stream(guidOffset, guidBytes.size, "#GUID")
        stream(blobOffset, blobBytes.size, "#Blob")

        md.u32(0)            // reserved
        md.u8(2); md.u8(0)   // major, minor
        md.u8(heapSizes)
        md.u8(1)             // reserved
        var valid = 0L
        for (id in presentIds) valid = valid or (1L shl id)
        md.u64(valid)
        md.u64(0)            // sorted mask
        for (count in presentCounts) md.u32(count)

        for (id in presentIds) {
            when (id) {
                0 -> {
                    val m = moduleRow!!
                    md.u16(0); md.u32(m.nameIndex); md.u32(m.mvidIndex); md.u32(0); md.u32(0)
                }
                1 -> for (r in typeRefRows) {
                    if (resolutionScopeIx == 4) md.u32(r.scope) else md.u16(r.scope)
                    md.u32(r.nameIndex); md.u32(r.namespaceIndex)
                }
                2 -> for (r in typeDefRows) {
                    md.u32(r.flags); md.u32(r.nameIndex); md.u32(r.namespaceIndex)
                    if (typeDefOrRefIx == 4) md.u32(r.extends) else md.u16(r.extends)
                    if (fieldIx == 4) md.u32(r.fieldList) else md.u16(r.fieldList)
                    if (methodIx == 4) md.u32(r.methodList) else md.u16(r.methodList)
                }
                4 -> for (r in fieldRows) {
                    md.u16(r.flags); md.u32(r.nameIndex); md.u32(r.signatureIndex)
                }
                6 -> for (r in methodRows) {
                    md.u32(r.rva); md.u16(r.implFlags); md.u16(r.flags)
                    md.u32(r.nameIndex); md.u32(r.signatureIndex)
                    if (paramIx == 4) md.u32(r.paramList) else md.u16(r.paramList)
                }
                8 -> for (r in paramRows) {
                    md.u16(r.flags); md.u16(r.sequence); md.u32(r.nameIndex)
                }
                32 -> for (r in assemblyRows) {
                    md.u32(r.hashAlg)
                    md.u16(r.major); md.u16(r.minor); md.u16(r.build); md.u16(r.revision)
                    md.u32(r.flags); md.u32(0); md.u32(r.nameIndex); md.u32(r.cultureIndex)
                }
                35 -> for (r in assemblyRefRows) {
                    md.u16(r.major); md.u16(r.minor); md.u16(r.build); md.u16(r.revision)
                    md.u32(r.flags); md.u32(r.tokenIndex)
                    md.u32(r.nameIndex); md.u32(r.cultureIndex); md.u32(0)
                }
                41 -> for ((nested, enclosing) in nestedRows) {
                    if (typeDefIx == 4) { md.u32(nested); md.u32(enclosing) }
                    else { md.u16(nested); md.u16(enclosing) }
                }
            }
        }
        md.zeros(tablesPad)
        md.raw(stringsBytes); md.raw(usBytes); md.raw(guidBytes); md.raw(blobBytes)
        check(md.size == metadataSize) { "metadata size mismatch: ${md.size} != $metadataSize" }
        val metadata = md.toByteArray()

        // ---- .text: CLI header + metadata + method bodies ----
        val text = ByteBuf()
        text.u32(0x48)                    // CLI header size
        text.u16(2); text.u16(5)          // runtime version
        text.u32(0x2000 + 0x48)           // metadata RVA
        text.u32(metadata.size)
        text.u32(1)                       // flags: ILONLY
        text.u32(0)                       // entry point token
        repeat(6) { text.u32(0); text.u32(0) } // resources … native header
        text.raw(metadata)
        for (row in methodRows) {
            text.raw(row.body)
            text.align(4)
        }
        val textBytes = text.toByteArray()

        // ---- PE32 container ----
        val sizeOfRaw = (textBytes.size + 0x1FF) and 0x1FE.inv()
        val sizeOfImage = (0x2000 + textBytes.size + 0x1FFF) and 0x1FFF.inv()
        val pe = ByteBuf()
        pe.ascii("MZ")
        pe.zeros(0x3A)
        pe.u32(0x80)                      // e_lfanew
        pe.zeros(0x80 - pe.size)
        pe.ascii("PE\u0000\u0000")
        pe.u16(0x14C)                     // machine: i386
        pe.u16(1)                         // sections
        pe.u32(0); pe.u32(0); pe.u32(0)   // timestamp, symbol table
        pe.u16(0xE0)                      // optional header size
        pe.u16(0x2102)                    // executable | 32-bit | dll
        // optional header (PE32)
        pe.u16(0x10B)
        pe.u8(0); pe.u8(0)                // linker version
        pe.u32(sizeOfRaw)                 // size of code
        pe.u32(sizeOfRaw)                 // size of initialized data
        pe.u32(0)                         // size of uninitialized data
        pe.u32(0)                         // address of entry point (IL-only)
        pe.u32(0x2000)                    // base of code
        pe.u32(0x2000)                    // base of data
        pe.u32(0x10000000)                // image base (DLL default)
        pe.u32(0x2000)                    // section alignment
        pe.u32(0x200)                     // file alignment
        pe.u16(4); pe.u16(0)              // OS version
        pe.u16(0); pe.u16(0)              // image version
        pe.u16(4); pe.u16(0)              // subsystem version
        pe.u32(0)                         // win32 version
        pe.u32(sizeOfImage)
        pe.u32(0x200)                     // size of headers
        pe.u32(0)                         // checksum
        pe.u16(3)                         // subsystem: console
        pe.u16(0)                         // dll characteristics
        pe.u32(0x100000); pe.u32(0x1000)  // stack reserve / commit
        pe.u32(0x100000); pe.u32(0x1000)  // heap reserve / commit
        pe.u32(0); pe.u32(16)             // loader flags, data directories
        repeat(14) { pe.u32(0); pe.u32(0) }
        pe.u32(0x2000); pe.u32(0x48)        // CLI header directory [14]
        pe.u32(0); pe.u32(0)
        // section header: .text
        pe.ascii(".text\u0000\u0000\u0000")
        pe.u32(textBytes.size)            // virtual size
        pe.u32(0x2000)                    // virtual address
        pe.u32(sizeOfRaw)
        pe.u32(0x200)                     // raw pointer
        pe.u32(0); pe.u32(0)               // pointer to relocations, pointer to line numbers
        pe.u16(0); pe.u16(0)               // number of relocations, number of line numbers
        pe.u32(0x60000020)                // code | execute | read
        pe.align(0x200)
        pe.raw(textBytes)
        pe.zeros(sizeOfRaw - textBytes.size)
        return pe.toByteArray()
    }
}
