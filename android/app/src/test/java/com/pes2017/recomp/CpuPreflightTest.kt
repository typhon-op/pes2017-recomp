package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * The ARMv8.2-A preflight in [NativeBridge]: which `/proc/cpuinfo` features the
 * app insists on before it loads the library, checked here without a phone.
 *
 * The case that made this file: a Snapdragon 845 (POCO F1) lists `atomics` and
 * `fphp` but not `asimddp`, and the preflight used to require dot product, so
 * the app refused a phone the library runs on. The pinned engine has no
 * SDOT/UDOT (`tools/verify_android_libs.sh` checks the built library for that),
 * so nothing justifies requiring DotProd, and nothing may quietly add it back.
 */
class CpuPreflightTest {

    /** A POCO F1 `Features` line as the kernel prints it: ARMv8.2-A, no DotProd. */
    private val pocoF1 = setOf(
        "fp", "asimd", "evtstrm", "aes", "pmull", "sha1", "sha2", "crc32",
        "atomics", "fphp", "asimdhp", "cpuid", "asimdrdm", "lrcpc", "dcpop",
    )

    private val required = NativeBridge.requiredCpuFeatures.map { it.first }

    @Test
    fun dotProductIsNotRequired() {
        assertTrue("asimddp in $required", "asimddp" !in required)
        assertTrue("dotprod in $required", "dotprod" !in required)
        // Nor may it reach the player as the reason their phone was refused.
        for ((_, label) in NativeBridge.requiredCpuFeatures) {
            assertTrue(label, !label.lowercase().contains("dot"))
        }
    }

    @Test
    fun onlyTheFeaturesTheLibraryBuildActuallyNeedsAreRequired() {
        // LSE atomics and FP16 are what -march=armv8.2-a+fp16 compiles in
        // (CMakeLists.txt); anything else here is a phone refused for nothing.
        assertEquals(listOf("atomics", "fphp"), required)
    }

    @Test
    fun aPocoF1PassesThePreflight() {
        assertNull(NativeBridge.missingCpuFeature(pocoF1))
        // A core that does have DotProd is not rejected over it either: it is not
        // asked for, in either direction.
        assertNull(NativeBridge.missingCpuFeature(pocoF1 + "asimddp"))
    }

    @Test
    fun aCoreWithoutLseAtomicsIsStillRejected() {
        assertEquals("LSE atomics", NativeBridge.missingCpuFeature(pocoF1 - "atomics"))
    }

    @Test
    fun aCoreWithoutHalfPrecisionIsStillRejected() {
        assertEquals("half-precision FP", NativeBridge.missingCpuFeature(pocoF1 - "fphp"))
    }

    @Test
    fun theOldestCoreIsToldAboutAtomicsFirst() {
        // An ARMv8.0 core lacks both: the player hears the reason that decides it,
        // the one the loader would SIGILL on first otherwise.
        assertEquals(
            "LSE atomics",
            NativeBridge.missingCpuFeature(pocoF1 - "atomics" - "fphp"),
        )
    }

    @Test
    fun anUnreadableFeatureListLetsTheLoaderTry() {
        // No "Features" line at all: the preflight has no opinion and the loader's
        // own error handling speaks.
        assertNull(NativeBridge.missingCpuFeature(null))
        // An empty list is not the same thing: it is a CPU with none of them.
        assertEquals("LSE atomics", NativeBridge.missingCpuFeature(emptySet()))
    }
}
