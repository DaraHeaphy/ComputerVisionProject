package com.scantoar.session

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.scantoar.capture.CapturedScan
import com.scantoar.capture.ScanFixtureWriter
import java.io.File
import java.io.IOException
import java.util.concurrent.Executors

/** Saves captured scans as fixtures in the app's external files folder, so they can be copied to a laptop for testing. */
internal class ScanFixtureRecorder(private val applicationContext: Context) {
    private val mainThreadHandler = Handler(Looper.getMainLooper())

    /** Writes [scan] on a background thread and reports the fixture directory, or the failure, on the main thread. */
    fun saveFixture(scan: CapturedScan, onSaveFinished: (Result<File>) -> Unit) {
        fixtureWriteExecutor.execute {
            val savedFixtureResult = writeFixtureInAppStorage(scan)
            mainThreadHandler.post { onSaveFinished(savedFixtureResult) }
        }
    }

    /** Writes the fixture under <external files>/fixtures, turning storage errors into a failed result. */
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

    private companion object {
        val fixtureWriteExecutor = Executors.newSingleThreadExecutor()
    }
}
