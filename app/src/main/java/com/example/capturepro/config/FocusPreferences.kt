package com.example.capturepro.config

import android.content.Context
import com.example.capturepro.model.FocusSetupData
import com.google.gson.Gson

class FocusPreferences(context: Context) {

    private val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val gson = Gson()

    fun save(data: FocusSetupData) {
        prefs.edit().putString(KEY_DATA, gson.toJson(data)).apply()
    }

    fun load(): FocusSetupData? {
        val json = prefs.getString(KEY_DATA, null) ?: return null
        return try {
            gson.fromJson(json, FocusSetupData::class.java)
        } catch (e: Exception) {
            null
        }
    }

    fun hasSetup(): Boolean = prefs.contains(KEY_DATA)

    fun clear() {
        prefs.edit().remove(KEY_DATA).apply()
    }

    companion object {
        private const val PREFS_NAME = "focus_setup"
        private const val KEY_DATA   = "setup_data"
    }
}
