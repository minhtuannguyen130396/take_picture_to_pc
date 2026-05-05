package com.example.capturepro.storage

import android.media.Image
import android.util.Log
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.atomic.AtomicInteger

class ImageSaver(
    private val outputDir: File,
    private val maxImages: Int = 60
) {
    private val dateFormat = SimpleDateFormat("yyyyMMdd_HHmmss_SSS", Locale.US)
    private val savedCount = AtomicInteger(0)
    @Volatile var lastSavedFile: File? = null
        private set

    fun save(image: Image): File? {
        val bytes = try {
            val buffer = image.planes[0].buffer
            val b = ByteArray(buffer.remaining())
            buffer.get(b)
            b
        } finally {
            image.close()
        }

        val filename = "capture_${dateFormat.format(Date())}.jpg"
        val file = File(outputDir, filename)
        return try {
            FileOutputStream(file).use { it.write(bytes) }
            savedCount.incrementAndGet()
            lastSavedFile = file
            Log.d(TAG, "Saved #${savedCount.get()}: $filename")
            if (maxImages > 0) deleteOldest()
            file
        } catch (e: Exception) {
            Log.e(TAG, "Failed to save image", e)
            null
        }
    }

    private fun deleteOldest() {
        val files = outputDir.listFiles { f -> f.extension == "jpg" } ?: return
        if (files.size <= maxImages) return
        files.sortedBy { it.lastModified() }
            .take(files.size - maxImages)
            .forEach { if (it.delete()) Log.d(TAG, "Deleted old: ${it.name}") }
    }

    fun getSavedCount(): Int = savedCount.get()

    companion object { private const val TAG = "ImageSaver" }
}
