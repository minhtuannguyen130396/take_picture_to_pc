package com.example.capturepro.service

import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat
import com.example.capturepro.CaptureApp
import com.example.capturepro.MainActivity
import com.example.capturepro.R
import com.example.capturepro.camera.Camera2Controller
import com.example.capturepro.config.ConfigManager
import com.example.capturepro.config.FocusPreferences
import com.example.capturepro.model.LockedFocusPoint
import com.example.capturepro.storage.ImageSaver
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean

/**
 * ForegroundService lắng nghe lệnh chụp từ PC qua ADB broadcast.
 *
 * Trigger từ PC:
 *   adb shell am broadcast -a com.example.capturepro.ACTION_CAPTURE
 *
 * Flow:
 *   1. PC gửi broadcast → app nhận → chụp toàn bộ focus points
 *   2. Khi xong → app ghi "capture_done.txt" vào thư mục ảnh
 *   3. PC phát hiện file → adb pull ảnh → xóa capture_done.txt → lặp lại
 */
class CameraService : Service() {

    inner class LocalBinder : Binder() {
        fun getService(): CameraService = this@CameraService
    }
    private val binder = LocalBinder()

    private lateinit var configManager: ConfigManager
    private lateinit var focusPrefs: FocusPreferences
    private lateinit var imageSaver: ImageSaver
    private var camera2Controller: Camera2Controller? = null
    private var wakeLock: PowerManager.WakeLock? = null

    private val chainActive = AtomicBoolean(false)
    @Volatile private var currentPoints: List<LockedFocusPoint>? = null

    @Volatile var isRunning       = false; private set
    @Volatile var savedCount      = 0;     private set
    @Volatile var lastCaptureTime = "--";  private set
    @Volatile var outputPath      = "";    private set
    @Volatile var statusMessage   = "Đang khởi động..."; private set

    private val timeFormat = SimpleDateFormat("HH:mm:ss.SSS", Locale.US)

    // ─── Broadcast receiver ───────────────────────────────────────────────────

