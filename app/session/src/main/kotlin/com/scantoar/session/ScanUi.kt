package com.scantoar.session

import com.scantoar.R
import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.widget.Button
import android.widget.TextView
import kotlin.math.roundToInt

/** Shared colours and small view helpers for the app's code-built screens. */
internal object ScanUi {
    val BACKGROUND = Color.rgb(15, 23, 24)
    val BUTTON_BACKGROUND = Color.rgb(36, 54, 53)
    val ACCENT = Color.rgb(159, 235, 201)
    val SECONDARY_TEXT = Color.rgb(180, 203, 198)
    private val legacyScanName = Regex("Scan \\d+-[a-f0-9]{8}")

    /** The name to show for a saved scan; old auto-generated names are replaced by a dated default. */
    fun displayScanName(context: Context, savedName: String, formattedDate: String): String =
        if (legacyScanName.matches(savedName)) context.getString(R.string.default_scan_name, formattedDate)
        else savedName

    /** Converts density-independent pixels to physical pixels for this screen. */
    fun dp(context: Context, densityIndependentPixels: Int): Int =
        (densityIndependentPixels * context.resources.displayMetrics.density).roundToInt()

    /** A rounded-rectangle background of [color]. */
    fun roundedBackground(context: Context, color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    /** A TextView with the given size, colour and weight. */
    fun text(context: Context, sizeSp: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(context).apply {
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    /** Applies the app's button style; primary buttons use the accent colour. */
    fun styleButton(button: Button, primary: Boolean = false) {
        button.isAllCaps = false
        button.backgroundTintList = ColorStateList.valueOf(if (primary) ACCENT else BUTTON_BACKGROUND)
        button.setTextColor(if (primary) BACKGROUND else Color.WHITE)
    }
}
