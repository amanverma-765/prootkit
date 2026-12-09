package com.ark.proot

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files

class TarExtractorTest {

    @Test
    fun extractsRegularFileAndBlocksPathTraversal() {
        val tempRoot = Files.createTempDirectory("tar_test").toFile()
        val dest = File(tempRoot, "rootfs").apply { mkdirs() }
        try {
            val tarBytes = buildTar(
                "etc/hello.txt" to "hello proot\n".toByteArray(),
                "../rootfs_evil/pwn.txt" to "bad\n".toByteArray(),
                "../../outside.txt" to "bad2\n".toByteArray()
            )
            TarExtractor.extract(ByteArrayInputStream(tarBytes), dest, isGzip = false)

            val okFile = File(dest, "etc/hello.txt")
            assertTrue(okFile.isFile)
            assertEquals("hello proot\n", okFile.readText())
            assertFalse(File(tempRoot, "rootfs_evil/pwn.txt").exists())
            assertFalse(File(tempRoot, "outside.txt").exists())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    @Test
    fun replacesDanglingSymlinkAndPreservesMtime() {
        val tempRoot = Files.createTempDirectory("tar_symlink_test").toFile()
        val dest = File(tempRoot, "rootfs").apply { mkdirs() }
        try {
            val linkPath = File(dest, "etc/dangling").apply { parentFile?.mkdirs() }.toPath()
            Files.createSymbolicLink(linkPath, java.nio.file.Paths.get("nonexistent_target"))

            val tarBytes = buildTar(
                "etc/dangling" to "replaced\n".toByteArray()
            )
            TarExtractor.extract(ByteArrayInputStream(tarBytes), dest, isGzip = false)

            val replaced = File(dest, "etc/dangling")
            assertTrue(replaced.isFile)
            assertEquals("replaced\n", replaced.readText())
            assertEquals(1_700_000_000_000L, replaced.lastModified())
        } finally {
            tempRoot.deleteRecursively()
        }
    }

    private fun buildTar(vararg entries: Pair<String, ByteArray>): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, data) in entries) {
            val hdr = ByteArray(512)
            val nameBytes = name.toByteArray(Charsets.UTF_8)
            System.arraycopy(nameBytes, 0, hdr, 0, minOf(nameBytes.size, 100))
            writeOctal(hdr, 100, 8, 0b110100100L) // 0644
            writeOctal(hdr, 108, 8, 0L)
            writeOctal(hdr, 116, 8, 0L)
            writeOctal(hdr, 124, 12, data.size.toLong())
            writeOctal(hdr, 136, 12, 1_700_000_000L)
            hdr[156] = '0'.code.toByte()
            // Checksum field filled with spaces before calculation
            for (i in 148 until 156) hdr[i] = ' '.code.toByte()
            var sum = 0L
            for (b in hdr) sum += (b.toInt() and 0xFF)
            writeOctal(hdr, 148, 7, sum)
            hdr[155] = 0

            out.write(hdr)
            out.write(data)
            val pad = (512 - (data.size % 512)) % 512
            if (pad > 0) out.write(ByteArray(pad))
        }
        out.write(ByteArray(1024)) // EOF blocks
        return out.toByteArray()
    }

    private fun writeOctal(buf: ByteArray, off: Int, len: Int, value: Long) {
        val s = value.toString(8).padStart(len - 1, '0')
        val bytes = s.toByteArray(Charsets.US_ASCII)
        System.arraycopy(bytes, 0, buf, off, minOf(bytes.size, len - 1))
        buf[off + len - 1] = 0
    }
}
