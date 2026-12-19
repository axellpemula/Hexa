package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.CodeGen
import dev.il2cpp.dumper.core.extra.DumpIndex
import dev.il2cpp.dumper.core.extra.DumpInfo
import dev.il2cpp.dumper.core.extra.MethodEntry
import dev.il2cpp.dumper.core.extra.TypeEntry
import dev.il2cpp.dumper.core.extra.TypeKind
import org.junit.Assert.assertFalse
import org.junit.Test

class CodeGenTest {
    @Test
    fun fridaGeneratorsEscapeMetadataBeforeWritingJavaScript() {
        val methodName = """target");
send("owned"); //"""
        val method = MethodEntry(
            name = methodName,
            returnType = "void",
            params = emptyList(),
            modifiers = "public ",
            rva = 0x1234,
            offset = 0x1234,
            va = 0x1234,
            slot = -1,
            isStatic = true,
            isAbstract = false,
            attributes = "",
            genericInstances = emptyList(),
            token = 0,
        )
        val type = TypeEntry(
            typeDefIndex = 0,
            imageIndex = 0,
            namespace = "sample",
            name = "Widget",
            kind = TypeKind.CLASS,
            modifiers = "public ",
            extends = "",
            attributes = "",
            fields = emptyList(),
            properties = emptyList(),
            methods = listOf(method),
        )
        val index = DumpIndex(
            info = DumpInfo("Game", "com.example.game", "2022.3", "29", "29", "ELF64", "arm64", 0, 0, 0, 0, false, false),
            images = listOf("Assembly-CSharp.dll"),
            types = listOf(type),
            strings = emptyList(),
        )

        val raw = CodeGen.fridaHook(index, type, method)
        val bridge = CodeGen.fridaBridgeHook(index, type, method)
        val injectedStatement = """send("owned");"""
        assertFalse(raw.lineSequence().any { it.trimStart().startsWith(injectedStatement) })
        assertFalse(bridge.lineSequence().any { it.trimStart().startsWith(injectedStatement) })
    }
}
