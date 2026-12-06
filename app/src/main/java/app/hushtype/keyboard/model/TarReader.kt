package app.hushtype.keyboard.model

import java.io.EOFException
import java.io.IOException
import java.io.InputStream

/** One entry of a tar archive. [path] is already normalized (no leading "./", no trailing "/"). */
class TarEntry(val path: String, val size: Long, val isFile: Boolean, val isDirectory: Boolean)

/**
 * A tiny, dependency-free reader for the tar format (ustar, GNU long names and PAX headers), which
 * is all the model archives use. Reading is strictly sequential, like the tar format itself:
 * call [nextEntry], then read that entry's bytes from [input] (at most [TarEntry.size]) with
 * [readEntry] or skip them with [skipEntry].
 */
class TarReader(private val input: InputStream) {

    private var remaining = 0L   // unread bytes of the current entry
    private var padding = 0L     // padding bytes after the current entry
    private val header = ByteArray(BLOCK)

    /** Returns the next entry, or null at the end of the archive. */
    fun nextEntry(): TarEntry? {
        skipEntry()
        var longName: String? = null
        var paxPath: String? = null
        while (true) {
            if (!readBlock(header)) return null
            if (header.all { it == 0.toByte() }) return null // end-of-archive marker

            val type = header[156].toInt().toChar()
            val size = parseSize(header)
            when (type) {
                'L' -> { // GNU long file name: the data of this entry is the name of the next one
                    longName = readSmallString(size)
                    continue
                }
                'x' -> { // PAX extended header for the next entry
                    paxPath = parsePaxPath(readSmallString(size)) ?: paxPath
                    continue
                }
                'g', 'K' -> { // global PAX header / GNU long link name: not needed
                    readSmallString(size)
                    continue
                }
            }

            val name = longName ?: paxPath ?: run {
                val base = cString(header, 0, 100)
                val prefix = if (isUstar(header)) cString(header, 345, 155) else ""
                if (prefix.isEmpty()) base else "$prefix/$base"
            }
            val isDir = type == '5' || name.endsWith("/")
            val isFile = type == '0' || type == '\u0000' || type == '7'
            remaining = if (isFile) size else 0L
            padding = if (isFile) (BLOCK - size % BLOCK) % BLOCK else 0L
            if (!isFile && size > 0) {
                // links and special entries carry no data; some writers still set a size
                remaining = 0L
                padding = 0L
            }
            return TarEntry(normalize(name), size, isFile, isDir)
        }
    }

    /** Reads bytes of the current entry. Returns -1 at the end of the entry. */
    fun readEntry(buffer: ByteArray, offset: Int, length: Int): Int {
        if (remaining <= 0L) return -1
        val n = input.read(buffer, offset, minOf(length.toLong(), remaining).toInt())
        if (n < 0) throw EOFException("Unexpected end of the archive")
        remaining -= n
        return n
    }

    /** Skips whatever is left of the current entry and its padding. */
    fun skipEntry() {
        skipFully(remaining + padding)
        remaining = 0L
        padding = 0L
    }

    private fun skipFully(count: Long) {
        var left = count
        val scratch = ByteArray(8192)
        while (left > 0) {
            val skipped = input.skip(left)
            if (skipped > 0) {
                left -= skipped
            } else {
                val n = input.read(scratch, 0, minOf(left, scratch.size.toLong()).toInt())
                if (n < 0) throw EOFException("Unexpected end of the archive")
                left -= n
            }
        }
    }

    private fun readBlock(buffer: ByteArray): Boolean {
        var read = 0
        while (read < buffer.size) {
            val n = input.read(buffer, read, buffer.size - read)
            if (n < 0) {
                if (read == 0) return false
                throw EOFException("Truncated tar header")
            }
            read += n
        }
        return true
    }

    private fun readSmallString(size: Long): String {
        if (size < 0 || size > MAX_META) throw IOException("Unreasonable tar metadata size: $size")
        val data = ByteArray(size.toInt())
        var read = 0
        while (read < data.size) {
            val n = input.read(data, read, data.size - read)
            if (n < 0) throw EOFException("Truncated tar metadata")
            read += n
        }
        skipFully((BLOCK - size % BLOCK) % BLOCK)
        return String(data, Charsets.UTF_8).trimEnd('\u0000', '\n')
    }

    private fun parsePaxPath(text: String): String? {
        // records look like "<len> path=<value>\n"
        for (line in text.split('\n')) {
            val space = line.indexOf(' ')
            if (space < 0) continue
            val record = line.substring(space + 1)
            if (record.startsWith("path=")) return record.substring(5)
        }
        return null
    }

    private fun isUstar(block: ByteArray): Boolean =
        block[257] == 'u'.code.toByte() && block[258] == 's'.code.toByte() &&
            block[259] == 't'.code.toByte() && block[260] == 'a'.code.toByte() &&
            block[261] == 'r'.code.toByte()

    private fun parseSize(block: ByteArray): Long {
        val first = block[124].toInt() and 0xFF
        if (first and 0x80 != 0) { // GNU base-256 encoding for sizes of 8 GiB or more
            var value = (first and 0x7F).toLong()
            for (i in 125 until 136) value = (value shl 8) or (block[i].toLong() and 0xFF)
            return value
        }
        val text = cString(block, 124, 12).trim()
        if (text.isEmpty()) return 0L
        return text.toLongOrNull(8) ?: throw IOException("Corrupt tar header (bad size field)")
    }

    private fun cString(block: ByteArray, offset: Int, length: Int): String {
        var end = offset
        while (end < offset + length && block[end] != 0.toByte()) end++
        return String(block, offset, end - offset, Charsets.UTF_8)
    }

    private fun normalize(name: String): String {
        var n = name.replace('\\', '/')
        while (n.startsWith("./")) n = n.substring(2)
        return n.trimEnd('/')
    }

    private companion object {
        const val BLOCK = 512
        const val MAX_META = 1L shl 20
    }
}
