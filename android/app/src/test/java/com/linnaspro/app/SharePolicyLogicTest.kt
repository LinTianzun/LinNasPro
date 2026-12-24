package com.linnaspro.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SharePolicyLogicTest {

    @Test
    fun parsesUnlimitedAllowDownload() {
        val r = parseSharePolicy("24", "", "0", allowDownload = true) as SharePolicyResult.Ok
        assertEquals(24, r.draft.expiresHours)
        assertEquals(0L, r.draft.maxDownloads)
        assertTrue(!r.draft.oneTime)
        assertTrue(r.draft.allowDownload)
        assertNull(r.draft.password)
        assertTrue(!r.draft.clearPassword)
    }

    @Test
    fun maxOneBecomesOneTimeAndIgnoresMax() {
        val r = parseSharePolicy("", "  secret  ", "1", allowDownload = true) as SharePolicyResult.Ok
        assertEquals(0, r.draft.expiresHours)
        assertTrue(r.draft.oneTime)
        assertEquals(0L, r.draft.maxDownloads)
        assertEquals("secret", r.draft.password)
    }

    @Test
    fun allowDownloadFalseForcesZeroCounts() {
        val r = parseSharePolicy("12", "pw", "5", allowDownload = false) as SharePolicyResult.Ok
        assertEquals(0L, r.draft.maxDownloads)
        assertTrue(!r.draft.oneTime)
        assertTrue(!r.draft.allowDownload)
    }

    @Test
    fun clearPasswordSendsFlagAndNullPassword() {
        val r = parseSharePolicy("12", "ignored", "2", allowDownload = true, clearPassword = true) as SharePolicyResult.Ok
        assertTrue(r.draft.clearPassword)
        assertNull(r.draft.password)
        assertEquals(2L, r.draft.maxDownloads)
    }

    @Test
    fun rejectsOutOfRangeValues() {
        assertEquals(
            SharePolicyError.ExpiresRange,
            (parseSharePolicy("8761", "", "0", true) as SharePolicyResult.Err).error,
        )
        assertEquals(
            SharePolicyError.MaxRange,
            (parseSharePolicy("1", "", "-1", true) as SharePolicyResult.Err).error,
        )
        assertEquals(
            SharePolicyError.PasswordTooLong,
            (parseSharePolicy("1", "x".repeat(129), "0", true) as SharePolicyResult.Err).error,
        )
    }

    @Test
    fun initialHoursRoundTripFromExpiresAt() {
        val now = 1_000_000L
        assertEquals(0, sharePolicyInitialHours(0, now))
        assertEquals(0, sharePolicyInitialHours(now - 10, now))
        assertEquals(1, sharePolicyInitialHours(now + 1, now))
        assertEquals(2, sharePolicyInitialHours(now + 3601, now))
        assertEquals(24, sharePolicyInitialHours(now + 24 * 3600, now))
    }

    @Test
    fun initialMaxReflectsPolicy() {
        val base = Share(id = "x", vpath = "/a", name = "a", isDir = false, createdBy = "u", createdAt = 0, expiresAt = 0)
        assertEquals("0", sharePolicyInitialMax(base))
        assertEquals("0", sharePolicyInitialMax(base.copy(allowDownload = true)))
        assertEquals("1", sharePolicyInitialMax(base.copy(allowDownload = true, oneTime = true)))
        assertEquals("5", sharePolicyInitialMax(base.copy(allowDownload = true, maxDownloads = 5)))
        assertEquals("0", sharePolicyInitialMax(base.copy(allowDownload = false, maxDownloads = 5)))
    }
}