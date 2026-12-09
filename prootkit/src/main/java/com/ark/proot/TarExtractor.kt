package com.ark.proot

import android.system.ErrnoException
import android.system.Os
import java.io.BufferedInputStream
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream

internal object TarExtractor {
    private const val MAX_META_SIZE = 1024L * 1024L

    fun extract(raw: InputStream, dest: File, isGzip: Boolean) {
        val stream = if (isGzip) GZIPInputStream(raw, 65536) else raw
        val bis = BufferedInputStream(stream, 65536)
        val hdr = ByteArray(512)
        var nextLongName: String? = null
        var nextLongLink: String? = null
        var paxPath: String? = null
        var paxLinkPath: String? = null
        val hardlinks = mutableListOf<Pair<File, File>>()
        val buf = ByteArray(65536)
        val destCanonical = dest.canonicalPath
        val destPrefix = if (destCanonical.endsWith(File.separator)) destCanonical else destCanonical + File.separator

        while (readExact(bis, hdr, 512) == 512) {
            if (hdr.all { it == 0.toByte() }) break
            val type = hdr[156].toInt().toChar()
            var name = parseTarString(hdr, 0, 100)
            val prefix = parseTarString(hdr, 345, 155)
            if (prefix.isNotEmpty()) name = "$prefix/$name"
            var linkName = parseTarString(hdr, 157, 100)
            val size = parseTarOctal(hdr, 124, 12)
            val mtimeSec = parseTarOctal(hdr, 136, 12)
            val mode = parseTarOctal(hdr, 100, 8).toInt() and 0x1FF

            if (type == 'L' || type == 'K' || type == 'x' || type == 'g') {
                require(size in 0L..MAX_META_SIZE) { "Tar metadata entry too large: $size" }
                val meta = ByteArray(size.toInt())
                if (size > 0) readExact(bis, meta, meta.size)
                skipPadding(bis, size)
                val text = String(meta, Charsets.UTF_8).trimEnd('\u0000', '\n')
                when (type) {
                    'L' -> nextLongName = text
                    'K' -> nextLongLink = text
                    'x' -> {
                        val parsed = parsePax(meta)
                        parsed["path"]?.let { paxPath = it }
                        parsed["linkpath"]?.let { paxLinkPath = it }
                    }
                }
                continue
            }

            if (paxPath != null) { name = paxPath!!; paxPath = null }
            else if (nextLongName != null) { name = nextLongName; nextLongName = null }
            if (paxLinkPath != null) { linkName = paxLinkPath!!; paxLinkPath = null }
            else if (nextLongLink != null) { linkName = nextLongLink; nextLongLink = null }

            val clean = name.removePrefix("./").trimStart('/')
            if (clean.isEmpty() || clean == ".") {
                skipDataAndPad(bis, size)
                continue
            }
            val outFile = File(dest, clean)
            val outCanonical = outFile.canonicalPath
            if (outCanonical != destCanonical && !outCanonical.startsWith(destPrefix)) {
                skipDataAndPad(bis, size)
                continue
            }

            when (type) {
                '5' -> {
                    outFile.mkdirs()
                    // Keep owner rwx so 0555/0444 directories do not block subsequent child extraction
                    try { Os.chmod(outFile.absolutePath, mode or 448) } catch (_: Throwable) {}
                    skipDataAndPad(bis, size)
                }
                '2' -> {
                    outFile.parentFile?.mkdirs()
                    outFile.delete()
                    try { Os.symlink(linkName, outFile.absolutePath) } catch (_: Throwable) {}
                    skipDataAndPad(bis, size)
                }
                '1' -> {
                    outFile.parentFile?.mkdirs()
                    val target = File(dest, linkName.removePrefix("./").trimStart('/'))
                    val targetCanonical = target.canonicalPath
                    if (targetCanonical == destCanonical || targetCanonical.startsWith(destPrefix)) {
                        hardlinks.add(target to outFile)
                    }
                    skipDataAndPad(bis, size)
                }
                '0', '\u0000' -> {
                    outFile.parentFile?.mkdirs()
                    outFile.delete()
                    FileOutputStream(outFile).use { fos ->
                        var rem = size
                        while (rem > 0) {
                            val chunk = minOf(rem, buf.size.toLong()).toInt()
                            val r = readExact(bis, buf, chunk)
                            if (r <= 0) break
                            fos.write(buf, 0, r)
                            rem -= r
                        }
                    }
                    skipPadding(bis, size)
                    try { Os.chmod(outFile.absolutePath, mode) } catch (_: Throwable) {}
                    if (mtimeSec > 0L) {
                        outFile.setLastModified(mtimeSec * 1000L)
                    }
                }
                else -> skipDataAndPad(bis, size)
            }
        }

        for ((target, linkFile) in hardlinks) {
            if (!target.exists()) continue
            if (linkFile.exists()) linkFile.delete()
            try {
                Os.link(target.absolutePath, linkFile.absolutePath)
            } catch (_: ErrnoException) {
                target.copyTo(linkFile, overwrite = true)
            }
        }
    }

    private fun readExact(ins: InputStream, dst: ByteArray, len: Int): Int {
        var off = 0
        while (off < len) {
            val r = ins.read(dst, off, len - off)
            if (r <= 0) break
            off += r
        }
        return off
    }

    private fun skipDataAndPad(ins: InputStream, size: Long) {
        val rem = size + ((512L - (size % 512L)) % 512L)
        var left = rem
        val scratch = ByteArray(4096)
        while (left > 0) {
            val r = ins.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
            if (r <= 0) break
            left -= r
        }
    }

    private fun skipPadding(ins: InputStream, size: Long) {
        val pad = (512L - (size % 512L)) % 512L
        if (pad > 0) {
            val scratch = ByteArray(pad.toInt())
            readExact(ins, scratch, pad.toInt())
        }
    }

    private fun parseTarString(buf: ByteArray, off: Int, len: Int): String {
        var end = off
        val max = off + len
        while (end < max && buf[end] != 0.toByte()) end++
        return String(buf, off, end - off, Charsets.UTF_8)
    }

    private fun parseTarOctal(buf: ByteArray, off: Int, len: Int): Long {
        var v = 0L
        for (i in off until off + len) {
            val b = buf[i].toInt() and 0xFF
            if (b == 0 || b == ' '.code) {
                if (v != 0L) break
                continue
            }
            if (b in '0'.code..'7'.code) {
                v = (v shl 3) or (b - '0'.code).toLong()
            }
        }
        return v
    }

    private fun parsePax(meta: ByteArray): Map<String, String> {
        val out = mutableMapOf<String, String>()
        val s = String(meta, Charsets.UTF_8)
        var idx = 0
        while (idx < s.length) {
            val sp = s.indexOf(' ', idx)
            if (sp <= idx) break
            val recLen = s.substring(idx, sp).toIntOrNull() ?: break
            val end = (idx + recLen).coerceAtMost(s.length)
            val rec = s.substring(sp + 1, end).trimEnd('\n')
            val eq = rec.indexOf('=')
            if (eq > 0) out[rec.substring(0, eq)] = rec.substring(eq + 1)
            idx = end
        }
        return out
    }
}
