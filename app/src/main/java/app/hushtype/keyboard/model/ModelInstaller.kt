package app.hushtype.keyboard.model

import org.apache.commons.compress.compressors.bzip2.BZip2CompressorInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.security.MessageDigest

/** Counts the bytes that are read through it (used to show install progress). */
private class CountingInputStream(inner: InputStream, private val onCount: (Long) -> Unit) :
    FilterInputStream(inner) {
    private var count = 0L

    override fun read(): Int {
        val b = super.read()
        if (b >= 0) onCount(++count)
        return b
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        val n = super.read(b, off, len)
        if (n > 0) {
            count += n
            onCount(count)
        }
        return n
    }

    override fun skip(n: Long): Long {
        val skipped = super.skip(n)
        if (skipped > 0) {
            count += skipped
            onCount(count)
        }
        return skipped
    }

    override fun markSupported(): Boolean = false
}

object Hashing {
    fun sha256(file: File, isCancelled: () -> Boolean = { false }): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { input ->
            val buffer = ByteArray(256 * 1024)
            while (true) {
                if (isCancelled()) throw InstallCancelledException()
                val n = input.read(buffer)
                if (n < 0) break
                digest.update(buffer, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }
}

/** Turns a model archive (".tar.bz2") into an installed model folder. */
class ModelInstaller(private val store: ModelStore) {

    /**
     * Extracts [archive] (a stream of the compressed .tar.bz2 bytes) and installs it as [spec].
     *
     * @param totalBytes size of the compressed archive if known, used for progress; 0 if unknown
     * @param onProgress receives 0.0..1.0 (only meaningful when [totalBytes] > 0)
     */
    fun install(
        archive: InputStream,
        spec: ModelSpec,
        totalBytes: Long,
        isCancelled: () -> Boolean,
        onProgress: (Float) -> Unit,
    ) {
        val tmp = store.beginInstall(spec)
        try {
            val counted = CountingInputStream(archive.buffered(256 * 1024)) { read ->
                if (totalBytes > 0) onProgress((read.toFloat() / totalBytes).coerceIn(0f, 1f))
            }
            val tar = try {
                BZip2CompressorInputStream(counted)
            } catch (e: IOException) {
                throw ModelInstallException("This file is not a .tar.bz2 archive", e)
            }
            tar.use {
                ModelArchive.extract(it, spec, tmp, isCancelled)
            }
            store.commit(spec, tmp)
        } catch (t: Throwable) {
            store.abortInstall(spec)
            throw t
        }
    }
}
