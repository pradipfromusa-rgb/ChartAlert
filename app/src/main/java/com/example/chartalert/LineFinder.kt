package com.example.chartalert

import android.graphics.Bitmap
import android.graphics.Color

class LineFinder {

    // Positions of each line at the sampled columns. -1 means not found.
    class Reading(val vwap: IntArray, val ema: IntArray)

    private val hsv = FloatArray(3)

    private fun isViolet(c: Int): Boolean {
        Color.colorToHSV(c, hsv)
        return hsv[0] in 255f..295f && hsv[1] > 0.30f && hsv[2] > 0.55f
    }

    private fun isYellow(c: Int): Boolean {
        Color.colorToHSV(c, hsv)
        return hsv[0] in 40f..65f && hsv[1] > 0.60f && hsv[2] > 0.70f
    }

    // Average vertical position of matching pixels in one column.
    private fun findInColumn(bmp: Bitmap, x: Int, top: Int, bottom: Int, violet: Boolean): Int {
        var sum = 0
        var count = 0
        for (y in top until bottom) {
            val c = bmp.getPixel(x, y)
            val hit = if (violet) isViolet(c) else isYellow(c)
            if (hit) {
                sum += y
                count++
            }
        }
        return if (count == 0) -1 else sum / count
    }

    // Reads 12 columns spread over the right side of the chart area.
    fun read(bmp: Bitmap): Reading {
        val w = bmp.width
        val h = bmp.height
        val top = (h * 0.20f).toInt()
        val bottom = (h * 0.75f).toInt()
        val startX = (w * 0.55f).toInt()
        val endX = (w * 0.90f).toInt()
        val n = 12
        val v = IntArray(n)
        val e = IntArray(n)
        for (i in 0 until n) {
            val x = startX + (endX - startX) * i / (n - 1)
            v[i] = findInColumn(bmp, x, top, bottom, true)
            e[i] = findInColumn(bmp, x, top, bottom, false)
        }
        return Reading(v, e)
    }
}
