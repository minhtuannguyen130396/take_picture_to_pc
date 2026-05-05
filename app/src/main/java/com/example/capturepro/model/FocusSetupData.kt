package com.example.capturepro.model

data class LockedFocusPoint(
    val x: Float = 0.5f,            // display normalized 0.0–1.0 (toạ độ người dùng tap)
    val y: Float = 0.5f,
    val lensDistance: Float = -1f,  // diopters; -1 = không hỗ trợ manual focus
    val pointIndex: Int = 1         // 1-based, dùng trong tên file _fp1, _fp2...
)

data class FocusSetupData(
    val points: List<LockedFocusPoint> = emptyList(),
    val isoSensitivity: Int = -1,    // -1 = dùng auto exposure
    val exposureTimeNs: Long = -1L   // -1 = dùng auto exposure
)
