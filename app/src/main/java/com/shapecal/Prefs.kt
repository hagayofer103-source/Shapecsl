package com.shapecal

import android.content.Context

data class Settings(
    val hourLabels: Boolean = true,
    val guideLines: Boolean = true,
    val otherMonthDays: Boolean = true,
    val nested: Boolean = false,
    val mondayFirst: Boolean = false,
    val haptics: Boolean = true,
    val theme: Int = 0, // 0 system, 1 light, 2 dark
    val dayStart: Int = 7,
    val dayEnd: Int = 23,
) {
    val mode get() = if (nested) OverlapMode.NESTED else OverlapMode.SIDE_BY_SIDE
}

/** Settings and per-event styles. Styles live on this phone only. */
class Prefs(context: Context) {
    private val settings = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val styles = context.getSharedPreferences("styles", Context.MODE_PRIVATE)

    fun load() = Settings(
        settings.getBoolean("hourLabels", true), settings.getBoolean("guideLines", true),
        settings.getBoolean("otherMonthDays", true), settings.getBoolean("nested", false),
        settings.getBoolean("mondayFirst", false), settings.getBoolean("haptics", true),
        settings.getInt("theme", 0), settings.getInt("dayStart", 7), settings.getInt("dayEnd", 23),
    )

    fun save(s: Settings) = settings.edit()
        .putBoolean("hourLabels", s.hourLabels).putBoolean("guideLines", s.guideLines)
        .putBoolean("otherMonthDays", s.otherMonthDays).putBoolean("nested", s.nested)
        .putBoolean("mondayFirst", s.mondayFirst).putBoolean("haptics", s.haptics)
        .putInt("theme", s.theme).putInt("dayStart", s.dayStart).putInt("dayEnd", s.dayEnd)
        .apply()

    fun style(e: Event): Style {
        val saved = styles.getString(e.id.toString(), null)?.split(",")
        return if (saved == null) Style(e.color or 0xFF000000.toInt())
        else Style(saved[0].toInt(), Shape.valueOf(saved[1]), Pattern.valueOf(saved[2]))
    }

    fun setStyle(id: Long, s: Style) = styles.edit().putString(id.toString(), "${s.color},${s.shape},${s.pattern}").apply()
}
