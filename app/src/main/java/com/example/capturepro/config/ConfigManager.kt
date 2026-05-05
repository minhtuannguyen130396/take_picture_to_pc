package com.example.capturepro.config

import android.content.Context
import android.util.Log
import com.example.capturepro.model.AppConfig
import com.google.gson.Gson
import java.io.File

class ConfigManager(private val context: Context) {

    private val gson = Gson()

    /** File người dùng đặt tay qua: adb push config.json /sdcard/Android/data/com.example.capturepro/files/config.json */
    private val externalConfigFile: File
        get() = File(context.getExternalFilesDir(null), "config.json")

    fun load(): AppConfig {
        if (externalConfigFile.exists()) {
            try {
                val config = gson.fromJson(externalConfigFile.readText(), AppConfig::class.java)
                Log.i(TAG, "Loaded external config: $externalConfigFile")
                return config
            } catch (e: Exception) {
                Log.w(TAG, "Failed to parse external config, falling back to bundled", e)
            }
        }
        return try {
            val json = context.assets.open("config.json").bufferedReader().readText()
            val config = gson.fromJson(json, AppConfig::class.java)
            Log.i(TAG, "Loaded bundled config")
            config
        } catch (e: Exception) {
            Log.w(TAG, "Failed to parse bundled config, using defaults", e)
            AppConfig()
        }
    }

    /** Thư mục lưu ảnh — truy cập qua ADB: adb pull /sdcard/Android/data/com.example.capturepro/files/captures/ */
    fun getOutputDir(): File {
        val dir = File(context.getExternalFilesDir(null), "captures")
        if (!dir.exists()) dir.mkdirs()
        return dir
    }

    fun getExternalConfigPath(): String = externalConfigFile.absolutePath

    companion object {
        private const val TAG = "ConfigManager"
    }
}
