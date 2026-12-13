package com.scantoar.session

import android.app.Activity
import android.app.AlertDialog
import android.content.Intent
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import com.scantoar.R
import com.scantoar.storage.SavedScanListing
import com.scantoar.storage.SavedScanStore
import java.io.File
import java.text.DateFormat
import java.util.Date
import java.util.concurrent.Executors

/** The start screen: starts a new scan, opens the saved-scan library, or shows scanning tips. */
class HomeActivity : Activity() {
    private val libraryWorker = Executors.newSingleThreadExecutor()
    private var isShowingLibrary = false
    private var libraryRequest = 0

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        isShowingLibrary = savedInstanceState?.getBoolean(LIBRARY_OPEN) == true
        if (!isShowingLibrary) showHome()
    }

    override fun onResume() {
        super.onResume()
        if (isShowingLibrary) showLibrary()
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putBoolean(LIBRARY_OPEN, isShowingLibrary)
        super.onSaveInstanceState(outState)
    }

    @Deprecated("Kept for Android versions below the predictive back API")
    override fun onBackPressed() {
        if (isShowingLibrary) showHome() else super.onBackPressed()
    }

    override fun onDestroy() {
        libraryWorker.shutdownNow()
        super.onDestroy()
    }

    /** Shows the logo, a short description and the main actions. */
    private fun showHome() {
        isShowingLibrary = false
        val content = showPage()
        content.gravity = Gravity.CENTER_VERTICAL
        content.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.obi_juan_scanobi_logo)
                contentDescription = getString(R.string.app_name)
                scaleType = ImageView.ScaleType.FIT_CENTER
            },
            LinearLayout.LayoutParams(MATCH_PARENT, ScanUi.dp(this, 250)),
        )
        content.addView(
            ScanUi.text(this, 16f, ScanUi.SECONDARY_TEXT).apply {
                gravity = Gravity.CENTER
                setText(R.string.home_description)
            },
            rowWithTopGap(8),
        )
        content.addView(action(R.string.new_scan, primary = true) { openScanner() }, rowWithTopGap(32))
        content.addView(action(R.string.saved_scans) { showLibrary() }, rowWithTopGap(6))
        content.addView(action(R.string.how_to_scan) {
            AlertDialog.Builder(this).setTitle(R.string.how_to_scan)
                .setMessage(R.string.scan_help)
                .setPositiveButton(android.R.string.ok, null).show()
        }, rowWithTopGap(6))
    }

    /** Shows the saved scans, loaded on a worker thread; results from an outdated request are ignored. */
    private fun showLibrary() {
        isShowingLibrary = true
        val request = ++libraryRequest
        val content = showPage()
        content.addView(action(R.string.home) { showHome() }, LinearLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT))
        content.addView(ScanUi.text(this, 32f, bold = true).apply { setText(R.string.saved_scans) }, rowWithTopGap(18))
        val status = ScanUi.text(this, 16f, ScanUi.SECONDARY_TEXT).apply { setText(R.string.loading_models) }
        content.addView(status, rowWithTopGap(16))
        libraryWorker.execute {
            val result = runCatching { SavedScanStore(File(filesDir, "models")).listSavedScansNewestFirst() }
            runOnUiThread {
                if (isDestroyed || !isShowingLibrary || request != libraryRequest) return@runOnUiThread
                result.fold(onSuccess = { scans ->
                    status.visibility = if (scans.isEmpty()) View.VISIBLE else View.GONE
                    status.setText(R.string.no_saved_models)
                    scans.forEach { content.addView(scanRow(it), rowWithTopGap(12)) }
                }, onFailure = {
                    status.setText(R.string.model_load_failed)
                    content.addView(action(R.string.retry) { showLibrary() }, rowWithTopGap(12))
                })
            }
        }
    }

    /** A tappable row for one saved scan that opens it in the scanner. */
    private fun scanRow(scan: SavedScanListing): View = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        background = ScanUi.roundedBackground(context, ScanUi.BUTTON_BACKGROUND, 16)
        val padding = ScanUi.dp(context, 16)
        setPadding(padding, padding, padding, padding)
        val date = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)
            .format(Date(scan.lastModifiedEpochMilliseconds))
        val displayName = ScanUi.displayScanName(context, scan.scanName, date)
        addView(ScanUi.text(context, 18f, bold = true).apply { text = displayName })
        addView(ScanUi.text(context, 14f, ScanUi.SECONDARY_TEXT).apply { text = date }, rowWithTopGap(4))
        isFocusable = true
        contentDescription = "$displayName. $date"
        setOnClickListener { openScanner(scan.scanName) }
    }

    /** Replaces the screen with an empty scrolling page and returns its content column. */
    private fun showPage(): LinearLayout {
        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            val padding = ScanUi.dp(context, 24)
            setPadding(padding, padding, padding, padding)
        }
        setContentView(ScrollView(this).apply {
            isFillViewport = true
            setBackgroundColor(ScanUi.BACKGROUND)
            addView(content, FrameLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT))
        })
        return content
    }

    /** A styled button that runs [onClick]. */
    private fun action(title: Int, primary: Boolean = false, onClick: () -> Unit): Button =
        Button(this).apply {
            setText(title)
            ScanUi.styleButton(this, primary)
            setOnClickListener { onClick() }
        }

    /** Full-width layout parameters with a top margin of [gapDp]. */
    private fun rowWithTopGap(gapDp: Int) = LinearLayout.LayoutParams(MATCH_PARENT, WRAP_CONTENT).apply {
        topMargin = ScanUi.dp(this@HomeActivity, gapDp)
    }

    /** Opens the scanner, optionally showing the saved scan called [savedScanName]. */
    private fun openScanner(savedScanName: String? = null) {
        startActivity(Intent(this, ScanActivity::class.java).apply {
            if (savedScanName != null) putExtra(ScanActivity.EXTRA_SAVED_SCAN_NAME, savedScanName)
        })
    }

    private companion object {
        const val LIBRARY_OPEN = "library_open"
    }
}
