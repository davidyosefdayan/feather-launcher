package app.featherlauncher

import android.graphics.Color

/** Feather Launcher's own colors, from the logo, for the welcome: the same whatever colors the phone is set to. */
class Brand(val dark: Boolean) {
    val accent = if (dark) 0xFF5CC3E4.toInt() else 0xFF0A7EA4.toInt()
    val onAccent = if (dark) 0xFF0B2530.toInt() else Color.WHITE
    val soft = if (dark) 0xFF173B4A.toInt() else 0xFFDDEFF6.toInt()
    val surface = if (dark) 0xFF0A1418.toInt() else 0xFFF7FAFC.toInt()
    val card = if (dark) 0xFF13232B.toInt() else Color.WHITE
    val stageTop = if (dark) 0xFF153B4B.toInt() else 0xFFD2EAF4.toInt()
    val stageBottom = if (dark) 0xFF0D1F27.toInt() else 0xFFEDF6FA.toInt()
    val ink = if (dark) Color.WHITE else 0xFF0B2530.toInt()
    val inkSecondary = if (dark) 0xB8FFFFFF.toInt() else 0xB30B2530.toInt()
    val inkTertiary = if (dark) 0x80FFFFFF.toInt() else 0x800B2530.toInt()
    val faint = if (dark) 0x2EFFFFFF else 0x1F0B2530
}
