package com.pes2017.recomp

import java.io.File
import java.io.RandomAccessFile

/**
 * What a driver's own bytes say about it (UD2).
 *
 * A package's `meta.json` is a claim; this is evidence. Every field here is read
 * from the ELF itself, so it is the same answer on a test host as on a phone:
 *
 *  - the class, machine and type, which decide whether an Android linker will
 *    even map the file;
 *  - the LOAD alignment, which is what an Android 15 phone with 16 KB pages
 *    demands and what this project requires of every library it ships;
 *  - the `DT_NEEDED` list, so a dependency no Android platform provides is
 *    named before the player selects the package rather than at dlopen;
 *  - whether it looks like an Android build (no glibc strings, a `libc.so`
 *    dependency) and whether it carries a Vulkan ICD entry point.
 *
 * The checks are read-only and use random access, so inspecting a 150 MB driver
 * does not copy it into memory. [ofBytes] is the in-memory form the tests use.
 */
data class DriverFacts(
    val sizeBytes: Long,
    val isElf: Boolean,
    val is64Bit: Boolean,
    val machine: Int,
    val type: Int,
    /** The largest `p_align` of the PT_LOAD segments, 0 when there is none. */
    val loadAlignment: Long,
    val needed: List<String>,
    /** True when a glibc-only string was found (`libc.so.6`, `GLIBC_`). */
    val looksLikeGlibc: Boolean,
    /** The Vulkan entry point found, or null. */
    val vulkanEntry: String?,
) {
    val isAArch64: Boolean get() = isElf && is64Bit && machine == MACHINE_AARCH64

    /** `ET_DYN`: a shared object, not an executable or a relocatable object. */
    val isSharedObject: Boolean get() = isElf && type == TYPE_SHARED

    /** Every LOAD segment is aligned for 16 KB pages. */
    val alignedFor16k: Boolean get() = isAArch64 && loadAlignment >= MIN_ALIGNMENT

    companion object {
        const val MACHINE_AARCH64 = 0xB7
        const val TYPE_SHARED = 3
        const val MIN_ALIGNMENT = 0x4000L

        /** Android platform libraries a driver may depend on without shipping them. */
        val PLATFORM_LIBRARIES = setOf(
            "libandroid.so", "liblog.so", "libdl.so", "libm.so", "libc.so",
            "libvulkan.so", "libEGL.so", "libGLESv2.so", "libGLESv1_CM.so",
            "libOpenSLES.so", "libaaudio.so", "libnativewindow.so",
            "libhardware.so", "libsync.so", "libui.so", "libutils.so",
            "libcutils.so", "libbase.so", "libbinder.so", "libhidlbase.so",
            "libc++_shared.so",
        )

        private val VULKAN_ENTRIES = listOf(
            "vk_icdGetInstanceProcAddr",
            "vkGetInstanceProcAddr",
            "HMI",
        )

        private val GLIBC_MARKERS = listOf("libc.so.6", "GLIBC_")

        /** An empty answer for a file that could not be read at all. */
        fun none(size: Long = 0L) = DriverFacts(
            sizeBytes = size, isElf = false, is64Bit = false, machine = 0, type = 0,
            loadAlignment = 0, needed = emptyList(), looksLikeGlibc = false,
            vulkanEntry = null,
        )

        /** Reads the facts from a file without loading the whole library. */
        fun of(file: File): DriverFacts = try {
            RandomAccessFile(file, "r").use { read(it, file.length()) }
        } catch (_: Throwable) {
            none(file.length())
        }

        /** The in-memory form: the whole file is already a byte array. */
        fun ofBytes(bytes: ByteArray): DriverFacts = readBytes(bytes, bytes.size.toLong())

        private fun read(file: RandomAccessFile, size: Long): DriverFacts {
            if (size < 64) return none(size)
            val header = ByteArray(64)
            file.readFully(header)
            val facts = headerFacts(header, size) ?: return none(size)
            if (!facts.isElf || !facts.is64Bit) return facts

            val phoff = leLong(header, 32)
            val phentsize = leShort(header, 54)
            val phnum = leShort(header, 56)
            if (phoff <= 0 || phentsize < 56 || phnum <= 0 || phnum > 128) return facts

            var alignment = 0L
            var dynamicOffset = -1L
            val loads = ArrayList<LongArray>()
            for (index in 0 until phnum) {
                val entry = ByteArray(phentsize)
                file.seek(phoff + index.toLong() * phentsize)
                file.readFully(entry)
                val type = leInt(entry, 0)
                val offset = leLong(entry, 8)
                val vaddr = leLong(entry, 16)
                val filesz = leLong(entry, 32)
                val align = leLong(entry, 48)
                if (type == PT_LOAD) {
                    loads += longArrayOf(vaddr, offset, filesz)
                    if (align > alignment) alignment = align
                } else if (type == PT_DYNAMIC) {
                    dynamicOffset = offset
                }
            }
            var needed = emptyList<String>()
            if (dynamicOffset >= 0) {
                needed = readNeeded(file, dynamicOffset, loads)
            }
            val (glibc, vulkan) = scan(file, size)
            return facts.copy(
                loadAlignment = alignment,
                needed = needed,
                looksLikeGlibc = glibc,
                vulkanEntry = vulkan.ifEmpty { null },
            )
        }

        private fun readBytes(bytes: ByteArray, size: Long): DriverFacts {
            if (bytes.size < 64) return none(size)
            val facts = headerFacts(bytes, size) ?: return none(size)
            if (!facts.isElf || !facts.is64Bit) return facts
            val phoff = leLong(bytes, 32)
            val phentsize = leShort(bytes, 54)
            val phnum = leShort(bytes, 56)
            if (phoff <= 0 || phentsize < 56 || phnum <= 0 || phnum > 128) return facts
            var alignment = 0L
            var dynamicOffset = -1L
            val loads = ArrayList<LongArray>()
            for (index in 0 until phnum) {
                val at = (phoff + index.toLong() * phentsize).toInt()
                if (at < 0 || at + phentsize > bytes.size) break
                val type = leInt(bytes, at)
                val offset = leLong(bytes, at + 8)
                val vaddr = leLong(bytes, at + 16)
                val filesz = leLong(bytes, at + 32)
                val align = leLong(bytes, at + 48)
                if (type == PT_LOAD) {
                    loads += longArrayOf(vaddr, offset, filesz)
                    if (align > alignment) alignment = align
                } else if (type == PT_DYNAMIC) {
                    dynamicOffset = offset
                }
            }
            val needed = if (dynamicOffset >= 0) neededFromBytes(bytes, dynamicOffset, loads) else emptyList()
            val text = String(bytes, Charsets.ISO_8859_1)
            return facts.copy(
                loadAlignment = alignment,
                needed = needed,
                looksLikeGlibc = GLIBC_MARKERS.any { text.contains(it) },
                vulkanEntry = VULKAN_ENTRIES.firstOrNull { text.contains(it) },
            )
        }

        private fun headerFacts(header: ByteArray, size: Long): DriverFacts? {
            if (header.size < 20) return null
            val elf = header[0] == 0x7F.toByte() && header[1] == 'E'.code.toByte() &&
                header[2] == 'L'.code.toByte() && header[3] == 'F'.code.toByte()
            if (!elf) return none(size)
            return DriverFacts(
                sizeBytes = size,
                isElf = true,
                is64Bit = header[4].toInt() == 2,
                machine = leShort(header, 18),
                type = leShort(header, 16),
                loadAlignment = 0,
                needed = emptyList(),
                looksLikeGlibc = false,
                vulkanEntry = null,
            )
        }

        /** The dependency names, read from `.dynamic` and its string table. */
        private fun readNeeded(file: RandomAccessFile, dynamicOffset: Long, loads: List<LongArray>): List<String> {
            val entries = ArrayList<LongArray>()
            var at = dynamicOffset
            for (index in 0 until 4096) {
                val buffer = ByteArray(16)
                file.seek(at)
                file.readFully(buffer)
                val tag = leLong(buffer, 0)
                val value = leLong(buffer, 8)
                if (tag == 0L) break
                entries += longArrayOf(tag, value)
                at += 16
            }
            val strtabAddress = entries.firstOrNull { it[0] == DT_STRTAB }?.get(1) ?: return emptyList()
            val strsz = entries.firstOrNull { it[0] == DT_STRSZ }?.get(1) ?: 0L
            if (strsz <= 0 || strsz > 16L * 1024 * 1024) return emptyList()
            val strtabOffset = addressToOffset(strtabAddress, loads) ?: return emptyList()
            val table = ByteArray(strsz.toInt())
            file.seek(strtabOffset)
            file.readFully(table)
            return entries.filter { it[0] == DT_NEEDED }.mapNotNull { entry ->
                val index = entry[1].toInt()
                if (index < 0 || index >= table.size) null else cString(table, index)
            }.filter { it.isNotEmpty() }
        }

        private fun neededFromBytes(bytes: ByteArray, dynamicOffset: Long, loads: List<LongArray>): List<String> {
            val entries = ArrayList<LongArray>()
            var at = dynamicOffset.toInt()
            for (index in 0 until 4096) {
                if (at < 0 || at + 16 > bytes.size) break
                val tag = leLong(bytes, at)
                val value = leLong(bytes, at + 8)
                if (tag == 0L) break
                entries += longArrayOf(tag, value)
                at += 16
            }
            val strtabAddress = entries.firstOrNull { it[0] == DT_STRTAB }?.get(1) ?: return emptyList()
            val strsz = entries.firstOrNull { it[0] == DT_STRSZ }?.get(1) ?: 0L
            if (strsz <= 0 || strsz > 16L * 1024 * 1024) return emptyList()
            val strtabOffset = addressToOffset(strtabAddress, loads) ?: return emptyList()
            if (strtabOffset < 0 || strtabOffset + strsz > bytes.size) return emptyList()
            return entries.filter { it[0] == DT_NEEDED }.mapNotNull { entry ->
                val index = strtabOffset.toInt() + entry[1].toInt()
                if (index < 0 || index >= bytes.size) null else cString(bytes, index)
            }.filter { it.isNotEmpty() }
        }

        private fun addressToOffset(address: Long, loads: List<LongArray>): Long? {
            for (load in loads) {
                val vaddr = load[0]
                val offset = load[1]
                val filesz = load[2]
                if (address >= vaddr && address < vaddr + filesz) return offset + (address - vaddr)
            }
            return null
        }

        private fun cString(bytes: ByteArray, start: Int): String {
            var end = start
            while (end < bytes.size && bytes[end].toInt() != 0) end++
            return String(bytes, start, end - start, Charsets.ISO_8859_1)
        }

        /**
         * Two substring sets, scanned once in 1 MB windows with a small overlap
         * so a name that straddles a window is still found. The file may be
         * 150 MB, so it is read in chunks and the two-found case short-circuits.
         */
        private fun scan(file: RandomAccessFile, size: Long): Pair<Boolean, String> {
            var glibc = false
            var vulkan: String? = null
            val window = 1024 * 1024
            val overlap = 64
            var offset = 0L
            val buffer = ByteArray(window + overlap)
            while (offset < size) {
                val length = minOf(window.toLong(), size - offset).toInt()
                file.seek(offset)
                file.readFully(buffer, 0, length)
                val text = String(buffer, 0, length, Charsets.ISO_8859_1)
                if (GLIBC_MARKERS.any { text.contains(it) }) glibc = true
                if (vulkan == null) vulkan = VULKAN_ENTRIES.firstOrNull { text.contains(it) }
                if (glibc && vulkan != null) break
                offset += (length - overlap).coerceAtLeast(1)
                if (length < window) break
            }
            return glibc to (vulkan ?: "")
        }

        private fun leShort(bytes: ByteArray, at: Int): Int =
            (bytes[at].toInt() and 0xFF) or ((bytes[at + 1].toInt() and 0xFF) shl 8)

        private fun leInt(bytes: ByteArray, at: Int): Int =
            leShort(bytes, at) or (leShort(bytes, at + 2) shl 16)

        private fun leLong(bytes: ByteArray, at: Int): Long =
            (leInt(bytes, at).toLong() and 0xFFFFFFFFL) or
                (leInt(bytes, at + 4).toLong() shl 32)
    }
}

private const val PT_LOAD = 1
private const val PT_DYNAMIC = 2
private const val DT_NEEDED = 1L
private const val DT_STRTAB = 5L
private const val DT_STRSZ = 10L
