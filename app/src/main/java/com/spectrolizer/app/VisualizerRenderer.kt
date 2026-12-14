package com.spectrolizer.app

import android.opengl.GLES30
import android.opengl.GLSurfaceView
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.nio.FloatBuffer
import javax.microedition.khronos.opengles.GL10
import kotlin.math.cos
import kotlin.math.sin

class VisualizerRenderer : GLSurfaceView.Renderer {
    @Volatile var preset = 0
    @Volatile var palette = 0
    @Volatile var sensitivity = 1f
    @Volatile var density = 65
    @Volatile var spectrum = FloatArray(128) { 0.08f }
    private var time = 0f
    private var buffer: FloatBuffer? = null
    private var program = 0
    private var positionLocation = 0
    private var colorLocation = 0

    override fun onSurfaceCreated(gl: GL10?, config: javax.microedition.khronos.egl.EGLConfig?) {
        GLES30.glClearColor(0.018f, 0.027f, 0.043f, 1f)
        GLES30.glEnable(GLES30.GL_BLEND)
        GLES30.glBlendFunc(GLES30.GL_SRC_ALPHA, GLES30.GL_ONE)
        GLES30.glDisable(GLES30.GL_DEPTH_TEST)
        program = createProgram()
        positionLocation = GLES30.glGetAttribLocation(program, "aPosition")
        colorLocation = GLES30.glGetAttribLocation(program, "aColor")
        GLES30.glUseProgram(program)
    }

    override fun onSurfaceChanged(gl: GL10?, width: Int, height: Int) {
        GLES30.glViewport(0, 0, width, height)
    }

    override fun onDrawFrame(gl: GL10?) {
        time += 0.016f
        GLES30.glClear(GLES30.GL_COLOR_BUFFER_BIT)
        val bass = spectrum.take(12).average().toFloat()
        val burst = (bass * sensitivity).coerceIn(0f, 1.8f)
        val (r, g, b) = paletteColor()
        when (preset) {
            0 -> drawLaserHorizon(r, g, b, burst)
            1 -> drawBassReactor(r, g, b, burst)
            2 -> drawHolographicBars(r, g, b, burst)
            3 -> drawDualWave(r, g, b, burst)
            else -> drawTunnel(r, g, b, burst)
        }
    }

    private fun paletteColor(): Triple<Float, Float, Float> = when (palette) {
        1 -> Triple(0.15f, 1f, 0.35f)
        2 -> Triple(1f, 0.32f, 0.08f)
        3 -> Triple(0.15f, 0.55f, 1f)
        4 -> Triple((0.5f + 0.5f * sin(time.toDouble()).toFloat()), 0.8f, (0.5f + 0.5f * cos(time.toDouble()).toFloat()))
        else -> if (time.toInt() % 2 == 0) Triple(0.1f, 0.9f, 1f) else Triple(1f, 0.2f, 0.75f)
    }

    private fun put(points: FloatArray): FloatBuffer {
        val buf = ByteBuffer.allocateDirect(points.size * 4).order(ByteOrder.nativeOrder()).asFloatBuffer()
        buf.put(points).position(0)
        buffer = buf
        return buf
    }

    private fun MutableList<Float>.addPoints(vararg values: Float) {
        values.forEach { add(it) }
    }

