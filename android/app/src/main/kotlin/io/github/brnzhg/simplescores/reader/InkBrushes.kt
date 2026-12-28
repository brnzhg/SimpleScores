package io.github.brnzhg.simplescores.reader

import android.graphics.Color
import android.graphics.Path
import androidx.ink.brush.Brush
import androidx.ink.brush.InputToolType
import androidx.ink.brush.StockBrushes
import androidx.ink.geometry.outlinesToPath
import androidx.ink.strokes.MutableStrokeInputBatch
import androidx.ink.strokes.Stroke
import androidx.ink.strokes.StrokeInput
import io.github.brnzhg.simplescores.data.InkStroke
import io.github.brnzhg.simplescores.data.InkTool
import io.github.brnzhg.simplescores.data.Library
import kotlin.math.roundToInt

/** Converts between our stored strokes and the Ink library's. */
object InkBrushes {
    /** Finished strokes are built at this many units per page width, then scaled to the screen. */
    const val UNITS = 1000f

    private val pen = StockBrushes.pressurePen(StockBrushes.PressurePenVersion.V1)
    private val highlighter = StockBrushes.highlighter(version = StockBrushes.HighlighterVersion.V1)

    fun brush(tool: InkTool, color: String, width: Float, unitsPerPage: Float): Brush {
        val family = if (tool == InkTool.Pen) pen else highlighter
        return Brush.createWithColorIntArgb(family, color(tool, color), width * unitsPerPage, 0.1f)
    }

    /** Highlighters are see-through. */
    fun color(tool: InkTool, color: String): Int {
        val rgb = Color.parseColor(color)
        return if (tool == InkTool.Pen) rgb else rgb and 0xffffff or (0x66 shl 24)
    }

    /**
     * A finished stroke's shape, in [UNITS]. We fill this ourselves because Ink 1.0's own renderer leaves
     * some strokes faded or with stray wedges, depending on the graphics driver.
     */
    fun outline(stroke: InkStroke): Path {
        val inputs = MutableStrokeInputBatch()
        for (i in 0 until stroke.pointCount) {
            inputs.add(
                InputToolType.STYLUS, stroke.x(i) * UNITS, stroke.y(i) * UNITS, stroke.millis(i),
                StrokeInput.NO_STROKE_UNIT_LENGTH, stroke.pressure(i),
            )
        }
        val shape = Stroke(brush(stroke.tool, stroke.color, stroke.width, UNITS), inputs).shape
        val path = Path()
        for (group in 0 until shape.getRenderGroupCount()) path.addPath(shape.outlinesToPath(group))
        return path
    }

    /** [finished] was drawn in view pixels on [slot]. */
    fun fromInk(finished: Stroke, slot: Slot, style: InkStyle): InkStroke {
        val inputs = finished.inputs
        val points = ArrayList<Float>(inputs.size * InkStroke.POINT_SIZE)
        val input = StrokeInput()
        for (i in 0 until inputs.size) {
            inputs.populate(i, input)
            points += round(slot.pageX(input.x), 100_000)
            points += round(slot.pageY(input.y), 100_000)
            points += if (input.hasPressure) round(input.pressure, 1000) else 0.5f
            points += input.elapsedTimeMillis.toFloat()
        }
        return InkStroke(Library.newId(), style.tool, style.color, style.width, points)
    }

    private fun round(value: Float, steps: Int) = (value * steps).roundToInt() / steps.toFloat()
}

/** [width] is a fraction of the page's width. */
data class InkStyle(val tool: InkTool, val color: String, val width: Float)
