package dev.torbridge.vpn

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.util.AttributeSet
import android.view.View
import kotlin.math.max

class SpeedGraphView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {

    private val rxPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFF4FC3F7.toInt()
        style = Paint.Style.FILL
        alpha = 160
    }
    private val txPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFB74D.toInt()
        style = Paint.Style.FILL
        alpha = 140
    }
    private val gridPaint = Paint().apply {
        color = 0x33808080
        strokeWidth = 1f
    }

    private var rx: List<Float> = emptyList()
    private var tx: List<Float> = emptyList()

    fun setData(rxSeries: List<Float>, txSeries: List<Float>) {
        rx = rxSeries
        tx = txSeries
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        for (i in 1..3) {
            canvas.drawLine(0f, h * i / 4f, w, h * i / 4f, gridPaint)
        }
        drawSeries(canvas, rx, rxPaint)
        drawSeries(canvas, tx, txPaint)
    }

    private fun drawSeries(canvas: Canvas, series: List<Float>, paint: Paint) {
        if (series.isEmpty()) return
        val peak = max(series.max(), 1f)
        val step = width.toFloat() / (POINTS - 1).coerceAtLeast(1)
        val path = Path()
        path.moveTo(0f, height.toFloat())
        series.forEachIndexed { index, value ->
            val x = index * step
            val y = height - (value / peak) * (height * 0.9f)
            path.lineTo(x, y)
        }
        path.lineTo((series.size - 1) * step, height.toFloat())
        path.close()
        canvas.drawPath(path, paint)
    }

    companion object {
        const val POINTS = 60
    }
}
