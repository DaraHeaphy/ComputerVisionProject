package com.scantoar.storage

import java.io.File
import java.io.IOException

/**
 * Saves and loads models as files in one directory, one `<name>.s2ar` file per model.
 *
 * On Android pass `File(context.filesDir, "models")`. That folder is private to the
 * app, needs no storage permission, and survives app restarts. The class itself
 * has no Android code, so it is unit-tested on the laptop.
 */
class ModelStore(private val dir: File) {
    /** One row of the "saved models" list. */
    data class Entry(val name: String, val sizeBytes: Long, val modifiedMs: Long)

    /**
     * Saves [stored] as [name], replacing any model with the same name.
     *
     * The bytes go to `<name>.s2ar.tmp` first and are only renamed to `<name>.s2ar`
     * once fully written. If the app crashes halfway, only the .tmp file is broken,
     * and [list] ignores .tmp files, so the user never sees a half-saved model.
     */
    fun save(name: String, stored: StoredModel): File {
        val safeName = sanitise(name)
        if (!dir.isDirectory && !dir.mkdirs()) throw IOException("Cannot create $dir")
        val target = File(dir, safeName + EXT)
        val temporary = File(dir, safeName + EXT + ".tmp")

        temporary.writeBytes(ModelCodec.encode(stored))
        // On Windows renameTo fails if the target exists, so remove the old file first.
        if (target.exists() && !target.delete()) throw IOException("Cannot replace $target")
        if (!temporary.renameTo(target)) throw IOException("Cannot move $temporary to $target")
        return target
    }

    /**
     * Loads the model saved as [name].
     * @throws IOException if there is no such model.
     * @throws ModelFormatException if the file exists but is damaged.
     */
    fun load(name: String): StoredModel {
        val file = File(dir, sanitise(name) + EXT)
        if (!file.isFile) throw IOException("No saved model called $name")
        return ModelCodec.decode(file.readBytes())
    }

    /** All saved models, newest first. */
    fun list(): List<Entry> {
        // listFiles returns null (not an empty array) if the folder does not exist yet.
        val files = dir.listFiles() ?: return emptyList()
        val entries = ArrayList<Entry>()
        for (f in files) {
            if (f.isFile && f.name.endsWith(EXT)) { // ".s2ar.tmp" does not end with ".s2ar", so it is skipped
                entries += Entry(f.name.removeSuffix(EXT), f.length(), f.lastModified())
            }
        }
        return entries.sortedByDescending { it.modifiedMs }
    }

    /** Deletes the model saved as [name]. Returns false if it did not exist. */
    fun delete(name: String): Boolean = File(dir, sanitise(name) + EXT).delete()

    /**
     * Turns a user-typed name into a safe file name: every character other than
     * letters, digits, '.', '_' and '-' becomes '_', so "shoe scan #1" -> "shoe_scan__1".
     * This also stops names like "../../secret" escaping the models folder.
     */
    private fun sanitise(name: String): String {
        val safe = name.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").take(64)
        require(safe.isNotEmpty() && safe != "." && safe != "..") { "Invalid model name '$name'" }
        return safe
    }

    companion object {
        const val EXT = ".s2ar"
    }
}
