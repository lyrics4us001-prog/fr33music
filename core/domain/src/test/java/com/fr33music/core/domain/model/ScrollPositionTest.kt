package com.fr33music.core.domain.model

import org.junit.Assert.assertEquals
import org.junit.Test

class ScrollPositionTest {

    @Test
    fun clamp_handlesEmptyAndOutOfBoundsAfterDeletions() {
        assertEquals(ScrollPosition(0, 0), ScrollPosition(5, 120).clamp(0))
        assertEquals(ScrollPosition(4, 0), ScrollPosition(10, 250).clamp(5))
        assertEquals(ScrollPosition(3, 180), ScrollPosition(3, 180).clamp(10))
        assertEquals(ScrollPosition(0, 0), ScrollPosition(-2, -10).clamp(5))
    }
}
