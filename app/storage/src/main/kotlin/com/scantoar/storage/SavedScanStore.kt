package com.scantoar.storage

import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException

data class SavedScanListing(val scanName: String, val fileSizeBytes: Long, val lastModifiedEpochMilliseconds: Long)

/**
 * One `<encoded name>.s2ar` file per saved scan in [savedScansDirectory]. On Android pass
 * `File(context.filesDir, "models")`: private to the app, no storage permission, survives restarts.
 * Every distinct scan name gets its own file, and listings return the names exactly as they were saved.
 */
class SavedScanStore(private val savedScansDirectory: File) {

    /** Replaces any scan with the same name. Writes a temporary file first so a crash never leaves half a file. */
    fun saveScan(scanName: String, savedScan: SavedScan): File {
        val encodedScanFileName = convertScanNameToEncodedFileName(scanName)
        if (!savedScansDirectory.isDirectory && !savedScansDirectory.mkdirs()) {
            throw IOException("Cannot create $savedScansDirectory")
        }
        val finalScanFile = File(savedScansDirectory, encodedScanFileName + SAVED_SCAN_FILE_EXTENSION)
        val partiallyWrittenScanFile = File(savedScansDirectory, encodedScanFileName + PARTIAL_FILE_EXTENSION)

        partiallyWrittenScanFile.writeBytes(ScannedModelBinaryCodec.encodeSavedScanToBytes(savedScan))
        replaceFileWithoutEverLosingBoth(partiallyWrittenScanFile, finalScanFile)
        return finalScanFile
    }

    /**
     * @throws IOException if no scan has this name.
     * @throws ModelFileFormatException if the file exists but is damaged.
     */
    fun loadScan(scanName: String): SavedScan {
        val scanFile = File(savedScansDirectory, convertScanNameToEncodedFileName(scanName) + SAVED_SCAN_FILE_EXTENSION)
        if (!scanFile.isFile) throw IOException("No saved scan called $scanName")
        return ScannedModelBinaryCodec.decodeSavedScanFromBytes(scanFile.readBytes())
    }

    fun listSavedScansNewestFirst(): List<SavedScanListing> {
        val filesInDirectory = savedScansDirectory.listFiles() ?: return emptyList()
        return filesInDirectory.filter { file -> file.isFile && file.name.endsWith(SAVED_SCAN_FILE_EXTENSION) }
            .mapNotNull { scanFile ->
                val encodedScanFileName = scanFile.name.removeSuffix(SAVED_SCAN_FILE_EXTENSION)
                val scanName = convertEncodedFileNameToScanNameOrNull(encodedScanFileName) ?: return@mapNotNull null
                SavedScanListing(scanName, scanFile.length(), scanFile.lastModified())
            }.sortedByDescending { listing -> listing.lastModifiedEpochMilliseconds }
    }

    /** Returns false when no scan had this name. */
    fun deleteScan(scanName: String): Boolean =
        File(savedScansDirectory, convertScanNameToEncodedFileName(scanName) + SAVED_SCAN_FILE_EXTENSION).delete()

    // On Android and Linux renameTo replaces the target in one atomic step. Windows refuses to rename onto an
    // existing file, so there the old file is moved aside first and only deleted once the new one is in place.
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

    /**
     * Letters, digits, '_' and '-' are kept; every other character becomes '%' and its UTF-8 bytes in hex.
     * The mapping is reversible, so two different names never share a file, and no name can contain a path
     * separator or be "." or "..".
     */
    private fun convertScanNameToEncodedFileName(scanName: String): String {
        require(scanName.isNotBlank()) { "Scan name must not be blank" }
        val encodedFileName = StringBuilder()
        for (utf8Byte in scanName.toByteArray(Charsets.UTF_8)) {
            val byteValue = utf8Byte.toInt() and 0xFF
            val byteAsCharacter = byteValue.toChar()
            val keptAsIs = byteValue < 0x80 && (byteAsCharacter.isLetterOrDigit() || byteAsCharacter in "_-")
            if (keptAsIs) encodedFileName.append(byteAsCharacter) else encodedFileName.append("%%%02X".format(byteValue))
        }
        require(encodedFileName.length <= MAXIMUM_ENCODED_FILE_NAME_LENGTH) { "Scan name '$scanName' is too long" }
        return encodedFileName.toString()
    }

    private fun convertEncodedFileNameToScanNameOrNull(encodedFileName: String): String? {
        val utf8Bytes = ByteArrayOutputStream()
        var characterIndex = 0
        while (characterIndex < encodedFileName.length) {
            val character = encodedFileName[characterIndex]
            if (character == '%') {
                if (characterIndex + 2 > encodedFileName.lastIndex) return null
                val byteValue =
                    encodedFileName.substring(characterIndex + 1, characterIndex + 3).toIntOrNull(16) ?: return null
                utf8Bytes.write(byteValue)
                characterIndex += 3
            } else {
                utf8Bytes.write(character.code)
                characterIndex += 1
            }
        }
        return utf8Bytes.toString(Charsets.UTF_8.name())
    }

    companion object {
        const val SAVED_SCAN_FILE_EXTENSION = ".s2ar"
        private const val PARTIAL_FILE_EXTENSION = ".s2ar.partial"
        private const val PREVIOUS_VERSION_FILE_EXTENSION = ".previous"
        private const val MAXIMUM_ENCODED_FILE_NAME_LENGTH = 200
    }
}
