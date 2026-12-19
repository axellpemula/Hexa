package dev.il2cpp.dumper.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A minimal but genuinely parseable metadata v29 image: header + one image definition +
 * string heap. Lets doctor/carver tests run in CI without a real game sample.
 */
object SyntheticMetadata {
    const val IMAGE_NAME = "Assembly-CSharp.dll"

    fun build(): ByteArray {
        val headerSize = 256
        val imagesOffset = headerSize
        val imagesSize = 40
        val stringOffset = imagesOffset + imagesSize
        val heap = byteArrayOf(0) + IMAGE_NAME.toByteArray(Charsets.UTF_8) + byteArrayOf(0)
        val stringSize = heap.size
        val size = stringOffset + stringSize

        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0xFAB11BAF.toInt()) // magic
        b.putInt(29)                // version

        fun pair(off: Int, len: Int) { b.putInt(off); b.putInt(len) }
        fun empty() = pair(0, 0)

        // Pair order must mirror Il2CppGlobalMetadataHeader.read for v29 (256 bytes total).
        empty()                 // stringLiteral
        empty()                 // stringLiteralData
        pair(stringOffset, stringSize) // string
        empty(); empty(); empty()      // events, properties, methods
        empty(); empty(); empty()      // parameter/field default values, default value data
        empty()                 // fieldMarshaledSizes
        empty(); empty()        // parameters, fields
        empty(); empty(); empty() // genericParameters, constraints, containers
        empty(); empty()        // nestedTypes, interfaces
        empty(); empty(); empty() // vtableMethods, interfaceOffsets, typeDefinitions
        pair(imagesOffset, imagesSize) // images
        empty()                 // assemblies
        empty()                 // fieldRefs (v>=19)
        empty()                 // referencedAssemblies (v>=20)
        empty(); empty()        // attributeData, attributeDataRange (v>=29)
        empty(); empty()        // unresolvedVirtualCall types/ranges (v>=22)
        empty()                 // windowsRuntimeTypeNames (v>=23)
        empty()                 // windowsRuntimeStrings (v>=27)
        empty()                 // exportedTypeDefinitions (v>=24)
        check(b.position() == headerSize) { "header wrote ${b.position()} bytes, want $headerSize" }

        // One image definition (40 bytes for v29).
        b.putInt(1) // nameIndex -> heap[1] = IMAGE_NAME
        b.putInt(0) // assemblyIndex
        b.putInt(0) // typeStart
        b.putInt(0) // typeCount
        b.putInt(0) // exportedTypeStart
        b.putInt(0) // exportedTypeCount
        b.putInt(0) // entryPointIndex
        b.putInt(0) // token
        b.putInt(0) // customAttributeStart
        b.putInt(0) // customAttributeCount
        check(b.position() == stringOffset)

