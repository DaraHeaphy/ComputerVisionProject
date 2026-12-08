package com.scantoar.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.scantoar.capture.CapturedScan
import com.scantoar.capture.ScanFixtureWriter
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

internal class ScanFixtureRecorder(private val applicationContext: Context) {
    private val fixtureWriteExecutor = Executors.newSingleThreadExecutor()
    private val mainThreadHandler = Handler(Looper.getMainLooper())

    fun saveFixture(scan: CapturedScan, onSaveFinished: (Result<File>) -> Unit) {
        fixtureWriteExecutor.execute {
            val savedFixtureResult = writeFixtureInAppStorage(scan)
            mainThreadHandler.post { onSaveFinished(savedFixtureResult) }
        }
    }

    fun closeAfterQueuedWrites() {
        fixtureWriteExecutor.shutdown()
    }

    private fun writeFixtureInAppStorage(scan: CapturedScan): Result<File> = try {
        val appExternalFilesDirectory = applicationContext.getExternalFilesDir(null)
            ?: throw IOException("App-specific external storage is unavailable.")
        val fixturesDirectory = File(appExternalFilesDirectory, "fixtures")
        Result.success(ScanFixtureWriter.writeScanFixture(fixturesDirectory, scan))
    } catch (writeFailure: IOException) {
        Result.failure(writeFailure)
    } catch (storageAccessFailure: SecurityException) {
        Result.failure(storageAccessFailure)
    }
}
