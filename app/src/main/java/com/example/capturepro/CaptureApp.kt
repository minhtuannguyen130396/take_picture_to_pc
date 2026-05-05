package com.example.capturepro

import android.app.Application
import android.app.NotificationChannel
import android.app.NotificationManager
import android.os.Build

class CaptureApp : Application() {

    override fun onCreate() {
        super.onCreate()
        createNotificationChannel()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Camera Capture Service",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Thông báo cho service chụp ảnh nền"
                setShowBadge(false)
            }
            getSystemService(NotificationManager::class.java)
                .createNotificationChannel(channel)
        }
    }

    companion object {
        const val CHANNEL_ID = "capture_service_channel"
        const val NOTIFICATION_ID = 1001
    }
}
