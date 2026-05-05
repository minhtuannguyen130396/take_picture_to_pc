package com.example.capturepro.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.Image
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.view.Surface
import com.example.capturepro.model.AppConfig
import com.example.capturepro.model.FocusSetupData
import com.example.capturepro.model.LockedFocusPoint
import java.util.concurrent.ConcurrentLinkedQueue

/**
 * Headless Camera2 controller cho giai đoạn capture.
 * Nếu [focusSetup] có dữ liệu: dùng MANUAL AF (LENS_FOCUS_DISTANCE) + locked AE.
 * Nếu null: fallback CONTINUOUS_PICTURE + auto AE.
 */
class Camera2Controller(
    private val context: Context,
    private val config: AppConfig,
    private val focusSetup: FocusSetupData?,
    private val onReady: () -> Unit,
    private val onError: (String) -> Unit
) {
    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var imageReader: ImageReader? = null
    private var dummyTexture: SurfaceTexture? = null
    private var dummySurface: Surface? = null
    private var sensorArraySize: Rect? = null
    private var sensorOrientation = 0
    private var supportsManualFocus = false
    private var supportsManualExposure = false

    private val thread = HandlerThread("Camera2Worker").apply { start() }
    val handler = Handler(thread.looper)
    private val savingThread = HandlerThread("ImageSaving").apply { start() }
    private val savingHandler = Handler(savingThread.looper)

    private val callbackQueue = ConcurrentLinkedQueue<Pair<Int, (Image, Int) -> Unit>>()

    private val hasLockedFocus get() =
        focusSetup != null && focusSetup.points.isNotEmpty()

    private val hasLockedAE get() =
        focusSetup != null && focusSetup.isoSensitivity > 0 && focusSetup.exposureTimeNs > 0

    @SuppressLint("MissingPermission")
    fun open() {
        try {
            val characteristics = cameraManager.getCameraCharacteristics(config.cameraId)
            sensorArraySize   = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

            val afModes = characteristics.get(CameraCharacteristics.CONTROL_AF_AVAILABLE_MODES) ?: intArrayOf()
            supportsManualFocus = afModes.contains(CaptureRequest.CONTROL_AF_MODE_OFF)

            val sensitivityRange = characteristics.get(CameraCharacteristics.SENSOR_INFO_SENSITIVITY_RANGE)
            supportsManualExposure = sensitivityRange != null

            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            val jpegSizes = map.getOutputSizes(ImageFormat.JPEG)
            val bestSize = jpegSizes.minByOrNull {
                val dw = (it.width  - config.imageWidth).toLong()
                val dh = (it.height - config.imageHeight).toLong()
                dw * dw + dh * dh
            } ?: jpegSizes[0]

            Log.i(TAG, "Capture size: ${bestSize.width}x${bestSize.height} | manualFocus=$supportsManualFocus | manualAE=$supportsManualExposure")

            imageReader = ImageReader.newInstance(bestSize.width, bestSize.height, ImageFormat.JPEG, 3)
            imageReader!!.setOnImageAvailableListener({ reader ->
                val image = reader.acquireLatestImage() ?: return@setOnImageAvailableListener
                val entry = callbackQueue.poll()
                if (entry != null) {
                    val (idx, cb) = entry
                    savingHandler.post { cb(image, idx) }
                } else {
                    image.close()
                }
            }, handler)

            dummyTexture = SurfaceTexture(0).also { it.setDefaultBufferSize(4, 4) }
            dummySurface = Surface(dummyTexture)

            cameraManager.openCamera(config.cameraId, deviceCallback, handler)
        } catch (e: Exception) {
            Log.e(TAG, "open() failed", e)
            onError("Cannot open camera: ${e.message}")
        }
    }

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            cameraDevice = camera; createSession()
        }
        override fun onDisconnected(camera: CameraDevice) { camera.close(); cameraDevice = null }
        override fun onError(camera: CameraDevice, error: Int) {
            camera.close(); cameraDevice = null
            onError("Camera hardware error: $error")
        }
    }

    private fun createSession() {
        val device = cameraDevice ?: return
        try {
            @Suppress("DEPRECATION")
            device.createCaptureSession(listOfNotNull(dummySurface, imageReader?.surface), sessionCallback, handler)
        } catch (e: CameraAccessException) {
            onError("Session creation failed: ${e.message}")
        }
    }

    private val sessionCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            startRepeatingPreview()
            onReady()
        }
        override fun onConfigureFailed(session: CameraCaptureSession) {
            onError("CaptureSession configuration failed")
        }
    }

    private fun startRepeatingPreview() {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val surface = dummySurface ?: return
        try {
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
                addTarget(surface)
                applyAfMode(this, null)
                applyAeMode(this)
            }.build()
            session.setRepeatingRequest(req, null, handler)
        } catch (e: CameraAccessException) {
            Log.e(TAG, "startRepeatingPreview failed", e)
        }
    }

    // ─── Public API ───────────────────────────────────────────────────────────

    fun captureForPoint(
        point: LockedFocusPoint,
        pointIndex: Int,
        onCaptured: (Image, Int) -> Unit
    ) {
        val device = cameraDevice ?: return
        val session = captureSession ?: return
        val readerSurface = imageReader?.surface ?: return

        callbackQueue.offer(Pair(pointIndex, onCaptured))

        try {
            val req = device.createCaptureRequest(CameraDevice.TEMPLATE_STILL_CAPTURE).apply {
                addTarget(readerSurface)
                set(CaptureRequest.JPEG_QUALITY, config.imageQuality.toByte())
                applyAfMode(this, point)
                applyAeMode(this)
            }.build()
            session.capture(req, null, handler)
        } catch (e: CameraAccessException) {
            callbackQueue.poll()
            Log.e(TAG, "captureForPoint failed (fp$pointIndex)", e)
        }
    }

    // ─── AF / AE helpers ──────────────────────────────────────────────────────

    private fun applyAfMode(builder: CaptureRequest.Builder, point: LockedFocusPoint?) {
        if (hasLockedFocus && supportsManualFocus && point != null && point.lensDistance >= 0) {
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_OFF)
            builder.set(CaptureRequest.LENS_FOCUS_DISTANCE, point.lensDistance)
        } else {
            // Fallback: dùng continuous picture, set metering region nếu có
            builder.set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_CONTINUOUS_PICTURE)
            if (point != null) applyMeteringRegion(builder, point)
        }
    }

    private fun applyAeMode(builder: CaptureRequest.Builder) {
        if (hasLockedAE && supportsManualExposure) {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_OFF)
            builder.set(CaptureRequest.SENSOR_SENSITIVITY, focusSetup!!.isoSensitivity)
            builder.set(CaptureRequest.SENSOR_EXPOSURE_TIME, focusSetup.exposureTimeNs)
        } else {
            builder.set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
        }
    }

    private fun applyMeteringRegion(builder: CaptureRequest.Builder, point: LockedFocusPoint) {
        val sensorSize = sensorArraySize ?: return
        val (sx, sy) = FocusHelper.displayToSensor(point.x, point.y, sensorOrientation)
        val rects = FocusHelper.singleMeteringRect(sx, sy, sensorSize, config.meteringAreaSize / 2)
        builder.set(CaptureRequest.CONTROL_AF_REGIONS, rects)
        builder.set(CaptureRequest.CONTROL_AE_REGIONS, rects)
    }

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    fun close() {
        callbackQueue.clear()
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        imageReader?.close(); imageReader = null
        dummySurface?.release(); dummySurface = null
        dummyTexture?.release(); dummyTexture = null
        thread.quitSafely()
        savingThread.quitSafely()
    }

    companion object { private const val TAG = "Camera2Controller" }
}
