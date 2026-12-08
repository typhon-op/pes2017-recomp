package com.pes2017.recomp

import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * A bare `.so` import (P4-T03): the metadata synthesized for it, and the same
 * [DriverPackage.vet] a packaged driver goes through.
 */
class DriverLibraryImportTest {

    /** A 64-bit AArch64 ELF header, which is all the vet reads before the body. */
    private fun arm64Header(): ByteArray {
        val header = ByteArray(20)
        header[0] = 0x7F
        header[1] = 'E'.code.toByte()
        header[2] = 'L'.code.toByte()
        header[3] = 'F'.code.toByte()
        header[4] = 2
        header[18] = 0xB7.toByte()
        header[19] = 0
        return header
    }

    @Test
    fun aBareLibraryGetsMetadataTheParserAccepts() {
        val text = DriverPackage.bareMeta("turnip-24.1.so", DriverVendor.ADRENO)
        val meta = DriverPackage.parse(text)
        assertNotNull("the synthesized metadata does not parse: $text", meta)
        assertEquals("turnip-24.1", meta!!.name)
        assertEquals("turnip-24.1.so", meta.libraryName)
        assertEquals("adreno", meta.vendor)
        // It must be valid JSON, not just parseable by our own reader.
        assertEquals("turnip-24.1.so", JSONObject(text).getString("libraryName"))
    }

    @Test
    fun aNameWithQuotesCannotBreakTheJson() {
        val meta = DriverPackage.parse(DriverPackage.bareMeta("odd\"name.so", DriverVendor.MALI))
        assertNotNull(meta)
        assertEquals("odd\"name", meta!!.name)
    }

    @Test
    fun aBareLibraryIsVettedLikeAPackage() {
        val meta = DriverPackage.parse(DriverPackage.bareMeta("driver.so", DriverVendor.ADRENO))
        assertEquals(
            PackageProblem.NONE,
            DriverPackage.vet(
                meta, arm64Header(), arm64Header(), apiLevel = 26,
                section = DriverVendor.ADRENO, gpu = null,
            ),
        )
        // Same file, wrong family: refused, and that is the refusal the page shows.
        assertEquals(
            PackageProblem.WRONG_VENDOR,
            DriverPackage.vet(
                meta, arm64Header(), arm64Header(), apiLevel = 26,
                section = DriverVendor.MALI, gpu = null,
            ),
        )
        // A 32-bit or non-ELF file never becomes a driver.
        assertEquals(
            PackageProblem.NOT_ARM64,
            DriverPackage.vet(
                meta, ByteArray(20), arm64Header(), apiLevel = 26,
                section = DriverVendor.ADRENO, gpu = null,
            ),
        )
        assertTrue(DriverPackage.looksLikeAndroidBinary(arm64Header()))
    }
}
