package com.spectrolizer.app

import android.content.Context
import android.opengl.GLSurfaceView
import android.util.AttributeSet

class VisualizerSurfaceView(context: Context, attrs: AttributeSet? = null) : GLSurfaceView(context, attrs) {
    val renderer = VisualizerRenderer()

    init {
        setEGLContextClientVersion(3)
        setRenderer(renderer)
        renderMode = RENDERMODE_CONTINUOUSLY
    }

    fun updateSpectrum(values: FloatArray) {
        val copy = FloatArray(renderer.spectrum.size)
        val count = copy.size
        for (i in 0 until count) {
            val source = i * values.size / count
            copy[i] = values[source].coerceIn(0f, 1f)
        }
        renderer.spectrum = copy
    }
}