    private fun drawLaserHorizon(r: Float, g: Float, b: Float, burst: Float) {
        val count = (20 + density).coerceAtMost(100)
        val points = ArrayList<Float>(count * 12)
        for (i in 0 until count) {
            val x = -1f + i * 2f / (count - 1)
            val v = spectrum[(i * spectrum.size / count).coerceAtMost(spectrum.lastIndex)] * sensitivity
            val y = -0.10f + v * 0.9f
            points.addPoints(x, -0.18f, r, g, b, 0.9f)
            points.addPoints(x, y - burst * 0.04f, r, g, b, 1f)
        }
        val lineCount = points.size
        val data = FloatArray(lineCount)
        points.forEachIndexed { i, f -> data[i] = f }
        drawArrays(GLES30.GL_LINES, data, 6)
        // perspective grid
        val grid = ArrayList<Float>()
        for (i in 0..16) {
            val x = -1f + i * 2f / 16
            grid.addPoints(x, -0.18f, r * 0.5f, g * 0.5f, b * 0.5f, 0.6f)
            grid.addPoints(x * 0.3f, -1f, r * 0.5f, g * 0.5f, b * 0.5f, 0.4f)
        }
        for (i in 0..10) {
            val t = i / 10f
            val y = -0.18f - t * 0.82f
            grid.addPoints(-1f, y, r * 0.5f, g * 0.5f, b * 0.5f, 0.35f)
            grid.addPoints(1f, y, r * 0.5f, g * 0.5f, b * 0.5f, 0.35f)
        }
        val gridData = FloatArray(grid.size)
        grid.forEachIndexed { i, f -> gridData[i] = f }
        drawArrays(GLES30.GL_LINES, gridData, 6)
    }

    private fun drawBassReactor(r: Float, g: Float, b: Float, burst: Float) {
        val count = (density + 24).coerceAtMost(160)
        val points = FloatArray(count * 12)
        for (i in 0 until count) {
            val a = i * 6.2831853f / count
            val v = spectrum[(i * spectrum.size / count).coerceAtMost(spectrum.lastIndex)] * sensitivity
            val inner = 0.18f + burst * 0.09f
            val outer = inner + v * 0.55f
            val ai = i * 12
            points[ai] = cos(a.toDouble()).toFloat() * inner
            points[ai + 1] = sin(a.toDouble()).toFloat() * inner * 0.72f
            points[ai + 2] = r
            points[ai + 3] = g
            points[ai + 4] = b
            points[ai + 5] = 1f
            points[ai + 6] = cos(a.toDouble()).toFloat() * outer
            points[ai + 7] = sin(a.toDouble()).toFloat() * outer * 0.72f
            points[ai + 8] = r
            points[ai + 9] = g
            points[ai + 10] = b
            points[ai + 11] = 0.95f
        }
        drawArrays(GLES30.GL_LINES, points, 6)
    }

    private fun drawHolographicBars(r: Float, g: Float, b: Float, burst: Float) {
        val count = (density / 3).coerceIn(12, 42)
        val points = ArrayList<Float>()
        for (i in 0 until count) {
            val x = -0.95f + i * 1.9f / count
            val w = 0.75f / count
            val v = spectrum[(i * spectrum.size / count).coerceAtMost(spectrum.lastIndex)] * sensitivity
            val h = (0.08f + v * 0.75f + burst * 0.08f).coerceAtMost(0.95f)
            points.addPoints(x - w, -0.8f, r, g, b, 0.75f)
            points.addPoints(x - w, -0.8f + h, r, g, b, 1f)
            points.addPoints(x + w, -0.8f, r, g, b, 0.75f)
            points.addPoints(x + w, -0.8f + h, r, g, b, 1f)
            points.addPoints(x - w, -0.8f + h, r, g, b, 0.9f)
            points.addPoints(x + w, -0.8f + h, r, g, b, 0.9f)
        }
        val data = FloatArray(points.size)
        points.forEachIndexed { i, f -> data[i] = f }
        drawArrays(GLES30.GL_LINES, data, 6)
    }

    private fun drawDualWave(r: Float, g: Float, b: Float, burst: Float) {
        val count = (density * 2).coerceIn(50, 180)
        val points = FloatArray(count * 12)
        for (i in 0 until count) {
            val x = -1f + i * 2f / (count - 1)
            val v = spectrum[(i * spectrum.size / count).coerceAtMost(spectrum.lastIndex)] * sensitivity
            val y1 = sin((x * 10f + time * 2.5f).toDouble()).toFloat() * (0.12f + v * 0.42f)
            val y2 = sin((x * 7f - time * 3.2f + burst).toDouble()).toFloat() * (0.10f + v * 0.35f)
            val ai = i * 12
            points[ai] = x
            points[ai + 1] = y1
            points[ai + 2] = r
            points[ai + 3] = g
            points[ai + 4] = b
            points[ai + 5] = 1f
            points[ai + 6] = x
            points[ai + 7] = y2
            points[ai + 8] = b
            points[ai + 9] = g
            points[ai + 10] = r
            points[ai + 11] = 0.85f
        }
        drawArrays(GLES30.GL_LINE_STRIP, points, 6)
    }

