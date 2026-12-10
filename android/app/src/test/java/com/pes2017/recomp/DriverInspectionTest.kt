package com.pes2017.recomp

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Reading a driver's own bytes (UD2).
 *
 * The parser is checked against ELF files built here, field by field: a missing
 * `DT_NEEDED`, a glibc marker, an alignment, a Vulkan entry point. If this
 * reader is wrong, every verdict above it is wrong in the same direction.
 */
class DriverInspectionTest {

    private fun putShort(bytes: ByteArray, at: Int, value: Int) {
        bytes[at] = (value and 0xFF).toByte()
        bytes[at + 1] = ((value ushr 8) and 0xFF).toByte()
    }

    private fun putInt(bytes: ByteArray, at: Int, value: Int) {
        putShort(bytes, at, value and 0xFFFF)
        putShort(bytes, at + 2, (value ushr 16) and 0xFFFF)
    }

    private fun putLong(bytes: ByteArray, at: Int, value: Long) {
        putInt(bytes, at, (value and 0xFFFFFFFFL).toInt())
        putInt(bytes, at + 4, (value ushr 32).toInt())
    }

    private fun elf(
        machine: Int = 0xB7,
        type: Int = 3,
        align: Long = 0x4000,
        needed: List<String> = listOf("libc.so"),
        extra: String = "vk_icdGetInstanceProcAddr",
        glibc: Boolean = false,
    ): ByteArray {
        val table = StringBuilder()
        val offsets = ArrayList<Int>()
        for (name in needed) {
            offsets += table.length
            table.append(name).append('\u0000')
        }
        val strtab = table.toString().toByteArray(Charsets.ISO_8859_1)
        val strtabOffset = 0x200
        val dynamicOffset = 0x300
        val textOffset = 0x500
        val text = extra.toByteArray(Charsets.ISO_8859_1)
        val glibcText = if (glibc) "libc.so.6\u0000".toByteArray(Charsets.ISO_8859_1) else ByteArray(0)
        val size = textOffset + text.size + glibcText.size + 8
        val bytes = ByteArray(size)

        bytes[0] = 0x7F
        bytes[1] = 'E'.code.toByte()
        bytes[2] = 'L'.code.toByte()
        bytes[3] = 'F'.code.toByte()
        bytes[4] = 2      // 64-bit
        bytes[5] = 1      // little endian
        putShort(bytes, 16, type)
        putShort(bytes, 18, machine)
        putInt(bytes, 20, 1)
        putLong(bytes, 32, 64L)   // e_phoff
        putShort(bytes, 52, 64)   // e_ehsize
        putShort(bytes, 54, 56)   // e_phentsize
        putShort(bytes, 56, 2)    // e_phnum

        val load = 64
        putInt(bytes, load, 1)                    // PT_LOAD
        putLong(bytes, load + 8, 0L)              // p_offset
        putLong(bytes, load + 16, 0x1000L)        // p_vaddr
        putLong(bytes, load + 32, size.toLong())  // p_filesz
        putLong(bytes, load + 40, size.toLong())  // p_memsz
        putLong(bytes, load + 48, align)          // p_align

        val dynamic = load + 56
        putInt(bytes, dynamic, 2)                              // PT_DYNAMIC
        putLong(bytes, dynamic + 8, dynamicOffset.toLong())    // p_offset
        putLong(bytes, dynamic + 16, 0x1000L + dynamicOffset)  // p_vaddr
        putLong(bytes, dynamic + 32, 16L * (needed.size + 3))  // p_filesz
        putLong(bytes, dynamic + 48, 8L)

        strtab.copyInto(bytes, strtabOffset)

        var at = dynamicOffset
        for ((index, name) in needed.withIndex()) {
            putLong(bytes, at, 1L)                        // DT_NEEDED
            putLong(bytes, at + 8, offsets[index].toLong())
            at += 16
            // keep the name visible to the string scan as well
            name.toByteArray(Charsets.ISO_8859_1).copyInto(bytes, textOffset - 0x100)
        }
        putLong(bytes, at, 5L)                                  // DT_STRTAB
        putLong(bytes, at + 8, 0x1000L + strtabOffset)
        at += 16
        putLong(bytes, at, 10L)                                 // DT_STRSZ
        putLong(bytes, at + 8, strtab.size.toLong())
        at += 16
        putLong(bytes, at, 0L)
        text.copyInto(bytes, textOffset)
        glibcText.copyInto(bytes, textOffset + text.size)
        return bytes
    }

    @Test
    fun anAndroidAArch64SharedObjectIsRead() {
        val facts = DriverFacts.ofBytes(elf())
        assertTrue(facts.isElf)
        assertTrue(facts.is64Bit)
        assertEquals(DriverFacts.MACHINE_AARCH64, facts.machine)
        assertTrue(facts.isAArch64)
        assertTrue(facts.isSharedObject)
        assertEquals(0x4000L, facts.loadAlignment)
        assertTrue(facts.alignedFor16k)
        assertEquals(listOf("libc.so"), facts.needed)
        assertFalse(facts.looksLikeGlibc)
        assertEquals("vk_icdGetInstanceProcAddr", facts.vulkanEntry)
    }

    @Test
    fun theDependencyListIsReadFromTheDynamicSection() {
        val facts = DriverFacts.ofBytes(elf(needed = listOf("libc.so", "liblog.so", "libfoo.so")))
        assertEquals(listOf("libc.so", "liblog.so", "libfoo.so"), facts.needed)
    }

    @Test
    fun aGlibcBuildAndAMissingEntryPointAreSeen() {
        assertTrue(DriverFacts.ofBytes(elf(glibc = true)).looksLikeGlibc)
        assertNull(DriverFacts.ofBytes(elf(extra = "no entry here")).vulkanEntry)
    }

    @Test
    fun a4KbOnlyLibraryIsNot16KbAligned() {
        val facts = DriverFacts.ofBytes(elf(align = 0x1000))
        assertFalse(facts.alignedFor16k)
    }

    @Test
    fun anExecutableOrAnX86FileIsNotADriver() {
        assertFalse(DriverFacts.ofBytes(elf(type = 2)).isSharedObject)
        assertTrue("an executable is still AArch64; the type is the separate refusal",
            DriverFacts.ofBytes(elf(type = 2)).isAArch64)
        val x86 = DriverFacts.ofBytes(elf(machine = 0x3E))
        assertFalse(x86.isAArch64)
        assertTrue(x86.isElf)
    }

    @Test
    fun aFileThatIsNotAnElfIsAnsweredWithoutThrowing() {
        val none = DriverFacts.ofBytes(ByteArray(0))
        assertFalse(none.isElf)
        assertFalse(DriverFacts.ofBytes("not an elf at all".toByteArray()).isElf)
        assertFalse(DriverFacts.ofBytes(ByteArray(3)).isElf)
    }
}
