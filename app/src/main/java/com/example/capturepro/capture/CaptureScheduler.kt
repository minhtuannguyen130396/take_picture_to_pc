package com.example.capturepro.capture

import android.os.Handler
import android.os.HandlerThread

class CaptureScheduler {

    private val thread = HandlerThread("CaptureScheduler").apply { start() }
    private val handler = Handler(thread.looper)
    private var captureRunnable: Runnable? = null

    fun start(intervalMs: Long, onCapture: () -> Unit) {
        stop()
        captureRunnable = object : Runnable {
            override fun run() {
                onCapture()
                handler.postDelayed(this, intervalMs)
            }
        }
        handler.postDelayed(captureRunnable!!, intervalMs)
    }

    fun stop() {
        captureRunnable?.let { handler.removeCallbacks(it) }
        captureRunnable = null
    }

    fun release() {
        stop()
        thread.quitSafely()
    }
}
