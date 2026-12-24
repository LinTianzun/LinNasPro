package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AlertFilterTest {

    @Test
    fun allIncludesEverything() {
        assertTrue(alertFilterMatches(AlertFilter.All, active = true, acked = false))
        assertTrue(alertFilterMatches(AlertFilter.All, active = false, acked = true))
    }

    @Test
    fun unreadOnlyMatchesUnacked() {
        assertTrue(alertFilterMatches(AlertFilter.Unread, active = false, acked = false))
        assertFalse(alertFilterMatches(AlertFilter.Unread, active = true, acked = true))
    }

    @Test
    fun activeAndRecoveredSplitByActiveFlag() {
        assertTrue(alertFilterMatches(AlertFilter.Active, active = true, acked = true))
        assertFalse(alertFilterMatches(AlertFilter.Active, active = false, acked = false))
        assertTrue(alertFilterMatches(AlertFilter.Recovered, active = false, acked = false))
        assertFalse(alertFilterMatches(AlertFilter.Recovered, active = true, acked = true))
    }
}