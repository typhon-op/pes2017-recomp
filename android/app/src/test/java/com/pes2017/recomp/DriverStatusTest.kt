package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * The run record kept apart from the selection (UD5).
 *
 * Only `state=custom` with the same `requested` stamp reads as "loaded". An
 * import writes nothing, and a stale record from an older choice is not
 * evidence for the current one.
 */
class DriverStatusTest {

    private val loaded = """
        state=custom
        driver=/data/user/0/app/files/drivers/imported/Turnip_26
        package=Turnip 26.0
        vendor=0x5143
        device=0x0605
        version=512.615
        api=1.1.128
        requested=/data/user/0/app/files/drivers/imported/Turnip_26
        reason=
    """.trimIndent()

    @Test
    fun theWholeRecordIsRead() {
        val run = DriverStatus.parse(loaded)!!
        assertEquals(DriverRun.CUSTOM, run.state)
        assertEquals("Turnip 26.0", run.packageName)
        assertEquals("512.615", run.version)
        assertEquals("1.1.128", run.api)
        assertEquals(run.driver, run.requested)
    }

    @Test
    fun aRecordThatCannotBeTrustedIsNoRecord() {
        assertNull(DriverStatus.parse(null))
        assertNull(DriverStatus.parse(""))
        assertNull(DriverStatus.parse("driver=x\nreason=y\n"))
        assertNull(DriverStatus.parse("state=sometimes\n"))
        assertNull(DriverStatus.parse("\u0000\u0001garbage"))
    }

    @Test
    fun crlfAndCommentsAreTolerated() {
        val run = DriverStatus.parse("# written by driver.cpp\r\nstate=fallback\r\nrequested=/a\r\nreason=none\r\n")!!
        assertEquals(DriverRun.FALLBACK, run.state)
        assertEquals("/a", run.requested)
        assertEquals("none", run.reason)
    }

    @Test
    fun onlyACustomStateWithTheSameStampIsLoaded() {
        val run = DriverStatus.parse(loaded)!!
        assertEquals(DriverRunState.LOADED, DriverStatus.row(run.requested, run))
        assertEquals(DriverRunState.NOT_RUN, DriverStatus.row("/data/other", run))
        assertEquals(DriverRunState.NOT_RUN, DriverStatus.row("/data/other", null))
    }

    @Test
    fun fallbackAndFailureAreNotSuccess() {
        val fallback = DriverStatus.parse("state=fallback\nrequested=/a\nreason=no_loader\n")!!
        assertEquals(DriverRunState.FALLBACK, DriverStatus.row("/a", fallback))
        val failed = DriverStatus.parse("state=failed\nrequested=/a\nreason=instance\n")!!
        assertEquals(DriverRunState.FAILED, DriverStatus.row("/a", failed))
        val none = DriverStatus.parse("state=none\nrequested=/a\n")!!
        assertEquals(DriverRunState.NONE, DriverStatus.row("/a", none))
    }

    @Test
    fun anEmptySelectionIsTheSystemDriverWhateverTheRecordSays() {
        assertEquals(DriverRunState.SYSTEM, DriverStatus.row("", DriverStatus.parse(loaded)))
        assertEquals(DriverRunState.SYSTEM, DriverStatus.row("", null))
    }
}
