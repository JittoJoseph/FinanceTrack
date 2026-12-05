package com.pennywiseai.tracker.domain.category

/**
 * Colours for new categories: distinct hues, each strong enough to read as a chart
 * segment or a dot on both paper and near-black. A new category takes the first one
 * no category uses yet, so charts and legends can tell categories apart — when every
 * new category defaulted to one green, a month's donut was a single green ring.
 */
object CategoryPalette {
    val colors = listOf(
        "#7E57C2", // violet
        "#E0A100", // mustard
        "#EC407A", // pink
        "#26A69A", // teal
        "#5C6BC0", // indigo
        "#8D6E63", // brown
        "#F4511E", // vermilion
        "#43A047", // green
        "#00ACC1", // cyan
        "#C0CA33", // lime
        "#AB47BC", // purple
        "#78909C", // blue grey
    )

    /** The first palette colour not in [used] (case-insensitive); the least used one once all are taken. */
    fun nextFree(used: Collection<String?>): String {
        val taken = used.mapNotNull { it?.uppercase() }
        return colors.firstOrNull { it.uppercase() !in taken }
            ?: colors.minBy { c -> taken.count { it == c.uppercase() } }
    }
}
