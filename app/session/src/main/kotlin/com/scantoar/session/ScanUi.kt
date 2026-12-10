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

internal object ScanUi {
    val BACKGROUND = Color.rgb(15, 23, 24)
    val BUTTON_BACKGROUND = Color.rgb(36, 54, 53)
    val ACCENT = Color.rgb(159, 235, 201)
    val SECONDARY_TEXT = Color.rgb(180, 203, 198)
    private val legacyScanName = Regex("Scan \\d+-[a-f0-9]{8}")

    fun displayScanName(context: Context, savedName: String, formattedDate: String): String =
        if (legacyScanName.matches(savedName)) context.getString(R.string.default_scan_name, formattedDate)
        else savedName

    fun dp(context: Context, densityIndependentPixels: Int): Int =
        (densityIndependentPixels * context.resources.displayMetrics.density).roundToInt()

    fun roundedBackground(context: Context, color: Int, radiusDp: Int): GradientDrawable =
        GradientDrawable().apply {
            setColor(color)
            cornerRadius = dp(context, radiusDp).toFloat()
        }

    fun text(context: Context, sizeSp: Float, color: Int = Color.WHITE, bold: Boolean = false) =
        TextView(context).apply {
            textSize = sizeSp
            setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun styleButton(button: Button, primary: Boolean = false) {
        button.isAllCaps = false
        button.backgroundTintList = ColorStateList.valueOf(if (primary) ACCENT else BUTTON_BACKGROUND)
        button.setTextColor(if (primary) BACKGROUND else Color.WHITE)
    }
}
