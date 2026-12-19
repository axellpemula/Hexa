package dev.il2cpp.dumper.core

import dev.il2cpp.dumper.core.extra.MetadataDoctor
import dev.il2cpp.dumper.core.il2cpp.Il2CppGlobalMetadataHeader
import dev.il2cpp.dumper.core.il2cpp.Metadata
import dev.il2cpp.dumper.core.il2cpp.indexWidthFor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.ByteBuffer
import java.nio.ByteOrder

/** v39 (Unity 6) support: triple header, variable-width indexes, shared enum slot, sentinel literals. */
class MetadataV39Test {
    private fun parse() = Metadata(ByteBuffer.wrap(SyntheticMetadata.buildV39()).order(ByteOrder.LITTLE_ENDIAN))

    @Test
    fun parsesV39ImageAndTables() {
        val md = parse()
        assertEquals(39.0, md.version, 0.0)
        assertEquals(380, Il2CppGlobalMetadataHeader.size(39.0))
        assertEquals(1, md.imageDefs.size)
        assertTrue(md.getStringFromIndex(md.imageDefs[0].nameIndex).endsWith(".dll"))
        assertEquals(0, md.imageDefs[0].typeStart)
        assertEquals(2L, md.imageDefs[0].typeCount)
        assertEquals(2, md.typeDefs.size)
    }

    @Test
    fun sharedEnumSlotIsSplitBackApart() {
        val md = parse()
        val myEnum = md.typeDefs[0]
        val systemEnum = md.typeDefs[1]
        assertTrue(myEnum.isEnum)
        // The slot held the underlying type; the fix moves it to elementTypeIndex
        // and repoints parentIndex at System.Enum's byvalTypeIndex.
        assertEquals(5, myEnum.elementTypeIndex)
        assertEquals(7, myEnum.parentIndex)
        assertEquals(-1, systemEnum.elementTypeIndex)
        assertEquals(7, systemEnum.byvalTypeIndex)
    }

    @Test
    fun sentinelStringLiteralBecomesOneEntry() {
        val md = parse()
        assertEquals(1, md.stringLiterals.size)
        assertEquals(5L, md.stringLiterals[0].length)
        assertEquals("hello", md.getStringLiteralFromIndex(0))
    }

    @Test
    fun doctorClassifiesCleanV39AsValid() {
        val d = MetadataDoctor.diagnose(SyntheticMetadata.buildV39())
        assertEquals(MetadataDoctor.Verdict.VALID, d.verdict)
        assertTrue(d.recovery == null)
    }

    @Test
    fun indexWidthFollowsObjectCount() {
        assertEquals(1, indexWidthFor(0))
        assertEquals(1, indexWidthFor(0xFF))
        assertEquals(2, indexWidthFor(0x100))
        assertEquals(2, indexWidthFor(0xFFFF))
        assertEquals(4, indexWidthFor(0x10000))
        assertEquals(4, indexWidthFor(1_000_000))
    }

    @Test
    fun wideTypeDefTableUsesTwoByteIndexes() {
        // >255 typeDefs forces defWidth=2 - the other branch of the width derivation.
        val md = Metadata(ByteBuffer.wrap(SyntheticMetadata.buildV39(300)).order(ByteOrder.LITTLE_ENDIAN))
        assertEquals(1, md.imageDefs.size)
        assertEquals(0, md.imageDefs[0].typeStart)
        assertEquals(300L, md.imageDefs[0].typeCount)
        assertEquals(300, md.typeDefs.size)
        assertEquals(75, md.sizeOfTypeDefinition())
    }

    @Test
    fun unsupportedAlphaVersionsStillRejected() {
        for (v in intArrayOf(33, 35, 38, 40)) {
            val d = MetadataDoctor.diagnose(SyntheticMetadata.buildV39().also { ByteBuffer.wrap(it).order(ByteOrder.LITTLE_ENDIAN).putInt(4, v) })
            assertEquals("v$v must stay unsupported", MetadataDoctor.Verdict.UNSUPPORTED_VERSION, d.verdict)
        }
    }
}