        b.put(heap)
        check(b.position() == size)
        return b.array()
    }

    /**
     * A minimal but genuinely parseable metadata v39 (Unity 6) image: triple
     * (offset,size,count) header, variable-width indexes derived from the section
     * counts, a shared enum slot (parent/elementTypeIndex merged) and a sentinel
     * string-literal list.
     *
     * Defaults derive to defWidth=1 (2 typeDefs), typeWidth=2 (parameter/field
     * sections are empty), gcWidth=1 - exercising1-byte indexes end to end.
     * Pass [typeDefCount] >255 to exercise the2-byte TypeDefinitionIndex path.
     */
    fun buildV39(typeDefCount: Int = 2): ByteArray {
        require(typeDefCount >= 2) { "need at least the two named typeDefs" }
        val headerSize = 380 //8 +31 pairs *12
        val defW = if (typeDefCount <= 0xFF) 1 else 2
        val typeDefSize = 75 //68 +3*typeWidth(2) +gcWidth(1)
        val imagesOffset = headerSize
        val imagesSize = 32 + 2 * defW
        val typeDefsOffset = imagesOffset + imagesSize
        val typeDefsSize = typeDefCount * typeDefSize
        val stringLitOffset = typeDefsOffset + typeDefsSize
        val stringLitSize = 2 * 4 // one literal + the end sentinel
        val stringLitDataOffset = stringLitOffset + stringLitSize
        val stringLitData = "hello".toByteArray(Charsets.UTF_8)
        val stringOffset = stringLitDataOffset + stringLitData.size
        // offsets: [0]=NUL, "Assembly-CSharp.dll"@1, "MyEnum"@21, "Enum"@28, "System"@33
        val heap = byteArrayOf(0) +
            "Assembly-CSharp.dll".toByteArray() + byteArrayOf(0) +
            "MyEnum".toByteArray() + byteArrayOf(0) +
            "Enum".toByteArray() + byteArrayOf(0) +
            "System".toByteArray() + byteArrayOf(0)
        val stringSize = heap.size
        val size = stringOffset + stringSize

        val b = ByteBuffer.allocate(size).order(ByteOrder.LITTLE_ENDIAN)
        b.putInt(0xFAB11BAF.toInt()) // magic
        b.putInt(39)                // version

        fun triple(off: Int, len: Int, count: Int) { b.putInt(off); b.putInt(len); b.putInt(count) }
        fun empty() = triple(0, 0, 0)

        //31 triples; order must mirror Il2CppGlobalMetadataHeader.read for v39.
        triple(stringLitOffset, stringLitSize, 2)              // stringLiteral (incl. sentinel)
        triple(stringLitDataOffset, stringLitData.size, 1)     // stringLiteralData
        triple(stringOffset, stringSize, 4)                    // string
        empty(); empty(); empty()                              // events, properties, methods
        empty(); empty(); empty()                              // parameter/field default values, default value data
        empty()                                                // fieldMarshaledSizes
        empty(); empty()                                       // parameters, fields
        empty(); empty(); empty()                              // genericParameters, constraints, containers
        empty(); empty()                                       // nestedTypes, interfaces
        empty(); empty()                                       // vtableMethods, interfaceOffsets
        triple(typeDefsOffset, typeDefsSize, typeDefCount)                // typeDefinitions
        triple(imagesOffset, imagesSize, 1)                    // images
        empty()                                                // assemblies
        empty()                                                // fieldRefs
        empty()                                                // referencedAssemblies
        empty(); empty()                                       // attributeData, attributeDataRange
        empty(); empty()                                       // unresolvedVirtualCall types/ranges
        empty()                                                // windowsRuntimeTypeNames
        empty()                                                // windowsRuntimeStrings
        empty()                                                // exportedTypeDefinitions
        check(b.position() == headerSize) { "header wrote ${b.position()} bytes, want $headerSize" }

        // One image definition: typeStart/exportedTypeStart are TypeDefinitionIndex
        // at the derived width (1 or2 bytes); typeCount stays uint32.
        b.putInt(1)      // nameIndex -> heap[1] = IMAGE_NAME
        b.putInt(0)      // assemblyIndex
        if (defW == 1) b.put(0.toByte()) else b.putShort(0)   // typeStart -> typeDefs[0]
        b.putInt(typeDefCount) // typeCount -> type definitions below
        if (defW == 1) b.put(0.toByte()) else b.putShort(0)   // exportedTypeStart
        b.putInt(0)      // exportedTypeCount
        b.putInt(0)      // entryPointIndex
        b.putInt(0)      // token
        b.putInt(0)      // customAttributeStart
        b.putInt(0)      // customAttributeCount
        check(b.position() == typeDefsOffset)

        fun typeDef(nameIndex: Int, namespaceIndex: Int, byval: Int, declaring: Int, parent: Int, bitfield: Int, token: Int) {
            b.putInt(nameIndex)
            b.putInt(namespaceIndex)
            b.putShort(byval.toShort())
            b.putShort(declaring.toShort())
            b.putShort(parent.toShort())
            b.put(0xFF.toByte()) // genericContainerIndex (width1):0xFF = no value
            b.putInt(0)                  // flags
            b.putInt(0); b.putInt(0); b.putInt(0); b.putInt(0) // field/method/event/property start
            b.putInt(0); b.putInt(0); b.putInt(0); b.putInt(0) // nested/interfaces/vtable/interfaceOffsets start
            repeat(8) { b.putShort(0) }  // counts
            b.putInt(bitfield)
            b.putInt(token)
        }
        // MyEnum: enum (bitfield bits valuetype|enumtype), shared slot carries the underlying type (5).
        typeDef(nameIndex = 21, namespaceIndex = 0, byval = 0, declaring = 0xFFFF, parent = 5, bitfield = 3, token = 0x02000001)
        // System.Enum itself: byvalTypeIndex7, not an enum.
        typeDef(nameIndex = 28, namespaceIndex = 33, byval = 7, declaring = 0xFFFF, parent = 0xFFFF, bitfield = 0, token = 0x02000002)
        repeat(typeDefCount - 2) { i ->
            typeDef(nameIndex = 1, namespaceIndex = 0, byval = 0, declaring = 0xFFFF, parent = 0xFFFF, bitfield = 0, token = 0x02000003 + i)
        }
        check(b.position() == stringLitOffset)

        // String literals: sentinel-terminated offset list (v39 dropped the length field).
        b.putInt(0) // dataIndex of "hello"
        b.putInt(5) // sentinel: end of "hello"
        b.put(stringLitData)
        b.put(heap)
        check(b.position() == size)
        return b.array()
    }
}
