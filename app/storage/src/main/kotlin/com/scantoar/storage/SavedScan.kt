package com.scantoar.storage

import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ReconstructionResult
import com.scantoar.shared.ScannedModel

/**
 * A scan as stored on the phone: the model, its reconstruction report (if any) and when it was created.
 *
 * @property createdAtEpochMilliseconds creation time as milliseconds since 1970-01-01 UTC.
 */
class SavedScan(
    val model: ScannedModel,
    val reconstructionReport: ReconstructionReport?,
    val createdAtEpochMilliseconds: Long,
) {
    constructor(reconstructionResult: ReconstructionResult, createdAtEpochMilliseconds: Long) : this(
        reconstructionResult.model,
        reconstructionResult.report,
        createdAtEpochMilliseconds
    )
}
