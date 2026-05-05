package com.example.capturepro.camera

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.ImageFormat
import android.graphics.Matrix
import android.graphics.Rect
import android.graphics.SurfaceTexture
import android.hardware.camera2.*
import android.media.ImageReader
import android.os.Handler
import android.os.HandlerThread
import android.util.Log
import android.util.Size
import android.view.Surface
import android.view.TextureView
import com.example.capturepro.model.AppConfig

/**
 * Camera2 cho giai đoạn setup: hiển thị preview trên TextureView,
 * cho người dùng tap chọn điểm focus, đo lensDistance + AE khi AF lock.
 */
class SetupCamera2(
    private val context: Context,
    private val config: AppConfig
) {
    interface Listener {
        /** Gọi trên main thread khi AF đã lock tại (displayX, displayY). */
        fun onPointFocused(displayX: Float, displayY: Float,
                           lensDistance: Float, iso: Int, exposureTimeNs: Long)
        fun onError(message: String)
    }

    var listener: Listener? = null

    private val cameraManager = context.getSystemService(Context.CAMERA_SERVICE) as CameraManager
    private var cameraDevice: CameraDevice? = null
    private var captureSession: CameraCaptureSession? = null
    private var previewSurface: Surface? = null
    private var sensorArraySize: Rect? = null
    private var sensorOrientation = 0
    private var previewSize = Size(1280, 720)
    private var textureView: TextureView? = null

    private val thread = HandlerThread("SetupCamera").apply { start() }
    private val handler = Handler(thread.looper)
    private val mainHandler = android.os.Handler(android.os.Looper.getMainLooper())

    // AF state tracking
    @Volatile private var afWaiting = false
    @Volatile private var pendingDisplayX = 0f
    @Volatile private var pendingDisplayY = 0f
    private var afTimeoutRunnable: Runnable? = null

    // AE readings cập nhật liên tục từ preview
    @Volatile private var lastIso = -1
    @Volatile private var lastExposureNs = -1L

    @SuppressLint("MissingPermission")
    fun openWithPreview(tv: TextureView) {
        textureView = tv
        try {
            val characteristics = cameraManager.getCameraCharacteristics(config.cameraId)
            sensorArraySize  = characteristics.get(CameraCharacteristics.SENSOR_INFO_ACTIVE_ARRAY_SIZE)
            sensorOrientation = characteristics.get(CameraCharacteristics.SENSOR_ORIENTATION) ?: 0

            val map = characteristics.get(CameraCharacteristics.SCALER_STREAM_CONFIGURATION_MAP)!!
            previewSize = choosePreviewSize(map.getOutputSizes(SurfaceTexture::class.java), tv.width, tv.height)

            applyTransform(tv, previewSize, sensorOrientation)

            val st = tv.surfaceTexture!!
            st.setDefaultBufferSize(previewSize.width, previewSize.height)
            previewSurface = Surface(st)

            cameraManager.openCamera(config.cameraId, deviceCallback, handler)
        } catch (e: Exception) {
            Log.e(TAG, "openWithPreview failed", e)
            mainHandler.post { listener?.onError("Cannot open camera: ${e.message}") }
        }
    }

    /**
     * Người dùng tap tại (displayX, displayY) chuẩn hoá 0–1.
     * Gửi AF trigger tại vùng tương ứng trên sensor.
     */
    fun focusAtPoint(displayX: Float, displayY: Float) {
        if (afWaiting) return
        val device  = cameraDevice  ?: return
        val session = captureSession ?: return
        val surface = previewSurface ?: return

        afWaiting       = true
        pendingDisplayX = displayX
        pendingDisplayY = displayY

        val (sx, sy) = FocusHelper.displayToSensor(displayX, displayY, sensorOrientation)

        try {
            // 1. Cancel AF cũ
            val cancel = buildPreviewRequest(device, surface, sx, sy, CaptureRequest.CONTROL_AF_TRIGGER_CANCEL)
            session.capture(cancel, null, handler)

            // 2. Repeating preview với region mới
            val preview = buildPreviewRequest(device, surface, sx, sy, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
            session.setRepeatingRequest(preview, previewCallback, handler)

            // 3. Trigger AF
            val trigger = buildPreviewRequest(device, surface, sx, sy, CaptureRequest.CONTROL_AF_TRIGGER_START)
            session.capture(trigger, null, handler)
        } catch (e: CameraAccessException) {
            afWaiting = false
            Log.e(TAG, "focusAtPoint failed", e)
            return
        }

        // Timeout: nếu camera không báo AF_LOCKED sau 3s → tự động tiếp tục
        afTimeoutRunnable?.let { handler.removeCallbacks(it) }
        afTimeoutRunnable = Runnable {
            if (afWaiting) {
                Log.w(TAG, "AF timeout — proceeding without lock (fixed-focus or slow camera)")
                afWaiting = false
                mainHandler.post {
                    listener?.onPointFocused(pendingDisplayX, pendingDisplayY,
                        -1f, lastIso, lastExposureNs)
                }
            }
        }
        handler.postDelayed(afTimeoutRunnable!!, AF_TIMEOUT_MS)
    }

    fun close() {
        afTimeoutRunnable?.let { handler.removeCallbacks(it) }
        afTimeoutRunnable = null
        afWaiting = false
        try { captureSession?.close() } catch (_: Exception) {}
        captureSession = null
        try { cameraDevice?.close() } catch (_: Exception) {}
        cameraDevice = null
        previewSurface?.release()
        previewSurface = null
        thread.quitSafely()
    }

    // ─── Camera2 callbacks ────────────────────────────────────────────────────

    private val deviceCallback = object : CameraDevice.StateCallback() {
        override fun onOpened(camera: CameraDevice) {
            cameraDevice = camera
            val surface = previewSurface ?: return
            try {
                @Suppress("DEPRECATION")
                camera.createCaptureSession(listOf(surface), sessionCallback, handler)
            } catch (e: CameraAccessException) {
                mainHandler.post { listener?.onError("Session failed: ${e.message}") }
            }
        }
        override fun onDisconnected(camera: CameraDevice) { camera.close(); cameraDevice = null }
        override fun onError(camera: CameraDevice, error: Int) {
            camera.close(); cameraDevice = null
            mainHandler.post { listener?.onError("Camera error $error") }
        }
    }

    private val sessionCallback = object : CameraCaptureSession.StateCallback() {
        override fun onConfigured(session: CameraCaptureSession) {
            captureSession = session
            // Bắt đầu preview với center focus
            val device = cameraDevice ?: return
            val surface = previewSurface ?: return
            try {
                val req = buildPreviewRequest(device, surface, 0.5f, 0.5f, CaptureRequest.CONTROL_AF_TRIGGER_IDLE)
                session.setRepeatingRequest(req, previewCallback, handler)
            } catch (e: CameraAccessException) {
                Log.e(TAG, "startPreview failed", e)
            }
        }
        override fun onConfigureFailed(session: CameraCaptureSession) {
            mainHandler.post { listener?.onError("Session config failed") }
        }
    }

    private val previewCallback = object : CameraCaptureSession.CaptureCallback() {
        override fun onCaptureCompleted(session: CameraCaptureSession, request: CaptureRequest, result: TotalCaptureResult) {
            // Luôn cập nhật AE
            result.get(CaptureResult.SENSOR_SENSITIVITY)?.let { lastIso = it }
            result.get(CaptureResult.SENSOR_EXPOSURE_TIME)?.let { lastExposureNs = it }

            if (!afWaiting) return
            val afState = result.get(CaptureResult.CONTROL_AF_STATE) ?: return
            if (afState == CaptureResult.CONTROL_AF_STATE_FOCUSED_LOCKED ||
                afState == CaptureResult.CONTROL_AF_STATE_NOT_FOCUSED_LOCKED) {
                afWaiting = false
                afTimeoutRunnable?.let { handler.removeCallbacks(it) }
                afTimeoutRunnable = null
                val lensDistance = result.get(CaptureResult.LENS_FOCUS_DISTANCE) ?: -1f
                val dx = pendingDisplayX
                val dy = pendingDisplayY
                val iso   = lastIso
                val expNs = lastExposureNs
                mainHandler.post {
                    listener?.onPointFocused(dx, dy, lensDistance, iso, expNs)
                }
            }
        }
    }

    // ─── Helpers ──────────────────────────────────────────────────────────────

    private fun buildPreviewRequest(
        device: CameraDevice, surface: Surface,
        sensorX: Float, sensorY: Float, trigger: Int
    ): CaptureRequest {
        return device.createCaptureRequest(CameraDevice.TEMPLATE_PREVIEW).apply {
            addTarget(surface)
            set(CaptureRequest.CONTROL_AF_MODE, CaptureRequest.CONTROL_AF_MODE_AUTO)
            set(CaptureRequest.CONTROL_AE_MODE, CaptureRequest.CONTROL_AE_MODE_ON)
            set(CaptureRequest.CONTROL_AF_TRIGGER, trigger)
            sensorArraySize?.let { sz ->
                val rects = FocusHelper.singleMeteringRect(sensorX, sensorY, sz)
                set(CaptureRequest.CONTROL_AF_REGIONS, rects)
                set(CaptureRequest.CONTROL_AE_REGIONS, rects)
            }
        }.build()
    }

    private fun choosePreviewSize(sizes: Array<Size>, viewW: Int, viewH: Int): Size {
        val targetW = if (viewW > 0) viewW else 1080
        val targetH = if (viewH > 0) viewH else 1920
        return sizes
            .filter { it.width <= 1920 && it.height <= 1920 }
            .minByOrNull {
                val dw = (it.width  - targetW).toLong()
                val dh = (it.height - targetH).toLong()
                dw * dw + dh * dh
            } ?: sizes[0]
    }

    private fun applyTransform(tv: TextureView, size: Size, orientation: Int) {
        val viewW = tv.width.takeIf { it > 0 } ?: return
        val viewH = tv.height.takeIf { it > 0 } ?: return
        val cx = viewW / 2f
        val cy = viewH / 2f
        val matrix = Matrix()
        // The camera HAL already delivers the preview stream in the correct display
        // orientation (via SurfaceTexture's internal transform).  Adding our own rotation
        // here would double-rotate (e.g. 90° HAL + 90° here = 180°), causing the tap
        // coordinates and the AF metering region to be 90° apart — the "X/Y swap" bug.
        //
        // We only need to apply center-crop scaling so the preview fills the view without
        // distortion when the preview aspect ratio differs from the view aspect ratio.
        if (orientation == 90 || orientation == 270) {
            // After HAL rotation the effective portrait size is (size.height × size.width).
            val scale = maxOf(
                viewW.toFloat() / size.height,
                viewH.toFloat() / size.width
            )
            matrix.postScale(
                size.height.toFloat() / viewW * scale,
                size.width.toFloat()  / viewH * scale,
                cx, cy
            )
        }
        // orientation == 0 or 180: HAL delivers the stream already aligned; no extra
        // transform required for a portrait-locked activity.
        mainHandler.post { tv.setTransform(matrix) }
    }

    companion object {
        private const val TAG = "SetupCamera2"
        private const val AF_TIMEOUT_MS = 3000L
    }
}
