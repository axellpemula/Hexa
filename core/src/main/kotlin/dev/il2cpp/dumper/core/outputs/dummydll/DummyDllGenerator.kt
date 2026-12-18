package dev.il2cpp.dumper.core.outputs.dummydll

import dev.il2cpp.dumper.core.il2cpp.Il2Cpp
import dev.il2cpp.dumper.core.il2cpp.Il2CppAssemblyNameDefinition
import dev.il2cpp.dumper.core.il2cpp.Il2CppGenericContainer
import dev.il2cpp.dumper.core.il2cpp.Il2CppImageDefinition
import dev.il2cpp.dumper.core.il2cpp.Il2CppMethodDefinition
import dev.il2cpp.dumper.core.il2cpp.Il2CppPropertyDefinition
import dev.il2cpp.dumper.core.il2cpp.Il2CppType
import dev.il2cpp.dumper.core.il2cpp.Il2CppTypeEnum
import dev.il2cpp.dumper.core.il2cpp.Il2CppTypeDefinition
import dev.il2cpp.dumper.core.il2cpp.Metadata
import dev.il2cpp.dumper.core.utils.BlobValue
import dev.il2cpp.dumper.core.utils.CustomAttributeDataReader
import dev.il2cpp.dumper.core.utils.CustomAttributeReaderVisitor
import dev.il2cpp.dumper.core.utils.Il2CppExecutor
import java.io.File

/**
 * Dummy assembly generator: writes one ECMA-335 .dll per il2cpp image into
 * `<output>/DummyDll/` so the dump's type hierarchy can be opened in
 * dnSpy / ILSpy.
 *
 * Phase 2 adds InterfaceImpl, Property (+ PropertyMap / MethodSemantics),
 * Constant, CustomAttribute (+ MemberRef for external ctors), GenericParameter
 * (+ constraints) and real generic signatures: VAR/MVAR carry their number and
 * GENERICINST keeps its type arguments. Method bodies stay `ret`.
 *
 * Custom attribute blobs are restored for metadata v29+ (fixed + named args);
 * older metadata only yields parameterless ctors, which get an empty blob.
 * Attribute encoding fails soft: a value that cannot be represented drops the
 * attribute instead of the assembly.
 */
