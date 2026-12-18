package dev.il2cpp.dumper.core.outputs.dummydll

import dev.il2cpp.dumper.core.il2cpp.Il2Cpp
import dev.il2cpp.dumper.core.il2cpp.Il2CppAssemblyNameDefinition
import dev.il2cpp.dumper.core.il2cpp.Il2CppImageDefinition
import dev.il2cpp.dumper.core.il2cpp.Il2CppType
import dev.il2cpp.dumper.core.il2cpp.Il2CppTypeDefinition
import dev.il2cpp.dumper.core.il2cpp.Metadata
import dev.il2cpp.dumper.core.utils.Il2CppExecutor
import java.io.File

/**
 * Phase 1 dummy assembly generator: writes one ECMA-335 .dll per il2cpp image
 * into `<output>/DummyDll/` so the dump's type hierarchy can be opened in
 * dnSpy / ILSpy.
 *
 * Scope of phase 1 (kept deliberately small):
 *  - TypeDef / Field / MethodDef / Param tables + NestedClass, Assembly, AssemblyRef.
 *  - Field & method signatures with real type tokens; method bodies are `ret`.
 *  - No interfaces, properties, custom attributes, constants or generic
 *    signatures: VAR/MVAR degrade to object, GENERICINST is stripped to its
 *    generic type definition, arrays keep their shape.
 */
