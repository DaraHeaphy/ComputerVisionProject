package com.scantoar.storage

import java.io.ByteArrayOutputStream

/** Converts user-chosen scan names to safe file names and back, without two names ever sharing a file. */
internal object ReversibleScanNameEncoding {
    private const val MAXIMUM_ENCODED_FILE_NAME_LENGTH = 200

    /**
     * Lowercase ASCII letters, digits, '_' and '-' are kept; every other character becomes '%' and its UTF-8
     * bytes in hex. Uppercase letters are encoded too, so "Mug" and "mug" stay separate files on case-insensitive
     * file systems. The mapping is reversible, so two different names never share a file, and no name can
     * contain a path separator or be "." or "..".
     */
    fun convertScanNameToEncodedFileName(scanName: String): String {
        require(scanName.isNotBlank()) { "Scan name must not be blank" }
        val encodedFileName = StringBuilder()
        for (utf8Byte in scanName.toByteArray(Charsets.UTF_8)) {
            val byteValue = utf8Byte.toInt() and 0xFF
            val byteAsCharacter = byteValue.toChar()
            val keptAsIs = byteAsCharacter in 'a'..'z' || byteAsCharacter in '0'..'9' || byteAsCharacter in "_-"
            if (keptAsIs) encodedFileName.append(byteAsCharacter) else encodedFileName.append("%%%02X".format(byteValue))
        }
        require(encodedFileName.length <= MAXIMUM_ENCODED_FILE_NAME_LENGTH) { "Scan name '$scanName' is too long" }
        return encodedFileName.toString()
    }

    /** Reverses [convertScanNameToEncodedFileName]; returns null for a malformed %XX escape. */
    fun convertEncodedFileNameToScanNameOrNull(encodedFileName: String): String? {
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
}
