package com.shapecal

enum class Shape { SHARP, ROUNDED, PILL, CHEVRON, CONTOUR, CHAMFER }
enum class Pattern { SOLID, PINSTRIPE, HATCH, STIPPLE, WAVES, DOUBLE_TRACK }

data class Style(val color: Int, val shape: Shape = Shape.ROUNDED, val pattern: Pattern = Pattern.SOLID)

val palette = listOf(
    0xFFA4483D, 0xFFB7793E, 0xFFA8923A, 0xFF5B6B4E, 0xFF3F7F7A,
    0xFF4F6D8F, 0xFF565A96, 0xFF7D5A86, 0xFFA65D77, 0xFF6E6A63,
).map { it.toInt() }