    private val captureReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action != ACTION_CAPTURE) return

            if (!isRunning) {
                Log.w(TAG, "Trigger ignored: service not ready")
                return
            }
            if (chainActive.get()) {
                Log.w(TAG, "Trigger ignored: capture already in progress")
                return
            }
            val pts = currentPoints ?: run {
                Log.w(TAG, "Trigger ignored: no focus points")
                return
            }

            // Xóa done signal cũ trước khi bắt đầu vòng chụp mới
            deleteDoneSignal()
            statusMessage = "Đang chụp..."
            updateNotification(statusMessage)
            Log.i(TAG, "Capture trigger received — ${pts.size} point(s)")
            triggerChain(pts)
        }
    }

    private fun registerCaptureReceiver() {
        val filter = IntentFilter(ACTION_CAPTURE)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            registerReceiver(captureReceiver, filter, RECEIVER_EXPORTED)
        } else {
            @Suppress("UnspecifiedRegisterReceiverFlag")
            registerReceiver(captureReceiver, filter)
        }
    }

    // ─── Lifecycle ────────────────────────────────────────────────────────────

    override fun onCreate() {
        super.onCreate()
        configManager = ConfigManager(this)
        focusPrefs    = FocusPreferences(this)
        acquireWakeLock()
        registerCaptureReceiver()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        startForeground(CaptureApp.NOTIFICATION_ID, buildNotification("Đang khởi động camera..."))
        startCapturing()
        return START_STICKY
    }

    override fun onBind(intent: Intent): IBinder = binder

    override fun onDestroy() {
        unregisterReceiver(captureReceiver)
        stopCapturing()
        wakeLock?.release()
        super.onDestroy()
    }

    // ─── Core ─────────────────────────────────────────────────────────────────

    private fun startCapturing() {
        val config    = configManager.load()
        val setup     = focusPrefs.load()
        val outputDir = configManager.getOutputDir()
        outputPath    = outputDir.absolutePath
        imageSaver    = ImageSaver(outputDir, config.maxImages)

        val pointCount = setup?.points?.size ?: config.focusPoints.size
        statusMessage  = "Mở camera... ($pointCount điểm focus)"

        camera2Controller = Camera2Controller(
            context    = this,
            config     = config,
            focusSetup = setup,
            onReady    = { onCameraReady(config, setup) },
            onError    = { msg -> onCameraError(msg) }
        )
        camera2Controller!!.open()
    }

    private fun onCameraReady(
        config: com.example.capturepro.model.AppConfig,
        setup: com.example.capturepro.model.FocusSetupData?
    ) {
        isRunning     = true
        currentPoints = pointsToUse(setup, config)
        val mode      = if (setup != null) "manual lock" else "auto AF"
        statusMessage = "Sẵn sàng — chờ lệnh chụp ($mode)"
        Log.i(TAG, "$statusMessage | output: $outputPath")
        updateNotification(statusMessage)
    }

    /** Ưu tiên locked points từ setup; fallback về config focusPoints. */
    private fun pointsToUse(
        setup: com.example.capturepro.model.FocusSetupData?,
        config: com.example.capturepro.model.AppConfig
    ): List<LockedFocusPoint> =
        if (setup != null && setup.points.isNotEmpty()) {
            setup.points
        } else {
            config.focusPoints.mapIndexed { i, fp ->
                LockedFocusPoint(fp.x, fp.y, lensDistance = -1f, pointIndex = i + 1)
            }
        }

    // ─── Capture chain ────────────────────────────────────────────────────────

    private fun triggerChain(points: List<LockedFocusPoint>) {
        if (!chainActive.compareAndSet(false, true)) return
        chainStep(points, 0)
    }

    private fun chainStep(points: List<LockedFocusPoint>, index: Int) {
        if (index >= points.size) {
            // Toàn bộ điểm đã chụp xong — ghi done signal để PC biết
            chainActive.set(false)
            writeDoneSignal()
            statusMessage = "Đã chụp ($savedCount) — chờ pull tiếp theo"
            updateNotification(statusMessage)
            Log.i(TAG, "Chain done — done signal written at $lastCaptureTime")
            return
        }
        camera2Controller?.captureForPoint(points[index], points[index].pointIndex) { image, _ ->
            imageSaver.save(image)
            savedCount      = imageSaver.getSavedCount()
            lastCaptureTime = timeFormat.format(Date())
            chainStep(points, index + 1)
        }
    }

    // ─── Done signal ──────────────────────────────────────────────────────────

    /**
     * Ghi capture_done.txt để báo hiệu PC rằng ảnh đã sẵn sàng để pull.
     * PC xóa file này sau khi pull xong.
     */
    private fun writeDoneSignal() {
        try {
            File(configManager.getOutputDir(), DONE_FILENAME).writeText(lastCaptureTime)
        } catch (e: Exception) {
            Log.e(TAG, "Failed to write done signal", e)
        }
    }

    private fun deleteDoneSignal() {
        try { File(configManager.getOutputDir(), DONE_FILENAME).delete() } catch (_: Exception) {}
    }

    // ─── Error / stop ─────────────────────────────────────────────────────────

    private fun onCameraError(msg: String) {
        Log.e(TAG, "Camera error: $msg")
        isRunning     = false
        currentPoints = null
        chainActive.set(false)
        statusMessage = "Lỗi: $msg"
        updateNotification(statusMessage)
        stopSelf()
    }

    private fun stopCapturing() {
        isRunning     = false
        currentPoints = null
        chainActive.set(false)
        camera2Controller?.close()
        camera2Controller = null
    }

    // ─── Wake lock ────────────────────────────────────────────────────────────

    private fun acquireWakeLock() {
        val pm = getSystemService(POWER_SERVICE) as PowerManager
        @Suppress("WakelockTimeout")
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "CapturePro::CameraWakeLock")
        wakeLock?.acquire()
    }

    // ─── Notification ─────────────────────────────────────────────────────────

    private fun buildNotification(text: String): Notification =
        NotificationCompat.Builder(this, CaptureApp.CHANNEL_ID)
            .setContentTitle("CapturePro")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0,
                    Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE
                )
            )
            .setOngoing(true)
            .build()

    private fun updateNotification(text: String) {
        (getSystemService(NOTIFICATION_SERVICE) as NotificationManager)
            .notify(CaptureApp.NOTIFICATION_ID, buildNotification(text))
    }

    companion object {
        private const val TAG           = "CameraService"
        const val ACTION_CAPTURE        = "com.example.capturepro.ACTION_CAPTURE"
        const val DONE_FILENAME         = "capture_done.txt"
    }
}
