package com.example.capturepro

import android.content.Intent
import android.graphics.SurfaceTexture
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.MotionEvent
import android.view.TextureView
import android.view.View
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import com.example.capturepro.camera.SetupCamera2
import com.example.capturepro.config.ConfigManager
import com.example.capturepro.config.FocusPreferences
import com.example.capturepro.databinding.ActivitySetupBinding
import com.example.capturepro.model.FocusSetupData
import com.example.capturepro.model.LockedFocusPoint
import com.example.capturepro.service.CameraService

class SetupActivity : AppCompatActivity() {

    private lateinit var binding: ActivitySetupBinding
    private lateinit var setupCamera: SetupCamera2
    private lateinit var focusPrefs: FocusPreferences

    private val lockedPoints = mutableListOf<LockedFocusPoint>()
    private var totalNeeded = 5
    private var afInProgress = false

    private var lastIso = -1
    private var lastExposureNs = -1L

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        binding = ActivitySetupBinding.inflate(layoutInflater)
        setContentView(binding.root)

        focusPrefs = FocusPreferences(this)
        val config = ConfigManager(this).load()
        totalNeeded = config.focusPoints.size.coerceAtLeast(1)
        setupCamera = SetupCamera2(this, config)

        setupCamera.listener = object : SetupCamera2.Listener {
            override fun onPointFocused(
                displayX: Float, displayY: Float,
                lensDistance: Float, iso: Int, exposureTimeNs: Long
            ) {
                afInProgress = false
                lastIso = iso
                lastExposureNs = exposureTimeNs

                val index = lockedPoints.size + 1
                lockedPoints.add(LockedFocusPoint(displayX, displayY, lensDistance, index))
                binding.focusOverlay.confirmLastDot()
                updateInstruction()

                if (lockedPoints.size >= totalNeeded) {
                    onAllPointsSelected()
                }
            }

            override fun onError(message: String) {
                afInProgress = false
                binding.tvStatus.text = "Lỗi: $message"
            }
        }

        // TextureView ready
        binding.textureView.surfaceTextureListener = object : TextureView.SurfaceTextureListener {
            override fun onSurfaceTextureAvailable(st: SurfaceTexture, w: Int, h: Int) {
                setupCamera.openWithPreview(binding.textureView)
            }
            override fun onSurfaceTextureSizeChanged(st: SurfaceTexture, w: Int, h: Int) {}
            override fun onSurfaceTextureDestroyed(st: SurfaceTexture) = true
            override fun onSurfaceTextureUpdated(st: SurfaceTexture) {}
        }
        if (binding.textureView.isAvailable) {
            setupCamera.openWithPreview(binding.textureView)
        }

        // Tap trên overlay → chọn focus point
        binding.focusOverlay.setOnTouchListener { _, event ->
            if (event.action == MotionEvent.ACTION_DOWN && !afInProgress && lockedPoints.size < totalNeeded) {
                val nx = event.x / binding.focusOverlay.width
                val ny = event.y / binding.focusOverlay.height
                afInProgress = true
                binding.tvStatus.text = "Đang lấy nét điểm ${lockedPoints.size + 1}..."
                binding.focusOverlay.addPendingDot(nx, ny, lockedPoints.size + 1)
                setupCamera.focusAtPoint(nx, ny)
            }
            true
        }

        binding.btnCancel.setOnClickListener {
            setupCamera.close()
            finish()
        }

        binding.btnRedo.setOnClickListener {
            lockedPoints.clear()
            afInProgress = false
            binding.focusOverlay.clear()
            binding.btnRedo.isEnabled = false
            updateInstruction()
        }

        updateInstruction()
    }

    override fun onDestroy() {
        setupCamera.close()
        super.onDestroy()
    }

    private fun updateInstruction() {
        val done = lockedPoints.size
        binding.tvInstruction.text = "Chạm để chọn điểm lấy nét ($done / $totalNeeded)"
        binding.btnRedo.isEnabled = done > 0
        if (!afInProgress) binding.tvStatus.text = ""
    }

    private fun onAllPointsSelected() {
        binding.tvInstruction.text = "Hoàn tất! Đang khởi động..."
        binding.focusOverlay.setOnTouchListener(null)
        binding.tvStatus.text = "ISO: $lastIso | Exp: ${lastExposureNs / 1_000_000}ms"

        val setupData = FocusSetupData(
            points = lockedPoints.toList(),
            isoSensitivity = lastIso,
            exposureTimeNs = lastExposureNs
        )
        focusPrefs.save(setupData)

        // Đóng camera trước, delay nhỏ để camera release hoàn toàn rồi mới start service
        Handler(Looper.getMainLooper()).postDelayed({
            setupCamera.close()
            startCameraService()
            finish()
        }, 600)
    }

    private fun startCameraService() {
        val intent = Intent(this, CameraService::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            startForegroundService(intent)
        } else {
            startService(intent)
        }
    }
}
