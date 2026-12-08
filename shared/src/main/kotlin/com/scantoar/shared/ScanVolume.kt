package com.scantoar.shared

/**
 * An object-local box centred on X and Z, with Y running from the support plane
 * to the top of the box. [sizeMetres] stores the full X, Y and Z dimensions.
 * [worldFromObject] is a column-major 4×4 transform with its origin at the
 * bottom centre of the box. Both coordinate frames are right-handed and Y-up.
 */
class ScanVolume(
    val worldFromObject: FloatArray,
    val sizeMetres: FloatArray,
)
