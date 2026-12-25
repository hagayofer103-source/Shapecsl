package com.shapecal

enum class Shape { SHARP, ROUNDED, PILL, CHEVRON, CONTOUR, CHAMFER }
enum class Pattern { PINSTRIPE, HATCH, STIPPLE, SOLID, WAVES, DOUBLE_TRACK }

data class Category(val name: String, val shape: Shape, val pattern: Pattern, val color: Long, val keywords: List<String>)

/** Edit this list to change categories until the in-app studio exists. First match wins. */
val categories = listOf(
    Category("Exam", Shape.CHEVRON, Pattern.SOLID, 0xFFA4483D, listOf("exam", "test", "deadline", "due", "מבחן", "בחינה", "הגשה")),
    Category("Study", Shape.ROUNDED, Pattern.HATCH, 0xFF4F6D8F, listOf("study", "homework", "לימוד", "שיעורי בית")),
    Category("School/Work", Shape.SHARP, Pattern.PINSTRIPE, 0xFF5B6B4E, listOf("school", "work", "class", "בית ספר", "עבודה", "שיעור")),
    Category("Music", Shape.CONTOUR, Pattern.WAVES, 0xFF7D5A86, listOf("band", "music", "rehearsal", "להקה", "מוזיקה", "חזרה")),
    Category("Social", Shape.PILL, Pattern.STIPPLE, 0xFFB7793E, listOf("party", "group", "meet", "מסיבה", "חברים", "קבוצה")),
    Category("Commute", Shape.CHAMFER, Pattern.DOUBLE_TRACK, 0xFF3F7F7A, listOf("drive", "driving", "bus", "נהיגה", "נסיעה")),
    Category("Other", Shape.ROUNDED, Pattern.SOLID, 0xFF8A857C, emptyList()),
)

fun categoryOf(e: Event): Category =
    categories.firstOrNull { c -> c.keywords.any { e.title.contains(it, ignoreCase = true) } } ?: categories.last()
