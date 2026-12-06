package app.hushtype.keyboard.model

import java.io.File
import java.io.IOException
import java.io.InputStream

/** Thrown when the user (or the system) cancels an install. */
class InstallCancelledException : IOException("Cancelled")

/** Thrown when an archive is not what we expected. [message] is safe to show to the user. */
class ModelInstallException(message: String, cause: Throwable? = null) : IOException(message, cause)

/** Pure calculations about disk space (kept free of Android classes so they can be unit tested). */
object DiskSpace {
    /** Extra room so the phone does not end up completely full. */
    const val MARGIN_BYTES = 128L * 1024 * 1024

    /** Space needed to download [spec] (the archive stays on disk until it has been extracted). */
    fun requiredForDownload(spec: ModelSpec, alreadyDownloaded: Long): Long =
        maxOf(0L, spec.archiveBytes - alreadyDownloaded) + spec.installedBytes + MARGIN_BYTES

    /** Space needed to import an archive (it is streamed from the picked file, not copied). */
    fun requiredForImport(spec: ModelSpec): Long = spec.installedBytes + MARGIN_BYTES
}

/**
 * Extracts exactly the files a model needs from a (decompressed) tar stream.
 *
 * Safety properties: only files that sit directly in the archive's top folder and are named in the
 * [ModelSpec] are written, so a hostile archive cannot write outside [targetDir]; sizes are checked
 * against the catalog, so truncated or wrong archives are rejected before anything is activated.
 */
object ModelArchive {

    fun extract(
        tarStream: InputStream,
        spec: ModelSpec,
        targetDir: File,
        isCancelled: () -> Boolean = { false },
        onProgress: () -> Unit = {},
    ) {
        if (!targetDir.isDirectory && !targetDir.mkdirs()) {
            throw ModelInstallException("Cannot create the model folder")
        }
        val reader = TarReader(tarStream)
        val wanted = spec.fileNames
        val written = HashSet<String>()
        val prefix = spec.archiveBase + "/"
        val buffer = ByteArray(64 * 1024)

        while (true) {
            if (isCancelled()) throw InstallCancelledException()
            val entry = try {
                reader.nextEntry()
            } catch (e: IOException) {
                throw ModelInstallException("The archive is damaged or incomplete", e)
            } ?: break

            if (!entry.isFile || !entry.path.startsWith(prefix)) continue
            val name = entry.path.substring(prefix.length)
            if (name !in wanted || name in written) continue

            val expected = spec.expectedSize(name)
            if (expected != null && entry.size != expected) {
                throw ModelInstallException("File '$name' has the wrong size: this is not the expected model archive")
            }

            val out = File(targetDir, name)
            out.outputStream().buffered(buffer.size).use { sink ->
                while (true) {
                    if (isCancelled()) throw InstallCancelledException()
                    val n = try {
                        reader.readEntry(buffer, 0, buffer.size)
                    } catch (e: IOException) {
                        throw ModelInstallException("The archive is damaged or incomplete", e)
                    }
                    if (n < 0) break
                    sink.write(buffer, 0, n)
                    onProgress()
                }
            }
            if (expected != null && out.length() != expected) {
                throw ModelInstallException("File '$name' is incomplete")
            }
            written.add(name)
        }

        val missing = wanted - written
        if (missing.isNotEmpty()) {
            throw ModelInstallException(
                "This archive does not contain ${spec.name}: missing ${missing.sorted().joinToString(", ")}",
            )
        }
    }
}
