package com.scantoar.storage

/** Thrown when a saved scan file is foreign, corrupted, truncated, too large or breaks the model contract. */
class ModelFileFormatException(message: String) : Exception(message)
