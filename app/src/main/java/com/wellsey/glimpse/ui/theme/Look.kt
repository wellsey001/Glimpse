package com.wellsey.glimpse.ui.theme

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Light or dark. Black is dark with true-black backgrounds (saves battery on OLED screens). */
enum class ThemeMode(val label: String) { System("Auto"), Light("Light"), Dark("Dark"), Black("Black") }

/** Accent colour. [Auto] uses the colour picked in Knock-Off, else the wallpaper's colours. */
enum class Palette(val label: String, val argb: Long?) {
    Auto("Auto", null),
    Wallpaper("Wallpaper", null),
    Glimpse("Glimpse", 0xFF7C4DFF),
    Blue("Blue", 0xFF2F5DA8),
    Teal("Teal", 0xFF00897B),
    Green("Green", 0xFF2E7D32),
    Orange("Orange", 0xFFE07A1F),
    Red("Red", 0xFFC62828),
    Pink("Pink", 0xFFD0407A),
    Mono("Mono", 0xFF5F6368),
}

/** How the photo grid looks. */
enum class GridStyle(val label: String) { Classic("Classic"), Rounded("Rounded") }

/** The user's look-and-feel choices. */
object Look {
    private var prefs: android.content.SharedPreferences? = null

    private val _mode = MutableStateFlow(ThemeMode.System)
    val mode: StateFlow<ThemeMode> = _mode.asStateFlow()
    private val _palette = MutableStateFlow(Palette.Auto)
    val palette: StateFlow<Palette> = _palette.asStateFlow()
    private val _grid = MutableStateFlow(GridStyle.Classic)
    val grid: StateFlow<GridStyle> = _grid.asStateFlow()

    fun init(c: Context) {
        val p = c.getSharedPreferences("look", Context.MODE_PRIVATE)
        prefs = p
        _mode.value = runCatching { ThemeMode.valueOf(p.getString("mode", null)!!) }.getOrDefault(ThemeMode.System)
        _palette.value = runCatching { Palette.valueOf(p.getString("palette", null)!!) }.getOrDefault(Palette.Auto)
        _grid.value = runCatching { GridStyle.valueOf(p.getString("grid", null)!!) }.getOrDefault(GridStyle.Classic)
    }

    fun setMode(v: ThemeMode) { _mode.value = v; prefs?.edit()?.putString("mode", v.name)?.apply() }
    fun setPalette(v: Palette) { _palette.value = v; prefs?.edit()?.putString("palette", v.name)?.apply() }
    fun setGrid(v: GridStyle) { _grid.value = v; prefs?.edit()?.putString("grid", v.name)?.apply() }
}
