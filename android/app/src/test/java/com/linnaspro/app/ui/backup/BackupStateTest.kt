package com.linnaspro.app.ui.backup

import com.linnaspro.app.data.ServerBackupStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 服务端异地备份六态映射单测。 */
class BackupStateTest {

    private fun status(
        enabled: Boolean = true,
        target: String = "D:/backup",
        running: Boolean = false,
        health: String = "ok",
        lastSuccessAt: Long = 1_000L,
    ) = ServerBackupStatus(
        enabled = enabled,
        target = target,
        intervalHours = 24,
        keep = 7,
        hasPassword = false,
        running = running,
        health = health,
        lastRun = null,
        lastSuccessAt = lastSuccessAt,
        nextRunAt = 0,
        archiveCount = 3,
        archiveBytes = 1024L,
        staleAfterHours = 48,
    )

    @Test
    fun nullStatusIsOffline() {
        assertEquals(ServerBackupHealth.Offline, serverBackupHealthOf(null))
    }

    @Test
    fun disabledAndUnconfigured() {
        assertEquals(ServerBackupHealth.Disabled, serverBackupHealthOf(status(enabled = false, health = "disabled")))
        assertEquals(ServerBackupHealth.Unconfigured, serverBackupHealthOf(status(target = "", health = "unconfigured")))
    }

    @Test
    fun runningWinsOverStaleHealth() {
        assertEquals(ServerBackupHealth.Running, serverBackupHealthOf(status(running = true, health = "failed")))
    }

    @Test
    fun okFailedStaleMapDirectly() {
        assertEquals(ServerBackupHealth.Ok, serverBackupHealthOf(status(health = "ok")))
        assertEquals(ServerBackupHealth.Failed, serverBackupHealthOf(status(health = "failed")))
        assertEquals(ServerBackupHealth.Stale, serverBackupHealthOf(status(health = "stale")))
    }

    @Test
    fun idleWithHistoryIsOk() {
        assertEquals(ServerBackupHealth.Ok, serverBackupHealthOf(status(health = "idle", lastSuccessAt = 5L)))
        assertEquals(ServerBackupHealth.Unconfigured, serverBackupHealthOf(status(health = "idle", lastSuccessAt = 0L)))
    }

    @Test
    fun unknownHealthFallsBackToOk() {
        assertEquals(ServerBackupHealth.Ok, serverBackupHealthOf(status(health = "weird")))
    }

    @Test
    fun canRunRequiresTargetAndNotRunning() {
        assertTrue(canRunServerBackup(status()))
        assertFalse(canRunServerBackup(null))
        assertFalse(canRunServerBackup(status(running = true)))
        assertFalse(canRunServerBackup(status(target = "")))
    }
}
