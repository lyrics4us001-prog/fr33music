package com.fr33music.core.domain.model

data class ScrollPosition(
    val index: Int = 0,
    val offset: Int = 0
) {
    fun clamp(itemCount: Int): ScrollPosition {
        if (itemCount <= 0) return ScrollPosition(0, 0)
        val safeIndex = index.coerceIn(0, itemCount - 1)
        val safeOffset = if (safeIndex == index) offset.coerceAtLeast(0) else 0
        return ScrollPosition(safeIndex, safeOffset)
    }
}
