package com.xl6.blackdiamond.launcher

import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.sin

class LiveCarCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val roadBmp: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.xl6_road_car)
    private val studioBmp: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.xl6_studio_car)

    private var speedKmh: Float = 0f
    private var nightLightsOn: Boolean = false
    private var openDoorCode: String? = null // "FL", "FR", "RL", "RR", "BOOT" or null

    private var animPhase: Float = 0f
    private var lastFrameMs: Long = System.currentTimeMillis()

    private val clipPath = Path()
    private val leftBeamPath = Path()
    private val rightBeamPath = Path()
    private val rectF = RectF()
    private val srcRect = Rect()
    private val dstRect = RectF()
    private val bottomGradPaint = Paint()
    private var lastHeight: Float = 0f

    private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val nightTintPaint = Paint().apply { color = Color.argb(82, 4, 8, 18) }
    private val beamPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        maskFilter = BlurMaskFilter(28f, BlurMaskFilter.Blur.NORMAL)
    }
    private val flarePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.argb(230, 240, 252, 255)
        maskFilter = BlurMaskFilter(10f, BlurMaskFilter.Blur.NORMAL)
    }
    private val speedLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(165, 0, 212, 255)
        strokeCap = Paint.Cap.ROUND
        strokeWidth = 4f
    }
    private val doorPulsePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        color = Color.parseColor("#FF4D6D")
    }
    private val doorDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.FILL
        color = Color.parseColor("#FF4D6D")
    }
    private val borderPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 4f
    }

    init {
        setLayerType(LAYER_TYPE_SOFTWARE, null)
    }

    fun setTelemetry(speedKmh: Float, nightLightsOn: Boolean, openDoorCode: String?) {
        val wasAnimating = this.speedKmh >= 3f || this.openDoorCode != null || this.nightLightsOn
        this.speedKmh = speedKmh.coerceAtLeast(0f)
        this.nightLightsOn = nightLightsOn
        this.openDoorCode = openDoorCode
        val willAnimate = this.speedKmh >= 3f || this.openDoorCode != null || this.nightLightsOn
        if (!wasAnimating && willAnimate) {
            lastFrameMs = System.currentTimeMillis()
        }
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        val now = System.currentTimeMillis()
        val dt = ((now - lastFrameMs).coerceIn(1L, 80L)) / 1000f
        lastFrameMs = now
        val speedFactor = (speedKmh / 45f).coerceIn(0f, 3.5f)
        animPhase += dt * (1.2f + speedFactor * 3.8f)

        rectF.set(0f, 0f, w, h)
        clipPath.reset()
        clipPath.addRoundRect(rectF, 36f, 36f, Path.Direction.CW)

        canvas.save()
        canvas.clipPath(clipPath)

        val door = openDoorCode
        val bmp = if (door != null) studioBmp else roadBmp
        srcRect.set(0, 0, bmp.width, bmp.height)
        dstRect.set(0f, 0f, w, h)
        canvas.drawBitmap(bmp, srcRect, dstRect, roadPaint)

        if (door != null) {
            drawDoorOpenFx(canvas, w, h, door)
        } else {
            if (nightLightsOn) {
                canvas.drawRect(0f, 0f, w, h, nightTintPaint)
                drawPixelExactHeadlights(canvas, w, h)
            }
            if (speedKmh >= 3f) {
                drawAnimatedRoadSpeedLines(canvas, w, h)
            }
        }

        // Top & bottom subtle gradient for HUD text contrast
        if (lastHeight != h) {
            lastHeight = h
            bottomGradPaint.shader = LinearGradient(
                0f, h * 0.68f, 0f, h,
                Color.TRANSPARENT, Color.argb(225, 4, 8, 15), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, h * 0.68f, w, h, bottomGradPaint)
        canvas.restore()

        // Outer neon border
        borderPaint.color = when {
            door != null -> Color.parseColor("#FF4D6D")
            nightLightsOn -> Color.parseColor("#00D4FF")
            else -> Color.parseColor("#2E4C6C")
        }
        canvas.drawRoundRect(2f, 2f, w - 2f, h - 2f, 36f, 36f, borderPaint)

        // Keep 60fps animation running when driving, night mode, or door open
        if (speedKmh >= 3f || door != null || nightLightsOn) {
            postInvalidateOnAnimation()
        }
    }

    private fun drawPixelExactHeadlights(canvas: Canvas, w: Float, h: Float) {
        // Exact measured lamp centers on xl6_road_car (652x596):
        // L_HEAD=(0.182, 0.530), R_HEAD=(0.575, 0.517), L_FOG=(0.170, 0.682), R_FOG=(0.634, 0.667)
        val lhX = w * 0.182f; val lhY = h * 0.530f
        val rhX = w * 0.575f; val rhY = h * 0.517f
        val lfX = w * 0.170f; val lfY = h * 0.682f
        val rfX = w * 0.634f; val rfY = h * 0.667f

        val pulse = 0.92f + 0.08f * sin(animPhase * 1.5f)
        beamPaint.color = Color.argb((105 * pulse).toInt(), 195, 236, 255)

        // Volumetric left & right headlight road beams
        leftBeamPath.apply {
            reset()
            moveTo(lhX, lhY)
            lineTo(0f, h * 0.70f)
            lineTo(0f, h)
            lineTo(w * 0.28f, h)
            close()
        }
        rightBeamPath.apply {
            reset()
            moveTo(rhX, rhY)
            lineTo(w * 0.16f, h)
            lineTo(w * 0.62f, h)
            lineTo(w * 0.70f, h * 0.76f)
            close()
        }
        canvas.drawPath(leftBeamPath, beamPaint)
        canvas.drawPath(rightBeamPath, beamPaint)

        // Crisp LED headlight & fog lamp core flares
        canvas.drawOval(lhX - w * 0.040f, lhY - h * 0.018f, lhX + w * 0.040f, lhY + h * 0.018f, flarePaint)
        canvas.drawOval(rhX - w * 0.066f, rhY - h * 0.022f, rhX + w * 0.066f, rhY + h * 0.022f, flarePaint)
        canvas.drawOval(lfX - w * 0.022f, lfY - h * 0.022f, lfX + w * 0.022f, lfY + h * 0.022f, flarePaint)
        canvas.drawOval(rfX - w * 0.024f, rfY - h * 0.022f, rfX + w * 0.024f, rfY + h * 0.022f, flarePaint)
    }

    private fun drawAnimatedRoadSpeedLines(canvas: Canvas, w: Float, h: Float) {
        val alpha = (80 + (speedKmh * 1.4f)).toInt().coerceIn(70, 210)
        speedLinePaint.alpha = alpha
        for (i in 0..4) {
            val t = ((animPhase + i * 0.22f) % 1.0f)
            val startX = w * (0.76f + t * 0.20f)
            val startY = h * (0.68f + t * 0.26f)
            val endX = startX + w * 0.11f
            val endY = startY + h * 0.07f
            canvas.drawLine(startX, startY, endX, endY, speedLinePaint)
        }
    }

    private fun drawDoorOpenFx(canvas: Canvas, w: Float, h: Float, door: String) {
        val (nx, ny) = when (door) {
            "FL" -> 0.36f to 0.56f
            "FR" -> 0.64f to 0.58f
            "RL" -> 0.52f to 0.52f
            "RR" -> 0.72f to 0.53f
            else -> 0.80f to 0.48f // BOOT
        }
        val cx = w * nx
        val cy = h * ny
        val pulseR = 22f + 22f * ((sin(animPhase * 3.2f) + 1f) * 0.5f)
        doorPulsePaint.alpha = (255 - (pulseR * 4f)).toInt().coerceIn(60, 255)
        canvas.drawCircle(cx, cy, pulseR, doorPulsePaint)
        canvas.drawCircle(cx, cy, 12f, doorDotPaint)
    }
}
