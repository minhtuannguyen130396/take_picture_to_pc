package com.example.capturepro

import android.Manifest
import android.content.ComponentName
import android.content.Intent
import android.content.ServiceConnection
import android.content.pm.PackageManager
import android.os.Bundle
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import androidx.activity.result.contract.ActivityResultContracts
import androidx.appcompat.app.AppCompatActivity
import androidx.core.content.ContextCompat
import com.example.capturepro.config.FocusPreferences
import com.example.capturepro.databinding.ActivityMainBinding
import com.example.capturepro.service.CameraService

class MainActivity : AppCompatActivity() {

    private lateinit var binding: ActivityMainBinding
    private lateinit var focusPrefs: FocusPreferences
    private var cameraService: CameraService? = null
    private var bound = false

    private val uiHandler = Handler(Looper.getMainLooper())
    private val refreshRunnable = object : Runnable {
        override fun run() { refreshStatus(); uiHandler.postDelayed(this, 1000) }
    }

    private val serviceConnection = object : ServiceConnection {
        override fun onServiceConnected(name: ComponentName, binder: IBinder) {
            cameraService = (binder as CameraService.LocalBinder).getService()
            bound = true; refreshStatus()
        }
        override fun onServiceDisconnected(name: ComponentName) {
            cameraService = null; bound = false
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        if (granted) launchSetup() else
            binding.tvStatusMessage.text = "Cần quyền CAMERA để tiếp tục"
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding     = ActivityMainBinding.inflate(layoutInflater)
        focusPrefs  = FocusPreferences(this)
        setContentView(binding.root)

        binding.btnStart.setOnClickListener { onStartClicked() }
        binding.btnStop.setOnClickListener  { onStopClicked() }

        bindService(Intent(this, CameraService::class.java), serviceConnection, 0)
    }

    override fun onResume()  { super.onResume();  uiHandler.post(refreshRunnable) }
    override fun onPause()   { super.onPause();   uiHandler.removeCallbacks(refreshRunnable) }
    override fun onDestroy() { if (bound) unbindService(serviceConnection); super.onDestroy() }

    // ─── Buttons ──────────────────────────────────────────────────────────────

    private fun onStartClicked() {
        if (bound && cameraService?.isRunning == true) return
        if (hasCameraPermission()) launchSetup() else
            permissionLauncher.launch(Manifest.permission.CAMERA)
    }

    private fun onStopClicked() {
        stopService(Intent(this, CameraService::class.java))
        if (bound) { unbindService(serviceConnection); bound = false; cameraService = null }
        updateUiStopped("Đã dừng")
    }

    /** Mở SetupActivity để chọn focus points, sau đó service tự khởi động. */
    private fun launchSetup() {
        startActivity(Intent(this, SetupActivity::class.java))
    }

    // ─── UI update ────────────────────────────────────────────────────────────

    private fun refreshStatus() {
        val svc = cameraService
        if (svc == null || !svc.isRunning) updateUiStopped(null)
        else updateUiRunning(svc)
    }

    private fun updateUiRunning(svc: CameraService) {
        binding.tvStatus.text = "RUNNING"
        binding.tvStatus.setBackgroundResource(R.drawable.bg_status_running)
        binding.tvStatusMessage.text = svc.statusMessage
        binding.tvLastCapture.text   = svc.lastCaptureTime
        binding.tvSavedCount.text    = svc.savedCount.toString()
        if (svc.outputPath.isNotEmpty()) {
            binding.tvOutputDir.text = svc.outputPath
            binding.tvAdbHint.text   =
                "trigger: adb shell am broadcast -a ${CameraService.ACTION_CAPTURE}\n" +
                "pull:    adb pull ${svc.outputPath} ./output/"
        }
        // Bind nếu chưa bind (ví dụ: service restart khi app đóng)
        if (!bound) bindService(Intent(this, CameraService::class.java), serviceConnection, 0)
    }

    private fun updateUiStopped(msg: String?) {
        binding.tvStatus.text = "STOPPED"
        binding.tvStatus.setBackgroundResource(R.drawable.bg_status_stopped)
        if (msg != null) binding.tvStatusMessage.text = msg
        else if (!bound || cameraService == null)
            binding.tvStatusMessage.text =
                if (focusPrefs.hasSetup()) "Nhấn START để chụp (focus đã cấu hình)"
                else "Nhấn START → chọn điểm focus → bắt đầu chụp"
    }

    private fun hasCameraPermission() =
        ContextCompat.checkSelfPermission(this, Manifest.permission.CAMERA) ==
                PackageManager.PERMISSION_GRANTED
}
