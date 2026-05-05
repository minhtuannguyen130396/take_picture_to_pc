package com.example.capturepro.model

data class AppConfig(
    val captureIntervalMs: Long = 2000,
    val cameraId: String = "0",
    val imageWidth: Int = 1920,
    val imageHeight: Int = 1080,
    val imageQuality: Int = 90,
    /** "continuous" = CONTINUOUS_PICTURE (chụp ngay, không chờ AF lock)
     *  "auto"       = AF_MODE_AUTO (trigger AF trước mỗi lần chụp) */
    val focusMode: String = "continuous",
    val meteringAreaSize: Int = 150,
    /** Số ảnh tối đa giữ lại trên thiết bị, ảnh cũ hơn sẽ bị xóa. 0 = không giới hạn */
    val maxImages: Int = 60,
    val focusPoints: List<FocusPoint> = listOf(
        FocusPoint(0.5f, 0.5f, 1000)
    )
)
