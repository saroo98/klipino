package app.klipino.ui

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.view.View
import app.klipino.core.QrCode

/**
 * A QR code in black on a white rounded square. The square includes the light margin of four
 * modules that scanners need, and stays white in the dark theme because scanners expect dark on light.
 */
@SuppressLint("ViewConstructor") // Built in code only; a code is needed to draw anything.
class QrView(context: Context, private val code: QrCode.Matrix) : View(context) {
    private val light = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.WHITE }
    private val dark = Paint().apply { color = Color.BLACK }

    override fun onMeasure(widthSpec: Int, heightSpec: Int) {
        val density = resources.displayMetrics.density
        // Large enough to scan, and no larger than leaves room for the rest of the sheet on a phone lying on its side.
        val room = (resources.displayMetrics.heightPixels * .82f - 170 * density).toInt()
        var side = room.coerceIn((160 * density).toInt(), (320 * density).toInt())
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED) side = minOf(side, MeasureSpec.getSize(widthSpec))
        setMeasuredDimension(side, side)
    }

    override fun onDraw(canvas: Canvas) {
        val corner = 12 * resources.displayMetrics.density
        canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), corner, corner, light)
        // Every module is a whole number of pixels wide, so the edges stay sharp.
        val cell = width / (code.size + 2 * MARGIN)
        val start = ((width - cell * code.size) / 2).toFloat()
        for (y in 0 until code.size) {
            var x = 0
            while (x < code.size) {
                if (!code[x, y]) { x++; continue }
                var end = x + 1
                while (end < code.size && code[end, y]) end++
                canvas.drawRect(start + x * cell, start + y * cell, start + end * cell, start + (y + 1) * cell, dark)
                x = end
            }
        }
    }

    companion object {
        private const val MARGIN = 4
        /** Longer texts make a code too fine to scan from a phone screen. */
        const val MAX_BYTES = 1_200
    }
}
