/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.widget

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import androidx.core.content.ContextCompat
import com.wireguard.android.R

class SlideToConnectView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null
) : View(context, attrs) {
    private val trackPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val strokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = dp(1f)
        color = ContextCompat.getColor(context, R.color.eleven_stroke)
    }
    private val thumbPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.eleven_accent)
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = ContextCompat.getColor(context, R.color.elev_text_primary)
        textSize = dp(12f)
        textAlign = Paint.Align.CENTER
        typeface = android.graphics.Typeface.create("sans-serif-medium", android.graphics.Typeface.NORMAL)
    }
    private val track = RectF()
    private var thumbCenter = 0f
    private var dragging = false
    private var connected = false

    var onSlide: ((Boolean) -> Unit)? = null

    init {
        isClickable = true
        contentDescription = "Slide to connect"
    }

    fun setConnected(value: Boolean) {
        connected = value
        thumbCenter = thumbPosition()
        contentDescription = if (connected) "Slide to disconnect" else "Slide to connect"
        invalidate()
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        val inset = dp(2f)
        track.set(inset, inset, w - inset, h - inset)
        thumbCenter = thumbPosition()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val radius = height / 2f
        trackPaint.color = ContextCompat.getColor(
            context,
            if (connected) R.color.eleven_connected_track else R.color.eleven_surface_raised
        )
        canvas.drawRoundRect(track, radius, radius, trackPaint)
        canvas.drawRoundRect(track, radius, radius, strokePaint)
        val label = if (connected) "SLIDE TO DISCONNECT" else "SLIDE TO CONNECT"
        textPaint.alpha = 220
        canvas.drawText(label, width / 2f, height / 2f - (textPaint.ascent() + textPaint.descent()) / 2f, textPaint)
        val thumbRadius = height * 0.39f
        canvas.drawCircle(thumbCenter, height / 2f, thumbRadius, thumbPaint)
        val arrowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            color = ContextCompat.getColor(context, R.color.eleven_on_accent)
            textSize = dp(21f)
            textAlign = Paint.Align.CENTER
            typeface = android.graphics.Typeface.DEFAULT_BOLD
        }
        canvas.drawText(if (connected) "‹" else "›", thumbCenter, height / 2f - (arrowPaint.ascent() + arrowPaint.descent()) / 2f, arrowPaint)
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        val left = height / 2f
        val right = width - height / 2f
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                if (event.x < left - height * 0.2f || event.x > right + height * 0.2f) return false
                dragging = true
                parent?.requestDisallowInterceptTouchEvent(true)
                thumbCenter = event.x.coerceIn(left, right)
                invalidate()
                return true
            }
            MotionEvent.ACTION_MOVE -> {
                if (!dragging) return false
                thumbCenter = event.x.coerceIn(left, right)
                invalidate()
                return true
            }
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                if (!dragging) return false
                dragging = false
                val threshold = if (connected) left + (right - left) * 0.22f else left + (right - left) * 0.78f
                val next = if (connected) thumbCenter > threshold else thumbCenter >= threshold
                thumbCenter = thumbPosition()
                invalidate()
                if (event.actionMasked == MotionEvent.ACTION_UP && next != connected) onSlide?.invoke(next)
                performClick()
                parent?.requestDisallowInterceptTouchEvent(false)
                return true
            }
        }
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private fun thumbPosition(): Float =
        if (connected) width - height / 2f else height / 2f

    private fun dp(value: Float): Float = value * resources.displayMetrics.density
}
