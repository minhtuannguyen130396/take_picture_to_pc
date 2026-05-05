package com.example.capturepro.camera

import android.graphics.Rect
import android.hardware.camera2.params.MeteringRectangle
import com.example.capturepro.model.FocusPoint
import kotlin.math.max
import kotlin.math.min

object FocusHelper {

    fun toMeteringRectangles(
        focusPoints: List<FocusPoint>,
        sensorArraySize: Rect,
        areaHalfSize: Int = 75
    ): Array<MeteringRectangle> {
        return focusPoints.map { point ->
            val cx = (point.x * sensorArraySize.width()).toInt()
            val cy = (point.y * sensorArraySize.height()).toInt()
            val rect = Rect(
                max(sensorArraySize.left, cx - areaHalfSize),
                max(sensorArraySize.top, cy - areaHalfSize),
                min(sensorArraySize.right, cx + areaHalfSize),
                min(sensorArraySize.bottom, cy + areaHalfSize)
            )
            MeteringRectangle(rect, point.weight)
        }.toTypedArray()
    }

    /**
     * Map toạ độ display (0.0–1.0) → sensor (0.0–1.0) theo sensor orientation.
     * Rear camera thường sensorOrientation = 90.
     */
    fun displayToSensor(dx: Float, dy: Float, sensorOrientation: Int): Pair<Float, Float> =
        when (sensorOrientation) {
            90  -> Pair(dy, 1f - dx)
            180 -> Pair(1f - dx, 1f - dy)
            270 -> Pair(1f - dy, dx)
            else -> Pair(dx, dy)
        }

    fun singleMeteringRect(
        sensorX: Float, sensorY: Float,
        sensorArraySize: Rect,
        areaHalfSize: Int = 100,
        weight: Int = 1000
    ): Array<MeteringRectangle> {
        val cx = (sensorX * sensorArraySize.width()).toInt()
        val cy = (sensorY * sensorArraySize.height()).toInt()
        val rect = Rect(
            max(sensorArraySize.left,   cx - areaHalfSize),
            max(sensorArraySize.top,    cy - areaHalfSize),
            min(sensorArraySize.right,  cx + areaHalfSize),
            min(sensorArraySize.bottom, cy + areaHalfSize)
        )
        return arrayOf(MeteringRectangle(rect, weight))
    }
}
