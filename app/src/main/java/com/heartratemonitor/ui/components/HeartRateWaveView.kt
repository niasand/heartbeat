package com.heartratemonitor.ui.components

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.DashPathEffect
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.os.Handler
import android.os.Looper
import android.view.GestureDetector
import android.view.MotionEvent
import android.view.View
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import com.heartratemonitor.util.WaveformMath
import com.heartratemonitor.util.WaveformPoint
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 心率曲线。支持按真实时间比例绘制，并在断连空隙处断开折线。
 */
@Composable
fun HeartRateWaveView(
    samples: List<WaveformPoint>,
    modifier: Modifier = Modifier,
    waveColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    gridColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
    gridBigColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.32f),
    backgroundColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.surface,
    axisColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
    tooltipBackground: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.inverseSurface,
    tooltipContent: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.inverseOnSurface,
    fixedHeight: Dp? = null,
    showYAxis: Boolean = false,
    yAxisRange: IntRange = 50..200,
) {
    val yAxisLabels = yAxisRange.step(50).toList()
    val density = LocalDensity.current
    val labelWidthPx = with(density) { (if (showYAxis) 40.dp else 0.dp).toPx() }
    val darkSurface = backgroundColor.luminance() < 0.4f

    AndroidView(
        factory = { ctx ->
            WaveChartView(ctx).apply { setWillNotDraw(false) }
        },
        update = { view ->
            view.setData(
                points = samples,
                yAxisLabels = yAxisLabels,
                showYAxis = showYAxis,
                labelWidthPx = labelWidthPx,
                waveColor = waveColor.toArgb(),
                gridColor = gridColor.toArgb(),
                gridBigColor = gridBigColor.toArgb(),
                bgColor = backgroundColor.toArgb(),
                axisColor = axisColor.toArgb(),
                tooltipBg = tooltipBackground.toArgb(),
                tooltipFg = tooltipContent.toArgb(),
                darkSurface = darkSurface
            )
        },
        modifier = modifier
    )
}

@Composable
fun HeartRateWaveView(
    heartRateHistory: List<Int>,
    modifier: Modifier = Modifier,
    waveColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.primary,
    gridColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f),
    gridBigColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.outline.copy(alpha = 0.32f),
    backgroundColor: androidx.compose.ui.graphics.Color = MaterialTheme.colorScheme.surface,
    fixedHeight: Dp? = null,
    showYAxis: Boolean = false,
    yAxisRange: IntRange = 50..200,
) {
    val now = System.currentTimeMillis()
    val samples = heartRateHistory.asReversed().mapIndexed { index, hr ->
        WaveformPoint(timestamp = now - (heartRateHistory.size - 1 - index) * 1000L, heartRate = hr)
    }
    HeartRateWaveView(
        samples = samples,
        modifier = modifier,
        waveColor = waveColor,
        gridColor = gridColor,
        gridBigColor = gridBigColor,
        backgroundColor = backgroundColor,
        fixedHeight = fixedHeight,
        showYAxis = showYAxis,
        yAxisRange = yAxisRange
    )
}

private class WaveChartView(context: Context) : View(context) {

    private var layoutPoints: List<com.heartratemonitor.util.WaveformLayoutPoint> = emptyList()
    private var yAxisLabels: List<Int> = emptyList()
    private var showYAxis: Boolean = false
    private var labelWidthPx: Float = 0f
    private var waveColor: Int = Color.RED
    private var gridColor: Int = Color.GREEN
    private var gridBigColor: Int = Color.GREEN
    private var bgColor: Int = Color.WHITE
    private var axisColor: Int = Color.DKGRAY
    private var tooltipBg: Int = Color.DKGRAY
    private var tooltipFg: Int = Color.WHITE
    private var darkSurface: Boolean = false

    private var selectedX: Float = -1f
    private var selectedIndex: Int = -1
    private val autoHideHandler = Handler(Looper.getMainLooper())
    private val autoHideRunnable = Runnable { clearSelection() }
    private val timeFormat = SimpleDateFormat("HH:mm:ss", Locale.CHINA)
    private val axisTimeFormat = SimpleDateFormat("HH:mm", Locale.CHINA)

    private val gestureDetector: GestureDetector
    private val wavePath = Path()
    private val glowPath = Path()
    private var glowShader: LinearGradient? = null
    private var cachedShaderHeight = -1f
    private var cachedShaderColor = 0

