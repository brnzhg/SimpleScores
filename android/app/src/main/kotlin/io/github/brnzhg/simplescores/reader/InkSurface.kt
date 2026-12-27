package io.github.brnzhg.simplescores.reader

import android.annotation.SuppressLint
import android.content.Context
import android.view.MotionEvent
import android.view.ViewConfiguration
import android.widget.FrameLayout
import androidx.ink.authoring.InProgressStrokeId
import androidx.ink.authoring.InProgressStrokesFinishedListener
import androidx.ink.authoring.InProgressStrokesView
import androidx.ink.strokes.Stroke
import androidx.input.motionprediction.MotionEventPredictor
import io.github.brnzhg.simplescores.data.InkStroke
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.hypot

/**
 * Takes all touches on the page. The pen always draws; fingers turn pages, and are ignored
 * around the time the pen is in use, since that's usually a resting hand.
 */
@SuppressLint("ViewConstructor", "InlinedApi") // FLAG_CANCELED is simply never set before Android 13.
class InkSurface(context: Context, private val callbacks: Callbacks) : FrameLayout(context) {
    interface Callbacks {
        fun onStroke(page: Int, stroke: InkStroke)
        fun onErase(page: Int, x: Float, y: Float, radius: Float, gesture: Any)
        fun onNext()
        fun onPrevious()
        fun onToggleControls()
    }

    var slots: List<Slot> = emptyList()
    /** Null means the eraser. */
    var style: InkStyle? = null
    var drawWithFinger = false

    private class Active(val slot: Slot, val style: InkStyle)

    private val live = InProgressStrokesView(context)
    private val predictor by lazy { MotionEventPredictor.newInstance(this) }
    private val drawn = HashMap<InProgressStrokeId, Active>()

    private var penPointer = NONE
    private var strokeId: InProgressStrokeId? = null
    private var eraseGesture: Any? = null
    private var eraseX = 0f
    private var eraseY = 0f
    private var lastPenTime = 0L

    private var fingerPointer = NONE
    private var downX = 0f
    private var downY = 0f
    private var downTime = 0L

    private val density = resources.displayMetrics.density
    private val slop = ViewConfiguration.get(context).scaledTouchSlop

    init {
        addView(live, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        live.addFinishedStrokesListener(object : InProgressStrokesFinishedListener {
            override fun onStrokesFinished(strokes: Map<InProgressStrokeId, Stroke>) {
                for ((id, stroke) in strokes) {
                    val active = drawn.remove(id) ?: continue
                    callbacks.onStroke(active.slot.page, InkBrushes.fromInk(stroke, active.slot, active.style))
                }
                // Hand over in the frame where the page below first draws these strokes, to avoid a blink.
                postOnAnimation { live.removeFinishedStrokes(strokes.keys) }
            }
        })
        live.eagerInit()
    }

    override fun onInterceptTouchEvent(event: MotionEvent) = true

    override fun onHoverEvent(event: MotionEvent): Boolean {
        if (isPen(event, 0)) lastPenTime = event.eventTime
        return true
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN, MotionEvent.ACTION_POINTER_DOWN -> {
                val index = event.actionIndex
                if (penPointer == NONE && draws(event, index)) {
                    fingerPointer = NONE
                    penDown(event, index)
                } else if (penPointer == NONE && event.pointerCount == 1) {
                    fingerDown(event)
                } else {
                    fingerPointer = NONE
                }
            }
            MotionEvent.ACTION_MOVE -> if (penPointer != NONE) penMove(event)
            MotionEvent.ACTION_UP, MotionEvent.ACTION_POINTER_UP -> {
                val pointer = event.getPointerId(event.actionIndex)
                // A canceled pointer is one the system decided was a palm.
                val canceled = event.flags and MotionEvent.FLAG_CANCELED != 0
                if (pointer == penPointer) penUp(event, canceled)
                else if (pointer == fingerPointer) {
                    fingerPointer = NONE
                    if (!canceled) fingerUp(event)
                }
            }
            MotionEvent.ACTION_CANCEL -> {
                if (penPointer != NONE) penUp(event, canceled = true)
                fingerPointer = NONE
            }
        }
        return true
    }

