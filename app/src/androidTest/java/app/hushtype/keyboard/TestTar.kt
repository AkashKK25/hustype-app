package app.hushtype.keyboard

import app.hushtype.keyboard.model.Arch
import app.hushtype.keyboard.model.Family
import app.hushtype.keyboard.model.Mode
import app.hushtype.keyboard.model.ModelFile
import app.hushtype.keyboard.model.ModelSpec
import org.apache.commons.compress.compressors.bzip2.BZip2CompressorOutputStream
import java.io.ByteArrayOutputStream

/** Builds tar archives in memory for tests. A null content means "directory". */
object TestTar {

    fun build(entries: List<Pair<String, ByteArray?>>, longNames: Boolean = false): ByteArray {
        val out = ByteArrayOutputStream()
        for ((name, content) in entries) {
            if (longNames && name.length > 100) {
                val data = (name + "\u0000").toByteArray()
                out.write(header("././@LongLink", data.size.toLong(), 'L'))
                out.write(data)
                pad(out, data.size)
                out.write(header(name.take(99), content?.size?.toLong() ?: 0L, if (content == null) '5' else '0'))
            } else {
                out.write(header(name, content?.size?.toLong() ?: 0L, if (content == null) '5' else '0'))
            }
            if (content != null) {
                out.write(content)
                pad(out, content.size)
            }
        }
        out.write(ByteArray(1024)) // end-of-archive
        return out.toByteArray()
    }

    fun bzip2(data: ByteArray): ByteArray {
        val out = ByteArrayOutputStream()
        BZip2CompressorOutputStream(out).use { it.write(data) }
        return out.toByteArray()
    }

    private fun pad(out: ByteArrayOutputStream, size: Int) {
        val rem = size % 512
        if (rem != 0) out.write(ByteArray(512 - rem))
    }

    private fun header(name: String, size: Long, type: Char): ByteArray {
        val h = ByteArray(512)
        fun put(offset: Int, text: String, length: Int) {
            val bytes = text.toByteArray()
            System.arraycopy(bytes, 0, h, offset, minOf(bytes.size, length))
        }
        put(0, name, 100)
        put(100, "0000644\u0000", 8)
        put(108, "0000000\u0000", 8)
        put(116, "0000000\u0000", 8)
        put(124, String.format("%011o\u0000", size), 12)
        put(136, "00000000000\u0000", 12)
        for (i in 148 until 156) h[i] = ' '.code.toByte()
        h[156] = type.code.toByte()
        put(257, "ustar\u0000", 6)
        put(263, "00", 2)
        val sum = h.sumOf { it.toInt() and 0xFF }
        put(148, String.format("%06o\u0000 ", sum), 8)
        return h
    }

    fun spec(base: String, files: Map<String, ByteArray>): ModelSpec = ModelSpec(
        id = "fake",
        name = "Fake model",
        family = Family.MOONSHINE,
        mode = Mode.OFFLINE,
        arch = Arch.MOONSHINE_V2,
        summary = "",
        languages = "",
        license = "",
        archiveBase = base,
        archiveBytes = 0,
        sha256 = "",
        files = files.map { ModelFile(it.key, it.key, it.value.size.toLong()) },
        minRamMb = 0,
        recommendedRamMb = 0,
    )
}
