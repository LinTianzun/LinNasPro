package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Test

class SpaceUnreadBadgeTest {
    @Test
    fun hidesEmptyAndCapsLargeCounts() {
        assertEquals("", spaceUnreadBadge(-1))
        assertEquals("", spaceUnreadBadge(0))
        assertEquals("1", spaceUnreadBadge(1))
        assertEquals("99", spaceUnreadBadge(99))
        assertEquals("99+", spaceUnreadBadge(100))
        assertEquals("99+", spaceUnreadBadge(Long.MAX_VALUE))
    }
}