internal class DummyDllGenerator(
    private val metadata: Metadata,
    private val il2Cpp: Il2Cpp,
    private val executor: Il2CppExecutor,
) {
    private val typeDefIndexByIdentity = HashMap<Il2CppTypeDefinition, Int>()
    private val imageOfTypeDef: IntArray

    init {
        metadata.typeDefs.forEachIndexed { index, typeDef -> typeDefIndexByIdentity[typeDef] = index }
        imageOfTypeDef = IntArray(metadata.typeDefs.size)
        metadata.imageDefs.forEachIndexed { imageIndex, image ->
            val start = image.typeStart
            val end = start + image.typeCount.toInt()
            for (i in start until end) {
                if (i in imageOfTypeDef.indices) imageOfTypeDef[i] = imageIndex
            }
        }
    }

    fun generate(outputDir: File, logger: (String) -> Unit) {
        val dir = File(outputDir, "DummyDll")
        if (dir.exists()) dir.deleteRecursively()
        dir.mkdirs()
        var written = 0
        for (image in metadata.imageDefs) {
            val imageName = metadata.getStringFromIndex(image.nameIndex)
            val bytes = buildAssembly(image, imageName) ?: continue
            File(dir, safeFileName(imageName)).writeBytes(bytes)
            written++
        }
        logger("DummyDll: $written assembly written to DummyDll/")
    }

    private fun safeFileName(name: String): String {
        val cleaned = name.map { c -> if (c in "\\/:*?\"<>|") '_' else c }.joinToString("")
        return if (cleaned.endsWith(".dll", ignoreCase = true)) cleaned else "$cleaned.dll"
    }

    private fun str(index: Long): String = metadata.getStringFromIndex(index)

    private fun versionOf(aname: Il2CppAssemblyNameDefinition?): IntArray = when {
        aname == null -> intArrayOf(0, 0, 0, 0)
        aname.build >= 0 -> intArrayOf(aname.major, aname.minor, aname.build, aname.revision)
        // Same fallback the PC Il2CppDumper uses for assemblies without a build number.
        else -> intArrayOf(3, 7, 1, 6)
    }

    // ------------------------------------------------------------------ per image

    private fun buildAssembly(image: Il2CppImageDefinition, imageName: String): ByteArray? {
        val typeStart = image.typeStart
        val typeEnd = typeStart + image.typeCount.toInt()
        if (typeStart < 0 || typeEnd > metadata.typeDefs.size || typeStart > typeEnd) return null

        val b = CliBuilder()
        val hasModuleType = (typeStart until typeEnd).any {
            metadata.typeDefs[it].nameIndex.let { index -> str(index) == "<Module>" }
        }
        val ridOffset = if (hasModuleType) 0 else 1
        val w = AssemblyWriter(b, typeStart, typeEnd, ridOffset)

        val asmDef = metadata.assemblyDefs.getOrNull(image.assemblyIndex)
        val aname = asmDef?.aname
        val ver = versionOf(aname)
        b.assembly(
            hashAlg = (aname?.hashAlg?.takeIf { it != 0L } ?: 0x8004L).toInt(),
            major = ver[0], minor = ver[1], build = ver[2], revision = ver[3],
            flags = aname?.flags?.toInt() ?: 0,
            name = aname?.let { str(it.nameIndex) } ?: imageName.removeSuffix(".dll"),
            culture = aname?.let { str(it.cultureIndex) } ?: "",
        )
        b.module(imageName)

        // Pass A: every TypeDef row first, so tokens are stable for everything else.
        // il2cpp metadata has no <Module> row; emit one so TypeDef is never empty.
        val rows = ArrayList<TypeDefRow>(typeEnd - typeStart + 1)
        if (!hasModuleType) rows.add(b.typeDef(0, "<Module>", ""))
        for (globalIndex in typeStart until typeEnd) {
            val typeDef = metadata.typeDefs[globalIndex]
            rows.add(
                b.typeDef(
                    flags = typeDef.flags.toInt(),
                    name = str(typeDef.nameIndex),
                    namespace = str(typeDef.namespaceIndex),
                ),
            )
        }

        // Pass A2: base types + nesting.
        for ((localIndex, globalIndex) in (typeStart until typeEnd).withIndex()) {
            val typeDef = metadata.typeDefs[globalIndex]
            val row = rows[localIndex + ridOffset]
            if (typeDef.parentIndex in il2Cpp.types.indices) {
                row.extends = w.typeDefOrRefToken(il2Cpp.types[typeDef.parentIndex]) ?: 0
            }
            if (typeDef.declaringTypeIndex in typeStart until typeEnd) {
                b.nestedClass(w.localRid(globalIndex), w.localRid(typeDef.declaringTypeIndex))
            }
        }

        // Pass B: fields and methods (signatures may reference any type, all handles exist).
        for ((localIndex, globalIndex) in (typeStart until typeEnd).withIndex()) {
            val typeDef = metadata.typeDefs[globalIndex]
            val row = rows[localIndex + ridOffset]

            if (typeDef.fieldCount > 0 && typeDef.fieldStart >= 0) {
                for (fieldIndex in typeDef.fieldStart until typeDef.fieldStart + typeDef.fieldCount) {
                    val fieldDef = metadata.fieldDefs.getOrNull(fieldIndex) ?: continue
                    if (fieldDef.typeIndex !in il2Cpp.types.indices) continue
                    val fieldType = il2Cpp.types[fieldDef.typeIndex]
                    if (row.fieldList < 0) row.fieldList = b.fieldCount() + 1
                    b.field(fieldType.attrs, str(fieldDef.nameIndex), w.fieldSig(fieldType))
                }
            }

            if (typeDef.methodCount > 0 && typeDef.methodStart >= 0) {
                for (methodIndex in typeDef.methodStart until typeDef.methodStart + typeDef.methodCount) {
                    val methodDef = metadata.methodDefs.getOrNull(methodIndex) ?: continue
                    val paramEnd = methodDef.parameterStart + methodDef.parameterCount
                    val paramTypes = ArrayList<Il2CppType>(methodDef.parameterCount)
                    for (paramIndex in methodDef.parameterStart until paramEnd) {
                        val paramDef = metadata.parameterDefs.getOrNull(paramIndex) ?: continue
                        if (paramDef.typeIndex in il2Cpp.types.indices) {
                            paramTypes.add(il2Cpp.types[paramDef.typeIndex])
                        }
                    }
                    val returnType = il2Cpp.types.getOrNull(methodDef.returnType)

                    if (row.methodList < 0) row.methodList = b.methodCount() + 1
                    val methodRow = b.method(
                        implFlags = methodDef.iflags,
                        flags = methodDef.flags,
                        name = str(methodDef.nameIndex),
                        signature = w.methodSig(methodDef.flags, returnType, paramTypes),
                        body = TINY_RET_BODY,
                    )
                    methodRow.paramList = b.paramCount() + 1
                    b.param(0, 0, "") // return parameter keeps ParamList non-empty
                    var sequence = 1
                    for (paramIndex in methodDef.parameterStart until paramEnd) {
                        val name = metadata.parameterDefs.getOrNull(paramIndex)
                            ?.let { str(it.nameIndex) } ?: ""
                        b.param(0, sequence, name)
                        sequence++
                    }
                }
            }
        }

        return b.finish(imageName)
    }

    /** Signature / token helpers bound to one output assembly. */
    private inner class AssemblyWriter(
        private val b: CliBuilder,
        private val typeStart: Int,
        private val typeEnd: Int,
        private val ridOffset: Int,
    ) {
        private val typeRefCache = HashMap<Int, Int>()
        private val assemblyRefCache = HashMap<Int, Int>()

        fun localRid(globalIndex: Int): Int = globalIndex - typeStart + 1 + ridOffset

        private fun isLocal(globalIndex: Int): Boolean = globalIndex in typeStart until typeEnd

        fun fieldSig(type: Il2CppType): ByteArray = byteArrayOf(0x06) + encodeType(type)

        fun methodSig(flags: Int, returnType: Il2CppType?, paramTypes: List<Il2CppType>): ByteArray {
            val convention = if (flags and METHOD_FLAG_STATIC != 0) 0x00 else 0x20 // default | hasthis
            val out = ByteBuf()
            out.u8(convention)
            out.raw(compressedInt(paramTypes.size))
            out.raw(returnType?.let { encodeType(it) } ?: byteArrayOf(0x01)) // void
            for (paramType in paramTypes) out.raw(encodeType(paramType))
            return out.toByteArray()
        }

        /** Encodes an [Il2CppType] as a signature fragment (ECMA-335 II.23.2.1). */
        fun encodeType(type: Il2CppType): ByteArray {
            val inner = encodeInner(type)
            return if (type.byref == 1) byteArrayOf(0x10) + inner else inner
        }

        private fun encodeInner(type: Il2CppType): ByteArray {
            when {
                type.type in 0x01..0x0e -> return byteArrayOf(type.type.toByte()) // void … string
                type.type == 0x0f -> { // PTR
                    val target = il2Cpp.getIl2CppType(type.dataType)
                    return byteArrayOf(0x0f) + (target?.let { encodeType(it) } ?: byteArrayOf(0x1C))
                }
                type.type == 0x10 -> { // BYREF stored as the type itself
                    val target = il2Cpp.getIl2CppType(type.dataType)
                    return byteArrayOf(0x10) + (target?.let { encodeType(it) } ?: byteArrayOf(0x1C))
                }
                type.type == 0x11 || type.type == 0x12 -> { // VALUETYPE / CLASS
                    val token = typeDefOrRefToken(type) ?: return byteArrayOf(0x1C)
                    return byteArrayOf(type.type.toByte()) + compressedInt(token)
                }
                type.type == 0x13 || type.type == 0x1e -> return byteArrayOf(0x1C) // VAR / MVAR → object
                type.type == 0x14 -> { // ARRAY
                    val element = il2Cpp.getIl2CppType(type.dataType) ?: return byteArrayOf(0x1C)
                    val array = runCatching { il2Cpp.mapArrayType(type.array) }.getOrNull()
                    val rank = (array?.rank ?: 1).coerceIn(1, 32)
                    val out = ByteBuf()
                    out.u8(0x14)
                    out.raw(encodeType(element))
                    out.raw(compressedInt(rank))
                    repeat(rank) { out.raw(compressedInt(0)) } // sizes
                    out.raw(compressedInt(0))                  // no lower bounds
                    return out.toByteArray()
                }
                type.type == 0x15 -> { // GENERICINST → class token, arguments stripped
                    val token = genericInstToken(type) ?: return byteArrayOf(0x1C)
                    return byteArrayOf(0x12) + compressedInt(token)
                }
                type.type == 0x16 -> return byteArrayOf(0x16) // TYPEDBYREF
                type.type == 0x18 || type.type == 0x19 -> return byteArrayOf(type.type.toByte()) // I / U
                type.type == 0x1b -> return byteArrayOf(0x18) // FNPTR → IntPtr
                type.type == 0x1d -> { // SZARRAY
                    val element = il2Cpp.getIl2CppType(type.dataType) ?: return byteArrayOf(0x1C)
                    return byteArrayOf(0x1d) + encodeType(element)
                }
                else -> return byteArrayOf(0x1C) // object (incl. il2cpp-internal enums)
            }
        }

        /** TypeDefOrRef coded index for a class/valuetype, or null when unresolvable. */
        fun typeDefOrRefToken(type: Il2CppType): Int? {
            val typeDef = resolveTypeDef(type) ?: return null
            val globalIndex = typeDefIndexByIdentity[typeDef] ?: return null
            return if (isLocal(globalIndex)) {
                (localRid(globalIndex) shl 2) or 0 // TypeDef
            } else {
                (typeRefRid(globalIndex) shl 2) or 1 // TypeRef
            }
        }

        private fun genericInstToken(type: Il2CppType): Int? = runCatching {
            val genericClass = il2Cpp.mapGenericClass(type.genericClass)
            executor.getGenericClassTypeDefinition(genericClass)
        }.getOrNull()?.let { typeDefIndexByIdentity[it] }?.let { globalIndex ->
            if (isLocal(globalIndex)) (localRid(globalIndex) shl 2) or 0
            else (typeRefRid(globalIndex) shl 2) or 1
        }

        private fun resolveTypeDef(type: Il2CppType): Il2CppTypeDefinition? {
            if (type.type == 0x15) {
                return runCatching {
                    val genericClass = il2Cpp.mapGenericClass(type.genericClass)
                    executor.getGenericClassTypeDefinition(genericClass)
                }.getOrNull()
            }
            val typeDef = runCatching { executor.getTypeDefinitionFromIl2CppType(type) }.getOrNull() ?: return null
            return typeDef.takeIf { typeDefIndexByIdentity.containsKey(it) }
        }

        /** Builds (and caches) a TypeRef row for a type from another image. */
        private fun typeRefRid(globalIndex: Int): Int = typeRefCache.getOrPut(globalIndex) {
            val typeDef = metadata.typeDefs[globalIndex]
            val scope = if (typeDef.declaringTypeIndex in typeStart until typeEnd) {
                (typeRefRid(typeDef.declaringTypeIndex) shl 2) or 3 // enclosing TypeRef
            } else {
                (assemblyRefRid(imageOfTypeDef.getOrElse(globalIndex) { 0 }) shl 2) or 2 // AssemblyRef
            }
            b.typeRef(scope, str(typeDef.nameIndex), str(typeDef.namespaceIndex))
        }

        /** Builds (and caches) an AssemblyRef row for another image. */
        private fun assemblyRefRid(imageIndex: Int): Int = assemblyRefCache.getOrPut(imageIndex) {
            val image = metadata.imageDefs.getOrNull(imageIndex)
            val aname = image?.assemblyIndex
                ?.let { metadata.assemblyDefs.getOrNull(it) }?.aname
            val ver = versionOf(aname)
            val token = aname?.publicKeyToken?.takeIf { bytes -> bytes.any { it != 0.toByte() } } ?: ByteArray(0)
            b.assemblyRef(
                major = ver[0], minor = ver[1], build = ver[2], revision = ver[3],
                token = token,
                name = aname?.let { str(it.nameIndex) }
                    ?: image?.let { str(it.nameIndex).removeSuffix(".dll") } ?: "",
                culture = aname?.let { str(it.cultureIndex) } ?: "",
            )
        }
    }

    companion object {
        /** Tiny method header (code size 1) + `ret`, padded to 4 bytes. */
        private val TINY_RET_BODY = byteArrayOf(0x06, 0x2A, 0x00, 0x00)
        private const val METHOD_FLAG_STATIC = 0x10
    }
}