internal class DummyDllGenerator(
    private val metadata: Metadata,
    private val il2Cpp: Il2Cpp,
    private val executor: Il2CppExecutor,
) {
    private val typeDefIndexByIdentity = HashMap<Il2CppTypeDefinition, Int>()
    private val imageOfTypeDef: IntArray

    /** Global property row index → declaring TypeDef index (spans all images). */
    private val propertyDeclaringType = HashMap<Int, Int>()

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
        metadata.typeDefs.forEachIndexed { index, typeDef ->
            if (typeDef.propertyCount > 0 && typeDef.propertyStart >= 0) {
                for (pi in typeDef.propertyStart until typeDef.propertyStart + typeDef.propertyCount) {
                    propertyDeclaringType[pi] = index
                }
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
            // interfaces (InterfaceImpl rows)
            if (typeDef.interfacesCount > 0 && typeDef.interfacesStart >= 0) {
                for (i in typeDef.interfacesStart until typeDef.interfacesStart + typeDef.interfacesCount) {
                    val typeIndex = metadata.interfaceIndices.getOrNull(i) ?: continue
                    val iface = il2Cpp.types.getOrNull(typeIndex) ?: continue
                    val token = w.typeDefOrRefToken(iface) ?: continue
                    b.interfaceImpl(w.localRid(globalIndex), token)
                }
            }
            // type-level generic parameters + constraints
            if (typeDef.genericContainerIndex >= 0) {
                metadata.genericContainers.getOrNull(typeDef.genericContainerIndex)?.let { container ->
                    w.genericParamsFor(container, (w.localRid(globalIndex) shl 1) or 0)
                }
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
                    val fieldRid = b.fieldCount()
                    w.fieldLocalRid[fieldIndex] = fieldRid
                    w.fieldConstant(fieldIndex, fieldRid)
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
                    w.methodLocalRid[methodIndex] = b.methodCount()
                    if (methodDef.genericContainerIndex >= 0) {
                        metadata.genericContainers.getOrNull(methodDef.genericContainerIndex)?.let { container ->
                            w.genericParamsFor(container, (b.methodCount() shl 1) or 1)
                        }
                    }
                    methodRow.paramList = b.paramCount() + 1
                    b.param(0, 0, "") // return parameter keeps ParamList non-empty
                    var sequence = 1
                    for (paramIndex in methodDef.parameterStart until paramEnd) {
                        val paramDef = metadata.parameterDefs.getOrNull(paramIndex)
                        val name = paramDef?.let { str(it.nameIndex) } ?: ""
                        val attrs = paramDef?.let { p -> il2Cpp.types.getOrNull(p.typeIndex)?.attrs } ?: 0
                        b.param(attrs, sequence, name)
                        val paramRid = b.paramCount()
                        w.paramLocalRid[paramIndex] = paramRid
                        w.paramConstant(paramIndex, paramRid)
                        sequence++
                    }
                }
            }
        }

        // Pass B2: properties + their accessor semantics.
        for (globalIndex in typeStart until typeEnd) {
            val typeDef = metadata.typeDefs[globalIndex]
            if (typeDef.propertyCount <= 0 || typeDef.propertyStart < 0) continue
            var firstRid = -1
            for (propertyIndex in typeDef.propertyStart until typeDef.propertyStart + typeDef.propertyCount) {
                val propertyDef = metadata.propertyDefs.getOrNull(propertyIndex) ?: continue
                val getterIdx = if (propertyDef.get >= 0) typeDef.methodStart + propertyDef.get else -1
                val setterIdx = if (propertyDef.set >= 0) typeDef.methodStart + propertyDef.set else -1
                val signature = w.propertySig(getterIdx, setterIdx) ?: continue
                if (firstRid < 0) {
                    firstRid = b.propertyCount() + 1
                    b.propertyMap(w.localRid(globalIndex), firstRid)
                }
                val rid = b.property(propertyDef.attrs.toInt(), str(propertyDef.nameIndex), signature)
                w.propertyLocalRid[propertyIndex] = rid
                if (getterIdx >= 0) w.methodLocalRid[getterIdx]?.let { b.methodSemantics(0x0001, it, (rid shl 2) or 1) }
                if (setterIdx >= 0) w.methodLocalRid[setterIdx]?.let { b.methodSemantics(0x0002, it, (rid shl 2) or 1) }
            }
        }

        // Pass C: custom attributes (metadata v21+).
        if (metadata.version > 20) {
            val asmDef = metadata.assemblyDefs.getOrNull(image.assemblyIndex)
            if (asmDef != null) {
                w.emitAttributes((1 shl 5) or 13, image, asmDef.customAttributeIndex, asmDef.token)
            }
            for (globalIndex in typeStart until typeEnd) {
                val typeDef = metadata.typeDefs[globalIndex]
                w.emitAttributes((w.localRid(globalIndex) shl 5) or 3, image, typeDef.customAttributeIndex, typeDef.token)
                if (typeDef.fieldCount > 0 && typeDef.fieldStart >= 0) {
                    for (fieldIndex in typeDef.fieldStart until typeDef.fieldStart + typeDef.fieldCount) {
                        val rid = w.fieldLocalRid[fieldIndex] ?: continue
                        val fieldDef = metadata.fieldDefs.getOrNull(fieldIndex) ?: continue
                        w.emitAttributes((rid shl 5) or 1, image, fieldDef.customAttributeIndex, fieldDef.token)
                    }
                }
                if (typeDef.methodCount > 0 && typeDef.methodStart >= 0) {
                    for (methodIndex in typeDef.methodStart until typeDef.methodStart + typeDef.methodCount) {
                        val rid = w.methodLocalRid[methodIndex] ?: continue
                        val methodDef = metadata.methodDefs.getOrNull(methodIndex) ?: continue
                        w.emitAttributes((rid shl 5) or 0, image, methodDef.customAttributeIndex, methodDef.token)
                        for (j in 0 until methodDef.parameterCount) {
                            val paramIndex = methodDef.parameterStart + j
                            val paramRid = w.paramLocalRid[paramIndex] ?: continue
                            val paramDef = metadata.parameterDefs.getOrNull(paramIndex) ?: continue
                            w.emitAttributes((paramRid shl 5) or 4, image, paramDef.customAttributeIndex, paramDef.token)
                        }
                    }
                }
                if (typeDef.propertyCount > 0 && typeDef.propertyStart >= 0) {
                    for (propertyIndex in typeDef.propertyStart until typeDef.propertyStart + typeDef.propertyCount) {
                        val rid = w.propertyLocalRid[propertyIndex] ?: continue
                        val propertyDef = metadata.propertyDefs.getOrNull(propertyIndex) ?: continue
                        w.emitAttributes((rid shl 5) or 8, image, propertyDef.customAttributeIndex, propertyDef.token)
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
                type.type == 0x13 || type.type == 0x1e -> { // VAR / MVAR keep their number
                    val num = runCatching { executor.getGenericParameteFromIl2CppType(type).num }.getOrNull()
                        ?: return byteArrayOf(0x1C)
                    return byteArrayOf(type.type.toByte()) + compressedInt(num)
                }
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
                type.type == 0x15 -> { // GENERICINST with real type arguments
                    val encoded = runCatching { encodeGenericInst(type) }.getOrNull()
                    if (encoded != null) return encoded
                    val token = genericInstToken(type) ?: return byteArrayOf(0x1C)
                    return byteArrayOf(0x12) + compressedInt(token) // fail-soft: strip args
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

        // -------------------------------------------------------- phase 2

        val methodLocalRid = HashMap<Int, Int>()
        val fieldLocalRid = HashMap<Int, Int>()
        val paramLocalRid = HashMap<Int, Int>()
        val propertyLocalRid = HashMap<Int, Int>()
        private val memberRefCache = HashMap<Int, Int>()

        /** Emits GenericParameter rows (with constraints) for a type or method owner. */
        fun genericParamsFor(container: Il2CppGenericContainer, ownerCoded: Int) {
            if (container.genericParameterStart < 0) return
            for (j in 0 until container.typeArgc) {
                val gp = metadata.genericParameters.getOrNull(container.genericParameterStart + j) ?: continue
                val rid = b.genericParameter(gp.num, gp.flags, ownerCoded, str(gp.nameIndex))
                if (gp.constraintsCount > 0 && gp.constraintsStart >= 0) {
                    for (k in gp.constraintsStart until gp.constraintsStart + gp.constraintsCount) {
                        val typeIndex = metadata.constraintIndices.getOrNull(k) ?: continue
                        val constraint = il2Cpp.types.getOrNull(typeIndex) ?: continue
                        val token = typeDefOrRefToken(constraint) ?: continue
                        b.genericParameterConstraint(rid, token)
                    }
                }
            }
        }

        /** Emits a Constant row for a field default value, when representable. */
        fun fieldConstant(fieldIndex: Int, fieldRid: Int) {
            val fdv = metadata.getFieldDefaultValueFromIndex(fieldIndex) ?: return
            if (fdv.dataIndex < 0) return
            val (type, bytes) = encodeDefaultValue(fdv.typeIndex, fdv.dataIndex) ?: return
            b.constant(type, (fieldRid shl 2) or 0, bytes)
        }

        /** Emits a Constant row for a parameter default value, when representable. */
        fun paramConstant(paramIndex: Int, paramRid: Int) {
            val pdv = metadata.getParameterDefaultValueFromIndex(paramIndex) ?: return
            if (pdv.dataIndex < 0) return
            val (type, bytes) = encodeDefaultValue(pdv.typeIndex, pdv.dataIndex) ?: return
            b.constant(type, (paramRid shl 2) or 1, bytes)
        }

        private fun encodeDefaultValue(typeIndex: Int, dataIndex: Int): Pair<Int, ByteArray>? {
            val t = il2Cpp.types.getOrNull(typeIndex) ?: return null
            var elem = t.type
            var decodeIndex = typeIndex
            if (elem == Il2CppTypeEnum.VALUETYPE || elem == Il2CppTypeEnum.CLASS) {
                val td = runCatching { executor.getTypeDefinitionFromIl2CppType(t) }.getOrNull() ?: return null
                if (!td.isEnum) return null
                decodeIndex = td.elementTypeIndex
                elem = il2Cpp.types.getOrNull(decodeIndex)?.type ?: return null
            }
            if (elem !in 0x02..0x0e) return null
            val (ok, value) = executor.tryGetDefaultValue(decodeIndex, dataIndex)
            if (!ok || value == null) return null
            val bytes = primitiveValueBytes(elem, value) ?: return null
            return elem to bytes
        }

        /** Property signature: HASTHIS + setter params (minus the value) + return type. */
        fun propertySig(getterIdx: Int, setterIdx: Int): ByteArray? {
            val setterParams = setterParamTypes(setterIdx)
            var ret: Il2CppType? = null
            if (getterIdx >= 0) {
                ret = il2Cpp.types.getOrNull(metadata.methodDefs.getOrNull(getterIdx)?.returnType ?: -1)
            }
            if (ret == null) ret = setterParams.firstOrNull() ?: return null
            val out = ByteBuf()
            out.u8(0x20)
            val paramCount = if (setterParams.isNotEmpty()) setterParams.size - 1 else 0
            out.raw(compressedInt(paramCount))
            out.raw(encodeType(ret))
            for (i in 0 until paramCount) out.raw(encodeType(setterParams[i]))
            return out.toByteArray()
        }

        private fun setterParamTypes(setterIdx: Int): List<Il2CppType> {
            if (setterIdx < 0) return emptyList()
            val sd = metadata.methodDefs.getOrNull(setterIdx) ?: return emptyList()
            val out = ArrayList<Il2CppType>(sd.parameterCount)
            for (i in 0 until sd.parameterCount) {
                val p = metadata.parameterDefs.getOrNull(sd.parameterStart + i) ?: continue
                il2Cpp.types.getOrNull(p.typeIndex)?.let { out.add(it) }
            }
            return out
        }

        fun propertyType(typeDef: Il2CppTypeDefinition, propertyDef: Il2CppPropertyDefinition): Il2CppType? {
            if (propertyDef.get >= 0) {
                val gd = metadata.methodDefs.getOrNull(typeDef.methodStart + propertyDef.get)
                if (gd != null) il2Cpp.types.getOrNull(gd.returnType)?.let { return it }
            }
            if (propertyDef.set >= 0) return setterParamTypes(typeDef.methodStart + propertyDef.set).firstOrNull()
            return null
        }

        /** Restores CustomAttribute rows for one entity; fails soft per attribute. */
        fun emitAttributes(parentCoded: Int, imageDef: Il2CppImageDefinition, caIndex: Int, token: Long) {
            val attributeIndex = metadata.getCustomAttributeIndex(imageDef, caIndex, token)
            if (attributeIndex < 0) return
            try {
                if (metadata.version < 29) {
                    val range = metadata.attributeTypeRanges.getOrNull(attributeIndex) ?: return
                    for (i in 0 until range.count) {
                        val typeIndex = metadata.attributeTypes.getOrNull(range.start + i) ?: continue
                        val attrType = il2Cpp.types.getOrNull(typeIndex) ?: continue
                        val ctorCoded = parameterlessCtorCoded(attrType) ?: continue
                        b.customAttribute(parentCoded, ctorCoded, EMPTY_ATTRIBUTE_VALUE)
                    }
                } else {
                    val startRange = metadata.attributeDataRanges.getOrNull(attributeIndex) ?: return
                    val endRange = metadata.attributeDataRanges.getOrNull(attributeIndex + 1) ?: return
                    metadata.position = metadata.header.attributeDataOffset + startRange.startOffset
                    val buff = metadata.readBytes((endRange.startOffset - startRange.startOffset).toInt())
                    val reader = CustomAttributeDataReader(executor, buff)
                    repeat(reader.count.toInt()) {
                        val visitor = reader.visitCustomAttributeData()
                        val ctorCoded = ctorTypeCoded(visitor.ctorIndex) ?: return@repeat
                        val value = encodeAttributeBlob(visitor) ?: return@repeat
                        b.customAttribute(parentCoded, ctorCoded, value)
                    }
                }
            } catch (e: Exception) {
                // fail soft: an unrestorable attribute must not kill the assembly
            }
        }

        /** CustomAttributeType coded index for an attribute ctor (MethodDef or MemberRef). */
        private fun ctorTypeCoded(ctorGlobalIdx: Int): Int? {
            val methodDef = metadata.methodDefs.getOrNull(ctorGlobalIdx) ?: return null
            methodLocalRid[ctorGlobalIdx]?.let { return (it shl 3) or 2 }
            val declaring = metadata.typeDefs.getOrNull(methodDef.declaringType) ?: return null
            if (declaring !in typeDefIndexByIdentity) return null
            val typeRefRid = typeRefRid(methodDef.declaringType)
            val signature = methodSignatureOf(methodDef)
            val memberRefRid = memberRefCache.getOrPut(ctorGlobalIdx) {
                b.memberRef(str(methodDef.nameIndex), (typeRefRid shl 3) or 1, signature)
            }
            return (memberRefRid shl 3) or 3
        }

        /** Metadata <29 keeps only ctor types; parameterless ctors get an empty blob. */
        private fun parameterlessCtorCoded(attrType: Il2CppType): Int? {
            val typeDef = resolveTypeDef(attrType) ?: return null
            for (methodIndex in typeDef.methodStart until typeDef.methodStart + typeDef.methodCount) {
                val methodDef = metadata.methodDefs.getOrNull(methodIndex) ?: continue
                if (methodDef.parameterCount == 0 && str(methodDef.nameIndex) == ".ctor") {
                    return ctorTypeCoded(methodIndex)
                }
            }
            return null
        }

        private fun methodSignatureOf(methodDef: Il2CppMethodDefinition): ByteArray {
            val paramTypes = ArrayList<Il2CppType>()
            for (i in 0 until methodDef.parameterCount) {
                val p = metadata.parameterDefs.getOrNull(methodDef.parameterStart + i) ?: continue
                il2Cpp.types.getOrNull(p.typeIndex)?.let { paramTypes.add(it) }
            }
            return methodSig(methodDef.flags, il2Cpp.types.getOrNull(methodDef.returnType), paramTypes)
        }

        /** ECMA-335 II.23.3 blob for one v29+ attribute instance. */
        private fun encodeAttributeBlob(visitor: CustomAttributeReaderVisitor): ByteArray? {
            val ctorDef = metadata.methodDefs.getOrNull(visitor.ctorIndex) ?: return null
            val out = ByteBuf()
            out.u16(1) // prolog
            for (i in visitor.arguments.indices) {
                val declared = metadata.parameterDefs.getOrNull(ctorDef.parameterStart + i)
                    ?.let { il2Cpp.types.getOrNull(it.typeIndex) }
                out.raw(encodeFixedArgument(declared, visitor.arguments[i].value) ?: return null)
            }
            out.u16(visitor.fields.size + visitor.properties.size) // NumNamed (u16 LE)
            for (arg in visitor.fields) {
                val fieldDef = metadata.fieldDefs.getOrNull(arg.index) ?: return null
                val declared = il2Cpp.types.getOrNull(fieldDef.typeIndex) ?: return null
                out.u8(0x53) // FIELD
                out.raw(fieldOrPropType(declared) ?: return null)
                out.raw(serString(str(fieldDef.nameIndex)))
                out.raw(encodeFixedArgument(declared, arg.value) ?: return null)
            }
            for (arg in visitor.properties) {
                val propertyDef = metadata.propertyDefs.getOrNull(arg.index) ?: return null
                val declaring = propertyDeclaringType[arg.index] ?: return null
                val declared = propertyType(metadata.typeDefs[declaring], propertyDef) ?: return null
                out.u8(0x54) // PROPERTY
                out.raw(fieldOrPropType(declared) ?: return null)
                out.raw(serString(str(propertyDef.nameIndex)))
                out.raw(encodeFixedArgument(declared, arg.value) ?: return null)
            }
            return out.toByteArray()
        }

        private fun encodeFixedArgument(declared: Il2CppType?, bv: BlobValue?): ByteArray? {
            if (declared == null || bv == null) return null
            return when {
                declared.type == Il2CppTypeEnum.STRING -> {
                    val v = bv.value
                    when {
                        v == null -> byteArrayOf(0xFF.toByte())
                        v is String -> serString(v)
                        else -> null
                    }
                }
                declared.type in 0x01..0x0e -> primitiveValueBytes(declared.type, bv.value)
                declared.type == Il2CppTypeEnum.VALUETYPE || declared.type == Il2CppTypeEnum.CLASS -> {
                    val td = resolveTypeDef(declared) ?: return null
                    when {
                        td.isEnum -> {
                            val underlying = il2Cpp.types.getOrNull(td.elementTypeIndex)?.type ?: return null
                            primitiveValueBytes(underlying, bv.value)
                        }
                        str(td.namespaceIndex) == "System" && str(td.nameIndex) == "Type" -> {
                            val t = bv.value as? Il2CppType ?: return null
                            serString(runCatching { executor.getTypeName(t, true, false) }.getOrNull() ?: return null)
                        }
                        else -> null
                    }
                }
                declared.type == Il2CppTypeEnum.OBJECT -> encodeBoxed(bv)
                declared.type == Il2CppTypeEnum.SZARRAY -> {
                    val elemDeclared = il2Cpp.getIl2CppType(declared.dataType)
                    val out = ByteBuf()
                    val arr = bv.value
                    if (arr == null) {
                        out.u32(-1) // null array
                    } else {
                        if (arr !is Array<*>) return null
                        out.u32(arr.size)
                        for (element in arr) {
                            val ebv = element as? BlobValue ?: return null
                            out.raw(encodeFixedArgument(elemDeclared, ebv) ?: return null)
                        }
                    }
                    out.toByteArray()
                }
                else -> null
            }
        }

        private fun encodeBoxed(bv: BlobValue): ByteArray? {
            val out = ByteBuf()
            when {
                bv.enumType != null -> {
                    out.u8(0x55)
                    val name = runCatching { executor.getTypeName(bv.enumType!!, true, false) }.getOrNull() ?: return null
                    out.raw(serString(name))
                    out.raw(primitiveValueBytes(bv.il2CppTypeEnum, bv.value) ?: return null)
                }
                bv.il2CppTypeEnum == Il2CppTypeEnum.STRING -> {
                    out.u8(0x0E)
                    val v = bv.value
                    out.raw(
                        when {
                            v == null -> byteArrayOf(0xFF.toByte())
                            v is String -> serString(v)
                            else -> return null
                        },
                    )
                }
                bv.il2CppTypeEnum == Il2CppTypeEnum.IL2CPP_TYPE_INDEX -> {
                    out.u8(0x50) // boxed System.Type
                    val t = bv.value as? Il2CppType ?: return null
                    out.raw(serString(runCatching { executor.getTypeName(t, true, false) }.getOrNull() ?: return null))
                }
                bv.il2CppTypeEnum in 0x01..0x0e -> {
                    out.u8(0x51) // boxed simple value
                    out.u8(bv.il2CppTypeEnum)
                    out.raw(primitiveValueBytes(bv.il2CppTypeEnum, bv.value) ?: return null)
                }
                else -> return null // boxed arrays / exotic values: drop the attribute
            }
            return out.toByteArray()
        }

        /** FieldOrPropType byte(s) for a named-argument member type (II.23.1.4). */
        private fun fieldOrPropType(declared: Il2CppType): ByteArray? = when {
            declared.type in 0x02..0x0e -> byteArrayOf(declared.type.toByte())
            declared.type == Il2CppTypeEnum.SZARRAY -> {
                val elem = il2Cpp.getIl2CppType(declared.dataType) ?: return null
                byteArrayOf(0x1D) + (fieldOrPropType(elem) ?: return null)
            }
            declared.type == Il2CppTypeEnum.VALUETYPE || declared.type == Il2CppTypeEnum.CLASS -> {
                val td = resolveTypeDef(declared) ?: return null
                if (td.isEnum) {
                    byteArrayOf(0x55) + serString(
                        runCatching { executor.getTypeName(declared, true, false) }.getOrNull() ?: return null,
                    )
                } else {
                    null
                }
            }
            else -> null
        }

        private fun encodeGenericInst(type: Il2CppType): ByteArray? {
            val genericClass = il2Cpp.mapGenericClass(type.genericClass)
            val openDef = executor.getGenericClassTypeDefinition(genericClass) ?: return null
            val globalIndex = typeDefIndexByIdentity[openDef] ?: return null
            val token = if (isLocal(globalIndex)) {
                (localRid(globalIndex) shl 2) or 0
            } else {
                (typeRefRid(globalIndex) shl 2) or 1
            }
            val inst = il2Cpp.mapGenericInst(genericClass.context.classInst)
            val pointers = il2Cpp.mapVATRPointers(inst.typeArgv, inst.typeArgc)
            val out = ByteBuf()
            out.u8(0x15) // GENERICINST
            out.u8(if (openDef.isValueType) 0x11 else 0x12)
            out.raw(compressedInt(token))
            out.raw(compressedInt(inst.typeArgc.toInt()))
            for (i in 0 until inst.typeArgc.toInt()) {
                val arg = il2Cpp.getIl2CppType(pointers.getOrNull(i) ?: return null) ?: return null
                out.raw(encodeType(arg))
            }
            return out.toByteArray()
        }
    }

    companion object {
        /** Tiny method header (code size 1) + `ret`, padded to 4 bytes. */
        private val TINY_RET_BODY = byteArrayOf(0x06, 0x2A, 0x00, 0x00)

        /** Prolog + NumNamed=0 — valid CustomAttribute value for a parameterless ctor. */
        private val EMPTY_ATTRIBUTE_VALUE = byteArrayOf(0x01, 0x00, 0x00, 0x00)
        private const val METHOD_FLAG_STATIC = 0x10
    }
}
