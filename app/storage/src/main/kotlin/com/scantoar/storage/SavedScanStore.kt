package com.scantoar.storage

import java.io.File
import java.io.IOException

/** A saved scan as shown in the library list: its name, file size and last-modified time. */
data class SavedScanListing(val scanName: String, val fileSizeBytes: Long, val lastModifiedEpochMilliseconds: Long)

/**
 * One `<encoded name>.s2ar` file per saved scan in [savedScansDirectory]. On Android pass
 * `File(context.filesDir, "models")`: private to the app, no storage permission, survives restarts.
 * Every distinct scan name gets its own file, and listings return the names exactly as they were saved.
 */
class SavedScanStore(private val savedScansDirectory: File) {

    /** Replaces any scan with the same name. Writes a temporary file first so a crash never leaves half a file. */
    fun saveScan(scanName: String, savedScan: SavedScan): File {
        val finalScanFile = findSavedScanFile(scanName)
        if (!savedScansDirectory.isDirectory && !savedScansDirectory.mkdirs()) {
            throw IOException("Cannot create $savedScansDirectory")
        }
        val partiallyWrittenScanFile = File(finalScanFile.path + PARTIAL_FILE_EXTENSION)

        partiallyWrittenScanFile.writeBytes(ScannedModelBinaryCodec.encodeSavedScanToBytes(savedScan))
        replaceFileWithoutEverLosingBoth(partiallyWrittenScanFile, finalScanFile)
        return finalScanFile
    }

    /**
     * @throws IOException if no scan has this name.
     * @throws ModelFileFormatException if the file exists but is damaged.
     */
    fun loadScan(scanName: String): SavedScan {
        val scanFile = findSavedScanFile(scanName)
        if (!scanFile.isFile) throw IOException("No saved scan called $scanName")
        return ScannedModelBinaryCodec.decodeSavedScanFromBytes(scanFile.readBytes())
    }

    /** Lists every saved scan, most recently modified first. Files whose names cannot be decoded are skipped. */
    fun listSavedScansNewestFirst(): List<SavedScanListing> {
        val filesInDirectory = savedScansDirectory.listFiles() ?: return emptyList()
        return filesInDirectory.filter { file -> file.isFile && file.name.endsWith(SAVED_SCAN_FILE_EXTENSION) }
            .mapNotNull { scanFile ->
                val encodedScanFileName = scanFile.name.removeSuffix(SAVED_SCAN_FILE_EXTENSION)
                val scanName = ReversibleScanNameEncoding.convertEncodedFileNameToScanNameOrNull(encodedScanFileName)
                    ?: return@mapNotNull null
                SavedScanListing(scanName, scanFile.length(), scanFile.lastModified())
            }.sortedByDescending { listing -> listing.lastModifiedEpochMilliseconds }
    }

    /** Returns false when no scan had this name. */
    fun deleteScan(scanName: String): Boolean = findSavedScanFile(scanName).delete()

    /** The file a scan with [scanName] is stored in, whether or not it exists. */
    private fun findSavedScanFile(scanName: String) = File(
        savedScansDirectory,
        ReversibleScanNameEncoding.convertScanNameToEncodedFileName(scanName) + SAVED_SCAN_FILE_EXTENSION,
    )

    /**
     * Moves [newContentFile] onto [targetFile] so that at least one complete version always exists.
     * On Android and Linux renameTo replaces the target in one atomic step. Windows refuses to rename onto an
     * existing file, so there the old file is moved aside first and only deleted once the new one is in place.
     */
    private fun replaceFileWithoutEverLosingBoth(newContentFile: File, targetFile: File) {
        if (newContentFile.renameTo(targetFile)) return
        val previousVersionFile = File(targetFile.path + PREVIOUS_VERSION_FILE_EXTENSION)
        previousVersionFile.delete()
        if (targetFile.exists() && !targetFile.renameTo(previousVersionFile)) {
            throw IOException("Cannot replace $targetFile")
        }
        if (!newContentFile.renameTo(targetFile)) {
            previousVersionFile.renameTo(targetFile)
            throw IOException("Cannot move $newContentFile to $targetFile")
        }
        previousVersionFile.delete()
    }

    companion object {
        const val SAVED_SCAN_FILE_EXTENSION = ".s2ar"
        private const val PARTIAL_FILE_EXTENSION = ".partial"
        private const val PREVIOUS_VERSION_FILE_EXTENSION = ".previous"
    }
}
