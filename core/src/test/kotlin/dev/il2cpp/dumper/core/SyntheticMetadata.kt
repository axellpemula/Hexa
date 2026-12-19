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
}
