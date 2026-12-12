package com.lmerynda.shoppinglist.ui

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.addPathNodes
import androidx.compose.ui.unit.dp

/** The PWA's 24px stroke icons (`Icon` in src/App.tsx), drawn the same way: 1.8 stroke, round caps and joins. */
object AppIcons {
    private fun circle(cx: Float, cy: Float, r: Float) = "M${cx - r},${cy}a$r,$r 0 1,0 ${2 * r},0a$r,$r 0 1,0 ${-2 * r},0"
    private fun dot(cx: Float, cy: Float, r: Float) = Shape(circle(cx, cy, r), filled = true)
    private fun rect(x: Float, y: Float, w: Float, h: Float, rx: Float) =
        "M${x + rx},${y}h${w - 2 * rx}a$rx,$rx 0 0 1 $rx,$rx" + "v${h - 2 * rx}a$rx,$rx 0 0 1 ${-rx},$rx" +
            "h${-(w - 2 * rx)}a$rx,$rx 0 0 1 ${-rx},${-rx}" + "v${-(h - 2 * rx)}a$rx,$rx 0 0 1 $rx,${-rx}z"

    private class Shape(val d: String, val filled: Boolean = false)

    private fun icon(name: String, vararg shapes: Any): ImageVector {
        val builder = ImageVector.Builder(name, 24.dp, 24.dp, 24f, 24f)
        for (shape in shapes) {
            val s = if (shape is Shape) shape else Shape(shape as String)
            builder.addPath(
                pathData = addPathNodes(s.d),
                fill = if (s.filled) SolidColor(Color.Black) else null,
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.8f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        return builder.build()
    }

    val Add = icon("add", "M12 5v14M5 12h14")
    val ArrowBack = icon("arrowBack", "m15 18-6-6 6-6")
    val ArrowUp = icon("arrowUp", "M12 19V5M6 11l6-6 6 6")
    val Close = icon("close", "M6 6l12 12M18 6 6 18")
    val Check = icon("check", "m5 12 4 4L19 6")
    val ChevronDown = icon("chevronDown", "m6 9 6 6 6-6")
    val ChevronRight = icon("chevronRight", "m9 6 6 6-6 6")
    val ChevronUp = icon("chevronUp", "m6 15 6-6 6 6")
    val Delete = icon("delete", "M4 7h16M9 7V4h6v3M7 7l1 13h8l1-13")
    val Group = icon(
        "group", circle(9f, 8f, 3f), circle(17f, 9f, 2.5f), "M3 20c0-4 2-6 6-6s6 2 6 6M15 15c3.5 0 5 1.7 5 5",
    )
    val ListIcon = icon(
        "list", "M8 6h12M8 12h12M8 18h12", dot(4f, 6f, .7f), dot(4f, 12f, .7f), dot(4f, 18f, .7f),
    )
    val More = icon("more", dot(5f, 12f, 1f), dot(12f, 12f, 1f), dot(19f, 12f, 1f))
    val Palette = icon(
        "palette", "M12 3a9 9 0 0 0 0 18h1.5a2 2 0 0 0 0-4H12a2 2 0 0 1 0-4h4a5 5 0 0 0 5-5c0-3-4-5-9-5Z",
        dot(7.5f, 9f, .8f), dot(10f, 6f, .8f), dot(14f, 6f, .8f),
    )
    val Person = icon("person", circle(12f, 8f, 4f), "M4 21c.8-5 3.5-7 8-7s7.2 2 8 7")
    val Refresh = icon("refresh", "M20 7v5h-5", "M19 12a7 7 0 1 0-2 5")
    val Settings = icon(
        "settings", circle(12f, 12f, 3f), "M12 2v3M12 19v3M2 12h3M19 12h3M5 5l2 2M17 17l2 2M19 5l-2 2M7 17l-2 2",
    )
    val CloudOff = icon("cloudOff", "M7 18h10a4 4 0 0 0 1.5-7.7A6 6 0 0 0 7.2 8.3 5 5 0 0 0 7 18Z", "M4 4l16 16")
    val Basket = icon("basket", "M4 10h16l-1.6 9.2a2 2 0 0 1-2 1.8H7.6a2 2 0 0 1-2-1.8L4 10Z", "M8 10l3-6M16 10l-3-6M9.5 14v3M14.5 14v3")
    // A camera with its lens: scanning a written list.
    val Camera = icon("camera", "M4 8.5A1.5 1.5 0 0 1 5.5 7H8l1.5-2.5h5L16 7h2.5A1.5 1.5 0 0 1 20 8.5v9a1.5 1.5 0 0 1-1.5 1.5h-13A1.5 1.5 0 0 1 4 17.5Z", circle(12f, 12.5f, 3.5f))
    val Image = icon("image", rect(3f, 5f, 18f, 14f, 2f), "m3 16 5-5 4 4 3-3 6 6", dot(15.5f, 9f, 1.2f))
    val Minus = icon("minus", "M5 12h14")
    val Email = icon("email", rect(3f, 5f, 18f, 14f, 2f), "m3 7 9 6 9-6")

    private val categories = mapOf(
        "produce" to icon("produce", "M12 21c-5-3-7-8-5-13 5 0 9 3 10 8", "M12 21c0-7 3-12 8-15 1 7-2 12-8 15Z"),
        "dairy" to icon("dairy", "m8 3 8 0 1 4 2 3v11H5V10l2-3 1-4Z", "M7 7h10M12 10v11"),
        // A drumstick: an uneven meaty body, a short bone and its two-lobed end (a round body read as a magnifier).
        // A steak: a lopsided cut and its fat edge, nothing inside (a T read as a badge, streaks as a face).
        "meat" to icon(
            "meat", "M3.5 13.5C2.8 9 6.5 5 12 5c4.8 0 8.5 2.5 8.5 6.2 0 4.6-4.4 8.3-10 8.3-3.6 0-6.4-2-7-6Z",
            "M5.5 13.2c.6 2.6 2.7 4 5.3 4",
        ),
        "pantry" to icon("pantry", rect(7f, 3f, 10f, 3.5f, 1f), "M6 6.5h12v12.5a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2Z", "M6 11h12M6 16h12"),
        "frozen" to icon("frozen", "M12 2v20M4 6l16 12M20 6 4 18M9 4l3 3 3-3M3 10l4 1-1 4M18 9l-1 4 4 1M9 20l3-3 3 3"),
        // A loaf: flat base, domed top, score marks.
        "bakery" to icon("bakery", "M4 19v-6.5C4 8.4 7.6 6 12 6s8 2.4 8 6.5V19Z", "m8.5 10 1.5 2.5M12 9.5l1.5 2.5M15.5 10l1.2 2"),
        // A spray bottle: cleaning, not "home".
        "household" to icon(
            "household", rect(6f, 10f, 9f, 11f, 2f), "M8.5 10V7h4v3", "M12.5 7.5h2.5l1.5 1.5", "M8 7 7 4h7",
            dot(19f, 6f, .6f), dot(20.5f, 8.5f, .6f), dot(19f, 11f, .6f),
        ),
        "pharmacy" to icon("pharmacy", rect(4f, 7f, 16f, 13f, 2f), "M9 7V4h6v3M12 10v7M8.5 13.5h7"),
    )

    // An egg, a little tilted, with a shine so it doesn't read as a plain oval.
    private val Egg = icon("egg", "M13 3.5c3.5.5 5.6 5.4 5 9.6-.5 3.8-3.4 6.4-6.8 5.9S5.7 15.3 6.3 11.5C6.9 7 9.6 3 13 3.5Z", "M10 8.5c.4-1.2 1.2-2 2.2-2.3")
    private val EGGS = Regex("\\beggs?\\b")

    /** The row's icon: its category's, except eggs, which sort as dairy but shouldn't look like milk. */
    fun forItem(normalizedName: String, categoryKey: String): ImageVector? =
        if (EGGS.containsMatchIn(normalizedName)) Egg else category(categoryKey)

    /** Category icon, or null for "other": those rows get no tile (see ListScreen's ItemRow). */
    fun category(key: String): ImageVector? = categories[key]
}
