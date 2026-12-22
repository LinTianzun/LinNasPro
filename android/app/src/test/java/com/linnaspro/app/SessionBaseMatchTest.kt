package com.linnaspro.app

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionBaseMatchTest {
    @Test fun sameAddressIgnoringTrailingSlash() {
        assertTrue(sessionBaseMatches("http://192.168.10.3:52780", "http://192.168.10.3:52780/"))
    }

    @Test fun dhcpChangedAddressIsNotReusable() {
        assertFalse(sessionBaseMatches("http://192.168.18.114:52780", "http://192.168.10.2:52780"))
    }

    @Test fun emptySideFallsBackToSavedSession() {
        assertTrue(sessionBaseMatches("", "http://192.168.10.2:52780"))
        assertTrue(sessionBaseMatches("http://192.168.10.3:52780", ""))
    }
}