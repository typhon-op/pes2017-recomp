package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The Save Editor groups files by the names PES writes. These checks keep the
 * three career kinds apart; the engine still decides whether a file parses.
 */
class SaveStoreTest {

    @Test
    fun optionFileIsItsOwnKind() {
        assertEquals(SaveStore.Kind.EDIT, SaveStore.kindOf("EDIT00000000"))
        assertEquals(SaveStore.Kind.EDIT, SaveStore.kindOf("edit00000000"))
    }

    @Test
    fun masterLeagueAndLegendAreSeparate() {
        assertEquals(SaveStore.Kind.ML, SaveStore.kindOf("ML00000000"))
        assertEquals(SaveStore.Kind.BAL, SaveStore.kindOf("BL00000000"))
        assertEquals(SaveStore.Kind.ML, SaveStore.kindOf("ML01"))
        assertEquals(SaveStore.Kind.BAL, SaveStore.kindOf("BL01"))
    }

    @Test
    fun systemAndUnrelatedFiles() {
        assertEquals(SaveStore.Kind.SYSTEM, SaveStore.kindOf("SYSTEM00000000"))
        assertNull(SaveStore.kindOf("DPFILELIST.BIN"))
        assertNull(SaveStore.kindOf("PES2017.exe"))
        assertNull(SaveStore.kindOf("EDIT00000000.bak"))
    }

    @Test
    fun aPackageSaveIsNamedByItsFolder() {
        assertEquals(SaveStore.Kind.EDIT, SaveStore.kindOf("data.bin", "EDIT00000000"))
        assertEquals(SaveStore.Kind.ML, SaveStore.kindOf("data.bin", "ML00000000"))
        assertEquals(SaveStore.Kind.BAL, SaveStore.kindOf("data.bin", "BL00000000"))
        assertEquals(SaveStore.Kind.SYSTEM, SaveStore.kindOf("data.bin", "SYSTEM00000000"))
        assertNull(SaveStore.kindOf("data.bin", "PES2017"))
        // A copy taken before an edit is not a save of its own.
        assertNull(SaveStore.kindOf("data.bin.before-edit-20260101-000000", "EDIT00000000"))
        assertEquals(SaveStore.Kind.EDIT, SaveStore.kindOf("EDIT00000000", "saves"))
    }
}
