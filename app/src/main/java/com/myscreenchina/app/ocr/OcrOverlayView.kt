package com.myscreenchina.app.ocr

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs

class OcrOverlayView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    // Exact bounds of the rendered video surface (TextureView) inside this overlay
    private val videoBounds = RectF()

    var roiLeft: Float = 0.06f
    var roiTop: Float = 0.78f
    var roiRight: Float = 0.94f
    var roiBottom: Float = 0.97f

    var showGuide: Boolean = false
        set(value) {
            field = value
            invalidate()
        }

    var isEditMode: Boolean = false
        set(value) {
            field = value
            isDragging = false
            invalidate()
        }

    private val exclusionZones = mutableListOf<OcrExclusionZone>()
    var onZonesChanged: ((List<OcrExclusionZone>) -> Unit)? = null

    private var dragStartX = 0f
    private var dragStartY = 0f
    private var dragCurX = 0f
    private var dragCurY = 0f
    private var isDragging = false

    private val roiFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(34, 245, 199, 103)
        style = Paint.Style.FILL
    }
    private val roiStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(245, 199, 103)
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(14f, 8f), 0f)
    }
    private val excludeFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(115, 229, 57, 53)
        style = Paint.Style.FILL
    }
    private val excludeStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(255, 105, 97)
        style = Paint.Style.STROKE
        strokeWidth = 3.5f
    }
    private val draftFillPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(95, 255, 82, 82)
        style = Paint.Style.FILL
    }
    private val draftStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        style = Paint.Style.STROKE
        strokeWidth = 3f
        pathEffect = DashPathEffect(floatArrayOf(10f, 6f), 0f)
    }
    private val labelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        textSize = 26f
        isFakeBoldText = true
    }
    private val roiLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.rgb(245, 199, 103)
        textSize = 24f
        isFakeBoldText = true
    }

    fun setVideoBounds(left: Float, top: Float, right: Float, bottom: Float) {
        if (right > left && bottom > top) {
            videoBounds.set(left, top, right, bottom)
            invalidate()
        }
    }

    fun setRoi(left: Float, top: Float, right: Float, bottom: Float) {
        roiLeft = left
        roiTop = top
        roiRight = right
        roiBottom = bottom
        invalidate()
    }

    fun setExclusionZones(zones: List<OcrExclusionZone>) {
        exclusionZones.clear()
        exclusionZones.addAll(zones)
        invalidate()
    }

    fun getExclusionZones(): List<OcrExclusionZone> = exclusionZones.toList()

    private fun effectiveBounds(): RectF {
        return if (videoBounds.width() > 10f && videoBounds.height() > 10f) {
            videoBounds
        } else {
            RectF(0f, 0f, width.toFloat(), height.toFloat())
        }
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        if (!showGuide && !isEditMode) return

        val vb = effectiveBounds()
        if (vb.width() <= 0f || vb.height() <= 0f) return

        // 1. Draw OCR scan region (Yellow dashed box)
        val roiRect = RectF(
            vb.left + vb.width() * roiLeft,
            vb.top + vb.height() * roiTop,
            vb.left + vb.width() * roiRight,
            vb.top + vb.height() * roiBottom
        )
        canvas.drawRect(roiRect, roiFillPaint)
        canvas.drawRect(roiRect, roiStrokePaint)
        canvas.drawText("자막 인식 영역", roiRect.left + 8f, (roiRect.top - 8f).coerceAtLeast(24f), roiLabelPaint)

        // 2. Draw all Exclusion Zones (Red semi-transparent masked boxes)
        exclusionZones.forEachIndexed { index, z ->
            val r = RectF(
                vb.left + vb.width() * z.left,
                vb.top + vb.height() * z.top,
                vb.left + vb.width() * z.right,
                vb.top + vb.height() * z.bottom
            )
            canvas.drawRect(r, excludeFillPaint)
            canvas.drawRect(r, excludeStrokePaint)
            // Subtle X cross inside the excluded area
            canvas.drawLine(r.left, r.top, r.right, r.bottom, excludeStrokePaint)
            canvas.drawLine(r.right, r.top, r.left, r.bottom, excludeStrokePaint)

            val tag = if (isEditMode) "제외${index + 1} ✕" else "제외${index + 1}"
            canvas.drawText(tag, r.left + 8f, (r.top + 28f).coerceAtMost(r.bottom - 6f), labelPaint)
        }

        // 3. Draw active drag draft rectangle
        if (isEditMode && isDragging) {
            val draft = RectF(
                minOf(dragStartX, dragCurX),
                minOf(dragStartY, dragCurY),
                maxOf(dragStartX, dragCurX),
                maxOf(dragStartY, dragCurY)
            )
            canvas.drawRect(draft, draftFillPaint)
            canvas.drawRect(draft, draftStrokePaint)
        }
    }

    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        if (!isEditMode) return false

        val vb = effectiveBounds()
        if (vb.width() <= 0f || vb.height() <= 0f) return false

        val clampedX = event.x.coerceIn(vb.left, vb.right)
        val clampedY = event.y.coerceIn(vb.top, vb.bottom)

        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                parent?.requestDisallowInterceptTouchEvent(true)
                dragStartX = clampedX
                dragStartY = clampedY
                dragCurX = clampedX
                dragCurY = clampedY
                isDragging = true
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                dragCurX = clampedX
                dragCurY = clampedY
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isDragging = false
                val dx = abs(clampedX - dragStartX)
                val dy = abs(clampedY - dragStartY)
                if (dx < 20f && dy < 20f) {
                    // Tap inside an existing exclusion zone deletes it
                    val nx = ((clampedX - vb.left) / vb.width()).coerceIn(0f, 1f)
                    val ny = ((clampedY - vb.top) / vb.height()).coerceIn(0f, 1f)
                    val hitIdx = exclusionZones.indexOfLast { it.contains(nx, ny) }
                    if (hitIdx >= 0) {
                        exclusionZones.removeAt(hitIdx)
                        onZonesChanged?.invoke(exclusionZones.toList())
                    }
                } else {
                    // Convert dragged box into normalized video coordinates
                    val zone = OcrExclusionZone(
                        left = (minOf(dragStartX, clampedX) - vb.left) / vb.width(),
                        top = (minOf(dragStartY, clampedY) - vb.top) / vb.height(),
                        right = (maxOf(dragStartX, clampedX) - vb.left) / vb.width(),
                        bottom = (maxOf(dragStartY, clampedY) - vb.top) / vb.height()
                    ).normalized()
                    if (zone.isValid()) {
                        exclusionZones.add(zone)
                        onZonesChanged?.invoke(exclusionZones.toList())
                    }
                }
                invalidate()
                return true
            }
            MotionEvent.ACTION_CANCEL -> {
                parent?.requestDisallowInterceptTouchEvent(false)
                isDragging = false
                invalidate()
                return true
            }
        }
        return true
    }
}
