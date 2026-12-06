package io.github.zahakj.tandem.ui

/** Limit focus scrolling to the content still available at either end of a vertical grid. */
internal fun gridFocusScrollDistance(
    requested: Float,
    firstIndex: Int,
    firstTop: Int,
    lastIndex: Int,
    lastBottom: Int,
    totalItems: Int,
    viewportEnd: Int,
    afterPadding: Int,
): Float = when {
    requested < 0f && firstIndex == 0 -> maxOf(requested, firstTop.toFloat().coerceAtMost(0f))
    requested > 0f && lastIndex == totalItems - 1 ->
        minOf(requested, (lastBottom - viewportEnd + afterPadding).toFloat().coerceAtLeast(0f))
    else -> requested
}