    private fun isPen(event: MotionEvent, index: Int) = when (event.getToolType(index)) {
        MotionEvent.TOOL_TYPE_STYLUS, MotionEvent.TOOL_TYPE_ERASER -> true
        else -> false
    }

    private fun draws(event: MotionEvent, index: Int) = isPen(event, index) || drawWithFinger

    private fun penDown(event: MotionEvent, index: Int) {
        val slot = slots.firstOrNull { it.clip.contains(event.getX(index), event.getY(index)) } ?: return
        penPointer = event.getPointerId(index)
        val eraserEnd = event.getToolType(index) == MotionEvent.TOOL_TYPE_ERASER ||
            event.buttonState and MotionEvent.BUTTON_STYLUS_PRIMARY != 0
        val style = style.takeUnless { eraserEnd }
        requestUnbufferedDispatch(event)
        if (style == null) {
            eraseGesture = Any()
            eraseX = event.getX(index)
            eraseY = event.getY(index)
            erase(event.getX(index), event.getY(index))
        } else {
            predictor.record(event)
            val brush = InkBrushes.brush(style.tool, style.color, style.width, slot.scale)
            strokeId = live.startStroke(event, penPointer, brush).also { drawn[it] = Active(slot, style) }
        }
    }

    private fun penMove(event: MotionEvent) {
        val index = event.findPointerIndex(penPointer)
        if (index < 0) return
        lastPenTime = event.eventTime
        val id = strokeId
        if (id != null) {
            predictor.record(event)
            val predicted = predictor.predict()
            live.addToStroke(event, penPointer, id, predicted)
            predicted?.recycle()
        } else {
            for (h in 0 until event.historySize) erase(event.getHistoricalX(index, h), event.getHistoricalY(index, h))
            erase(event.getX(index), event.getY(index))
        }
    }

    private fun penUp(event: MotionEvent, canceled: Boolean) {
        strokeId?.let {
            if (canceled) {
                drawn.remove(it)
                live.cancelStroke(it, event)
            } else {
                live.finishStroke(event, penPointer, it)
            }
        }
        strokeId = null
        eraseGesture = null
        penPointer = NONE
        lastPenTime = event.eventTime
    }

    /** Erases everything between the last point and this one, so a fast swipe doesn't skip over lines. */
    private fun erase(x: Float, y: Float) {
        val gesture = eraseGesture ?: return
        val radius = ERASER_RADIUS_DP * density
        val steps = ceil(hypot(x - eraseX, y - eraseY) / radius).toInt().coerceAtLeast(1)
        for (i in 1..steps) {
            val px = eraseX + (x - eraseX) * i / steps
            val py = eraseY + (y - eraseY) * i / steps
            val slot = slots.firstOrNull { it.clip.contains(px, py) } ?: continue
            callbacks.onErase(slot.page, slot.pageX(px), slot.pageY(py), radius / slot.scale, gesture)
        }
        eraseX = x
        eraseY = y
    }

    private fun fingerDown(event: MotionEvent) {
        if (lastPenTime != 0L && event.eventTime - lastPenTime < PALM_GUARD_MS) return
        fingerPointer = event.getPointerId(0)
        downX = event.x
        downY = event.y
        downTime = event.eventTime
    }

    private fun fingerUp(event: MotionEvent) {
        val dx = event.x - downX
        val dy = event.y - downY
        val duration = event.eventTime - downTime
        if (hypot(dx, dy) < slop) {
            if (duration < TAP_MS) when {
                downX < width * 0.3f -> callbacks.onPrevious()
                downX > width * 0.7f -> callbacks.onNext()
                else -> callbacks.onToggleControls()
            }
        } else if (duration < SWIPE_MS && abs(dx) > SWIPE_DP * density && abs(dx) > 1.5f * abs(dy)) {
            if (dx < 0) callbacks.onNext() else callbacks.onPrevious()
        }
    }

    private companion object {
        const val NONE = -1
        const val PALM_GUARD_MS = 500
        const val TAP_MS = 350
        const val SWIPE_MS = 800
        const val SWIPE_DP = 48
        const val ERASER_RADIUS_DP = 8
    }
}
