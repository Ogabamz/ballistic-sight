package com.ballisticsight.ui

import android.content.Context
import com.ballisticsight.core.ballistics.ProjectileSpec
import org.json.JSONArray
import org.json.JSONObject

/** A weapon the user saved, with the values the solver needs. */
data class WeaponPreset(
    val name: String,
    val launchSpeedMps: Double,
    val projectileMassKg: Double,
    val projectileDiameterMm: Double,
    val dragCoefficient: Double = DEFAULT_DRAG
) {
    fun toProjectileSpec() = ProjectileSpec(
        name = name,
        massKg = projectileMassKg,
        dragCoefficient = dragCoefficient,
        diameterM = projectileDiameterMm / 1000.0,
        muzzleSpeedMps = launchSpeedMps
    )

    companion object {
        const val DEFAULT_DRAG = 0.30
    }
}

/** Saves weapons and simple settings on the phone. */
class AppSettingsStore(context: Context) {
    private val prefs = context.getSharedPreferences("ballistic_sight", Context.MODE_PRIVATE)

    fun loadPresets(): List<WeaponPreset> {
        val raw = prefs.getString(KEY_PRESETS, null) ?: return emptyList()
        return try {
            val arr = JSONArray(raw)
            (0 until arr.length()).map { i ->
                val o = arr.getJSONObject(i)
                WeaponPreset(
                    name = o.getString("name"),
                    launchSpeedMps = o.getDouble("speed"),
                    projectileMassKg = o.getDouble("mass"),
                    projectileDiameterMm = o.getDouble("diameterMm"),
                    dragCoefficient = o.optDouble("drag", WeaponPreset.DEFAULT_DRAG)
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun savePresets(list: List<WeaponPreset>) {
        val arr = JSONArray()
        list.forEach { p ->
            arr.put(
                JSONObject()
                    .put("name", p.name)
                    .put("speed", p.launchSpeedMps)
                    .put("mass", p.projectileMassKg)
                    .put("diameterMm", p.projectileDiameterMm)
                    .put("drag", p.dragCoefficient)
            )
        }
        prefs.edit().putString(KEY_PRESETS, arr.toString()).apply()
    }

    var selectedPresetName: String?
        get() = prefs.getString(KEY_SELECTED, null)
        set(v) = prefs.edit().putString(KEY_SELECTED, v).apply()

    var firstRunDone: Boolean
        get() = prefs.getBoolean(KEY_FIRST_RUN, false)
        set(v) = prefs.edit().putBoolean(KEY_FIRST_RUN, v).apply()

    var highArc: Boolean
        get() = prefs.getBoolean(KEY_HIGH_ARC, true)
        set(v) = prefs.edit().putBoolean(KEY_HIGH_ARC, v).apply()

    var windMps: Double
        get() = prefs.getFloat(KEY_WIND, 0f).toDouble()
        set(v) = prefs.edit().putFloat(KEY_WIND, v.toFloat()).apply()

    var mapType: String
        get() = prefs.getString(KEY_MAP_TYPE, "map") ?: "map"
        set(v) = prefs.edit().putString(KEY_MAP_TYPE, v).apply()

    companion object {
        private const val KEY_PRESETS = "weapon_presets"
        private const val KEY_SELECTED = "selected_preset"
        private const val KEY_FIRST_RUN = "first_run_done"
        private const val KEY_HIGH_ARC = "high_arc"
        private const val KEY_WIND = "wind_mps"
        private const val KEY_MAP_TYPE = "map_type"
    }
}