    private val bgPaint = Paint()
    private val gridPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val wavePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        strokeWidth = 2.5f
    }
    private val glowPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val refLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 0.5f
    }
    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 24f
        typeface = Typeface.DEFAULT
        textAlign = Paint.Align.RIGHT
    }
    private val xLabelPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 22f
        textAlign = Paint.Align.CENTER
    }
    private val indicatorLinePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
        setPathEffect(DashPathEffect(floatArrayOf(6f, 4f), 0f))
    }
    private val indicatorDotPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val indicatorRingPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 2f
    }
    private val bubblePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.FILL }
    private val bubbleStrokePaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1f
    }
    private val bubbleTextPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 26f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }

    init {
        gestureDetector = GestureDetector(context, object : GestureDetector.SimpleOnGestureListener() {
            override fun onLongPress(e: MotionEvent) { handleTouch(e.x) }
            override fun onDown(e: MotionEvent): Boolean {
                handleTouch(e.x)
                return true
            }
            override fun onScroll(e1: MotionEvent?, e2: MotionEvent, dx: Float, dy: Float): Boolean {
                if (selectedIndex >= 0) handleTouch(e2.x)
                return true
            }
            override fun onSingleTapUp(e: MotionEvent): Boolean {
                handleTouch(e.x)
                scheduleAutoHide()
                return true
            }
        })
    }

    override fun onDetachedFromWindow() {
        autoHideHandler.removeCallbacks(autoHideRunnable)
        super.onDetachedFromWindow()
    }

    override fun onTouchEvent(event: MotionEvent): Boolean {
        gestureDetector.onTouchEvent(event)
        when (event.action) {
            MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> scheduleAutoHide()
        }
        return true
    }

    private fun chartWidth(): Float = width.toFloat() - labelWidthPx - 4f

    private fun xFor(fraction: Float): Float = labelWidthPx + fraction * chartWidth()

    private fun handleTouch(touchX: Float) {
        if (layoutPoints.isEmpty()) return
        val index = layoutPoints.indices.minByOrNull { i ->
            kotlin.math.abs(xFor(layoutPoints[i].xFraction) - touchX)
        } ?: return
        val snappedX = xFor(layoutPoints[index].xFraction)
        if (index != selectedIndex || touchX != selectedX) {
            selectedIndex = index
            selectedX = snappedX
            autoHideHandler.removeCallbacks(autoHideRunnable)
            invalidate()
        }
    }

    private fun scheduleAutoHide() {
        autoHideHandler.removeCallbacks(autoHideRunnable)
        autoHideHandler.postDelayed(autoHideRunnable, 2000)
    }

    private fun clearSelection() {
        selectedIndex = -1
        selectedX = -1f
        invalidate()
    }

    fun setData(
        points: List<WaveformPoint>,
        yAxisLabels: List<Int>,
        showYAxis: Boolean,
        labelWidthPx: Float,
        waveColor: Int,
        gridColor: Int,
        gridBigColor: Int,
        bgColor: Int,
        axisColor: Int,
        tooltipBg: Int,
        tooltipFg: Int,
        darkSurface: Boolean
    ) {
        this.layoutPoints = WaveformMath.layout(points)
        this.yAxisLabels = yAxisLabels
        this.showYAxis = showYAxis
        this.labelWidthPx = labelWidthPx
        this.waveColor = waveColor
        this.gridColor = gridColor
        this.gridBigColor = gridBigColor
        this.bgColor = bgColor
        this.axisColor = axisColor
        this.tooltipBg = tooltipBg
        this.tooltipFg = tooltipFg
        this.darkSurface = darkSurface
        invalidate()
    }

    override fun onDraw(canvas: Canvas) {
        super.onDraw(canvas)
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return

        bgPaint.color = bgColor
        canvas.drawRect(0f, 0f, w, h, bgPaint)
        drawGrid(canvas, w, h, 20f, gridColor)
        drawGrid(canvas, w, h, 50f, gridBigColor)

        val minVal = 40f
        val maxVal = 220f
        val range = maxVal - minVal
        val topPad = h * 0.12f
        val bottomPad = h * 0.82f
        val chartHeight = bottomPad - topPad
        val leftPad = labelWidthPx
        val rightPad = 4f

        if (showYAxis) {
            textPaint.color = axisColor
            refLinePaint.color = Color.argb(40, Color.red(axisColor), Color.green(axisColor), Color.blue(axisColor))
            yAxisLabels.forEach { hr ->
                val normalized = (hr - minVal) / range
                val y = bottomPad - normalized * chartHeight
                canvas.drawLine(leftPad, y, w, y, refLinePaint)
                canvas.drawText("$hr", leftPad - 4f, y + 8f, textPaint)
            }
        }

        if (layoutPoints.isEmpty()) return

        fun yFor(hr: Int): Float {
            val normalized = (hr.coerceIn(40, 220) - minVal) / range
            return bottomPad - normalized * chartHeight
        }

        wavePath.rewind()
        glowPath.rewind()
        var glowStarted = false
        layoutPoints.forEachIndexed { index, item ->
            val x = xFor(item.xFraction)
            val y = yFor(item.point.heartRate)
            if (index == 0 || item.breakBefore) {
                wavePath.moveTo(x, y)
                if (!glowStarted) {
                    glowPath.moveTo(x, y)
                    glowStarted = true
                } else {
                    glowPath.moveTo(x, y)
                }
            } else {
                wavePath.lineTo(x, y)
                glowPath.lineTo(x, y)
            }
        }
        wavePaint.color = waveColor
        canvas.drawPath(wavePath, wavePaint)

        if (layoutPoints.size > 1) {
            val lastX = xFor(layoutPoints.last().xFraction)
            val firstX = xFor(layoutPoints.first().xFraction)
            glowPath.lineTo(lastX, h)
            glowPath.lineTo(firstX, h)
            glowPath.close()
            if (glowShader == null || cachedShaderHeight != h || cachedShaderColor != waveColor) {
                glowShader = LinearGradient(
                    0f, topPad, 0f, h, intArrayOf(
                        Color.argb(38, Color.red(waveColor), Color.green(waveColor), Color.blue(waveColor)),
                        Color.argb(5, Color.red(waveColor), Color.green(waveColor), Color.blue(waveColor)),
                        Color.TRANSPARENT
                    ), null, Shader.TileMode.CLAMP
                )
                cachedShaderHeight = h
                cachedShaderColor = waveColor
            }
            glowPaint.shader = glowShader
            canvas.drawPath(glowPath, glowPaint)
            glowPaint.shader = null
        }

        xLabelPaint.color = axisColor
        val first = layoutPoints.first().point.timestamp
        val last = layoutPoints.last().point.timestamp
        canvas.drawText(axisTimeFormat.format(Date(first)), leftPad + 28f, h - 8f, xLabelPaint)
        canvas.drawText(axisTimeFormat.format(Date(last)), w - rightPad - 28f, h - 8f, xLabelPaint)

        val latest = layoutPoints.last()
        val lastX = xFor(latest.xFraction)
        val lastY = yFor(latest.point.heartRate)
        indicatorDotPaint.color = if (darkSurface) Color.WHITE else waveColor
        indicatorRingPaint.color = waveColor
        canvas.drawCircle(lastX, lastY, 5f, indicatorDotPaint)
        canvas.drawCircle(lastX, lastY, 7f, indicatorRingPaint)

        if (selectedIndex in layoutPoints.indices && selectedX >= 0f) {
            val selected = layoutPoints[selectedIndex]
            val hr = selected.point.heartRate
            val dotY = yFor(hr)
            indicatorLinePaint.color = Color.argb(180, Color.red(axisColor), Color.green(axisColor), Color.blue(axisColor))
            canvas.drawLine(selectedX, topPad, selectedX, bottomPad, indicatorLinePaint)
            canvas.drawCircle(selectedX, dotY, 6f, indicatorDotPaint)
            canvas.drawCircle(selectedX, dotY, 8f, indicatorRingPaint)

            val label = "${timeFormat.format(Date(selected.point.timestamp))}  $hr BPM"
            bubbleTextPaint.color = tooltipFg
            bubblePaint.color = tooltipBg
            bubbleStrokePaint.color = Color.argb(120, Color.red(tooltipFg), Color.green(tooltipFg), Color.blue(tooltipFg))
            val textWidth = bubbleTextPaint.measureText(label)
            val bubbleW = textWidth + 24f
            val bubbleH = 40f
            val bubbleX = (selectedX - bubbleW / 2f).coerceIn(leftPad, w - rightPad - bubbleW)
            val bubbleY = (dotY - bubbleH - 16f).coerceAtLeast(4f)
            val bubbleRect = RectF(bubbleX, bubbleY, bubbleX + bubbleW, bubbleY + bubbleH)
            canvas.drawRoundRect(bubbleRect, 8f, 8f, bubblePaint)
            canvas.drawRoundRect(bubbleRect, 8f, 8f, bubbleStrokePaint)
            canvas.drawText(label, bubbleRect.centerX(), bubbleRect.centerY() + 9f, bubbleTextPaint)
        }
    }

    private fun drawGrid(canvas: Canvas, w: Float, h: Float, gridSize: Float, color: Int) {
        gridPaint.color = color
        gridPaint.strokeWidth = 1f
        var y = 0f
        while (y < h) {
            canvas.drawLine(0f, y, w, y, gridPaint)
            y += gridSize
        }
        var x = 0f
        while (x < w) {
            canvas.drawLine(x, 0f, x, h, gridPaint)
            x += gridSize
        }
    }
}