    private fun drawTunnel(r: Float, g: Float, b: Float, burst: Float) {
        val points = ArrayList<Float>()
        for (ring in 0 until 14) {
            val z = (ring / 14f + (time * 0.18f) % 0.071f)
            val radius = 0.08f + z * z * 1.2f + burst * 0.08f
            val segments = (density / 2).coerceIn(18, 60)
            for (i in 0 until segments) {
                val a = i * 6.2831853f / segments
                val v = spectrum[(i * spectrum.size / segments).coerceAtMost(spectrum.lastIndex)] * sensitivity
                val rr = radius + v * 0.04f
                val a2 = (i + 1) * 6.2831853f / segments
                points.addPoints(
                    cos(a.toDouble()).toFloat() * rr,
                    sin(a.toDouble()).toFloat() * rr * 0.65f,
                    r, g, b, (1f - z).coerceIn(0.12f, 0.9f)
                )
                points.addPoints(
                    cos(a2.toDouble()).toFloat() * rr,
                    sin(a2.toDouble()).toFloat() * rr * 0.65f,
                    r, g, b, (1f - z).coerceIn(0.12f, 0.9f)
                )
            }
        }
        val data = FloatArray(points.size)
        points.forEachIndexed { i, f -> data[i] = f }
        drawArrays(GLES30.GL_LINES, data, 6)
    }

    private fun drawArrays(mode: Int, data: FloatArray, strideFloats: Int) {
        val buf = put(data)
        GLES30.glUseProgram(program)
        GLES30.glLineWidth(2.2f)
        GLES30.glEnableVertexAttribArray(positionLocation)
        GLES30.glEnableVertexAttribArray(colorLocation)
        GLES30.glVertexAttribPointer(positionLocation, 2, GLES30.GL_FLOAT, false, strideFloats * 4, buf)
        // Use a second pointer for RGBA starting at float offset 2 in the same buffer
        buf.position(2)
        GLES30.glVertexAttribPointer(colorLocation, 4, GLES30.GL_FLOAT, false, strideFloats * 4, buf)
        GLES30.glDrawArrays(mode, 0, data.size / strideFloats)
        GLES30.glDisableVertexAttribArray(positionLocation)
        GLES30.glDisableVertexAttribArray(colorLocation)
    }

    private fun createProgram(): Int {
        val vertex = """
            #version 300 es
            layout(location = 0) in vec2 aPosition;
            layout(location = 1) in vec4 aColor;
            out vec4 vColor;
            void main() {
                gl_Position = vec4(aPosition, 0.0, 1.0);
                gl_PointSize = 4.0;
                vColor = aColor;
            }
        """.trimIndent()
        val fragment = """
            #version 300 es
            precision mediump float;
            in vec4 vColor;
            out vec4 fragColor;
            void main() { fragColor = vColor; }
        """.trimIndent()
        val vs = compile(GLES30.GL_VERTEX_SHADER, vertex)
        val fs = compile(GLES30.GL_FRAGMENT_SHADER, fragment)
        val result = GLES30.glCreateProgram()
        GLES30.glAttachShader(result, vs)
        GLES30.glAttachShader(result, fs)
        GLES30.glLinkProgram(result)
        return result
    }

    private fun compile(type: Int, source: String): Int {
        val shader = GLES30.glCreateShader(type)
        GLES30.glShaderSource(shader, source)
        GLES30.glCompileShader(shader)
        return shader
    }
}
