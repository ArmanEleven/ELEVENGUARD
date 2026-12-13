/*
 * Copyright © 2026 ELEVENGUARD contributors.
 * SPDX-License-Identifier: Apache-2.0
 */
package com.wireguard.android.widget

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.util.AttributeSet
import android.view.MotionEvent
import android.view.View
import android.view.animation.LinearInterpolator
import android.widget.Button
import androidx.core.content.ContextCompat
import com.wireguard.android.R
import com.wireguard.android.connection.Phase

/** Circular connect button whose ring shows the connection phase. */
class PowerButton @JvmOverloads constructor(context: Context, attrs: AttributeSet? = null) : View(context, attrs) {
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG)
    private val ring = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
    }
    private val bounds = RectF()
    private val icon = ContextCompat.getDrawable(context, R.drawable.ic_power)!!.mutate()
    private var sweepStart = -90f
    private val spinner = ValueAnimator.ofFloat(0f, 360f).apply {
        duration = 900
        repeatCount = ValueAnimator.INFINITE
        interpolator = LinearInterpolator()
        addUpdateListener {
            sweepStart = it.animatedValue as Float - 90f
            invalidate()
        }
    }

    var phase = Phase.DISCONNECTED
        set(value) {
            if (field == value) return
            field = value
            updateAnimation()
            invalidate()
        }

    init {
        isClickable = true
        isFocusable = true
    }

    private val busy get() = phase == Phase.CONNECTING || phase == Phase.DISCONNECTING

    private fun updateAnimation() {
        if (busy && isAttachedToWindow) {
            if (!spinner.isStarted) spinner.start()
        } else {
            spinner.cancel()
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        updateAnimation()
    }

    override fun onDetachedFromWindow() {
        spinner.cancel()
        super.onDetachedFromWindow()
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: MotionEvent): Boolean {
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> animate().scaleX(0.95f).scaleY(0.95f).setDuration(100).start()
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> animate().scaleX(1f).scaleY(1f).setDuration(160).start()
        }
        return super.onTouchEvent(event)
    }

    override fun getAccessibilityClassName(): CharSequence = Button::class.java.name

    override fun onDraw(canvas: Canvas) {
        val size = minOf(width, height).toFloat()
        val cx = width / 2f
        val cy = height / 2f
        val stroke = size * 0.035f
        val stateColor = ContextCompat.getColor(
            context, when (phase) {
                Phase.CONNECTED -> R.color.eg_connected
                Phase.CONNECTING, Phase.DISCONNECTING, Phase.VERIFYING -> R.color.eg_warning
                Phase.NO_RESPONSE -> R.color.eg_error
                Phase.DISCONNECTED -> R.color.eg_stroke_strong
            }
        )

        fill.color = ContextCompat.getColor(
            context, if (phase == Phase.DISCONNECTED) R.color.eg_stroke_strong else R.color.eg_power_fill
        )
        canvas.drawCircle(cx, cy, size / 2f - stroke * 2.5f, fill)

        ring.strokeWidth = stroke
        bounds.set(cx - size / 2f + stroke, cy - size / 2f + stroke, cx + size / 2f - stroke, cy + size / 2f - stroke)
        ring.color = if (busy) ContextCompat.getColor(context, R.color.eg_stroke) else stateColor
        canvas.drawOval(bounds, ring)
        if (busy) {
            ring.color = stateColor
            canvas.drawArc(bounds, sweepStart, 90f, false, ring)
        }

        val half = (size * 0.19f).toInt()
        icon.setTint(
            ContextCompat.getColor(context, R.color.eg_text)
        )
        icon.setBounds(cx.toInt() - half, cy.toInt() - half, cx.toInt() + half, cy.toInt() + half)
        icon.draw(canvas)
    }
}
