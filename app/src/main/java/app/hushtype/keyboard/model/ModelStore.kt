package app.hushtype.keyboard.model

import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.StandardCopyOption

/**
 * Where installed models live and whether they are complete.
 *
 * A model is installed in three steps so that an interrupted install can never look installed:
 * 1. files are extracted into a temporary folder,
 * 2. every file is checked against the exact size in the catalog and a marker file is written,
 * 3. the folder is renamed into place in one atomic operation.
 *
 * @param root normally `filesDir/models`
 */
class ModelStore(private val root: File) {

    init {
        root.mkdirs()
    }

    fun dir(spec: ModelSpec): File = File(root, spec.id)

    fun path(spec: ModelSpec, role: String): String = File(dir(spec), spec.fileName(role)).absolutePath

    /** Folder for partially downloaded archives (kept so downloads can resume). */
    val downloadsDir: File get() = File(root, ".downloads").also { it.mkdirs() }

    fun partialArchive(spec: ModelSpec): File = File(downloadsDir, "${spec.id}.tar.bz2.part")

    fun isInstalled(spec: ModelSpec): Boolean {
        val dir = dir(spec)
        if (!File(dir, MARKER).isFile) return false
        return spec.files.all { File(dir, it.name).length() == it.bytes }
    }

    /** Creates a fresh, empty temporary folder to extract [spec] into. */
    fun beginInstall(spec: ModelSpec): File {
        val tmp = tempDir(spec)
        tmp.deleteRecursively()
        if (!tmp.mkdirs()) throw IOException("Cannot create ${tmp.absolutePath}")
        return tmp
    }

    /** Verifies the extracted files and moves them into place atomically. */
    fun commit(spec: ModelSpec, tmp: File) {
        for (file in spec.files) {
            if (File(tmp, file.name).length() != file.bytes) {
                tmp.deleteRecursively()
                throw ModelInstallException("File '${file.name}' is missing or incomplete")
            }
        }
        File(tmp, MARKER).writeText("1\n")

        val target = dir(spec)
        val trash = File(root, ".trash-${spec.id}")
        trash.deleteRecursively()
        if (target.exists() && !target.renameTo(trash)) {
            tmp.deleteRecursively()
            throw IOException("Cannot replace the existing model")
        }
        try {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE)
        } catch (e: IOException) {
            if (trash.exists()) trash.renameTo(target)
            tmp.deleteRecursively()
            throw e
        }
        trash.deleteRecursively()
    }

    fun abortInstall(spec: ModelSpec) {
        tempDir(spec).deleteRecursively()
    }

    fun delete(spec: ModelSpec) {
        val target = dir(spec)
        if (target.exists()) {
            val trash = File(root, ".trash-${spec.id}")
            trash.deleteRecursively()
            if (!target.renameTo(trash)) target.deleteRecursively() else trash.deleteRecursively()
        }
        tempDir(spec).deleteRecursively()
    }

    fun deletePartial(spec: ModelSpec) {
        partialArchive(spec).delete()
    }

    /** Removes leftovers of installs that were interrupted by a crash or a killed process. */
    fun cleanupStale() {
        root.listFiles()?.forEach { f ->
            if (f.name.startsWith(".tmp-") || f.name.startsWith(".trash-")) f.deleteRecursively()
        }
    }

    fun installedBytes(): Long = ModelCatalog.all.filter { isInstalled(it) }.sumOf { it.installedBytes }

    private fun tempDir(spec: ModelSpec): File = File(root, ".tmp-${spec.id}")

    companion object {
        const val MARKER = ".hushtype-installed"
    }
}
