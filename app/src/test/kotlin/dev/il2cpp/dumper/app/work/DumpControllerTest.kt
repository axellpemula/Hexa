package dev.il2cpp.dumper.app.work

import dev.il2cpp.dumper.app.data.DumpInput
import dev.il2cpp.dumper.core.Config
import java.io.File
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DumpControllerTest {
    @Test
    fun acceptsOnlyOneDumpUntilTheCurrentRunFinishes() {
        val input = DumpInput.Files(File("libil2cpp.so"), File("global-metadata.dat"))

        assertTrue(DumpController.requestStart(input, Config()))
        assertTrue(DumpController.isBusy())
        assertFalse(DumpController.requestStart(input, Config()))
        assertTrue(DumpController.takePending() != null)
        assertNull(DumpController.takePending())

        DumpController.finishRun()
        assertFalse(DumpController.isBusy())
        assertTrue(DumpController.requestStart(input, Config()))
        DumpController.finishRun()
    }
}
