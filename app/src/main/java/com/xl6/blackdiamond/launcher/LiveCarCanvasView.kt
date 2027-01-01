package com.xl6.blackdiamond.launcher

import android.animation.ArgbEvaluator
import android.content.Context
import android.graphics.*
import android.util.AttributeSet
import android.view.View
import kotlin.math.abs
import kotlin.math.sin

class LiveCarCanvasView @JvmOverloads constructor(
    context: Context,
    attrs: AttributeSet? = null,
    defStyleAttr: Int = 0
) : View(context, attrs, defStyleAttr) {

    private val roadBmp: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.xl6_road_car)
    private val studioBmp: Bitmap = BitmapFactory.decodeResource(resources, R.drawable.xl6_studio_car)
    private var customRoadBmp: Bitmap? = null

    private var speedKmh: Float = 0f
    private var nightLightsOn: Boolean = false
    private var openDoorCode: String? = null // "FL", "FR", "RL", "RR", "BOOT" or null
    private var videoOverlayActive: Boolean = false

    // Smooth transition state
    private var currentBmp: Bitmap = roadBmp
    private var prevBmp: Bitmap? = null
    private var bmpBlend: Float = 1f
    private var videoReveal: Float = 0f // 0 = show static canvas photo, 1 = show driving video underneath
    private var nightTintAlpha: Float = 0f
    private var displayedBorderColor: Int = Color.TRANSPARENT
    private val colorEvaluator = ArgbEvaluator()

    private var animPhase: Float = 0f
    private var lastFrameMs: Long = System.currentTimeMillis()

    private val srcRect = Rect()
    private val dstRect = RectF()
    private val roadSrcRect = Rect()
    private val roadDstRect = RectF()
    private val studioCarRect = RectF()
    private val bottomGradPaint = Paint()
    private var lastHeight: Float = 0f

    private val roadPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val prevPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val studioBgPaint = Paint().apply { color = Color.BLACK }
    private val nightTintPaint = Paint().apply { color = Color.argb(95, 4, 9, 20) }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG)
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

    fun setCustomRoadBitmap(bitmap: Bitmap?) {
        customRoadBmp = bitmap
        syncTargetBitmap()
        invalidate()
    }

    fun setVideoOverlayActive(active: Boolean) {
        if (videoOverlayActive == active) return
        videoOverlayActive = active
        lastFrameMs = System.currentTimeMillis()
        invalidate()
    }

    fun setTelemetry(speedKmh: Float, nightLightsOn: Boolean, openDoorCode: String?) {
        this.speedKmh = speedKmh.coerceAtLeast(0f)
        this.nightLightsOn = nightLightsOn
        this.openDoorCode = openDoorCode
        syncTargetBitmap()
        lastFrameMs = System.currentTimeMillis()
        invalidate()
    }

    private fun syncTargetBitmap() {
        val target = when {
            openDoorCode != null -> studioBmp
            customRoadBmp != null -> customRoadBmp!!
            else -> roadBmp
        }
        if (target !== currentBmp) {
            prevBmp = currentBmp
            currentBmp = target
            bmpBlend = 0f
        }
    }

    private fun computeCenterCropSrc(
        bmp: Bitmap,
        viewRatio: Float,
        anchorY: Float,
        outRect: Rect
    ) {
        val bmpRatio = bmp.width.toFloat() / bmp.height.toFloat()
        val cropW: Int
        val cropH: Int
        if (bmpRatio > viewRatio) {
            cropH = bmp.height
            cropW = (cropH * viewRatio).toInt().coerceAtMost(bmp.width)
        } else {
            cropW = bmp.width
            cropH = (cropW / viewRatio).toInt().coerceAtMost(bmp.height)
        }
        val left = ((bmp.width - cropW) * 0.5f).toInt().coerceIn(0, bmp.width - cropW)
        val top = ((bmp.height - cropH) * anchorY).toInt().coerceIn(0, bmp.height - cropH)
        outRect.set(left, top, left + cropW, top + cropH)
    }

    private fun computeFitCenterDst(bmp: Bitmap, w: Float, h: Float, outRect: RectF) {
        val viewRatio = w / h
        val bmpRatio = bmp.width.toFloat() / bmp.height.toFloat()
        val drawW: Float
        val drawH: Float
        if (bmpRatio > viewRatio) {
            drawW = w
            drawH = w / bmpRatio
        } else {
            drawH = h
            drawW = h * bmpRatio
        }
        val left = (w - drawW) * 0.5f
        val top = (h - drawH) * 0.5f
        outRect.set(left, top, left + drawW, top + drawH)
    }

    private fun drawFittedBitmap(
        canvas: Canvas,
        bmp: Bitmap,
        w: Float,
        h: Float,
        isCustom: Boolean,
        bobY: Float,
        paint: Paint
    ) {
        val viewRatio = w / h
        when {
            bmp === studioBmp -> {
                // Pure black studio fill + unstretched fitCenter so full XL6 & plate fit cleanly on every screen
                studioBgPaint.alpha = paint.alpha
                canvas.drawRect(0f, 0f, w, h, studioBgPaint)
                srcRect.set(0, 0, bmp.width, bmp.height)
                computeFitCenterDst(bmp, w, h, studioCarRect)
                canvas.drawBitmap(bmp, srcRect, studioCarRect, paint)
            }
            isCustom -> {
                val scaleZoom = if (speedKmh >= 3f) 1.06f + 0.03f * sin(animPhase * 0.6f) else 1.02f
                computeCenterCropSrc(bmp, viewRatio, 0.5f, srcRect)
                val padW = w * (scaleZoom - 1f) * 0.5f
                val padH = h * (scaleZoom - 1f) * 0.5f
                dstRect.set(-padW, -padH + bobY, w + padW, h + padH + bobY)
                canvas.drawBitmap(bmp, srcRect, dstRect, paint)
            }
            else -> {
                // Widescreen 3:2 moody mountain road XL6: clean edge-to-edge centerCrop with zero seams or stretch
                computeCenterCropSrc(bmp, viewRatio, 0.54f, roadSrcRect)
                val pad = if (openDoorCode == null && speedKmh >= 3f) 5f else 0f
                roadDstRect.set(-pad, -pad + bobY, w + pad, h + pad + bobY)
                canvas.drawBitmap(bmp, roadSrcRect, roadDstRect, paint)
            }
        }
    }

    private fun mapRoadNormToScreen(nx: Float, ny: Float): Pair<Float, Float> {
        val bx = nx * roadBmp.width
        val by = ny * roadBmp.height
        val sw = roadSrcRect.width().coerceAtLeast(1)
        val sh = roadSrcRect.height().coerceAtLeast(1)
        val sx = roadDstRect.left + ((bx - roadSrcRect.left) / sw) * roadDstRect.width()
        val sy = roadDstRect.top + ((by - roadSrcRect.top) / sh) * roadDstRect.height()
        return sx to sy
    }

    private fun drawRadialGlow(canvas: Canvas, cx: Float, cy: Float, radius: Float, coreColor: Int, midColor: Int) {
        glowPaint.shader = RadialGradient(
            cx, cy, radius,
            intArrayOf(coreColor, midColor, Color.TRANSPARENT),
            floatArrayOf(0f, 0.42f, 1f),
            Shader.TileMode.CLAMP
        )
        canvas.drawCircle(cx, cy, radius, glowPaint)
    }

    private fun drawNightHeadlightsGlow(canvas: Canvas, strength: Float) {
        if (strength <= 0.02f || roadSrcRect.isEmpty || roadDstRect.isEmpty) return
        val s = strength.coerceIn(0f, 1f)
        val scaleRef = roadDstRect.width() / 1024f

        // Pixel-aligned coordinates measured directly from xl6_road_car.png (1024x682)
        val (lhx, lhy) = mapRoadNormToScreen(0.2620f, 0.5285f)
        val (rhx, rhy) = mapRoadNormToScreen(0.5510f, 0.5160f)
        val (lfx, lfy) = mapRoadNormToScreen(0.2478f, 0.6689f)
        val (rfx, rfy) = mapRoadNormToScreen(0.5927f, 0.6664f)

        val hlCore = Color.argb((195 * s).toInt(), 235, 248, 255)
        val hlMid = Color.argb((85 * s).toInt(), 165, 224, 255)
        val hlRadius = 92f * scaleRef

        val fogCore = Color.argb((165 * s).toInt(), 255, 246, 225)
        val fogMid = Color.argb((68 * s).toInt(), 220, 232, 255)
        val fogRadius = 56f * scaleRef

        // Subtle wide ground throw under front bumper
        val beamCx = (lfx + rfx) * 0.5f
        val beamCy = maxOf(lfy, rfy) + 54f * scaleRef
        drawRadialGlow(
            canvas, beamCx, beamCy, 250f * scaleRef,
            Color.argb((42 * s).toInt(), 185, 225, 255),
            Color.argb((14 * s).toInt(), 120, 185, 255)
        )

        drawRadialGlow(canvas, lhx, lhy, hlRadius, hlCore, hlMid)
        drawRadialGlow(canvas, rhx, rhy, hlRadius, hlCore, hlMid)
        drawRadialGlow(canvas, lfx, lfy, fogRadius, fogCore, fogMid)
        drawRadialGlow(canvas, rfx, rfy, fogRadius, fogCore, fogMid)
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

        val door = openDoorCode
        val custom = customRoadBmp
        val wantVideo = videoOverlayActive && door == null && custom == null
        val targetVideoReveal = if (wantVideo) 1f else 0f
        val targetNightAlpha = if (nightLightsOn && door == null) 95f else 0f
        val targetBorder = when {
            door != null -> Color.parseColor("#FF4D6D")
            nightLightsOn -> Color.parseColor("#00D4FF")
            else -> Color.TRANSPARENT
        }

        // Fast, silky ~300ms transitions
        var transitioning = false
        if (bmpBlend < 1f) {
            bmpBlend = (bmpBlend + dt * 3.4f).coerceAtMost(1f)
            if (bmpBlend >= 1f) prevBmp = null
            else transitioning = true
        }
        val videoStep = targetVideoReveal - videoReveal
        if (abs(videoStep) > 0.01f) {
            videoReveal = (videoReveal + videoStep * (dt * 10f).coerceIn(0.12f, 0.55f)).coerceIn(0f, 1f)
            transitioning = true
        } else {
            videoReveal = targetVideoReveal
        }
        val nightStep = targetNightAlpha - nightTintAlpha
        if (abs(nightStep) > 0.5f) {
            nightTintAlpha = (nightTintAlpha + nightStep * (dt * 9f).coerceIn(0.12f, 0.50f)).coerceIn(0f, 95f)
            transitioning = true
        } else {
            nightTintAlpha = targetNightAlpha
        }
        if (displayedBorderColor != targetBorder) {
            displayedBorderColor = colorEvaluator.evaluate(
                (dt * 9f).coerceIn(0.14f, 0.55f),
                displayedBorderColor,
                targetBorder
            ) as Int
            if (displayedBorderColor != targetBorder) transitioning = true
        }

        val photoVisibility = 1f - videoReveal
        val usingCustom = door == null && custom != null
        if (photoVisibility > 0.01f) {
            val bobY = if (door == null && speedKmh >= 3f) {
                sin(animPhase * 4.5f) * (1.5f + (speedKmh / 60f).coerceAtMost(2.5f))
            } else 0f

            val easedBlend = bmpBlend * bmpBlend * (3f - 2f * bmpBlend)
            val prev = prevBmp
            if (prev != null && easedBlend < 1f) {
                prevPaint.alpha = (255f * photoVisibility).toInt().coerceIn(0, 255)
                drawFittedBitmap(canvas, prev, w, h, prev === custom, bobY, prevPaint)
                roadPaint.alpha = (255f * easedBlend * photoVisibility).toInt().coerceIn(0, 255)
                drawFittedBitmap(canvas, currentBmp, w, h, currentBmp === custom, bobY, roadPaint)
            } else {
                roadPaint.alpha = (255f * photoVisibility).toInt().coerceIn(0, 255)
                drawFittedBitmap(canvas, currentBmp, w, h, usingCustom, bobY, roadPaint)
            }

            if (door != null) {
                drawDoorOpenFx(canvas, w, h, door)
            } else {
                if (nightTintAlpha > 1f) {
                    nightTintPaint.alpha = (nightTintAlpha * photoVisibility).toInt().coerceIn(0, 95)
                    canvas.drawRect(0f, 0f, w, h, nightTintPaint)
                    if (!usingCustom) {
                        val glowStrength = (nightTintAlpha / 95f) * photoVisibility
                        drawNightHeadlightsGlow(canvas, glowStrength)
                    }
                }
                if (speedKmh >= 3f && videoReveal < 0.9f) {
                    drawAnimatedRoadSpeedLines(canvas, w, h)
                }
            }
        }

        // Bottom subtle gradient for crisp HUD text contrast
        if (lastHeight != h) {
            lastHeight = h
            bottomGradPaint.shader = LinearGradient(
                0f, h * 0.68f, 0f, h,
                Color.TRANSPARENT, Color.argb(220, 4, 8, 15), Shader.TileMode.CLAMP
            )
        }
        canvas.drawRect(0f, h * 0.68f, w, h, bottomGradPaint)

        // Subtle fullscreen edge glow when night lights or door alert are active
        if (Color.alpha(displayedBorderColor) > 4) {
            borderPaint.color = displayedBorderColor
            canvas.drawRect(2f, 2f, w - 2f, h - 2f, borderPaint)
        }

        // Keep 60fps animation running during transitions, canvas driving effects, or door alerts
        if (transitioning || (!wantVideo && (speedKmh >= 3f || door != null))) {
            postInvalidateOnAnimation()
        }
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
        speedLinePaint.alpha = (alpha * 0.72f).toInt().coerceIn(45, 160)
        for (i in 0..3) {
            val t = ((animPhase * 1.15f + i * 0.25f) % 1.0f)
            val startX = w * (0.20f - t * 0.18f)
            val startY = h * (0.72f + t * 0.24f)
            val endX = startX - w * 0.09f
            val endY = startY + h * 0.055f
            canvas.drawLine(startX, startY, endX, endY, speedLinePaint)
        }
    }

    private fun drawDoorOpenFx(canvas: Canvas, w: Float, h: Float, door: String) {
        // Coordinates aligned to the 16:9 xl6_studio_car.png (car spans x=24%..76%, y=27%..76%)
        val (nx, ny) = when (door) {
            "FL" -> 0.58f to 0.49f
            "FR" -> 0.41f to 0.47f
            "RL" -> 0.67f to 0.47f
            "RR" -> 0.50f to 0.43f
            else -> 0.74f to 0.45f // BOOT
        }
        val ref = if (studioCarRect.width() > 0f && studioCarRect.height() > 0f) studioCarRect else RectF(0f, 0f, w, h)
        val cx = ref.left + ref.width() * nx
        val cy = ref.top + ref.height() * ny
        val pulseR = 22f + 22f * ((sin(animPhase * 3.2f) + 1f) * 0.5f)
        doorPulsePaint.alpha = (255 - (pulseR * 4f)).toInt().coerceIn(60, 255)
        canvas.drawCircle(cx, cy, pulseR, doorPulsePaint)
        canvas.drawCircle(cx, cy, 12f, doorDotPaint)
    }
}
