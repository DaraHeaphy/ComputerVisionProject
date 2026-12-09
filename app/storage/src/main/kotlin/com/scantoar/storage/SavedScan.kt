package com.scantoar.storage

import com.scantoar.shared.ReconstructionReport
import com.scantoar.shared.ReconstructionResult
import com.scantoar.shared.ScannedModel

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
