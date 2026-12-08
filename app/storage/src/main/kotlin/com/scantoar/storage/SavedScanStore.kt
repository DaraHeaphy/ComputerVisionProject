package com.scantoar.storage

import java.io.File
import java.io.IOException

data class SavedScanListing(val scanName: String, val fileSizeBytes: Long, val lastModifiedEpochMilliseconds: Long)

/**
 * One `<name>.s2ar` file per saved scan in [savedScansDirectory]. On Android pass
 * `File(context.filesDir, "models")`: private to the app, no storage permission, survives restarts.
 */
class SavedScanStore(private val savedScansDirectory: File) {

    /** Replaces any scan with the same name. Writes a temporary file first so a crash never leaves half a file. */
    fun saveScan(scanName: String, savedScan: SavedScan): File {
        val safeFileName = convertScanNameToSafeFileName(scanName)
        if (!savedScansDirectory.isDirectory && !savedScansDirectory.mkdirs()) {
            throw IOException("Cannot create $savedScansDirectory")
        }
        val finalScanFile = File(savedScansDirectory, safeFileName + SAVED_SCAN_FILE_EXTENSION)
        val partiallyWrittenScanFile = File(savedScansDirectory, safeFileName + SAVED_SCAN_FILE_EXTENSION + ".tmp")

        partiallyWrittenScanFile.writeBytes(ScannedModelBinaryCodec.encodeSavedScanToBytes(savedScan))
        if (finalScanFile.exists() && !finalScanFile.delete()) throw IOException("Cannot replace $finalScanFile")
        if (!partiallyWrittenScanFile.renameTo(finalScanFile)) {
            throw IOException("Cannot move $partiallyWrittenScanFile to $finalScanFile")
        }
        return finalScanFile
    }

    /**
     * @throws IOException if no scan has this name.
     * @throws ModelFileFormatException if the file exists but is damaged.
     */
    fun loadScan(scanName: String): SavedScan {
        val scanFile = File(savedScansDirectory, convertScanNameToSafeFileName(scanName) + SAVED_SCAN_FILE_EXTENSION)
        if (!scanFile.isFile) throw IOException("No saved scan called $scanName")
        return ScannedModelBinaryCodec.decodeSavedScanFromBytes(scanFile.readBytes())
    }

    fun listSavedScansNewestFirst(): List<SavedScanListing> {
        val filesInDirectory = savedScansDirectory.listFiles() ?: return emptyList()
        return filesInDirectory
            .filter { file -> file.isFile && file.name.endsWith(SAVED_SCAN_FILE_EXTENSION) }
            .map { scanFile ->
                SavedScanListing(scanFile.name.removeSuffix(SAVED_SCAN_FILE_EXTENSION), scanFile.length(), scanFile.lastModified())
            }
            .sortedByDescending { listing -> listing.lastModifiedEpochMilliseconds }
    }

    /** Returns false when no scan had this name. */
    fun deleteScan(scanName: String): Boolean =
        File(savedScansDirectory, convertScanNameToSafeFileName(scanName) + SAVED_SCAN_FILE_EXTENSION).delete()

    // Replacing everything except letters, digits, '.', '_' and '-' also stops names like "../x" leaving the folder.
    private fun convertScanNameToSafeFileName(scanName: String): String {
        val safeFileName = scanName.trim().replace(Regex("[^A-Za-z0-9._-]"), "_").take(MAXIMUM_FILE_NAME_LENGTH)
        require(safeFileName.isNotEmpty() && safeFileName != "." && safeFileName != "..") { "Invalid scan name '$scanName'" }
        return safeFileName
    }

    companion object {
        const val SAVED_SCAN_FILE_EXTENSION = ".s2ar"
        private const val MAXIMUM_FILE_NAME_LENGTH = 64
    }
}
