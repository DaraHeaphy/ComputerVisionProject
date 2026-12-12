package com.scantoar.session

import android.content.Context
import android.graphics.Color
import android.view.Gravity
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView
import com.scantoar.R
import com.scantoar.render.ScanVolumeController
import kotlin.math.roundToInt

internal class ScanVolumeSizeControls(
    private val context: Context,
    restoredSizeCentimetres: IntArray?,
    private val onSizeChanged: (widthMetres: Float, heightMetres: Float, depthMetres: Float) -> Unit,
) {
    private val minimumSizeCentimetres = toCentimetres(ScanVolumeController.MINIMUM_EDGE_METRES)
    private val maximumSizeCentimetres = toCentimetres(ScanVolumeController.MAXIMUM_EDGE_METRES)
    private val defaultSizeCentimetres = toCentimetres(ScanVolumeController.DEFAULT_EDGE_METRES)
    private val sizePanel = LinearLayout(context).apply {
        orientation = LinearLayout.VERTICAL
        visibility = View.GONE
    }

    private val widthSlider = addDimensionSlider(R.string.scan_volume_width, restoredSizeCentimetres?.getOrNull(0))
    private val heightSlider = addDimensionSlider(R.string.scan_volume_height, restoredSizeCentimetres?.getOrNull(1))
    private val depthSlider = addDimensionSlider(R.string.scan_volume_depth, restoredSizeCentimetres?.getOrNull(2))

    fun attachTo(statusPanel: LinearLayout) {
        statusPanel.addView(sizePanel, MATCH_PARENT, WRAP_CONTENT)
    }

    fun showWhileBoxCanBeResized(canResize: Boolean) {
        sizePanel.visibility = if (canResize) View.VISIBLE else View.GONE
    }

    fun selectedSizeCentimetres(): IntArray = intArrayOf(
        sizeInCentimetres(widthSlider),
        sizeInCentimetres(heightSlider),
        sizeInCentimetres(depthSlider),
    )

    fun reportCurrentSize() {
        onSizeChanged(
            sizeInCentimetres(widthSlider) / CENTIMETRES_PER_METRE,
            sizeInCentimetres(heightSlider) / CENTIMETRES_PER_METRE,
            sizeInCentimetres(depthSlider) / CENTIMETRES_PER_METRE,
        )
    }

    private fun addDimensionSlider(dimensionNameResourceId: Int, restoredCentimetres: Int?): SeekBar {
        val row = LinearLayout(context).apply { gravity = Gravity.CENTER_VERTICAL }
        val dimensionLabel = TextView(context).apply { setTextColor(Color.WHITE) }
        val slider = SeekBar(context).apply {
            max = maximumSizeCentimetres - minimumSizeCentimetres
            progress = (restoredCentimetres ?: defaultSizeCentimetres)
                .coerceIn(minimumSizeCentimetres, maximumSizeCentimetres) - minimumSizeCentimetres
        }

        fun updateDimensionLabel() {
            val dimensionName = context.getString(dimensionNameResourceId)
            dimensionLabel.text = context.getString(
                R.string.scan_volume_dimension_value, dimensionName, sizeInCentimetres(slider),
            )
            slider.contentDescription = dimensionLabel.text
        }

        updateDimensionLabel()
        slider.setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
            override fun onProgressChanged(seekBar: SeekBar, progress: Int, fromUser: Boolean) {
                updateDimensionLabel()
                if (fromUser) reportCurrentSize()
            }

            override fun onStartTrackingTouch(seekBar: SeekBar) = Unit
            override fun onStopTrackingTouch(seekBar: SeekBar) = Unit
        })

        row.addView(dimensionLabel, LinearLayout.LayoutParams(0, WRAP_CONTENT, 1f))
        row.addView(slider, LinearLayout.LayoutParams(0, WRAP_CONTENT, 2f))
        sizePanel.addView(row, MATCH_PARENT, WRAP_CONTENT)
        return slider
    }

    private fun sizeInCentimetres(slider: SeekBar): Int = minimumSizeCentimetres + slider.progress

    private fun toCentimetres(sizeInMetres: Float): Int = (sizeInMetres * CENTIMETRES_PER_METRE).roundToInt()

    private companion object {
        const val CENTIMETRES_PER_METRE = 100f
    }
}
